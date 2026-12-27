package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.AlertKeys
import com.nuvio.tv.iguani.es
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.ui.navigation.Screen
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A reminder that is due: what to show and which channel to switch to. */
internal data class DueReminder(val key: String, val channelId: String, val channelName: String, val channelNum: Int,
                               val title: String, val startMs: Long, val isNew: Boolean, val series: Boolean = false)

/** The card pops this long before the start (or at the start for a reminder set later than that). */
private const val LEAD_MS = 5 * 60_000L

/** "title|startMs" -> new episode by TMDB's air dates, for airings the guide gave no isNew flag (filled ahead). */
private val tmdbNew = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

/** A series reminder's airing counts as new: the guide's flag, else TMDB's air date (no match: every airing). */
private fun countsAsNew(p: LiveProgram): Boolean = if (p.newKnown) p.isNew else tmdbNew["${p.title.lowercase()}|${p.startMs}"] ?: true

/** Fills [tmdbNew] for unflagged airings of followed shows that are about to pop. */
private suspend fun checkUnflaggedAirings(context: android.content.Context, now: Long) {
    val guide = LiveTvRepository.cached ?: return
    val zone = java.time.ZoneId.systemDefault()
    for (r in LiveTvStore.reminders().filter { it.everyNew }) {
        for (ch in guide.channels) {
            if (r.channelId.isNotEmpty() && ch.id != r.channelId) continue
            for (p in ch.programs) {
                if (p.newKnown || !p.title.equals(r.title, true)) continue
                if (p.startMs < now - 600_000L || p.startMs > now + LEAD_MS + 120_000L) continue
                val key = "${p.title.lowercase()}|${p.startMs}"
                if (tmdbNew.containsKey(key)) continue
                val date = java.time.Instant.ofEpochMilli(p.startMs).atZone(zone).toLocalDate()
                tmdbNew[key] = IguaniShowLibrary.airsNewOn(context, p.title, date) ?: true
            }
        }
    }
}

private fun findDue(now: Long): DueReminder? {
    val guide = LiveTvRepository.cached
    for (r in LiveTvStore.reminders()) {
        if (!r.everyNew) {
            val key = "once|${r.channelId}|${r.startMs}"
            // pops 5 min before the start (at the start when it was set later than that), until 10 min after
            val popAt = if (r.setAtMs > r.startMs - LEAD_MS) r.startMs else r.startMs - LEAD_MS
            if (now >= popAt && now < r.startMs + 600_000L && !LiveTvStore.announced(key)) {
                val isNew = guide?.channels?.firstOrNull { it.id == r.channelId }?.programs
                    ?.firstOrNull { it.startMs == r.startMs }?.isNew == true
                return DueReminder(key, r.channelId, r.channelName, r.channelNum, r.title, r.startMs, isNew)
            }
        } else {
            // A rule without a channel (set from a series page) matches the show's new airings on any channel.
            val candidates = guide?.channels?.filter { r.channelId.isEmpty() || it.id == r.channelId } ?: continue
            var ch: LiveChannel? = null
            var p: LiveProgram? = null
            for (c in candidates) {
                p = c.programs.firstOrNull {
                    countsAsNew(it) && it.title.equals(r.title, ignoreCase = true) && now >= it.startMs - LEAD_MS && now < it.startMs + 600_000L
                }
                if (p != null) { ch = c; break }
            }
            if (ch == null || p == null) continue
            val key = "rule|${ch.id}|${p.startMs}"
            if (!LiveTvStore.announced(key)) {
                return DueReminder(key, ch.id, ch.name, ch.num, p.title, p.startMs, true, series = true)
            }
        }
    }
    return null
}

/**
 * The reminder card's state and keys. Like the sports alerts it never takes focus, so a film keeps playing and keeps
 * its keys: OK opens the channel and Back closes the card when pressed first ([AlertKeys]); ☰ Menu "arms" it at any
 * time, then ◀ ▶ pick Watch now / Dismiss and OK presses.
 */
object LiveTvReminderAlerts {
    internal val armed = mutableStateOf(false)
    internal val selected = mutableIntStateOf(0)
    internal val touched = mutableLongStateOf(0L)
    internal var due by mutableStateOf<DueReminder?>(null)
    internal var onWatch: ((DueReminder) -> Unit)? = null
    internal val keys = AlertKeys()
    private val swallowUp = HashSet<Key>()

    internal fun dismiss() {
        due = null
        armed.value = false
    }

    private fun press(index: Int) {
        val d = due ?: return
        dismiss()
        if (index == 0) onWatch?.invoke(d)
    }

    /** Root key handler (see sportsAlertKeys): true for keys the card used. */
    fun onKey(key: Key, down: Boolean, repeat: Boolean = false): Boolean {
        if (!down) return swallowUp.remove(key)
        if (repeat && key in swallowUp) return true   // still held from the press the card used
        due ?: return false
        if (!armed.value) {
            if (key != Key.Menu) {
                when (keys.take(key.nativeKeyCode)) {
                    AlertKeys.Use.OPEN -> press(0)
                    AlertKeys.Use.CLOSE -> dismiss()
                    AlertKeys.Use.NONE -> return false
                }
                swallowUp += key
                return true
            }
            armed.value = true
            selected.intValue = 0
            touched.longValue = System.currentTimeMillis()
            swallowUp += key
            return true
        }
        touched.longValue = System.currentTimeMillis()
        when (key) {
            Key.DirectionLeft -> selected.intValue = 0
            Key.DirectionRight -> selected.intValue = 1
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> press(selected.intValue)
            Key.Back, Key.Escape, Key.Menu -> armed.value = false
            else -> {}
        }
        swallowUp += key
        return true
    }
}

