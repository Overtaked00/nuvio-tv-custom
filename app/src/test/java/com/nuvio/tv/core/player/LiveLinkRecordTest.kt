package com.nuvio.tv.core.player

import com.nuvio.tv.LocaleCache
import com.nuvio.tv.core.player.LiveLinkRecord.Entry
import com.nuvio.tv.core.player.LiveLinkRecord.Key
import com.nuvio.tv.core.player.LiveLinkRecord.Verdict
import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import com.nuvio.tv.iguani.SpanishHome
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class LiveLinkRecordTest {
    private val now = 1_798_000_000_000L
    private val minute = 60_000L
    private val space = Key("DaddyLive", "Space City Home Network")
    private val nbc = Key("DaddyLive", "NBC USA")

    @Before
    fun english() { LocaleCache.localeTag = "en"; LiveLinkRecord.replaceAll(emptyMap()) }

    @After
    fun tearDown() { LocaleCache.localeTag = LocaleCache.UNSET; LiveLinkRecord.replaceAll(emptyMap()) }

    @Test
    fun `a link is known by its source and channel, a game's own link by its source`() {
        // the real names of 2026-12-29
        fun key(name: String, via: String) = LiveLinkRecord.keyOf(name, "1080p · English\nWorks on this TV · checked 11:53 PM\nvia $via")
        assertEquals(space, key("✅ Space City Home Network · DaddyLive", "DaddyLive"))
        assertEquals(nbc, key("NBC USA · DaddyLive  ✅ RECOMMENDED", "DaddyLive"))
        for (game in listOf("✅ Los Angeles Lakers vs Houston Rockets", "✅ NBA: Houston Rockets · Feed 1 · English",
            "✅ Rockets vs. Lakers (2026-12-29 22:30)", "Home · English  ✅ RECOMMENDED", "✅ IN-PREM: HOME · Feed 1 · English")) {
            assertEquals(game, Key("Kaizu", null), key(game, "Kaizu (Nuvio Sports)"))
        }
        assertNull("no source named", LiveLinkRecord.keyOf("✅ NBC", "1080p"))
    }

    @Test
    fun `one evening proves nothing, several do, and old ones fade`() {
        assertNull(LiveLinkRecord.verdict(Entry(good = 1.0, atMs = now), now))
        assertEquals(Verdict.GOOD, LiveLinkRecord.verdict(Entry(good = 5.0, bad = 1.0, atMs = now), now))
        assertNull(LiveLinkRecord.verdict(Entry(good = 5.0, bad = 2.0, atMs = now), now))
        assertEquals(Verdict.BAD, LiveLinkRecord.verdict(Entry(good = 1.0, bad = 3.0, atMs = now), now))
        assertNull(LiveLinkRecord.verdict(Entry(bad = 3.0, atMs = now), now + 60L * 86_400_000L))
        assertEquals("the first evening is counted under the name a link gets", setOf(1.0),
            listOf("${space.source}|${space.channel}".lowercase(), "${space.source}|".lowercase()).map { LiveLinkRecord.SEEN_BEFORE[it]?.good }.toSet())
        val kept = mapOf("daddylive|nbc usa" to Entry(2.5, 1.0, now, 140, 3, 720))
        assertEquals(kept, LiveLinkRecord.decode(LiveLinkRecord.encode(kept)))
        assertEquals(emptyMap<String, Entry>(), LiveLinkRecord.decode("<html>\nnot\ta\trecord\tat all"))
    }

    private class Evening {
        val marks = mutableListOf<Pair<Key, Boolean>>()
        var minutes = 0
        var freezes = 0
        val watch = LiveLinkWatch({ k, good -> marks += k to good }, { _, m, f, _ -> minutes += m; freezes += f })
        var at = 0L
        fun play(link: Key, forMs: Long, freezeEveryMs: Long = 0L, game: String = "sports:a") {
            val end = at + forMs
            var next = if (freezeEveryMs > 0) at + freezeEveryMs else Long.MAX_VALUE
            while (at < end) {
                at += 1_000L
                val stuck = at >= next
                if (stuck) next += freezeEveryMs
                watch.tick(at, game, link, playing = !stuck, buffering = stuck, height = 720)
            }
        }
    }

    @Test
    fun `ten smooth minutes are a good evening, counted once`() {
        val e = Evening()
        e.play(space, 9 * minute)
        assertEquals(emptyList<Any>(), e.marks)
        e.play(space, 100 * minute)
        assertEquals(listOf(space to true), e.marks)
        assertEquals(108, e.minutes)
    }

    @Test
    fun `a link left for its freezes is bad only when the next one plays well`() {
        val e = Evening()
        e.play(nbc, 3 * minute, freezeEveryMs = 20_000L)
        e.play(space, 4 * minute)
        assertEquals(emptyList<Any>(), e.marks)
        e.play(space, 7 * minute)
        assertEquals(listOf(nbc to false, space to true), e.marks)

        val weakWifi = Evening()
        for (link in listOf(nbc, space, Key("Kaizu", null))) weakWifi.play(link, 6 * minute, freezeEveryMs = 20_000L)
        assertEquals("every link froze: the connection, not the links", emptyList<Any>(), weakWifi.marks)

        val zapping = Evening()
        zapping.play(nbc, minute, game = "sports:ch:1")
        zapping.play(space, 6 * minute, game = "sports:ch:2")
        assertEquals("another channel was wanted, not another link", emptyList<Any>(), zapping.marks)
    }

    @Test
    fun `what played well here starts first, what kept freezing no longer does, and a language never loses its place`() {
        val pick = link("NBC USA · DaddyLive  ✅ RECOMMENDED", "1080p · English", "DaddyLive")
        val city = link("✅ Space City Home Network · DaddyLive", "English", "DaddyLive")
        val other = link("✅ NBCNY USA · DaddyLive", "1080p · English", "DaddyLive")
        val arabic = link("✅ beIN 1 · TVNow", "1080p · Arabic", "TVNow")
        val list = listOf(pick, other, city, arabic)
        fun order() = LiveLinkSpeed.order("sports:a", list, pluginOrder = true)
        assertEquals(list, order())
        val good = Entry(good = 6.0, atMs = System.currentTimeMillis(), height = 720)
        val bad = Entry(bad = 4.0, atMs = System.currentTimeMillis())
        LiveLinkRecord.replaceAll(mapOf("daddylive|space city home network" to good, "tvnow|bein 1" to good))
        assertEquals(listOf(city, pick, other, arabic), order())
        LiveLinkRecord.replaceAll(mapOf("daddylive|space city home network" to good.copy(height = 480)))
        assertEquals("a poor picture is not put before a sharp one", pick, order().first())
        LiveLinkRecord.replaceAll(mapOf("daddylive|nbc usa" to bad))
        assertEquals(listOf(other, city, pick, arabic), order())
        LiveLinkRecord.replaceAll(emptyMap(), family = mapOf("daddylive|space city home network" to good))
        assertEquals("other TVs only break ties", pick, order().first())
        assertEquals(space, LiveLinkRecord.keyOfUrl(city.url))
    }

    @Test
    fun `Telemundo is Peacock's second pill in Spanish only`() {
        fun tmdb(title: String) = TmdbCollectionSource(TmdbCollectionSourceType.DISCOVER, title)
        val first = AddonCatalogCollectionSource("cw", "series", "cw-peacock")
        val page = CollectionFolder(id = "svc-peacock", title = "Peacock", sources = listOf(first, tmdb("NBC"), tmdb("Bravo"), tmdb("Telemundo")))
        assertEquals(listOf(first, tmdb("Telemundo"), tmdb("NBC"), tmdb("Bravo")), SpanishHome.folder(page, spanish = true).sources)
        assertEquals(page, SpanishHome.folder(page, spanish = false))
        assertEquals(page.copy(id = "svc-hulu"), SpanishHome.folder(page.copy(id = "svc-hulu"), spanish = true))
    }

    private fun link(name: String, top: String, via: String) = Stream(
        name = name, title = "$top\nWorks on this TV\nvia $via", description = null, url = "https://example.com/${name.hashCode()}",
        ytId = null, infoHash = null, fileIdx = null, externalUrl = null, addonName = "iGuani Live", addonLogo = null, behaviorHints = null
    )
}
