package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbCollectionSourceResolver
import com.nuvio.tv.data.mapper.toDomainOrNull
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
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
 * Poster rows for an app in Spanish: what is popular everywhere right now, then telenovelas and Spanish-language films
 * and series.
 * They start right under the pinned collections; the user can move or hide them like any other row.
 */
@Singleton
class SpanishRows @Inject constructor(
    private val resolver: TmdbCollectionSourceResolver,
    private val tmdbApi: TmdbApi,
    private val addonApi: AddonApi,
    private val spanishTitles: SpanishTitles
) : BuiltInCatalogProvider {

    override val addons: Flow<List<Addon>> = LocaleCache.tags
        .map(SpanishApp::isSpanish)
        .distinctUntilChanged()
        .map { spanish -> if (spanish) listOf(ADDON) else emptyList() }

    override val defaultFirstKeys: List<String> =
        ADDON.catalogs.map { catalogRowLegacyKey(ADDON_ID, it.type.toApiString(), it.id) }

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
        if (catalogId == TRENDING) return trending(addonBaseUrl, addonId, addonName, catalogName, type, skip / PAGE_SIZE + 1)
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

    /**
     * What is popular this week, from any country. The films are the list our own add-on shows in English (only ones
     * already out to watch at home); TMDB's own "popular" is full of old favourites. Shows come from TMDB's week.
     */
    private suspend fun trending(
        addonBaseUrl: String, addonId: String, addonName: String, catalogName: String, type: String, page: Int
    ): CatalogRow {
        val contentType = ContentType.fromString(type)
        val shown: List<MetaPreview>
        val more: Boolean
        if (contentType == ContentType.MOVIE) {
            val metas = addonApi.getCatalog(TRENDING_FILMS).body()?.metas ?: error("Trending films")
            shown = spanishTitles.inSpanish(metas.filterNotNull().mapNotNull { it.toDomainOrNull("movie") })
            more = false
        } else {
            val response = tmdbApi.getTrendingShows(BuildConfig.TMDB_API_KEY, TMDB_LANGUAGE, page)
            val found = response.body() ?: error("Trending shows: ${response.code()}")
            shown = found.results.orEmpty()
                .filter { it.genreIds.orEmpty().none(NOT_A_SHOW::contains) }
                .mapNotNull { SpanishSearch.preview(it, contentType) }
                .filterNot { it.poster.isNullOrBlank() }
            more = page < (found.totalPages ?: 1)
        }
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = TRENDING,
            catalogName = catalogName,
            type = contentType,
            rawType = type,
            items = shown,
            hasMore = more,
            currentPage = page - 1,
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

        private const val TRENDING = "trending"
        private const val TRENDING_FILMS = "https://nuvio-top10.nuvio-cw.workers.dev/catalog/movie/trending-digital.json"
        internal val NOT_A_SHOW = setOf(10763, 10764, 10767) // news, reality, talk

        /** Our own add-on's "Trending Movies" has the same films under English names. */
        fun replaces(addonId: String, catalogId: String): Boolean =
            addonId == "community.iguani.top10" && catalogId == "trending-digital"

        private fun from(country: String, votes: Int) =
            TmdbCollectionFilters(withOriginalLanguage = "es", withOriginCountry = country, voteCountGte = votes)

        private val ROWS = listOf(
            Row("novelas", "Novelas", ContentType.SERIES,
                TmdbCollectionFilters(withOriginalLanguage = "es", withGenres = SOAP, voteCountGte = 5)),
            Row("movies", "Películas en español", ContentType.MOVIE,
                TmdbCollectionFilters(withOriginalLanguage = "es", voteCountGte = 80)),
            // Telenovelas have their own row.
            Row("series", "Series en español", ContentType.SERIES,
                TmdbCollectionFilters(withOriginalLanguage = "es", withoutGenres = "$SOAP,$NOT_SERIES", voteCountGte = 40)),
            Row("movies-mx", "Películas mexicanas", ContentType.MOVIE, from("MX", 25)),
            Row("series-mx", "Series mexicanas", ContentType.SERIES, from("MX", 10).copy(withoutGenres = "$SOAP,$NOT_SERIES")),
            // Colombia's and Chile's best-known shows are telenovelas, so these keep them.
            Row("series-co", "Series y novelas colombianas", ContentType.SERIES, from("CO", 5).copy(withoutGenres = NOT_SERIES)),
            Row("movies-co", "Películas colombianas", ContentType.MOVIE, from("CO", 5)),
            Row("series-cl", "Series y novelas chilenas", ContentType.SERIES, from("CL", 2).copy(withoutGenres = NOT_SERIES)),
            Row("movies-cl", "Películas chilenas", ContentType.MOVIE, from("CL", 5))
        )

        private val ADDON = Addon(
            id = ADDON_ID,
            name = "En español",
            version = "1",
            description = null,
            logo = null,
            baseUrl = BASE_URL,
            catalogs = listOf(
                CatalogDescriptor(type = ContentType.MOVIE, id = TRENDING, name = "Películas en tendencia", showInHome = true),
                CatalogDescriptor(type = ContentType.SERIES, id = TRENDING, name = "Series en tendencia", showInHome = true)
            ) + ROWS.map { CatalogDescriptor(type = it.type, id = it.id, name = it.name, showInHome = true) },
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
