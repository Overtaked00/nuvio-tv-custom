package com.nuvio.tv.iguani

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.catalog.SpanishRows
import com.nuvio.tv.core.player.LiveLinkSpeed
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.livetv.CATEGORIES
import com.nuvio.tv.ui.screens.livetv.LiveTvRepository
import com.nuvio.tv.ui.screens.livetv.hasNoTimes
import com.nuvio.tv.ui.screens.sports.SportsRepository
import com.nuvio.tv.ui.screens.sports.UpcomingGames
import com.nuvio.tv.ui.screens.sports.footballPillIds
import com.nuvio.tv.ui.screens.sports.nextGames
import com.nuvio.tv.ui.screens.sports.otherDay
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
    fun `a page with nothing on gets the next games of the leagues we know`() {
        fun event(id: String, league: Int, date: String, state: String = "pre", what: String = "Scheduled") =
            """{"id":"$id","uid":"s:600~l:$league~e:$id","date":"$date","name":"B at A","status":{"type":{"state":"$state","description":"$what"}},
               "competitions":[{"competitors":[{"homeAway":"home","team":{"displayName":"A","abbreviation":"A","color":"f28800"}},
               {"homeAway":"away","team":{"displayName":"B","abbreviation":"B"}}]}]}"""
        val now = java.time.Instant.parse("2026-12-27T22:00:00Z").toEpochMilli()
        val text = "{\"events\":[" + listOf(
            event("porto", 715, "2026-12-28T20:45Z"), event("minor", 3906, "2026-12-28T15:00Z"), event("champ", 3914, "2026-12-29T19:45Z"),
            event("over", 700, "2026-12-27T19:00Z", "post"), event("off", 700, "2026-12-29T19:30Z", what = "Postponed"),
            event("city", 700, "2026-12-29T20:15Z")
        ).joinToString(",") + "]}"
        assertEquals(listOf("espn:POR:porto", "espn:EPL:city"), UpcomingGames.parse(text, now, null).map { it.id })
        assertEquals(listOf("espn:EFL:champ"), UpcomingGames.parse(text, now, "Championship").map { it.id })

        // the board's own copy of a game wins, a game is never listed twice, and one that began is gone
        val fetched = UpcomingGames.parse(text, now, null)
        val board = listOf(fetched[0].copy(streamId = "sports:porto", links = 3))
        assertEquals(listOf("sports:porto", null), nextGames("live", board, fetched, now).map { it.streamId })
        assertEquals(listOf("espn:EPL:city"), nextGames("live", emptyList(), fetched, fetched[0].startMs!!).map { it.id })
    }

    @Test
    fun `an alert opens with OK and closes with Back, only when pressed first and not at once`() {
        val ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER
        val back = android.view.KeyEvent.KEYCODE_BACK
        var now = 0L
        val keys = AlertKeys { now }
        assertEquals(AlertKeys.Use.NONE, keys.take(ok))
        keys.shown(); now += 2_000
        assertEquals(AlertKeys.Use.NONE, keys.take(android.view.KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(AlertKeys.Use.OPEN, keys.take(ok))
        keys.shown(); now += 2_000
        assertEquals(AlertKeys.Use.CLOSE, keys.take(back))
        // pressed as the card came up: meant for the screen below, and so is the next one
        keys.shown(); now += 300
        assertEquals(AlertKeys.Use.NONE, keys.take(ok))
        now += 2_000
        assertEquals(AlertKeys.Use.NONE, keys.take(ok))
        // moving around below keeps OK there
        keys.shown(); now += 2_000
        assertEquals(AlertKeys.Use.NONE, keys.take(android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(AlertKeys.Use.NONE, keys.take(ok))
    }

    @Test
    fun `a game on another day says which day, in both languages`() {
        val zone = java.time.ZoneId.systemDefault()
        fun at(day: Int, hour: Int) = java.time.LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()
        LocaleCache.localeTag = "es"
        assertEquals(null, otherDay(at(27, 23), at(27, 17)))
        assertEquals("mañana", otherDay(at(28, 1), at(27, 23)))
        assertEquals("mar 29 dic", otherDay(at(29, 14), at(27, 17)))
        LocaleCache.localeTag = "en"
        assertEquals(null, otherDay(at(27, 23), at(27, 17)))
        assertEquals("tomorrow", otherDay(at(28, 1), at(27, 23)))
        assertEquals("Tue Dec 29", otherDay(at(29, 14), at(27, 17)))
    }

    @Test
    fun `the other sports have their next games too, and one sport never shows another's`() {
        val now = java.time.Instant.parse("2026-12-27T22:00:00Z").toEpochMilli()
        val nfl = """{"events":[
            {"id":"1","date":"2026-12-29T01:15Z","name":"X at Y","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
               {"homeAway":"home","team":{"displayName":"Y","abbreviation":"Y"}},{"homeAway":"away","team":{"displayName":"X","abbreviation":"X"}}]}]},
            {"id":"2","date":"2026-12-27T18:00Z","name":"over","status":{"type":{"state":"post"}},"competitions":[{}]}]}"""
        val game = UpcomingGames.parseSport(nfl, now, "nfl").single()
        assertEquals("espn:NFL:1", game.id)
        val f1 = """{"events":[{"id":"9","date":"2027-03-12T11:30Z","name":"Bahrain Grand Prix","status":{"type":{"state":"pre"}},"competitions":[
            {"date":"2027-03-12T11:30Z","type":{"abbreviation":"FP1"}},{"date":"2027-03-14T15:00Z","type":{"abbreviation":"Race"}}]}]}"""
        assertEquals(java.time.Instant.parse("2027-03-14T15:00:00Z").toEpochMilli(), UpcomingGames.parseSport(f1, now, "motorsport").single().startMs)
        val ufc = """{"events":[{"id":"7","date":"2027-01-16T22:00Z","name":"UFC Fight Night","status":{"type":{"state":"pre"}},"competitions":[
            {"competitors":[{"athlete":{"displayName":"First"}},{"athlete":{"displayName":"Bout"}}]},
            {"competitors":[{"athlete":{"displayName":"Rodriguez"}},{"athlete":{"displayName":"Garcia"}}]}]}]}"""
        assertEquals(listOf("Rodriguez", "Garcia"), UpcomingGames.parseSport(ufc, now, "fights").single().fighters)
        // an NFL game tonight on the board stays off the NBA page, and is on the mixed one
        assertEquals(emptyList<String>(), nextGames("nba", listOf(game), emptyList(), now).map { it.id })
        assertEquals(listOf("espn:NFL:1"), nextGames("live", listOf(game), emptyList(), now).map { it.id })
    }

    @Test
    fun `basketball and volleyball leagues are not soccer, the real ones are`() {
        val names = listOf("Liga Nacional de Básquet", "Superliga Volleyball", "Major Arena Soccer League", "Copa Sudamericana")
        val games = SportsRepository.parse("""{"games":[${names.joinToString(",") { """{"id":"$it","cat":"soccer","kind":"extra","lg":"$it"}""" }}]}""").games
        assertEquals(listOf(true, true, false, false), games.map { SportsRepository.isOtherBallGame(it) })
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
        assertEquals("Originales", "originals ".serviceRowInAppLanguage())
        assertEquals("Películas mejor calificadas", "Top Rated Movies".serviceRowInAppLanguage())
        assertEquals("Amistosos internacionales", "International Friendly".leagueInAppLanguage())
        assertEquals("Premier League", "Premier League".leagueInAppLanguage())
        assertEquals("Terminados", "Final".leagueInAppLanguage())
        assertEquals("Final", "FT".gameClockInAppLanguage())
        assertEquals("67'", "67'".gameClockInAppLanguage())
        assertEquals("NBC, Telemundo", "NBC, Tele".channelsInAppLanguage())
        LocaleCache.localeTag = "en"
        assertEquals("Top 10 Shows Today", "Top 10 Shows Today".serviceRowInAppLanguage())
        assertEquals("International Friendly", "International Friendly".leagueInAppLanguage())
        assertEquals("FT", "FT".gameClockInAppLanguage())
        assertEquals("NBC, Tele", "NBC, Tele".channelsInAppLanguage())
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
    fun `a channel without a schedule shows no times`() {
        val channel = LiveTvRepository.parse(
            """{"updated":"2026-12-26T00:00:00Z","channels":[{"id":"c","num":811,"name":"Ecuavisa","cat":"Ecuador","programs":[
               {"start":"2099-12-27T01:00:00.000Z","end":"2099-12-27T13:25:00.000Z","title":"Ecuavisa","sub":"En vivo"},
               {"start":"2099-12-27T13:25:00.000Z","end":"2099-12-27T14:25:00.000Z","title":"Noticias"}]}]}"""
        ).channels.single()
        LocaleCache.localeTag = "es"
        assertEquals(listOf(true, false), channel.programs.map { it.hasNoTimes(channel) })
        LocaleCache.localeTag = "en"
        assertEquals(listOf(true, false), channel.programs.map { it.hasNoTimes(channel) })
    }

    private fun link(name: String) = Stream(
        name = name, title = null, description = null, url = "https://example.com/$name", ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, behaviorHints = null, addonName = "Live", addonLogo = null
    )
}
