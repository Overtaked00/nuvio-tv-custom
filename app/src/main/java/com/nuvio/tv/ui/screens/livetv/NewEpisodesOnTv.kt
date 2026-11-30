package com.nuvio.tv.ui.screens.livetv

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * iGuani "New episodes on TV" for a series page: a series reminder by title. With a channel airing the show in the
 * guide it is tied to that channel; otherwise it is kept with no channel and matches the show's new airings on any
 * channel as the guide refreshes.
 */
object NewEpisodesOnTv {
    /** The next NEW airing of [title] in the guide (any channel), if one is listed. */
    fun nextAiring(title: String, now: Long = System.currentTimeMillis()): Pair<LiveChannel, LiveProgram>? {
        val guide = LiveTvRepository.cached ?: return null
        var best: Pair<LiveChannel, LiveProgram>? = null
        for (ch in guide.channels) {
            val p = ch.programs.firstOrNull { it.isNew && it.startMs > now && it.title.equals(title, true) } ?: continue
            if (best == null || p.startMs < best.second.startMs) best = ch to p
        }
        return best
    }

    fun isOn(title: String): Boolean = LiveTvStore.reminders().any { it.everyNew && it.title.equals(title, true) }

    /** Turns it on or off for [title]; returns the new state. */
    fun toggle(title: String): Boolean {
        val rules = LiveTvStore.reminders().filter { it.everyNew && it.title.equals(title, true) }
        if (rules.isNotEmpty()) {
            rules.forEach { LiveTvStore.removeReminder(it.key) }
            return false
        }
        val next = nextAiring(title)
        LiveTvStore.addReminder(
            LiveTvStore.Reminder(
                channelId = next?.first?.id ?: "", channelName = next?.first?.name ?: "", channelNum = next?.first?.num ?: 0,
                title = title, startMs = next?.second?.startMs ?: 0L, everyNew = true, setAtMs = System.currentTimeMillis()
            )
        )
        return true
    }

    /** "New episodes Wed 8:00 PM on CBS" when the guide lists the next new airing. */
    fun line(title: String): String? = nextAiring(title)?.let { (ch, p) ->
        "New episodes " + SimpleDateFormat("EEE h:mm a", Locale.US).format(Date(p.startMs)) + " on " + ch.name
    }
}
