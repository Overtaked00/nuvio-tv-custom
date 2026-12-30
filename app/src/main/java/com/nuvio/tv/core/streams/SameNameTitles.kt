package com.nuvio.tv.core.streams

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import kotlin.math.abs

/**
 * Tells apart films and shows that share a name, in every language and from every source: the public indexes list
 * Netflix's "ONE PIECE 2023 S01E01" under the 1999 series, and a remake under the original. The year in a file's name is
 * compared with the title's. Nothing is hidden: a file of another title is only the last one played by itself
 * ([Stream.titleDoubt], read by SmartBestRank and StreamAutoPlaySelector).
 */
internal object SameNameTitles {
    const val FITS = 0
    /** Names no year, but has the size and sharpness of a file that is of another title. */
    const val UNSURE = 1
    const val OTHER_TITLE = 2

    /**
     * [name] as shown (it can hold a number that reads as a year), the years its files can carry, and for an episode how
     * long it runs.
     */
    data class Title(val name: String, val years: Set<Int>, val episodeMinutes: Int? = null)

    /** Null when the year is not known well enough to judge by. */
    fun title(meta: Meta, season: Int?, episode: Int?): Title? {
        val first = firstYear(meta.releaseInfo) ?: firstYear(meta.released) ?: return null
        if (season == null) return Title(meta.name, setOf(first))
        val video = meta.videos.firstOrNull { it.season == season && it.episode == episode }
        val aired = video?.let { firstYear(it.released) }
        // the files of a later season often carry its own year
        if (aired == null && season != 1) return null
        return Title(meta.name, setOfNotNull(first, aired), video?.runtime ?: minutesOf(meta.runtime))
    }

    fun mark(streams: List<Stream>, title: Title?): List<Stream> =
        markAll(listOf(AddonStreams(addonName = "", addonLogo = null, streams = streams)), title).single().streams

    /** All sources together: what one shows about the other title helps judge the rest. */
    fun markAll(groups: List<AddonStreams>, title: Title?): List<AddonStreams> {
        if (title == null || groups.all { it.streams.isEmpty() }) return groups
        val inName = YEAR.findAll(title.name).map { it.value.toInt() }.toSet()
        fun yearsOf(stream: Stream) = spans(nameOf(stream)).filterNot { s -> s.first == s.last && s.first in inName }
        fun isOther(stream: Stream, spans: List<IntRange>) = isTooLong(statedMinutes(stream), title.episodeMinutes) ||
            spans.isNotEmpty() && spans.none { span -> title.years.any { it in (span.first - 1)..(span.last + 1) } }
        val found = groups.map { g -> g.streams.map { s -> yearsOf(s).let { it to isOther(s, it) } } }
        val otherFacts = groups.flatMapIndexed { g, group -> group.streams.filterIndexed { i, _ -> found[g][i].second } }.map(::factsOf)
        val naming = groups.map { group -> group.streams.map { namingOf(it, title.name) } }
        // only next to a file that is plainly this show: without one, the longer name may just be how it is written
        val hasPlain = found.indices.any { g -> found[g].indices.any { !found[g][it].second && naming[g][it] == Naming.PLAIN } }
        return groups.mapIndexed { g, group ->
            // A source can write the searched year, and even the episode's length, on any file (CNC TV: "One.Piece.1999…,
            // Length: 25m" over Netflix's hour-long show). A streaming service's copy far too big for that length gives it
            // away: nothing it says counts then. A disc's copy can be that big, so it proves nothing.
            val madeUp = title.episodeMinutes != null && group.streams.any { s ->
                lengthFits(s, title.episodeMinutes) && factsOf(s).let { it.quality in FROM_STREAMING && tooBigFor(it, title.episodeMinutes) }
            }
            val distrusted = title.episodeMinutes != null && group.streams.filterIndexed { i, s ->
                !found[g][i].second && !lengthFits(s, title.episodeMinutes)
            }.any { s ->
                factsOf(s).let { tooBigFor(it, title.episodeMinutes) && (it.quality in FROM_STREAMING || looksLike(it, otherFacts)) }
            }
            group.copy(streams = group.streams.mapIndexed { i, s ->
                val (years, other) = found[g][i]
                val doubt = when {
                    other || hasPlain && naming[g][i] == Naming.SPIN_OFF -> OTHER_TITLE
                    madeUp -> UNSURE
                    lengthFits(s, title.episodeMinutes) -> FITS
                    distrusted || years.isEmpty() && looksLike(factsOf(s), otherFacts) -> UNSURE
                    else -> FITS
                }
                if (s.titleDoubt == doubt) s else s.copy(titleDoubt = doubt)
            })
        }
    }

