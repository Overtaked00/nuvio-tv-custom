package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbImageSizes
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Search for an app in Spanish: Spanish or English titles both find it, and names and posters come back in Spanish
 * ("Mi pobre angelito", not "Home Alone"). Only the search screen uses it ([ADDON]); Home never lists it.
 */
@Singleton
class SpanishSearch @Inject constructor(private val tmdbApi: TmdbApi) : BuiltInCatalogProvider {

    override val addons: Flow<List<Addon>> = flowOf(emptyList())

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
        val contentType = ContentType.fromString(type)
        val query = extraArgs["search"].orEmpty()
        val response = if (contentType == ContentType.MOVIE) {
            tmdbApi.searchMovies(BuildConfig.TMDB_API_KEY, query, LANGUAGE)
        } else {
            tmdbApi.searchTv(BuildConfig.TMDB_API_KEY, query, LANGUAGE)
        }
        val found = response.body() ?: error("Search failed (${response.code()})")
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = contentType,
            rawType = type,
            items = found.results.orEmpty().mapNotNull { preview(it, contentType) },
            hasMore = false,
            supportsSkip = false
        )
    }

    companion object {
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "spanish-search"
        private const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "spanish-search"
        private const val LANGUAGE = "es-MX"

        private val SEARCH = listOf(CatalogExtra(name = "search", isRequired = true))

        val ADDON = Addon(
            id = ADDON_ID,
            name = "iGuani",
            version = "1",
            description = null,
            logo = null,
            baseUrl = BASE_URL,
            catalogs = listOf(
                CatalogDescriptor(type = ContentType.SERIES, id = "search", name = "Series", extra = SEARCH),
                CatalogDescriptor(type = ContentType.MOVIE, id = "search", name = "Películas", extra = SEARCH)
            ),
            types = listOf(ContentType.MOVIE, ContentType.SERIES),
            resources = listOf(AddonResource(name = "catalog", types = emptyList(), idPrefixes = null))
        )

        internal fun preview(result: TmdbDiscoverResult, type: ContentType): MetaPreview? {
            // Entries without a poster are nearly always stubs nobody is looking for.
            val poster = result.posterPath?.takeIf { it.isNotBlank() } ?: return null
            val name = listOf(result.title, result.name, result.originalTitle, result.originalName)
                .firstOrNull { !it.isNullOrBlank() } ?: return null
            val date = (if (type == ContentType.MOVIE) result.releaseDate else result.firstAirDate)?.takeIf { it.isNotBlank() }
            // Novelas are remade under one name in several countries ("Rubí"), so shows also say where they are from.
            val country = result.originCountry?.firstOrNull()?.takeIf { type != ContentType.MOVIE && it != "US" }
                ?.let { Locale("", it).getDisplayCountry(Locale("es")) }
            return MetaPreview(
                id = "tmdb:${result.id}",
                type = type,
                name = name,
                poster = "https://image.tmdb.org/t/p/w500$poster",
                posterShape = PosterShape.POSTER,
                background = result.backdropPath?.takeIf { it.isNotBlank() }
                    ?.let { "https://image.tmdb.org/t/p/${TmdbImageSizes.backdrop}$it" },
                logo = null,
                description = result.overview?.takeIf { it.isNotBlank() },
                releaseInfo = listOfNotNull(date?.take(4), country).joinToString(" · ").ifBlank { null },
                imdbRating = result.voteAverage?.toFloat(),
                genres = emptyList(),
                released = date
            )
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SpanishSearchModule {
    @Binds
    @IntoSet
    abstract fun provider(search: SpanishSearch): BuiltInCatalogProvider
}
