package com.nuvio.tv.iguani

import com.nuvio.tv.domain.model.Collection

/**
 * iGuani's own collections as a Spanish Home shows them: the English genre and franchise tiles are left out (the
 * Spanish rows take their place) and the others get Spanish names, unless the viewer renamed them. Only what Home
 * draws changes; the saved collections stay as they are, so the app in English shows everything again.
 */
internal object SpanishHome {
    private val HIDDEN = mapOf("genres" to setOf("Genres"), "franchises" to setOf("Franchises"))
    private val NAMES = mapOf(
        "streaming-services" to (setOf("Streaming Services") to "Servicios de streaming"),
        "live-tv-sports" to (setOf("Live TV & Sports", "Sports") to "En vivo y deportes")
    )

    /** Our own add-on's row has an English name for everyone. */
    fun rowTitle(name: String): String =
        if (name == "Trending Movies" && com.nuvio.tv.core.locale.SpanishApp.isOn) "Películas en tendencia" else name

    fun apply(collections: List<Collection>, spanish: Boolean): List<Collection> = if (!spanish) collections else
        collections.filterNot { HIDDEN[it.id]?.contains(it.title) == true }.map { collection ->
            val (english, name) = NAMES[collection.id] ?: return@map collection
            if (collection.title in english) collection.copy(title = name) else collection
        }
}
