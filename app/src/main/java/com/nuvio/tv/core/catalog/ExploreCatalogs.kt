package com.nuvio.tv.core.catalog

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.iguani.es
import com.nuvio.tv.ui.screens.search.DiscoverCatalog
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import retrofit2.Response
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani's Discover page: films or shows (or telenovelas in Spanish), by genre, sorted by popular, new or top rated.
 * One source in place of every catalog of every add-on, which listed the same films under dozens of names.
 */
@Singleton
class ExploreCatalogs @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val tmdbSettings: TmdbSettingsDataStore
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
        val page = skip / PAGE_SIZE + 1
        val language = if (SpanishApp.isOn) SpanishSearch.LANGUAGE else tmdbSettings.settings.first().language
        val today = LocalDate.now()
        val genre = extraArgs["genre"]
        val country = extraArgs["country"]
        val contentType = if (type == "movie") ContentType.MOVIE else ContentType.SERIES
        val response = when {
            country != null -> fromCountry(country, type, catalogId, genre, language, page, today)
            type == "movie" -> tmdbApi.discoverMovies(
                BuildConfig.TMDB_API_KEY, language, page,
                sortBy = if (catalogId == TOP) "vote_average.desc" else "popularity.desc",
                releaseDateLte = "$today",
                releaseDateGte = if (catalogId == NEW) "${today.minusMonths(6)}" else null,
                voteCountGte = if (catalogId == TOP) 1000 else if (catalogId == NEW) 15 else 100,
                withGenres = MOVIE_GENRES[genre]?.toString(),
                // Out to watch at home (digital, disc or TV): a film only in cinemas has no good copy yet.
                withReleaseType = "4|5|6", region = "US", anyReleaseLte = "$today"
            )
            type == NOVELAS -> tmdbApi.discoverTv(
                BuildConfig.TMDB_API_KEY, language, page,
                sortBy = if (catalogId == TOP) "vote_average.desc" else "popularity.desc",
                firstAirDateLte = "$today",
                firstAirDateGte = if (catalogId == NEW) "${today.minusMonths(24)}" else null,
                voteCountGte = if (catalogId == TOP) 15 else 1,
                withGenres = "$SOAP", withOriginalLanguage = "es"
            )
            else -> tmdbApi.discoverTv(
                BuildConfig.TMDB_API_KEY, language, page,
                sortBy = if (catalogId == TOP) "vote_average.desc" else "popularity.desc",
                firstAirDateLte = "$today",
                firstAirDateGte = if (catalogId == NEW) "${today.minusMonths(9)}" else null,
                voteCountGte = if (catalogId == TOP) 300 else if (catalogId == NEW) 5 else 50,
                withGenres = SHOW_GENRES[genre]?.toString(),
                // News, talk and soaps, which run daily, would fill "popular"; reality only when asked for.
                withoutGenres = if (genre == "Reality") "10763,10767" else "10763,10764,10767,$SOAP"
            )
        }
        val found = response.body() ?: error("Discover: ${response.code()}")
        return CatalogRow(
            addonId = addonId,
            addonName = addonName,
            addonBaseUrl = addonBaseUrl,
            catalogId = catalogId,
            catalogName = catalogName,
            type = contentType,
            rawType = type,
            items = found.results.orEmpty()
                .mapNotNull { SpanishSearch.preview(it, contentType, showCountry = SpanishApp.isOn) }
                .filterNot { it.poster.isNullOrBlank() },
            hasMore = page < (found.totalPages ?: 1).coerceAtMost(MAX_PAGES),
            currentPage = page - 1,
            supportsSkip = true,
            skipStep = PAGE_SIZE
        )
    }

    /** One country's own films or shows in Spanish. Few people vote on them on TMDB, and most have no US release. */
    private suspend fun fromCountry(
        country: String, type: String, sort: String, genre: String?, language: String?, page: Int, today: LocalDate
    ): Response<TmdbDiscoverResponse> {
        val sortBy = if (sort == TOP) "vote_average.desc" else "popularity.desc"
        val since = if (sort == NEW) "${today.minusMonths(24)}" else null
        return if (type == "movie") {
            tmdbApi.discoverMovies(
                BuildConfig.TMDB_API_KEY, language, page, sortBy = sortBy,
                releaseDateLte = "$today", releaseDateGte = since,
                voteCountGte = if (sort == TOP) 20 else 1,
                withGenres = MOVIE_GENRES[genre]?.toString(),
                withOriginalLanguage = "es", withOriginCountry = country
            )
        } else {
            tmdbApi.discoverTv(
                BuildConfig.TMDB_API_KEY, language, page, sortBy = sortBy,
                firstAirDateLte = "$today", firstAirDateGte = since,
                voteCountGte = if (sort == TOP) 5 else null,
                withGenres = if (type == NOVELAS) "$SOAP" else SHOW_GENRES[genre]?.toString(),
                withoutGenres = if (type == NOVELAS) null else if (genre == "Reality") "10763,10767" else "10763,10764,10767,$SOAP",
                withOriginalLanguage = "es", withOriginCountry = country
            )
        }
    }

    companion object {
        private val COUNTRIES = listOf("EC", "MX", "CO", "CL", "AR", "ES", "PE", "VE")
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "explore"
        private const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "explore"
        private const val PAGE_SIZE = 20
        private const val MAX_PAGES = 500 // TMDB answers no further
        private const val POPULAR = "popular"
        private const val NEW = "new"
        private const val TOP = "top"
        private const val NOVELAS = "novelas"
        private const val SOAP = 10766

        // Named as in GenreLabelFormatter, which shows them in the app's language.
        private val MOVIE_GENRES = linkedMapOf(
            "Action" to 28, "Adventure" to 12, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
            "Drama" to 18, "Family" to 10751, "Fantasy" to 14, "History" to 36, "Horror" to 27, "Music" to 10402,
            "Mystery" to 9648, "Romance" to 10749, "Science Fiction" to 878, "Thriller" to 53, "War" to 10752, "Western" to 37
        )
        private val SHOW_GENRES = linkedMapOf(
            "Action & Adventure" to 10759, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
            "Drama" to 18, "Family" to 10751, "Kids" to 10762, "Mystery" to 9648, "Reality" to 10764,
            "Sci-Fi & Fantasy" to 10765, "War & Politics" to 10768, "Western" to 37
        )

        /** What the page offers, in the app's language. */
        fun all(): List<DiscoverCatalog> {
            val types = buildList<Pair<String, List<String>>> {
                add("movie" to MOVIE_GENRES.keys.toList())
                add("series" to SHOW_GENRES.keys.toList())
                if (SpanishApp.isOn) add(NOVELAS to emptyList())
            }
            val sorts = listOf(
                POPULAR to es("Popular", "Populares"), NEW to es("New", "Nuevas"), TOP to es("Top rated", "Mejor calificadas")
            )
            return types.flatMap { (type, genres) ->
                sorts.map { (id, name) ->
                    DiscoverCatalog(
                        key = BuiltInCatalogs.homeKey(ADDON_ID, type, id),
                        addonId = ADDON_ID,
                        addonName = "iGuani",
                        addonBaseUrl = BASE_URL,
                        catalogId = id,
                        catalogName = name,
                        type = type,
                        genres = genres,
                        supportsSkip = true,
                        skipStep = PAGE_SIZE,
                        countries = if (SpanishApp.isOn) COUNTRIES else emptyList()
                    )
                }
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ExploreCatalogsModule {
    @Binds
    @IntoSet
    abstract fun provider(catalogs: ExploreCatalogs): BuiltInCatalogProvider
}
