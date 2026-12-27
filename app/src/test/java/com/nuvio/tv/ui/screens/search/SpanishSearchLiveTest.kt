package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.catalog.ExploreCatalogs
import com.nuvio.tv.core.catalog.SearchBackup
import com.nuvio.tv.core.catalog.SpanishSearch
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.api.TmdbApi
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.net.HttpURLConnection

/** Runs only where SEARCH_REPORT names a file: it asks the real services. */
class SpanishSearchLiveTest {
    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    // OkHttp's Android build can't open a secure connection inside a unit test, so Java's own client does it.
    private val client = OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.CLEARTEXT)).addInterceptor { chain ->
        val connection = chain.request().url.toUrl().openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        val code = connection.responseCode
        // Without backgrounds: their size is picked from the screen, which a unit test doesn't have.
        val body = (if (code < 400) connection.inputStream else connection.errorStream)
            ?.use { it.readBytes().decodeToString() }.orEmpty().replace("\"backdrop_path\"", "\"unused\"")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("-")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()
    private fun <T> api(type: Class<T>, base: String): T = Retrofit.Builder().baseUrl(base).client(client)
        .addConverterFactory(MoshiConverterFactory.create(moshi)).build().create(type)

    private class Row(val type: String, val query: String, val place: Int, val top: List<String>)

    @Test
    fun `well-known titles are among the first five`() = runBlocking {
        val report = System.getenv("SEARCH_REPORT").orEmpty()
        assumeTrue(report.isNotEmpty())
        val tmdb = api(TmdbApi::class.java, "https://api.themoviedb.org/3/")
        val search = SpanishSearch(tmdb, SearchBackup(api(AddonApi::class.java, "https://v3-cinemeta.strem.io/")))
        val gate = Semaphore(4)

        val rows = checkNotNull(javaClass.classLoader?.getResource("search_titles_es.txt")).readText().trim().lines().map { line ->
            async {
                gate.withPermit {
                    val (type, query, imdb) = line.split('|')
                    val found = tmdb.findTitles(imdb, BuildConfig.TMDB_API_KEY, "es-MX").body()
                    val wanted = (if (type == "movie") found?.movieResults else found?.tvResults)?.firstOrNull()?.id
                    val items = search.catalog("", "", "", "search", "", type, 0, mapOf("search" to query), "").items
                    Row(type, query, items.indexOfFirst { it.id == "tmdb:$wanted" || it.id == imdb } + 1,
                        items.take(4).map { "${it.name} (${it.releaseInfo})" })
                }
            }
        }.awaitAll()

        val early = rows.count { it.place in 1..5 }
        File(report).writeText(
            "first five: $early, anywhere: ${rows.count { it.place > 0 }}, of ${rows.size}\n" +
                rows.sortedBy { it.place in 1..5 }.joinToString("\n") { "${it.place} | ${it.type} | ${it.query} | ${it.top}" } + "\n"
        )
        assertTrue("first five: $early of ${rows.size}", early >= rows.size * 9 / 10)
    }

    @Test
    fun `every Discover choice and country row has something to show`() = runBlocking {
        assumeTrue(System.getenv("SEARCH_REPORT").orEmpty().isNotEmpty())
        val tmdb = api(TmdbApi::class.java, "https://api.themoviedb.org/3/")
        LocaleCache.localeTag = "es"
        try {
            val explore = ExploreCatalogs(tmdb, mockk())   // the settings are only read in English
            val empty = mutableListOf<String>()
            for (c in ExploreCatalogs.all()) for (genre in listOf(null) + c.genres) {
                val args = genre?.let { mapOf("genre" to it) }.orEmpty()
                val items = explore.catalog(c.addonBaseUrl, c.addonId, c.addonName, c.catalogId, c.catalogName, c.type, 0, args, "").items
                println("EXPLORE ${c.type} ${c.catalogId} ${genre ?: "-"}: ${items.size} ${items.take(4).map { it.name }}")
                // Some months bring no new Western.
                if (items.size < (if (genre == null) 10 else 1) && !(c.catalogId == "new" && genre == "Western")) empty += "${c.type} ${c.catalogId} $genre"
            }
            for (c in ExploreCatalogs.all()) for (country in c.countries) {
                val items = explore.catalog(c.addonBaseUrl, c.addonId, c.addonName, c.catalogId, c.catalogName, c.type, 0, mapOf("country" to country), "").items
                println("COUNTRY $country ${c.type} ${c.catalogId}: ${items.size} ${items.take(4).map { it.name }}")
                if (items.isEmpty() && c.catalogId == "popular" && c.type != "novelas") empty += "$country ${c.type}"
            }
            val soap = "10766"
            val notSeries = "10763,10764,10767"
            for ((country, votes) in listOf("MX" to 25, "CO" to 5, "CL" to 5)) {
                val r = tmdb.discoverMovies(BuildConfig.TMDB_API_KEY, "es-MX", sortBy = "popularity.desc",
                    voteCountGte = votes, withOriginalLanguage = "es", withOriginCountry = country).body()
                println("ROW movies $country: ${r?.totalResults} ${r?.results?.take(6)?.map { it.title }}")
                if ((r?.results?.size ?: 0) < 10) empty += "movies $country"
            }
            for ((country, votes, without) in listOf(Triple("MX", 10, "$soap,$notSeries"), Triple("CO", 5, notSeries), Triple("CL", 2, notSeries))) {
                val r = tmdb.discoverTv(BuildConfig.TMDB_API_KEY, "es-MX", sortBy = "popularity.desc",
                    voteCountGte = votes, withOriginalLanguage = "es", withOriginCountry = country, withoutGenres = without).body()
                println("ROW series $country: ${r?.totalResults} ${r?.results?.take(6)?.map { it.name }}")
                if ((r?.results?.size ?: 0) < 10) empty += "series $country"
            }
            assertTrue("too few: $empty", empty.isEmpty())
        } finally {
            LocaleCache.localeTag = "en"
        }
    }
}
