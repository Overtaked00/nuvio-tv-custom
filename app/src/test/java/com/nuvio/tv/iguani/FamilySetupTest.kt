package com.nuvio.tv.iguani

import com.nuvio.tv.iguani.family.FamilySetup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilySetupTest {

    @Test
    fun `only the history add-on is left out, not the others on the same domain`() {
        assertTrue(FamilySetup.isHistoryAddon("https://nuvio-cw.example.workers.dev/manifest.json"))
        assertFalse(FamilySetup.isHistoryAddon("https://nuvio-sports.nuvio-cw.workers.dev/manifest.json"))
    }

    @Test
    fun `the history rows leave the tiles and everything else stays`() {
        val owner = Json.parseToJsonElement(
            """[{"id":"s","folders":[{"id":"n","sources":[{"addonId":"community.cw.perservice"},{"provider":"tmdb","title":"New"}]}]}]"""
        )
        val expected = Json.parseToJsonElement("""[{"id":"s","folders":[{"id":"n","sources":[{"provider":"tmdb","title":"New"}]}]}]""")
        assertEquals(expected, FamilySetup.collections(owner))
    }

    @Test
    fun `personal data and languages are not copied`() {
        val owner = Json.parseToJsonElement(
            """{"version":1,"features":{"trakt_settings":{"a":1},"track_preference":{"b":1},"iguani_data":{"c":1},
               "player_settings":{"subtitle_preferred_language":"en","stream_auto_play_mode":"SMART_BEST"},
               "tmdb_settings":{"tmdb_language":"en","tmdb_enabled":true}}}"""
        ).jsonObject
        val expected = Json.parseToJsonElement(
            """{"version":1,"features":{"player_settings":{"stream_auto_play_mode":"SMART_BEST"},"tmdb_settings":{"tmdb_enabled":true}}}"""
        )
        assertEquals(expected, FamilySetup.settings(owner))
    }
}
