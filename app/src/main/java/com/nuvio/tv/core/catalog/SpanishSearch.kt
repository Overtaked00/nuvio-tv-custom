package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbImageSizes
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
import com.nuvio.tv.ui.screens.search.mergeSearch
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
import kotlinx.coroutines.withTimeoutOrNull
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
    private val searchBackup: SearchBackup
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
        val (main, backup) = coroutineScope {
            val main = async { orNull { tmdb(query, contentType) } }
            val backup = async { orNull { withTimeoutOrNull(BACKUP_WAIT_MS) { spanishBackup(query, contentType) } } }
            main.await() to backup.await()
        }
        if (main == null && backup == null) error("Search failed")
        val found = mergeSearch(main.orEmpty().mapNotNull { preview(it, contentType) }, backup.orEmpty(), query)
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

    /** The backup's best titles under their Spanish names, or their own when there is no Spanish entry. */
    private suspend fun spanishBackup(query: String, type: ContentType): List<MetaPreview> = coroutineScope {
        searchBackup.titles(query, type).take(BACKUP_TITLES).map { title ->
            async {
                val titles = orNull { tmdbApi.findTitles(title.id, BuildConfig.TMDB_API_KEY, LANGUAGE).body() }
                (if (type == ContentType.MOVIE) titles?.movieResults else titles?.tvResults)
                    ?.firstOrNull()?.let { preview(it, type) } ?: title
            }
        }.awaitAll()
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val BACKUP_TITLES = 8
        private const val BACKUP_WAIT_MS = 4_000L
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "spanish-search"
        private const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "spanish-search"
        internal const val LANGUAGE = "es-MX"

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

        internal fun preview(result: TmdbDiscoverResult, type: ContentType, showCountry: Boolean = true): MetaPreview? {
            val name = listOf(result.title, result.name, result.originalTitle, result.originalName)
                .firstOrNull { !it.isNullOrBlank() } ?: return null
            val date = (if (type == ContentType.MOVIE) result.releaseDate else result.firstAirDate)?.takeIf { it.isNotBlank() }
            // Novelas are remade under one name in several countries ("Rubí"), so shows also say where they are from.
            val country = result.originCountry?.firstOrNull()?.takeIf { showCountry && type != ContentType.MOVIE && it != "US" }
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
