package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbImageSizes
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.ui.screens.search.searchWords
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.net.URLEncoder
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Search for an app in Spanish: Spanish or English titles both find it, and names and posters come back in Spanish
 * ("Mi pobre angelito", not "Home Alone"). Only the search screen uses it ([ADDON]); Home never lists it.
 */
@Singleton
class SpanishSearch @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val addonApi: AddonApi
) : BuiltInCatalogProvider {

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
        val main = orNull { tmdb(query, contentType) }
        // TMDB wants the words nearly right; Cinemeta also knows nicknames and forgives typos.
        val exact = main?.any { it.answers(query) } == true
        val backup = if (exact) null else orNull { cinemeta(query, contentType) }
        if (main == null && backup == null) error("Search failed")
        // Without an exact answer the forgiving search is the better guess, so it goes first.
        val found = (backup.orEmpty() + main.orEmpty().mapNotNull { preview(it, contentType) }).distinctBy { it.id }
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = contentType,
            rawType = type,
            items = found,
            hasMore = false,
            supportsSkip = false
        )
    }

    private suspend fun tmdb(query: String, type: ContentType): List<TmdbDiscoverResult> {
        suspend fun page(number: Int): TmdbDiscoverResponse {
            val response = if (type == ContentType.MOVIE) {
                tmdbApi.searchMovies(BuildConfig.TMDB_API_KEY, query, LANGUAGE, page = number)
            } else {
                tmdbApi.searchTv(BuildConfig.TMDB_API_KEY, query, LANGUAGE, page = number)
            }
            return response.body() ?: error("TMDB search: ${response.code()}")
        }
        val first = page(1)
        val second = if ((first.totalPages ?: 1) > 1) orNull { page(2) } else null
        return first.results.orEmpty() + second?.results.orEmpty()
    }

    private suspend fun cinemeta(query: String, type: ContentType): List<MetaPreview> = coroutineScope {
        val words = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val url = "https://v3-cinemeta.strem.io/catalog/${type.toApiString()}/top/search=$words.json"
        val response = addonApi.getCatalog(url)
        val metas = response.body()?.metas ?: error("Cinemeta search: ${response.code()}")
        metas.filterNotNull().take(BACKUP_TITLES).map { meta ->
            async {
                val id = meta.id?.takeIf { it.startsWith("tt") } ?: return@async null
                val titles = orNull { tmdbApi.findTitles(id, BuildConfig.TMDB_API_KEY, LANGUAGE).body() }
                val match = (if (type == ContentType.MOVIE) titles?.movieResults else titles?.tvResults)?.firstOrNull()
                match?.let { preview(it, type) } ?: meta.name?.takeIf { it.isNotBlank() }?.let { name ->
                    // No Spanish entry: still better found under its own name than not at all.
                    MetaPreview(
                        id = id, type = type, name = name, poster = meta.poster, posterShape = PosterShape.POSTER,
                        background = meta.background, logo = null, description = meta.description,
                        releaseInfo = meta.releaseInfo, imdbRating = null, genres = emptyList()
                    )
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val BACKUP_TITLES = 10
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

        /** One of its names, Spanish or original, holds what was typed. */
        internal fun TmdbDiscoverResult.answers(query: String): Boolean {
            val typed = query.searchWords()
            return listOfNotNull(title, name, originalTitle, originalName).any { it.searchWords().contains(typed) }
        }

        internal fun preview(result: TmdbDiscoverResult, type: ContentType): MetaPreview? {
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
                poster = result.posterPath?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/w500$it" },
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