    private enum class Naming { PLAIN, SPIN_OFF, UNKNOWN }

    /**
     * How a file's name goes on after the show's: straight to the episode ("One Piece - 0001", "One.Piece.S01E01"), or with
     * more words and an episode without a season ("One.Piece.Log.Fish-Man.Island.Saga.EP01", a re-cut that numbers from 1).
     */
    private fun namingOf(stream: Stream, title: String): Naming {
        val show = plainWords(title).replace("~ ", "")
        val name = plainWords(stream.behaviorHints?.filename ?: stream.title.orEmpty().lineSequence().first())
        if (show.isEmpty() || !name.startsWith("$show ")) return Naming.UNKNOWN
        val rest = name.removePrefix("$show ")
        val marker = EPISODE_MARK.find(rest) ?: return Naming.UNKNOWN
        val extra = rest.substring(0, marker.range.first).split(' ')
            .filter { word -> word.isNotEmpty() && word.none { it.isDigit() || it == '~' } && word !in NOT_PART_OF_A_NAME }
        return when {
            extra.isEmpty() -> Naming.PLAIN
            marker.groupValues[1].isNotEmpty() -> Naming.UNKNOWN // says its season: a subtitle or an arc's name
            else -> Naming.SPIN_OFF
        }
    }

    /** Lower case, single spaces, no "[Group]" in front; " - " stays as "~". */
    private fun plainWords(text: String): String =
        text.lowercase().replace(GROUP_IN_FRONT, "").replace('.', ' ').replace('_', ' ').replace(" - ", " ~ ")
            .map { if (it.isLetterOrDigit() || it == '~') it else ' ' }.joinToString("")
            .split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    /** The length the source states ("Length: 24m", "⏱ 1h 5m"), in minutes. */
    fun statedMinutes(stream: Stream): Int? =
        listOfNotNull(stream.description, stream.title, stream.name).firstNotNullOfOrNull { LENGTH.find(it) }?.let { m ->
            (m.groupValues[1].toIntOrNull() ?: 0) * 60 + (m.groupValues[2].toIntOrNull() ?: 0)
        }?.takeIf { it > 0 } ?: stream.durationMs?.let { (it / 60_000L).toInt() }?.takeIf { it > 0 }

    fun lengthFits(stream: Stream, episodeMinutes: Int?): Boolean {
        val stated = statedMinutes(stream) ?: return false
        return episodeMinutes != null && episodeMinutes > 0 && stated * 100 in episodeMinutes * 75..episodeMinutes * 135
    }

    /** Over twice the episode's length and 20 minutes more: a double episode stays under that. */
    fun isTooLong(minutes: Int?, episodeMinutes: Int?): Boolean =
        minutes != null && episodeMinutes != null && episodeMinutes >= 10 &&
            minutes * 10 > episodeMinutes * 22 && minutes - episodeMinutes >= 20

    private fun tooBigFor(facts: DirectDebridStreamFilter.StreamFacts, episodeMinutes: Int): Boolean {
        val size = facts.size ?: return false
        val mbps = size * 8.0 / (episodeMinutes.coerceAtLeast(1) * 60.0) / 1_000_000.0
        return mbps > when (facts.resolution) {
            DebridStreamResolution.P2160, DebridStreamResolution.P1440 -> 35.0
            DebridStreamResolution.P1080 -> 14.0
            else -> 7.0
        }
    }

