package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani in any language but Spanish: "Trending Shows", right under our add-on's "Trending Movies" until the user moves
 * it. An app in Spanish has its own row for them ([SpanishRows]).
 */
@Singleton
class EnglishRows @Inject constructor(private val tmdbApi: TmdbApi) : BuiltInCatalogProvider {

    override val addons: Flow<List<Addon>> = LocaleCache.tags
        .map(SpanishApp::isSpanish)
        .distinctUntilChanged()
        .map { spanish -> if (spanish) emptyList() else listOf(ADDON) }

    override val defaultFirstKeys: List<String> = listOf(SHOWS_KEY)

    override fun anchorFor(key: String, saved: List<String>): String? = MOVIES_KEY.takeIf { key == SHOWS_KEY && it in saved }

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
        val page = skip / PAGE_SIZE + 1
        val response = tmdbApi.getTrendingShows(BuildConfig.TMDB_API_KEY, "en-US", page)
        val found = response.body() ?: error("Trending shows: ${response.code()}")
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = ContentType.SERIES,
            rawType = type,
            items = found.results.orEmpty()
                .filter { it.genreIds.orEmpty().none(SpanishRows.NOT_A_SHOW::contains) }
                .mapNotNull { SpanishSearch.preview(it, ContentType.SERIES, showCountry = false) }
                .filterNot { it.poster.isNullOrBlank() },
            hasMore = page < (found.totalPages ?: 1),
            currentPage = page - 1,
            supportsSkip = true,
            skipStep = PAGE_SIZE
        )
    }

    companion object {
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "english"
        const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "english"
        private const val PAGE_SIZE = 20
        internal val SHOWS_KEY = catalogRowLegacyKey(ADDON_ID, "series", "trending")
        internal val MOVIES_KEY = catalogRowLegacyKey("community.iguani.top10", "movie", "trending-digital")

        /** Nuvio's own row of the same shows, which the phone app switches on. */
        fun replaces(addonId: String, catalogId: String): Boolean =
            addonId == "com.nuvio.tmdb.catalogs" && catalogId == "trending-series"

        private val ADDON = Addon(
            id = ADDON_ID,
            name = "iGuani",
            version = "1",
            description = null,
            logo = null,
            baseUrl = BASE_URL,
            catalogs = listOf(CatalogDescriptor(type = ContentType.SERIES, id = "trending", name = "Trending Shows", showInHome = true)),
            types = listOf(ContentType.SERIES),
            resources = listOf(AddonResource(name = "catalog", types = emptyList(), idPrefixes = null))
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EnglishRowsModule {
    @Binds
    @IntoSet
    abstract fun provider(rows: EnglishRows): BuiltInCatalogProvider
}
