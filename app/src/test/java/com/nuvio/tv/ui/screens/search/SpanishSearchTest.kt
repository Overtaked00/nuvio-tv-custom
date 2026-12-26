package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.core.catalog.SpanishSearch
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpanishSearchTest {
    private fun show(id: Int, name: String, country: String? = null, poster: String? = "/p.jpg") = TmdbDiscoverResult(
        id = id, name = name, firstAirDate = "2004-05-17", posterPath = poster, originCountry = listOfNotNull(country)
    )

    @Test
    fun `a title typed without its accent still comes first`() {
        val items = listOf(show(1, "Rubí rebelde"), show(2, "Rubicon"), show(3, "Rubí"))
            .mapNotNull { SpanishSearch.preview(it, ContentType.SERIES) }
        assertEquals("Rubí", rankForQuery(items, "rubi").first().name)
        assertEquals("Rubí", rankForQuery(items, "rubí").first().name)
    }

    @Test
    fun `a show says its year and country, and a stub without a poster is left out`() {
        assertEquals("2004 · México", SpanishSearch.preview(show(1, "Rubí", "MX"), ContentType.SERIES)?.releaseInfo)
        assertEquals("2004", SpanishSearch.preview(show(1, "Friends", "US"), ContentType.SERIES)?.releaseInfo)
        assertNull(SpanishSearch.preview(show(1, "Rubí", "MX", poster = null), ContentType.SERIES))
    }
}
