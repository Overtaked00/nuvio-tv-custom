package com.nuvio.tv.iguani.family

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What "Add family" may copy to another person's account, and what stays with the owner. */
internal object FamilySetup {
    /** The owner's watch history as rows; its catalogs are inside the Streaming Services tiles too. */
    private const val HISTORY_ADDON_ID = "community.cw.perservice"
    private const val HISTORY_ADDON_HOST = "nuvio-cw."

    /** Personal: per-title track choices, Trakt, and the Live TV and Sports favourites. */
    private val PERSONAL_FEATURES = setOf("track_preference", "trakt_settings", "iguani_data")

    /** The other person's own language decides these. */
    private val LANGUAGE_KEYS = setOf(
        "preferred_audio_language", "secondary_preferred_audio_language", "iguani_audio_language_chosen", "iguani_subtitle_language_chosen",
        "subtitle_preferred_language", "subtitle_secondary_language", "subtitle_tertiary_language",
        "subtitle_preferred_language_before_off", "subtitle_use_forced_subtitles", "tmdb_language"
    )

    fun isHistoryAddon(url: String): Boolean =
        url.substringAfter("://").startsWith(HISTORY_ADDON_HOST, ignoreCase = true)

    fun collections(owner: JsonElement): JsonElement = withoutHistory(owner)

    private fun withoutHistory(element: JsonElement): JsonElement = when (element) {
        is JsonArray -> JsonArray(element.filterNot(::isHistorySource).map(::withoutHistory))
        is JsonObject -> JsonObject(element.mapValues { withoutHistory(it.value) })
        else -> element
    }

    private fun isHistorySource(element: JsonElement): Boolean =
        ((element as? JsonObject)?.get("addonId") as? JsonPrimitive)?.contentOrNull == HISTORY_ADDON_ID

    fun settings(owner: JsonObject): JsonObject {
        val features = (owner["features"] as? JsonObject) ?: return owner
        val shared = features.filterKeys { it !in PERSONAL_FEATURES }.mapValues { (_, feature) ->
            if (feature is JsonObject) JsonObject(feature.jsonObject.filterKeys { it !in LANGUAGE_KEYS }) else feature
        }
        return JsonObject(owner + ("features" to JsonObject(shared)))
    }
}