/**
 * Shows due Live TV reminders anywhere in iGuani ("Survivor starts in 1 min · Watch now / Dismiss").
 * Drawn over the app by MainActivity; checks every 30 s and keeps the guide fresh for "every new episode" rules.
 * It never pauses or takes focus from what is playing, and fades after ~15 s. Watch now leaves the film the normal
 * way (the player saves its progress when it closes), as the sports alerts' Switch to game does.
 */
@Composable
fun LiveTvReminderOverlay(navController: NavHostController) {
    val context = LocalContext.current
    LiveTvStore.init(context)
    LiveTvReminderAlerts.onWatch = { d ->
        val guide = LiveTvRepository.cached
        val ch = guide?.channels?.firstOrNull { it.id == d.channelId }
        if (guide != null && ch != null) {
            LiveTvSession.start(guide.channels, ch)
            navController.tuneLiveChannel(ch, replacePlayback = false)
        } else {
            navController.navigate(
                Screen.Stream.createRoute(videoId = d.channelId, contentType = "tv", title = d.channelName, poster = ch?.logo, contentId = d.channelId, contentName = d.channelName)
            )
        }
    }
    LaunchedEffect(Unit) {
        var lastGuideLoad = 0L
        while (true) {
            val now = System.currentTimeMillis()
            val reminders = LiveTvStore.reminders()
            if (reminders.isNotEmpty()) {
                if (reminders.any { it.everyNew } && now - lastGuideLoad > 30 * 60_000L) {
                    LiveTvRepository.load(context, maxAgeMs = 30 * 60_000L)
                    lastGuideLoad = now
                }
                if (reminders.any { it.everyNew }) runCatching { checkUnflaggedAirings(context, now) }
                if (LiveTvReminderAlerts.due == null) {
                    findDue(now)?.let {
                        LiveTvStore.markAnnounced(it.key)
                        LiveTvReminderAlerts.armed.value = false
                        LiveTvReminderAlerts.selected.intValue = 0
                        LiveTvReminderAlerts.due = it
                        LiveTvReminderAlerts.keys.shown()
                    }
                }
                LiveTvStore.pruneOld(now)
            }
            delay(30_000)
        }
    }
    val d = LiveTvReminderAlerts.due ?: return
    val armed = LiveTvReminderAlerts.armed.value
    val touched = LiveTvReminderAlerts.touched.longValue
    LaunchedEffect(d.key, armed, touched) {
        delay(if (armed) 20_000 else 15_000)  // goes away by itself; longer while being used
        if (LiveTvReminderAlerts.due?.key == d.key) LiveTvReminderAlerts.dismiss()
    }
    val selected = LiveTvReminderAlerts.selected.intValue
    val keys = LiveTvReminderAlerts.keys
    Box(Modifier.fillMaxSize().padding(top = 36.dp, end = 48.dp), contentAlignment = Alignment.TopEnd) {
        Column(
            Modifier.width(470.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFFFAFAFC))
                .border(BorderStroke(if (armed) 3.dp else 0.dp, if (armed) Color(0xFF3E9B2E) else Color.Transparent), RoundedCornerShape(22.dp))
                .padding(20.dp)
        ) {
            val mins = ((d.startMs - System.currentTimeMillis() + 59_999L) / 60_000L)
            val clock = SimpleDateFormat("h:mm a", Locale.US).format(Date(d.startMs))
            val starts = if (mins >= 1) es("STARTS IN $mins MIN", "EMPIEZA EN $mins MIN") else es("STARTING NOW", "EMPIEZA AHORA")
            Text(if (d.series) es("🔔  NEW EPISODE · $starts", "🔔  CAPÍTULO NUEVO · $starts") else "🔔  $starts · $clock",
                color = Color(0xFF2C7A21), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                d.title,
                color = Color(0xFF0C0C10), fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                es("Ch ${d.channelNum} · ${d.channelName}", "Canal ${d.channelNum} · ${d.channelName}") + (if (d.isNew) es(" · New episode", " · Capítulo nuevo") else "") +
                    " · " + SimpleDateFormat("h:mm a", Locale.US).format(Date(d.startMs)),
                color = Color(0xFF5A5C66), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ReminderChip(es("Watch now", "Ver ahora"), primary = true, highlighted = !armed || selected == 0, ring = if (armed) selected == 0 else keys.ready)
                ReminderChip(es("Dismiss", "Cerrar"), primary = false, highlighted = false, ring = armed && selected == 1)
            }
            if (!armed) Text(if (keys.ready) es("OK to open · Back to close", "OK para abrir · Atrás para cerrar") else es("☰ Menu to choose", "☰ Menú para elegir"), color = Color(0xFF8A8E99), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun ReminderChip(label: String, primary: Boolean, highlighted: Boolean, ring: Boolean) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (primary && highlighted) Color(0xFF3E9B2E) else Color(0xFFE6E8EE))
            .border(BorderStroke(if (ring) 3.dp else 0.dp, if (ring) Color(0xFF0C0C10) else Color.Transparent), RoundedCornerShape(50))
            .padding(horizontal = 22.dp, vertical = 10.dp)
    ) {
        Text(label, color = if (primary && highlighted) Color.White else Color(0xFF282A32), fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}
