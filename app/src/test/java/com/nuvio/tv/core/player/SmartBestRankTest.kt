package com.nuvio.tv.core.player

import com.nuvio.tv.core.streams.SameNameTitles
import com.nuvio.tv.core.streams.SpanishSource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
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
    fun `the copy to prepare is Latino, plays on this TV and is shared enough`() {
        fun copy(name: String, gb: Double, seeds: Int) = file("$name \uD83D\uDC64 $seeds", gb)
        val film4k = copy("Moana.2026.2160p.x265-dual-lat.mkv", 8.0, 50)
        val good = copy("Moana.2026.1080p-Dual-Lat.mkv", 3.2, 44)
        val popular = copy("Vaiana.2026.1080p.Spanish.mkv", 4.0, 160)
        val alone = copy("Moana.2026.1080p.WEB-DL-Dual-Lat.mkv", 8.9, 1)
        val huge = copy("Moana.2026.1080p.REMUX.Latino.mkv", 34.0, 90)
        val all = listOf(film4k, popular, alone, huge, good)
        assertEquals(good, SpanishSource.best(all, stick1080))
        assertEquals(popular, SpanishSource.best(all - good, stick1080))
        assertEquals(null, SpanishSource.best(listOf(film4k, alone, huge), stick1080))
        fun found(stream: Stream) = listOf(AddonStreams(addonName = "Any", addonLogo = null, streams = listOf(stream)))
        assertEquals(false, SpanishSource.hasReady(found(film4k), stick1080))
        assertEquals(false, SpanishSource.hasReady(found(film1080), stick1080))
        assertEquals(true, SpanishSource.hasReady(found(good), stick1080))
    }

    @Test
    fun `Lion King in Spanish wins over the sharper file that names no language`() {
        val unnamed = file("The.Lion.King.1994.1080p.BluRay.x264.AAC.2.0.DTS-4KHDHUB.mkv", 13.6)
        val dualLat = file("The.Lion.King.1994.1080p-Dual-Lat", 2.8)
        val flag = file("The Lion King (1994) 1080p Dual Audio / \uD83C\uDDF2\uD83C\uDDFD", 1.84)
        assertEquals(dualLat, best(unnamed, dualLat, spanish = true))
        assertEquals(flag, best(unnamed, castellano, flag, spanish = true))
        assertEquals(unnamed, best(unnamed, castellano))
    }

    @Test
    fun `the Spanish source is asked only in Spanish with a service, and keeps only ready Spanish versions`() {
        val connected = DebridSettings(enabled = true, torboxApiKey = "x")
        assertEquals(1, SpanishSource.with(emptyList(), connected, spanish = true).size)
        assertEquals(0, SpanishSource.with(emptyList(), connected, spanish = false).size)
        assertEquals(0, SpanishSource.with(emptyList(), DebridSettings(), spanish = true).size)
        fun status(state: StreamDebridCacheState) = StreamDebridCacheStatus("torbox", "TorBox", state)
        val ready = latino.copy(debridCacheStatus = status(StreamDebridCacheState.CACHED))
        val later = castellano.copy(debridCacheStatus = status(StreamDebridCacheState.NOT_CACHED))
        val group = AddonStreams(addonName = SpanishSource.NAME, addonLogo = null, streams = listOf(ready, later, film1080))
        assertEquals(listOf(ready, later), SpanishSource.onlySpanish(group).streams)
        assertEquals(listOf(ready), SpanishSource.onlyReady(group).streams)
        val other = group.copy(addonName = "Other")
        assertEquals(other, SpanishSource.onlyReady(SpanishSource.onlySpanish(other)))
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

    @Test
    fun `the anime plays and not the live action show of the same name, in Spanish and in English`() {
        // the real files of 2026-12-27: Netflix's show is listed under the 1999 series
        val netflix = file("ONE PIECE 2023 S01E01 ROMANCE DAWN 1080p NF WEB-DL DDP5 1 Atmos H 264-FLUX.mkv", 2.48)
        val noYear = file("One Piece [HDTV 1080p][Cap.101](wolfmax4k.com).mkv", 2.76)
        val anime = file("One.Piece.1999.S01E01.720p.x264.Hindi.Japanese.English-VegaMovies", 0.62)
        val fansub = file("[Judas] One Piece - 001 [1080p].mkv", 0.25)
        val seen = SameNameTitles.mark(listOf(netflix, noYear, anime, fansub), SameNameTitles.Title("One Piece", setOf(1999)))
        assertEquals(listOf(SameNameTitles.OTHER_TITLE, SameNameTitles.UNSURE, SameNameTitles.FITS, SameNameTitles.FITS), seen.map { it.titleDoubt })
        for (spanish in listOf(true, false)) {
            assertEquals(0, best(*seen.toTypedArray(), spanish = spanish)?.titleDoubt)
            assertEquals(anime, best(*seen.take(3).toTypedArray(), spanish = spanish))
            // nothing else there: still playable, never hidden
            assertEquals(SameNameTitles.OTHER_TITLE, best(seen[0], spanish = spanish)?.titleDoubt)
        }
        // and the other way round
        assertEquals(listOf(0, 0, 2, 0), SameNameTitles.mark(listOf(netflix, noYear, anime, fansub), SameNameTitles.Title("One Piece", setOf(2023))).map { it.titleDoubt })
    }

    @Test
    fun `a source that writes the searched year on the other show's files is not believed, the right length is`() {
        // Jose's TV, 2026-12-29: CNC TV's "One.Piece.1999" files were Netflix's hour-long show
        fun described(name: String, gb: Double, text: String) = file(name, gb).copy(description = text)
        val anime = SameNameTitles.Title("One Piece", setOf(1999), episodeMinutes = 25)
        val netflix = file("ONE PIECE 2023 S01E01 1080p NF WEB-DL.mkv", 2.48)
        val lying = listOf(
            file("One.Piece.1999.S01E01.1080p.NF.WEB-DL.DUAL.DDP5.1.ATMOS.H.264-VegaMovies.mkv", 2.77),
            file("One.Piece.1999.S01E01.1080p-Movies4u.mkv", 1.66), file("One.Piece.1999.S01E01.720p.x264-VegaMovies.mkv", 0.62))
        val right = listOf(
            described("One Piece 001 DVDRip.mkv", 1.79, "Audio: English, Japanese, Spanish\nLength: 24m"),
            described("One Piece 001 576p.mkv", 0.36, "Audio: English, Japanese\nLength: 24m"))
        fun group(name: String, s: List<Stream>) = AddonStreams(addonName = name, addonLogo = null, streams = s)
        val early = SameNameTitles.markAll(listOf(group("A", listOf(netflix)), group("B", lying)), anime)
        assertEquals(listOf(2, 1, 1, 1), early.flatMap { it.streams }.map { it.titleDoubt })
        assertEquals(true, SameNameTitles.onlyDoubtful(early))
        val all = SameNameTitles.markAll(early + group("C", right), anime).flatMap { it.streams }
        assertEquals(listOf(2, 1, 1, 1, 0, 0), all.map { it.titleDoubt })
        assertEquals(right[0], best(*all.toTypedArray(), spanish = true))
        // it writes the episode's length on them too, and is the first and only one to have answered
        val lengthToo = lying.map { it.copy(description = "Audio: Dual Audio\nLength: 25m · From Netflix") }
        val alone = SameNameTitles.markAll(listOf(group("B", lengthToo)), anime)
        assertEquals(true, SameNameTitles.onlyDoubtful(alone))
        assertEquals(true, SameNameTitles.onlyDoubtful(SameNameTitles.markAll(listOf(group("B", lying)), anime)))
        val withRight = SameNameTitles.markAll(alone + group("C", right), anime).flatMap { it.streams }
        assertEquals(right[0], best(*withRight.toTypedArray(), spanish = true))
        // a disc's copy may be that big, and a streaming copy of a normal size is fine
        assertEquals(listOf(0, 0), SameNameTitles.mark(listOf(described("Show.S01E01.1080p.BluRay.x264.mkv", 3.5, "Length: 24m"),
            described("Show.S01E01.1080p.WEB-DL.mkv", 1.6, "Length: 24m")), SameNameTitles.Title("Show", setOf(2010), 24)).map { it.titleDoubt })
        // said by the source itself to run an hour: the other show, whatever its name
        assertEquals(2, SameNameTitles.mark(listOf(described("One.Piece.S01E01.mkv", 1.0, "Length: 1h 4m")), anime).single().titleDoubt)
        // a double episode is not
        assertEquals(false, SameNameTitles.isTooLong(44, 22))
        assertEquals(true, SameNameTitles.isTooLong(65, 25))
        assertEquals(null, SameNameTitles.statedMinutes(netflix))
    }

    @Test
    fun `a re-cut that numbers its parts from 1 is not the show's first episode`() {
        // the real list of 2026-12-29: the 4K re-cut played in place of episode 1
        fun described(name: String, gb: Double, text: String?) = file(name, gb).copy(description = text)
        val list = listOf(
            described("[A&C] One Piece - 0001 [DVDrip] [Multi-Audio-Subs] [v2] [AAD3EE84].mkv", 1.8, "Audio: English, Japanese, Spanish\nLength: 24m"),
            described("One.Piece.S01E01.Im.Luffy.The.Man.Whos.Gonna.Be.King.of.the.Pirates.REPACK.1080p.CR.WEB-DL.DUAL.DDP2.0.H.264-Kitsune.mkv", 1.47, "Audio: English, Japanese\nSubtitles: English\nLength: 25m"),
            described("ONE.PIECE.S01E01.ROMANCE.DAWN.1080p.NF.WEB-DL.DDP5.1.H.264-VARYG.mkv", 2.78, "Audio: English, Japanese\nLength: 1h 4m"),
            described("One.Piece.Log.Fish-Man.Island.Saga.EP01.The.New.Beginning!.The.Straw.Hats.Reunite!.2160p.B-Global.WEB-DL.JPN.AAC2.0.H.264.MSubs-ToonsHub.mkv", 1.96, "Audio: Japanese\nSubtitles: English\nLength: 23m"),
        )
        val onePiece = SameNameTitles.Title("One Piece", setOf(1999), episodeMinutes = 24)
        val seen = SameNameTitles.mark(list, onePiece)
        assertEquals(listOf(0, 0, 2, 2), seen.map { it.titleDoubt })
        assertEquals(list[1].url, best(*seen.toTypedArray())?.url)
        // its "Subtitles: English" counts as much as the 480p file's "Multi-Audio-Subs"
        assertEquals(list[1].url, SmartBestRank.rank(seen, target = SmartBestRank.Target(1, 1, "ja"), log = false).first().url)
        assertEquals(listOf(0), SameNameTitles.mark(list.takeLast(1), onePiece).map { it.titleDoubt })

        fun doubts(title: String, vararg names: String) =
            SameNameTitles.mark(names.map { described(it, 1.0, null) }, SameNameTitles.Title(title, setOf(2002))).map { it.titleDoubt }
        assertEquals(listOf(0, 2, 2), doubts("Naruto", "[X] Naruto - 001 [1080p].mkv", "[X] Naruto Shippuden - 001 [1080p].mkv", "Naruto.Shippuden.EP001.mkv"))
        assertEquals(listOf(0, 0, 0, 0, 0), doubts("The Office", "The.Office.S01E01.mkv", "The.Office.US.S01E01.mkv",
            "The.Office.Superfan.Episodes.S01E01.mkv", "The.Office.2002.1x01.mkv", "La Oficina - 01.mkv"))
        assertEquals(listOf(0, 0), doubts("Demon Slayer: Kimetsu no Yaiba", "Demon.Slayer.Kimetsu.no.Yaiba.S01E01.mkv", "[X] Demon Slayer - Kimetsu no Yaiba - 01.mkv"))
    }

    @Test
    fun `an expired link is never replaced by a source's error page`() {
        // Jay's TV, 2026-12-29: the only entry that came back pointed at AIOStreams' GitHub page, and it opened
        val expected = com.nuvio.tv.ui.screens.player.CachedSourceIdentity(
            addonName = "Addon", streamName = null, infoHash = null, filename = "Harry.Potter.S01E02.mkv", bingeGroup = null
        )
        val errorPage = file("Error", 0.0).copy(url = null, externalUrl = "https://github.com/Viren070/AIOStreams")
        val fresh = file("Harry.Potter.S01E02.mkv", 1.0)
        fun pick(vararg s: Stream) =
            com.nuvio.tv.ui.screens.player.findCachedSourceRefreshCandidate(s.toList(), "https://example.com/old", expected)
        assertEquals(null, pick(errorPage))
        assertEquals(fresh, pick(errorPage, fresh))
        // "Rate Limit Exceeded": the links found before stay
        fun kept(before: List<Stream>, now: List<Stream>) = com.nuvio.tv.ui.screens.player.keptAfterRefusedRefresh(before, now)
        assertEquals(listOf(fresh), kept(listOf(fresh, errorPage), listOf(errorPage, errorPage)))
        assertEquals(null, kept(listOf(fresh), listOf(fresh, errorPage)))
        assertEquals(null, kept(listOf(errorPage), listOf(errorPage)))
    }

    @Test
    fun `a remake doesn't make a well-sized Spanish copy suspicious`() {
        val old = SameNameTitles.Title("The Lion King", setOf(1994))
        val spanishCopy = file("The.Lion.King.1994.1080p.Latino.mkv", 2.5)
        val remake = file("The.Lion.King.2019.1080p.mkv", 2.6)
        assertEquals(listOf(0, 2), SameNameTitles.mark(listOf(spanishCopy, remake), old).map { it.titleDoubt })
    }

    @Test
    fun `with only the other show's files in, it waits, and the next episode doesn't go on with that show`() {
        fun group(vararg s: Stream) = listOf(AddonStreams(addonName = "A", addonLogo = null, streams = s.toList()))
        fun show(name: String, doubt: Int, binge: String) = file(name, 2.0).let {
            it.copy(titleDoubt = doubt, behaviorHints = it.behaviorHints!!.copy(bingeGroup = binge))
        }
        val netflix = show("ONE PIECE 2023 S01E02.mkv", SameNameTitles.OTHER_TITLE, "netflix")
        val noYear = show("One Piece [Cap.102].mkv", SameNameTitles.UNSURE, "x")
        val anime = show("One.Piece.1999.S01E02.mkv", SameNameTitles.FITS, "anime")
        assertEquals(true, SameNameTitles.onlyDoubtful(group(netflix, noYear)))
        assertEquals(false, SameNameTitles.onlyDoubtful(group(netflix, anime)))
        assertEquals(false, SameNameTitles.onlyDoubtful(group()))
        fun next(only: Boolean, vararg s: Stream) = StreamAutoPlaySelector.selectAutoPlayStream(
            streams = s.toList(), mode = com.nuvio.tv.data.local.StreamAutoPlayMode.SMART_BEST, regexPattern = "",
            source = com.nuvio.tv.data.local.StreamAutoPlaySource.ALL_SOURCES, installedAddonNames = setOf("Addon"),
            selectedAddons = emptySet(), selectedPlugins = emptySet(), preferredBingeGroup = "netflix",
            preferBingeGroupInSelection = true, bingeGroupOnly = only
        )
        assertEquals(null, next(true, netflix, anime))
        assertEquals(anime, next(false, netflix, anime))
    }

    @Test
    fun `remakes are told apart, and years that belong to the title or the episode are not held against a file`() {
        fun doubts(title: String, years: Set<Int>, vararg names: String) =
            SameNameTitles.mark(names.map { file(it, 3.0) }, SameNameTitles.Title(title, years)).map { it.titleDoubt }
        assertEquals(listOf(0, 2), doubts("The Lion King", setOf(1994), "The.Lion.King.1994.1080p.mkv", "The.Lion.King.2019.1080p.mkv"))
        assertEquals(listOf(0, 0), doubts("2001: A Space Odyssey", setOf(1968), "2001.A.Space.Odyssey.1968.1080p.mkv", "2001.A.Space.Odyssey.1080p.mkv"))
        assertEquals(listOf(0, 2), doubts("Blade Runner", setOf(1982), "Blade.Runner.1982.1080p.mkv", "Blade.Runner.2049.2017.2160p.mkv"))
        assertEquals(listOf(0, 0, 0), doubts("The Simpsons", setOf(1989, 2009),
            "The.Simpsons.2009.S20E10.1080p.mkv", "The Simpsons (1989-2020) S20E10.mkv", "The.Simpsons.S20E10.1920x1080.mkv"))
        assertEquals(listOf(0, 0, 0), doubts("Breaking Bad", setOf(2008, 2010),
            "Breaking.Bad.S03E05.1080p.x265-edge2020.mkv", "Breaking Bad Season 3 Complete 1920 x 1080 x264.mkv", "BreakingBad_305_descargas2020.mkv"))
        // released a year apart in different countries
        assertEquals(listOf(0), doubts("Pan's Labyrinth", setOf(2006), "Pans.Labyrinth.2007.1080p.mkv"))
        assertEquals(listOf(0), SameNameTitles.mark(listOf(file("Any.2019.mkv", 1.0)), null).map { it.titleDoubt })
    }

    private val english = SmartBestRank.Target(season = null, episode = null, originalLanguage = "en")

    private fun best(
        vararg streams: Stream,
        spanish: Boolean = false,
        canPlay: (DebridStreamResolution) -> Boolean = { true }
    ): Stream? = SmartBestRank.rank(
        streams.toList(), target = english, log = false, spanishFirst = spanish, canPlay = canPlay
    ).firstOrNull()

    @Test
    fun `a film still in cinemas does not start a readme fake`() {
        val fakes = listOf("SYNCOPY" to 1.86, "KOGi" to 1.56).map { (group, gb) ->
            file("Werwulf.2026.1080p.WEB.h264-$group\nreadme/readme.mkv", gb)
        }
        val cam = file("Werwulf 2026 1080p CAMRip H264-CinemaCity.mkv", 4.59)
        assertEquals(emptyList<Stream>(), SmartBestRank.rank(fakes + cam, target = english, log = false, canPlay = { true }))
        val real = file("Read.Me.2022.1080p.WEB-DL.H264.mkv", 3.0)
        assertEquals(real, best(fakes[0], real))
    }

    private fun file(name: String, gb: Double) = Stream(
        name = null, title = name, description = null, url = "https://example.com/$name", ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, addonName = "Addon", addonLogo = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = null, countryWhitelist = null, proxyHeaders = null,
            videoSize = (gb * 1024 * 1024 * 1024).toLong(), filename = name
        )
    )
}
