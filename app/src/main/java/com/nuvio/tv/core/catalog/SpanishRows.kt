package com.nuvio.tv.core.catalog

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbCollectionSourceResolver
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.TmdbCollectionMediaType
import com.nuvio.tv.domain.model.TmdbCollectionSort
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Poster rows of Spanish-language films, telenovelas and series, only when the app is shown in Spanish.
 * They start right under the pinned collections; the user can move or hide them like any other row.
 */
@Singleton
class SpanishRows @Inject constructor(
    private val resolver: TmdbCollectionSourceResolver
) : BuiltInCatalogProvider {

    override val addons: Flow<List<Addon>> = LocaleCache.tags
        .map(SpanishApp::isSpanish)
        .distinctUntilChanged()
        .map { spanish -> if (spanish) listOf(ADDON) else emptyList() }

    override val defaultFirstKeys: List<String> =
        ROWS.map { catalogRowLegacyKey(ADDON_ID, it.type.toApiString(), it.id) }

    override fun handles(baseUrl: String?): Boolean = baseUrl == BASE_URL

    override fun ownsAddon(addonId: String?): Boolean = addonId == ADDON_ID

    override suspend fun catalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        extraArgs: Map<String, String>,
        posterPattern: String
    ): CatalogRow {
        val row = ROWS.firstOrNull { it.id == catalogId }
        val result = row?.let {
            resolver.resolve(it.source, page = skip / PAGE_SIZE + 1, languageOverride = TMDB_LANGUAGE)
                .first { state -> state !is NetworkResult.Loading }
        }
        val found = (result as? NetworkResult.Success)?.data
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = row?.type ?: ContentType.fromString(type),
            rawType = type,
            items = found?.items.orEmpty(),
            hasMore = found?.hasMore == true,
            currentPage = skip / PAGE_SIZE,
            supportsSkip = true,
            skipStep = PAGE_SIZE
        )
    }

    private class Row(val id: String, val name: String, val type: ContentType, filters: TmdbCollectionFilters) {
        val source = TmdbCollectionSource(
            sourceType = TmdbCollectionSourceType.DISCOVER,
            title = name,
            mediaType = if (type == ContentType.MOVIE) TmdbCollectionMediaType.MOVIE else TmdbCollectionMediaType.TV,
            sortBy = TmdbCollectionSort.POPULAR_DESC.value,
            filters = filters
        )
    }

    companion object {
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "spanish"
        const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "spanish"
        private const val TMDB_LANGUAGE = "es-MX"
        private const val PAGE_SIZE = 20
        private const val SOAP = "10766"
        private const val NOT_SERIES = "10763,10764,10767" // news, reality, talk

        private val ROWS = listOf(
            Row("movies", "Películas en español", ContentType.MOVIE,
                TmdbCollectionFilters(withOriginalLanguage = "es", voteCountGte = 80)),
            Row("novelas", "Novelas", ContentType.SERIES,
                TmdbCollectionFilters(withOriginalLanguage = "es", withGenres = SOAP, voteCountGte = 5)),
            // Telenovelas have their own row.
            Row("series", "Series en español", ContentType.SERIES,
                TmdbCollectionFilters(withOriginalLanguage = "es", withoutGenres = "$SOAP,$NOT_SERIES", voteCountGte = 40))
        )

        private val ADDON = Addon(
            id = ADDON_ID,
            name = "En español",
            version = "1",
            description = null,
            logo = null,
            baseUrl = BASE_URL,
            catalogs = ROWS.map { CatalogDescriptor(type = it.type, id = it.id, name = it.name, showInHome = true) },
            types = listOf(ContentType.MOVIE, ContentType.SERIES),
            resources = listOf(AddonResource(name = "catalog", types = emptyList(), idPrefixes = null))
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SpanishRowsModule {
    @Binds
    @IntoSet
    abstract fun provider(rows: SpanishRows): BuiltInCatalogProvider
}
