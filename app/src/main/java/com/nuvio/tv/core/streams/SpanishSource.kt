package com.nuvio.tv.core.streams

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.core.player.DeviceVideoLimits
import com.nuvio.tv.core.player.SmartBestRank
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState

/**
 * iGuani in Spanish: a public index that also covers Latin American and Spanish release sites, asked next to the viewer's
 * own add-ons, which often have a film only in English. It gets no account or key: the app itself asks the viewer's
 * TorBox (or other service) which versions are ready, and only those in Spanish that start at once are kept.
 */
internal object SpanishSource {
    const val NAME = "En español"
    private const val HOST = "torrentio.strem.fun"
    private val SPANISH = Regex(
        "(?<![a-z0-9])(latino|lat|latam|español|espanol|castellano|spanish|spa|esp)(?![a-z0-9])|\uD83C\uDDF2\uD83C\uDDFD|\uD83C\uDDEA\uD83C\uDDF8",
        RegexOption.IGNORE_CASE
    )

    private val ADDON = Addon(
        id = "iguani.spanish-source",
        name = NAME,
        version = "1",
        description = null,
        logo = null,
        baseUrl = "https://$HOST/providers=cinecalidad,mejortorrent,wolfmax4k,yts,eztv,rarbg,1337x,thepiratebay,kickasstorrents," +
            "torrentgalaxy,magnetdl|language=latino,spanish",
        catalogs = emptyList(),
        types = listOf(ContentType.MOVIE, ContentType.SERIES),
        resources = listOf(AddonResource(name = "stream", types = listOf("movie", "series"), idPrefixes = listOf("tt")))
    )

    /** [installed], and this source when the app is in Spanish and a service is connected that can play what it lists. */
    fun with(installed: List<Addon>, debrid: DebridSettings, spanish: Boolean = SpanishApp.isOn): List<Addon> =
        if (spanish && debrid.canResolvePlayableLinks) installed + ADDON else installed

    fun isSpanish(stream: Stream): Boolean =
        text(stream).any(SPANISH::containsMatchIn)

    /** Before the service is asked: only the versions in Spanish, so it checks a few dozen and not hundreds. */
    fun onlySpanish(group: AddonStreams): AddonStreams =
        if (group.addonName != NAME) group else group.copy(streams = group.streams.filter(::isSpanish))

    /** What the last searches found in Spanish but not ready, by film: [SpanishCopies] can have one downloaded. */
    private val waiting = object : LinkedHashMap<String, List<Stream>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Stream>>?) = size > 8
    }

    fun remember(videoId: String, group: AddonStreams) {
        if (group.addonName != NAME) return
        synchronized(waiting) {
            waiting[videoId] = group.streams.filter { it.debridCacheStatus?.state == StreamDebridCacheState.NOT_CACHED }
        }
    }

    fun bestWaiting(videoId: String): Stream? = best(synchronized(waiting) { waiting[videoId] }.orEmpty())

    /** The copy worth downloading: one this TV plays, not too big, that enough people share; Latino and 1080p first. */
    fun best(streams: List<Stream>, canPlay: (DebridStreamResolution) -> Boolean = DeviceVideoLimits::canPlay): Stream? =
        SmartBestRank.rank(streams, log = false, spanishFirst = true, canPlay = canPlay)
            .map { it to DirectDebridStreamFilter.factsFor(it, DebridStreamPreferences()) }
            .filter { (stream, facts) ->
                stream.titleDoubt == SameNameTitles.FITS && facts.resolution in SHARP && canPlay(facts.resolution) && (facts.size ?: 0L) in SMALLEST..BIGGEST && seeds(stream) >= 5
            }
            .sortedWith(
                compareBy<Pair<Stream, DirectDebridStreamFilter.StreamFacts>> { (stream, _) -> if (text(stream).any(LATINO::containsMatchIn)) 0 else 1 }
                    .thenBy { (_, facts) -> if (facts.resolution == DebridStreamResolution.P1080) 0 else 1 }
                    .thenByDescending { (stream, _) -> seeds(stream) }
            )
            .firstOrNull()?.first

    /** Is one of [groups] in Spanish and good for this TV? */
    fun hasReady(groups: List<AddonStreams>, canPlay: (DebridStreamResolution) -> Boolean = DeviceVideoLimits::canPlay): Boolean =
        groups.any { group ->
            group.streams.any {
                it.titleDoubt == SameNameTitles.FITS && isSpanish(it) && canPlay(DirectDebridStreamFilter.factsFor(it, DebridStreamPreferences()).resolution)
            }
        }

    private fun seeds(stream: Stream): Int =
        text(stream).firstNotNullOfOrNull { SEEDS.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0

    private fun text(stream: Stream) = listOfNotNull(stream.behaviorHints?.filename, stream.name, stream.title, stream.description)

    private val SEEDS = Regex("\uD83D\uDC64\\s*(\\d+)")
    private val LATINO = Regex("(?<![a-z0-9])(latino|lat|latam)(?![a-z0-9])|\uD83C\uDDF2\uD83C\uDDFD", RegexOption.IGNORE_CASE)
    private val SHARP = setOf(DebridStreamResolution.P2160, DebridStreamResolution.P1080, DebridStreamResolution.P720)
    private const val SMALLEST = 600L * 1024 * 1024
    private const val BIGGEST = 10L * 1024 * 1024 * 1024

    /** After it answered: only what starts at once. */
    fun onlyReady(group: AddonStreams): AddonStreams = if (group.addonName != NAME) group else
        group.copy(streams = group.streams.filter { it.debridCacheStatus?.state == StreamDebridCacheState.CACHED })
}
