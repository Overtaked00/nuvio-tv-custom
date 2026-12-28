package com.nuvio.tv.core.streams

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridStreamPreferences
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

    /** [name] as shown (it can hold a number that reads as a year) and the years its files can carry. */
    data class Title(val name: String, val years: Set<Int>)

    /** Null when the year is not known well enough to judge by. */
    fun title(meta: Meta, season: Int?, episode: Int?): Title? {
        val first = firstYear(meta.releaseInfo) ?: firstYear(meta.released) ?: return null
        if (season == null) return Title(meta.name, setOf(first))
        val aired = meta.videos.firstOrNull { it.season == season && it.episode == episode }?.let { firstYear(it.released) }
        // the files of a later season often carry its own year
        if (aired == null && season != 1) return null
        return Title(meta.name, setOfNotNull(first, aired))
    }

    fun mark(streams: List<Stream>, title: Title?): List<Stream> {
        if (title == null || streams.isEmpty()) return streams
        val inName = YEAR.findAll(title.name).map { it.value.toInt() }.toSet()
        val found = streams.map { spans(nameOf(it)).filterNot { s -> s.first == s.last && s.first in inName } }
        fun other(spans: List<IntRange>) =
            spans.isNotEmpty() && spans.none { span -> title.years.any { it in (span.first - 1)..(span.last + 1) } }
        val otherFacts = streams.filterIndexed { i, _ -> other(found[i]) }.map(::factsOf)
        if (otherFacts.isEmpty()) return streams
        return streams.mapIndexed { i, stream ->
            when {
                other(found[i]) -> stream.copy(titleDoubt = OTHER_TITLE)
                found[i].isEmpty() && looksLike(factsOf(stream), otherFacts) -> stream.copy(titleDoubt = UNSURE)
                else -> stream
            }
        }
    }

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

    private const val Y = "19[2-9][0-9]|20[0-3][0-9]"
    // not part of a site's or group's name ("descargas2020", "edge2020"), nor of a picture size ("1920 x 1080")
    private const val BEFORE = "(?<![0-9A-Za-z])"
    private const val AFTER = "(?![0-9pP]|\\s?[xX]\\s?[0-9])"
    private val YEAR = Regex("$BEFORE(?:$Y)$AFTER")
    private val SPAN = Regex("$BEFORE($Y)(?:\\s?[-–]\\s?($Y))?$AFTER")
}
