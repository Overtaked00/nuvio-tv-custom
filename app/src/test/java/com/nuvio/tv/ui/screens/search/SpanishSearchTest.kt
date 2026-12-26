package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.core.catalog.SearchBackup
import com.nuvio.tv.core.catalog.SpanishSearch
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.data.remote.api.TmdbFindTitlesResponse
import com.nuvio.tv.data.remote.dto.CatalogResponseDto
import com.nuvio.tv.data.remote.dto.MetaPreviewDto
import com.nuvio.tv.domain.model.ContentType
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class SpanishSearchTest {
    private val tmdb = mockk<TmdbApi>()
    private val addons = mockk<AddonApi>()

    private fun show(id: Int, name: String, country: String? = null, poster: String? = "/p.jpg") = TmdbDiscoverResult(
        id = id, name = name, firstAirDate = "2004-05-17", posterPath = poster, originCountry = listOfNotNull(country)
    )

    private fun movie(id: Int, title: String, original: String) =
        TmdbDiscoverResult(id = id, title = title, originalTitle = original, releaseDate = "2003-05-30", posterPath = "/p.jpg")

    private fun tmdbFinds(vararg results: TmdbDiscoverResult) {
        coEvery { tmdb.searchMovies(any(), any(), any(), any(), any()) } returns
            Response.success(TmdbDiscoverResponse(results = results.toList(), totalPages = 1))
    }

    private fun backupFinds(vararg ids: String) {
        coEvery { addons.getCatalog(any()) } returns
            Response.success(CatalogResponseDto(metas = ids.map { MetaPreviewDto(id = it, name = "Finding Nemo") }))
    }

    private suspend fun search(query: String) = SpanishSearch(tmdb, SearchBackup(addons))
        .catalog("", "", "", "search", "", "movie", 0, mapOf("search" to query), "").items

    @Test
    fun `the main source answers when the backup is down`() = runTest {
        tmdbFinds(movie(12, "Buscando a Nemo", "Finding Nemo"))
        coEvery { addons.getCatalog(any()) } throws IOException()
        assertEquals(listOf("Buscando a Nemo"), search("finding nemo").map { it.name })
    }

    @Test
    fun `exact titles lead, then the backup guess, then the rest, each once`() {
        fun item(id: Int, name: String) = SpanishSearch.preview(show(id, name), ContentType.SERIES)!!
        val main = listOf(item(1, "Dr. Strange Glove"), item(2, "Dr. Strange"), item(3, "Doctor Strange"))
        val merged = mergeSearch(main, listOf(item(3, "Doctor Strange"), item(4, "Strange")), "dr strange")
        assertEquals(listOf("tmdb:2", "tmdb:3", "tmdb:4", "tmdb:1"), merged.map { it.id })
    }

    @Test
    fun `spaces and signs inside a name do not matter`() {
        fun item(id: Int, name: String) = SpanishSearch.preview(show(id, name), ContentType.SERIES)!!
        assertEquals("tmdb:2", rankForQuery(listOf(item(1, "Mashle"), item(2, "M*A*S*H")), "mash").first().id)
        assertEquals("tmdb:2", rankForQuery(listOf(item(1, "Fast X"), item(2, "Fast & Furious")), "fast and furious").first().id)
    }

    @Test
    fun `a typo is found by the backup, with its Spanish name and only once`() = runTest {
        tmdbFinds(movie(12, "Buscando a Nemo", "Finding Nemo"), movie(99, "Otra", "Other"))
        backupFinds("tt0266543")
        coEvery { tmdb.findTitles(any(), any(), any(), any()) } returns
            Response.success(TmdbFindTitlesResponse(movieResults = listOf(movie(12, "Buscando a Nemo", "Finding Nemo"))))
        assertEquals(listOf("tmdb:12", "tmdb:99"), search("buscndo a nemo").map { it.id })
    }

    @Test
    fun `with TMDB down the title is still found`() = runTest {
        coEvery { tmdb.searchMovies(any(), any(), any(), any(), any()) } throws IOException()
        coEvery { tmdb.findTitles(any(), any(), any(), any()) } throws IOException()
        backupFinds("tt0266543")
        assertEquals(listOf("Finding Nemo"), search("buscando a nemo").map { it.name })
    }

    @Test
    fun `a title typed without its accent comes first, one without a poster comes after`() {
        val items = listOf(show(1, "Rubí rebelde"), show(2, "Rubicon"), show(4, "Rubí", poster = null), show(3, "Rubí"))
            .mapNotNull { SpanishSearch.preview(it, ContentType.SERIES) }
        assertEquals(listOf("tmdb:3", "tmdb:4"), rankForQuery(items, "rubi").take(2).map { it.id })
        assertEquals("tmdb:3", rankForQuery(items, "rubí").first().id)
    }

    @Test
    fun `a show says its year and country`() {
        assertEquals("2004 · México", SpanishSearch.preview(show(1, "Rubí", "MX"), ContentType.SERIES)?.releaseInfo)
        assertEquals("2004", SpanishSearch.preview(show(1, "Friends", "US"), ContentType.SERIES)?.releaseInfo)
    }
}
