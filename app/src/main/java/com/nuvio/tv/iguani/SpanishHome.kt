package com.nuvio.tv.iguani

import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.ui.screens.sports.sportsTileKey

/**
 * iGuani's own collections as a Spanish Home shows them: the English genre and franchise tiles are left out (the
 * Spanish rows take their place) and the others get Spanish names, unless the viewer renamed them. Only what Home
 * draws changes; the saved collections stay as they are, so the app in English shows everything again.
 */
internal object SpanishHome {
    private val HIDDEN = mapOf("genres" to setOf("Genres"), "franchises" to setOf("Franchises"))
    private val NAMES = mapOf(
        "streaming-services" to (setOf("Streaming Services") to "Servicios de streaming"),
        "live-tv-sports" to (setOf("Live TV & Sports", "Sports") to "Fútbol en vivo")
    )

    fun apply(collections: List<Collection>, spanish: Boolean): List<Collection> = if (!spanish) collections else
        collections.filterNot { HIDDEN[it.id]?.contains(it.title) == true }.map { collection ->
            val (english, name) = NAMES[collection.id] ?: return@map collection
            val football = if (collection.id == "live-tv-sports") collection.onlyFootball() else collection
            if (collection.title in english) football.copy(title = name) else football
        }

    /** Peacock's page in Spanish: Telemundo is its second pill instead of one of the last. */
    fun folder(folder: CollectionFolder, spanish: Boolean): CollectionFolder {
        if (!spanish || folder.id != "svc-peacock") return folder
        val (telemundo, others) = folder.sources.partition { it is TmdbCollectionSource && it.title.equals("Telemundo", ignoreCase = true) }
        return if (telemundo.isEmpty()) folder else folder.copy(sources = others.take(1) + telemundo + others.drop(1))
    }

    /** The other sports' tiles, and the English news and channel ones, are for the app in English. */
    private fun Collection.onlyFootball(): Collection {
        val football = folders.filter { sportsTileKey(it) == "soccer" }
        return if (football.isEmpty()) this else copy(folders = football.map { it.copy(title = "Fútbol") })
    }
}
