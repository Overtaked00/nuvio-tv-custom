package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.catalog.SearchBackup
import com.nuvio.tv.core.catalog.SpanishSearch
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.api.TmdbApi
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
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
    private class Row(val type: String, val query: String, val place: Int, val top: List<String>)

    @Test
    fun `well-known titles are among the first five`() = runBlocking {
        val report = System.getenv("SEARCH_REPORT").orEmpty()
        assumeTrue(report.isNotEmpty())
        val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
        // OkHttp's Android build can't open a secure connection inside a unit test, so Java's own client does it.
        val client = OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.CLEARTEXT)).addInterceptor { chain ->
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
        fun <T> api(type: Class<T>, base: String): T = Retrofit.Builder().baseUrl(base).client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi)).build().create(type)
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
}
