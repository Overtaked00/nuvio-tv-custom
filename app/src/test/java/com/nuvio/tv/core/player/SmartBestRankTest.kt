package com.nuvio.tv.core.player

import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartBestRankTest {

    private val stick1080: (DebridStreamResolution) -> Boolean = {
        it != DebridStreamResolution.P2160 && it != DebridStreamResolution.P1440
    }

    private val film4k = file("Movie.2001.2160p.WEB-DL.HEVC.English.mkv", 12.0)
    private val film1080 = file("Movie.2001.1080p.WEB-DL.H264.English.mkv", 6.0)
    private val latino = file("Movie.2001.1080p.WEB-DL.H264.Latino.mkv", 5.0)
    private val castellano = file("Movie.2001.1080p.WEB-DL.H264.Castellano.mkv", 5.0)
    private val multi720 = file("Movie.2001.720p.BluRay.Multi.Audio.mkv", 1.6)
    private val italian = file("Movie.2001.1080p.WEB-DL.H264.Italian.mkv", 5.0)

    @Test
    fun `a 1080p stick starts the 1080p file and a 4K TV the 4K one`() {
        assertEquals(film1080, best(film4k, film1080, canPlay = stick1080))
        assertEquals(film4k, best(film4k, film1080))
    }

    @Test
    fun `4K still plays on a 1080p stick when nothing else is there`() {
        assertEquals(film4k, best(film4k, canPlay = stick1080))
    }

    @Test
    fun `a 1080p Spanish file beats a 4K Latino one on a 1080p stick`() {
        val latino4k = file("Movie.2001.2160p.WEB-DL.HEVC.Latino.mkv", 12.0)
        assertEquals(castellano, best(latino4k, castellano, spanish = true, canPlay = stick1080))
    }

    @Test
    fun `Spanish order is Latino, Spanish, original or multi by quality, other dubs`() {
        val ranked = SmartBestRank.rank(
            listOf(italian, multi720, film1080, castellano, latino), target = english, log = false, spanishFirst = true, canPlay = { true }
        )
        assertEquals(listOf(latino, castellano, film1080, multi720, italian), ranked)
    }

    @Test
    fun `the app in another language keeps the original audio first`() {
        assertEquals(film1080, best(latino, castellano, film1080))
    }

    @Test
    fun `a 2 GB 1080p film in the better release beats a 6 GB lesser one`() {
        val small = file("Movie.2001.1080p.BluRay.x264.English.mkv", 2.0)
        val webrip = file("Movie.2001.1080p.WEBRip.x264.English.mkv", 6.0)
        assertEquals(small, best(webrip, small))
    }

    private val english = SmartBestRank.Target(season = null, episode = null, originalLanguage = "en")

    private fun best(
        vararg streams: Stream,
        spanish: Boolean = false,
        canPlay: (DebridStreamResolution) -> Boolean = { true }
    ): Stream? = SmartBestRank.rank(
        streams.toList(), target = english, log = false, spanishFirst = spanish, canPlay = canPlay
    ).firstOrNull()

    private fun file(name: String, gb: Double) = Stream(
        name = null, title = name, description = null, url = "https://example.com/$name", ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, addonName = "Addon", addonLogo = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = null, countryWhitelist = null, proxyHeaders = null,
            videoSize = (gb * 1024 * 1024 * 1024).toLong(), filename = name
        )
    )
}
