package com.nuvio.tv.core.streams

import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.DebridSettings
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
        listOfNotNull(stream.behaviorHints?.filename, stream.name, stream.title, stream.description).any(SPANISH::containsMatchIn)

    /** Before the service is asked: only the versions in Spanish, so it checks a few dozen and not hundreds. */
    fun onlySpanish(group: AddonStreams): AddonStreams =
        if (group.addonName != NAME) group else group.copy(streams = group.streams.filter(::isSpanish))

    /** After it answered: only what starts at once. */
    fun onlyReady(group: AddonStreams): AddonStreams = if (group.addonName != NAME) group else
        group.copy(streams = group.streams.filter { it.debridCacheStatus?.state == StreamDebridCacheState.CACHED })
}
