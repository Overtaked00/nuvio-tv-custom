package com.nuvio.tv.iguani.firstopen

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.CollectionSyncService
import com.nuvio.tv.data.local.CollectionsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** iGuani: gives a new person the default Home rows (TMDB only: no add-ons, no private links). */
@HiltViewModel
class NewPersonViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val authManager: AuthManager,
    private val collections: CollectionsDataStore,
    private val sync: CollectionSyncService
) : ViewModel() {
    init {
        viewModelScope.launch {
            // They may have signed in to an account that already has rows: those win, so read them first.
            if (authManager.isAuthenticated && !pulled()) return@launch
            if (collections.getCurrentCollections().isNotEmpty()) return@launch
            val json = withContext(Dispatchers.IO) {
                context.assets.open("iguani_default_home.json").bufferedReader().use { it.readText() }
            }
            collections.setCollections(collections.importFromJson(json))
            sync.triggerPush()
        }
    }

    private suspend fun pulled(): Boolean {
        repeat(3) {
            if (sync.pullFromRemote().isSuccess) return true
            delay(2_000)
        }
        return false
    }
}
