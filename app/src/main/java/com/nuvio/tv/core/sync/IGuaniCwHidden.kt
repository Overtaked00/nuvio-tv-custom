package com.nuvio.tv.core.sync

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iGuani: titles the viewer removed from Continue Watching, per profile, with the time of the removal.
 *
 * Every Continue Watching source respects it (Home's row from local / Nuvio account / Trakt progress, its next-up
 * cards, the disk snapshot shown at start, the service pages, the Calendar and the nuvio-cw worker's per-service
 * rows), so a removal sticks even when a source keeps the title (e.g. Trakt history still has the last watched
 * episode, which used to bring the show straight back as a "next up" card). A title comes back only with activity
 * newer than its removal (the viewer plays it again, here or on another device).
 *
 * Stored as "contentId|removedAtMs" strings in the profile's iGuani prefs file and synced to the Nuvio account
 * with the other iGuani lists ([IGuaniLocalSync], set group `cw.hidden`), so the worker can read it too.
 */
object IGuaniCwHidden {
    const val PREFS = "iguani_cw"
    const val KEY = "hidden"

    private val state = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** contentId -> time it was removed (ms). */
    val hidden: StateFlow<Map<String, Long>> = state.asStateFlow()

    private val prefs: SharedPreferences? get() = IGuaniLocalSync.prefs(PREFS)

    fun parse(entries: Set<String>): Map<String, Long> {
        val out = HashMap<String, Long>()
        entries.forEach { raw ->
            val id = raw.substringBeforeLast('|', "").trim()
            val t = raw.substringAfterLast('|').toLongOrNull() ?: return@forEach
            if (id.isEmpty()) return@forEach
            if (t > (out[id] ?: Long.MIN_VALUE)) out[id] = t
        }
        return out
    }

    /** Re-reads the active profile's list (after a profile switch or an account merge). */
    fun reload() {
        state.value = parse(prefs?.getStringSet(KEY, null).orEmpty())
    }

    /** Hides [contentId] (and its other ids, e.g. tmdb:/imdb) from Continue Watching as of now. */
    fun hide(contentId: String, vararg aliases: String?) {
        val p = prefs ?: return
        val now = System.currentTimeMillis()
        val ids = (listOf(contentId) + aliases.toList()).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.toSet()
        if (ids.isEmpty()) return
        val kept = p.getStringSet(KEY, null).orEmpty().filter { it.substringBeforeLast('|', "") !in ids }
        p.edit().putStringSet(KEY, (kept + ids.map { "$it|$now" }).toSet()).commit()
        reload()
        IGuaniLocalSync.changed()
    }

    /** True when [contentId] was removed and nothing happened to it since ([lastActivityMs] = its newest activity). */
    fun isHidden(contentId: String, lastActivityMs: Long, map: Map<String, Long> = state.value): Boolean {
        val removedAt = map[contentId.trim()] ?: return false
        return lastActivityMs <= removedAt
    }
}