    private fun minutesOf(runtime: String?): Int? = RUNTIME.find(runtime.orEmpty().dropWhile { !it.isDigit() })?.let { m ->
        (m.groupValues[1].toIntOrNull() ?: 0) * 60 + (m.groupValues[2].toIntOrNull() ?: 0)
    }?.takeIf { it > 0 }

    /** Something arrived, but nothing that is surely this title: worth waiting for the sources still searching. */
    fun onlyDoubtful(groups: List<AddonStreams>?): Boolean {
        val streams = groups.orEmpty().flatMap { it.streams }
        return streams.isNotEmpty() && streams.none { it.titleDoubt == FITS }
    }

    private fun looksLike(mine: DirectDebridStreamFilter.StreamFacts, others: List<DirectDebridStreamFilter.StreamFacts>): Boolean {
        val size = mine.size ?: return false
        return others.any { o -> o.resolution == mine.resolution && o.size?.let { abs(size - it) <= it / 4 } == true }
    }

    private fun factsOf(stream: Stream) = DirectDebridStreamFilter.factsFor(stream, DebridStreamPreferences())

    /** The file's own name when it has a year, else the first line (the release's name): the rest is an add-on's chatter. */
    private fun nameOf(stream: Stream): String {
        val file = stream.behaviorHints?.filename.orEmpty()
        if (YEAR.containsMatchIn(file)) return file
        return listOfNotNull(stream.title, stream.description).joinToString(" ") { it.lineSequence().first() }
    }

    /** "2023" -> 2023..2023, "(1999-2007)" -> 1999..2007. */
    private fun spans(name: String): List<IntRange> = SPAN.findAll(name).map { m ->
        val from = m.groupValues[1].toInt()
        val to = m.groupValues[2].toIntOrNull()?.takeIf { it >= from } ?: from
        from..to
    }.toList()

    private fun firstYear(text: String?): Int? = YEAR.find(text.orEmpty())?.value?.toInt()

    private val LENGTH = Regex("(?:length|duration|duraci[oó]n|⏱|🕒|⌛|⏰)[^0-9\\n]{0,6}(?:([0-9]{1,2})\\s?h\\w*[ :]*)?(?:([0-9]{1,3})\\s?m)?", RegexOption.IGNORE_CASE)
    private val RUNTIME = Regex("(?:([0-9]{1,2})\\s?h\\w*\\s*)?(?:([0-9]{1,3})\\s?m?)?")

    private val FROM_STREAMING = setOf(DebridStreamQuality.WEB_DL, DebridStreamQuality.WEBRIP)

    private val GROUP_IN_FRONT = Regex("^(?:\\s*\\[[^\\]]*\\])+\\s*")
    // group 1: an episode with its season; otherwise an episode alone
    private val EPISODE_MARK = Regex(
        "(?<![^ ])(?:(s[0-9]{1,2}(?: ?e[0-9]{1,4})?|[0-9]{1,2}x[0-9]{1,4}|(?:season|temporada) ?[0-9]{1,2})|" +
            "(?:e|ep|episode|episodio|cap|capitulo) ?[0-9]{1,4}|~ [0-9]{1,4}|0[0-9]{2,3})(?:v[0-9])?(?![^ ])",
    )
    private val NOT_PART_OF_A_NAME = setOf(
        "tv", "anime", "series", "serie", "complete", "uncut", "uncensored", "remastered", "dual", "multi", "audio", "dub",
        "dubbed", "sub", "subbed", "hd", "bd", "dvd", "dvdrip", "bluray", "web", "dl", "webrip", "hdtv", "us", "uk",
    )

    private const val Y = "19[2-9][0-9]|20[0-3][0-9]"
    // not part of a site's or group's name ("descargas2020", "edge2020"), nor of a picture size ("1920 x 1080")
    private const val BEFORE = "(?<![0-9A-Za-z])"
    private const val AFTER = "(?![0-9pP]|\\s?[xX]\\s?[0-9])"
    private val YEAR = Regex("$BEFORE(?:$Y)$AFTER")
    private val SPAN = Regex("$BEFORE($Y)(?:\\s?[-–]\\s?($Y))?$AFTER")
}
