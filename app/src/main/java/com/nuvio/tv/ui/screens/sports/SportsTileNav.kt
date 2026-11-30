package com.nuvio.tv.ui.screens.sports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * iGuani: a Home "Sports" tile (an account collection folder fed by the Sports Live add-on, picture
 * `live_<key>_hd.jpg`) opens our Sports screen on that sport's pill instead of the old catalog page.
 */
@HiltViewModel
class SportsTileNavViewModel @Inject constructor(
    collectionsDataStore: CollectionsDataStore
) : ViewModel() {
    private val collections: StateFlow<List<Collection>> =
        collectionsDataStore.collections.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The Sports pill for this tile, or null when it is not a sports tile. */
    fun pillFor(collectionId: String, folderId: String): String? {
        val folder = collections.value.firstOrNull { it.id == collectionId }
            ?.folders?.firstOrNull { it.id == folderId } ?: return null
        return sportsTileKey(folder)?.let(::sportsPillForKey)
    }
}

private val COVER_KEY = Regex("""(?:^|/)live_([a-z0-9]+)_hd(?:_off)?\.(?:jpe?g|png|webp)""", RegexOption.IGNORE_CASE)
private val CATALOG_KEY = Regex("""^sports-([a-z0-9]+?)(?:-live|-soon)?$""", RegexOption.IGNORE_CASE)

/** The sport key of a Sports Live tile ("nba", "f1", "fights"…); "" for a sports tile without one; null otherwise. */
internal fun sportsTileKey(folder: CollectionFolder): String? {
    val fromCatalog = folder.catalogSources.firstNotNullOfOrNull { source ->
        val sportsAddon = source.addonId.contains("sportslive", true) || source.addonId.contains("nuvio-sports", true)
        if (!sportsAddon && !source.catalogId.startsWith("sports-")) return@firstNotNullOfOrNull null
        CATALOG_KEY.matchEntire(source.catalogId)?.groupValues?.get(1)?.lowercase()
            ?.takeUnless { it == "search" || it == "channels" || it == "more" }
            ?: ""
    }
    val fromCover = listOfNotNull(folder.coverImageUrl, folder.focusGifUrl).firstNotNullOfOrNull { url ->
        COVER_KEY.find(url.substringBefore('?'))?.groupValues?.get(1)?.lowercase()
    }
    return when {
        !fromCatalog.isNullOrEmpty() -> fromCatalog
        fromCover != null -> fromCover
        else -> fromCatalog
    }
}
