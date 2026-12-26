package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.es
import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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

    /**
     * The toast after "Remind me of new episodes" was turned on or off. Turned on, the show also goes to the Library on
     * a confident TMDB match, and only then does the toast say so.
     */
    fun announce(context: Context, scope: CoroutineScope, on: Boolean, title: String) {
        if (!on) {
            Toast.makeText(context, es("Reminder removed", "Aviso quitado"), Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            val added = IguaniShowLibrary.addIfConfident(context, title)
            Toast.makeText(
                context,
                es("You'll get a reminder for new episodes" + if (added) "\n$title added to your Library and Calendar" else "", "Te avisaremos de capítulos nuevos" + if (added) "\n$title agregado a tu Biblioteca y Calendario" else ""),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** The show is on in the guide within [hours] from now (any airing), so the series-page button makes sense. */
    fun airsWithin(title: String, hours: Int = 14, now: Long = System.currentTimeMillis()): Boolean {
        val guide = LiveTvRepository.cached ?: return false
        val until = now + hours * 3_600_000L
        return guide.channels.any { ch -> ch.programs.any { it.endMs > now && it.startMs < until && it.title.equals(title, true) } }
    }

    /** "Wed 8:00 PM · CBS" for an airing of [title] on [date] (a new one first) when the show has a series reminder. */
    fun calendarLine(title: String?, date: java.time.LocalDate?): String? {
        if (title.isNullOrBlank() || date == null || !isOn(title)) return null
        val guide = LiveTvRepository.cached ?: return null
        val zone = java.time.ZoneId.systemDefault()
        val airings = guide.channels.flatMap { ch ->
            ch.programs.filter {
                it.title.equals(title, true) && java.time.Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate() == date
            }.map { ch to it }
        }
        val (ch, p) = airings.sortedWith(compareBy({ if (it.second.isNew) 0 else 1 }, { it.second.startMs })).firstOrNull() ?: return null
        return SimpleDateFormat("EEE h:mm a", Locale.US).format(Date(p.startMs)) + " · " + ch.name
    }

    /** "New episodes Wed 8:00 PM on CBS" when the guide lists the next new airing. */
    fun line(title: String): String? = nextAiring(title)?.let { (ch, p) ->
        "New episodes " + SimpleDateFormat("EEE h:mm a", Locale.US).format(Date(p.startMs)) + " on " + ch.name
    }
}
