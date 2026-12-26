package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** iGuani in Spanish: our own add-on's Top 10 lists carry English names and posters; this puts the Spanish ones in. */
@Singleton
class SpanishTitles @Inject constructor(private val tmdbApi: TmdbApi) {
    private val known = ConcurrentHashMap<String, TmdbDiscoverResult>()

    fun handles(addonId: String): Boolean = addonId == "community.iguani.top10"

    suspend fun inSpanish(result: NetworkResult<CatalogRow>): NetworkResult<CatalogRow> =
        if (result is NetworkResult.Success) NetworkResult.Success(result.data.copy(items = inSpanish(result.data.items))) else result

    private suspend fun inSpanish(items: List<MetaPreview>): List<MetaPreview> = coroutineScope {
        val gate = Semaphore(5)
        items.map { item ->
            async {
                val spanish = if (item.id.startsWith("tt")) gate.withPermit { find(item) } else null
                val shown = spanish?.let { SpanishSearch.preview(it, item.type) } ?: return@async item
                item.copy(
                    name = shown.name,
                    poster = shown.poster ?: item.poster,
                    description = shown.description ?: item.description
                )
            }
        }.awaitAll()
    }

    private suspend fun find(item: MetaPreview): TmdbDiscoverResult? {
        known[item.id]?.let { return it }
        return try {
            val found = tmdbApi.findTitles(item.id, BuildConfig.TMDB_API_KEY, SpanishSearch.LANGUAGE).body()
            (if (item.type == ContentType.MOVIE) found?.movieResults else found?.tvResults)?.firstOrNull()
                ?.also { known[item.id] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
