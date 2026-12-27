package com.nuvio.tv.iguani

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.catalog.SpanishRows
import com.nuvio.tv.core.player.LiveLinkSpeed
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.livetv.CATEGORIES
import com.nuvio.tv.ui.screens.livetv.LiveTvRepository
import com.nuvio.tv.ui.screens.livetv.hasNoTimes
import com.nuvio.tv.ui.screens.sports.SportsRepository
import com.nuvio.tv.ui.screens.sports.footballPillIds
import com.nuvio.tv.ui.screens.sports.sportsPillForKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpanishLiveTest {
    private val universo = link("NBC Universo · Spanish")
    private val sky = link("Sky Sports · English")
    private val arabic = link("beIN · Arabic")

    @After
    fun tearDown() {
        LocaleCache.localeTag = LocaleCache.UNSET
        SportsRepository.cached = null
    }

    @Test
    fun `Spanish commentary comes first only in Spanish, then English, then the rest`() {
        LocaleCache.localeTag = "es-419"
        assertEquals(listOf(universo, sky, arabic), listOf(arabic, sky, universo).sortedBy { LiveLinkSpeed.languageRank(it) })
        LocaleCache.localeTag = "en"
        assertEquals(sky, listOf(arabic, universo, sky).minByOrNull { LiveLinkSpeed.languageRank(it) })
    }

    @Test
    fun `sports are football only in Spanish and everything in English`() {
        SportsRepository.cached = SportsRepository.parse(
            """{"games":[{"id":"a","cat":"soccer"},{"id":"b","cat":"nba"},{"id":"c","cat":"nfl"}]}"""
        )
        LocaleCache.localeTag = "es"
        assertEquals(listOf("a"), SportsRepository.cached?.games?.map { it.id })
        assertEquals("live", sportsPillForKey("nba"))
        LocaleCache.localeTag = "en"
        assertEquals(3, SportsRepository.cached?.games?.size)
        assertEquals("nba", sportsPillForKey("nba"))
    }

    @Test
    fun `every league has its own pill, the ones with games today first`() {
        val games = SportsRepository.parse(
            """{"games":[{"id":"a","cat":"soccer","lgName":"Scottish Premiership"},{"id":"b","cat":"soccer","lgName":"LaLiga"},
               {"id":"c","cat":"soccer","lgName":"LaLiga"}]}"""
        ).games
        val ids = footballPillIds(games)
        assertEquals(listOf("live", "my", "lg:LaLiga", "lg:Scottish Premiership", "lg:LigaPro Ecuador"), ids.take(5))
        assertEquals(listOf("soccer", "later"), ids.takeLast(2))
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun `leagues that only sound like football are left out in Spanish`() {
        fun extra(league: String) = """{"id":"$league","cat":"soccer","kind":"extra","lg":"$league"}"""
        val names = listOf("Serie A1", "Poland - PlusLiga", "ABA League", "Copa Sudamericana", "LigaPro Ecuador", "Soccer")
        SportsRepository.cached = SportsRepository.parse("""{"games":[${names.joinToString(",") { extra(it) }}]}""")
        LocaleCache.localeTag = "es"
        assertEquals(names.takeLast(3), SportsRepository.cached?.games?.map { it.id })
    }

    @Test
    fun `labels keep their English id and show in Spanish`() {
        LocaleCache.localeTag = "es"
        assertEquals("★ Favoritos", "★ Favorites".inAppLanguage())
        assertTrue(CATEGORIES.none { it == "News" })
        LocaleCache.localeTag = "en"
        assertEquals("★ Favorites", "★ Favorites".inAppLanguage())
        assertTrue("News" in CATEGORIES)
    }

    @Test
    fun `service rows show in Spanish only in Spanish`() {
        LocaleCache.localeTag = "es"
        assertEquals("Top 10 series de hoy", "Top 10 Shows Today".serviceRowInAppLanguage())
        assertEquals("Top 10 películas de la semana", "Top 10 Movies in the U.S. This Week".serviceRowInAppLanguage())
        assertEquals("Comedia", "Comedy".serviceRowInAppLanguage())
        assertEquals("FX", "FX".serviceRowInAppLanguage())
        LocaleCache.localeTag = "en"
        assertEquals("Top 10 Shows Today", "Top 10 Shows Today".serviceRowInAppLanguage())
    }

    @Test
    fun `only our own English trending row is replaced`() {
        assertTrue(SpanishRows.replaces("community.iguani.top10", "trending-digital"))
        assertFalse(SpanishRows.replaces("community.iguani.top10", "top10-netflix"))
    }

    @Test
    fun `Latin American channels show only in Spanish, each under its country`() {
        val guide = LiveTvRepository.parse(
            """{"updated":"2026-12-26T00:00:00Z","channels":[{"id":"a","num":101,"name":"CNN","cat":"News"},
               {"id":"b","num":801,"name":"Univision","cat":"Spanish"},
               {"id":"c","num":811,"name":"Ecuavisa","cat":"Ecuador","region":"Ecuador"}]}"""
        )
        LocaleCache.localeTag = "es"
        assertEquals(listOf("Estados Unidos", "Ecuador"), LiveTvRepository.shown(guide).channels.map { it.cat })
        assertTrue(LiveTvRepository.shown(guide).channels.all { it.cat in CATEGORIES })
        LocaleCache.localeTag = "en"
        assertEquals(listOf("a", "b"), LiveTvRepository.shown(guide).channels.map { it.id })
        assertEquals("Spanish", LiveTvRepository.shown(guide).channels.last().cat)
    }

    @Test
    fun `a channel without a schedule shows no times in Spanish`() {
        val channel = LiveTvRepository.parse(
            """{"updated":"2026-12-26T00:00:00Z","channels":[{"id":"c","num":811,"name":"Ecuavisa","cat":"Ecuador","programs":[
               {"start":"2026-12-27T01:00:00.000Z","end":"2026-12-27T13:25:00.000Z","title":"Ecuavisa","sub":"En vivo"},
               {"start":"2026-12-27T13:25:00.000Z","end":"2026-12-27T14:25:00.000Z","title":"Noticias"}]}]}"""
        ).channels.single()
        LocaleCache.localeTag = "es"
        assertEquals(listOf(true, false), channel.programs.map { it.hasNoTimes(channel) })
        LocaleCache.localeTag = "en"
        assertFalse(channel.programs.first().hasNoTimes(channel))
    }

    private fun link(name: String) = Stream(
        name = name, title = null, description = null, url = "https://example.com/$name", ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "Live", addonLogo = null
    )
}
