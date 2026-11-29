package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
private data class DueReminder(val key: String, val channelId: String, val channelName: String, val channelNum: Int,
                               val title: String, val startMs: Long, val isNew: Boolean)

private fun findDue(now: Long): DueReminder? {
    val guide = LiveTvRepository.cached
    for (r in LiveTvStore.reminders()) {
        if (!r.everyNew) {
            val key = "once|${r.channelId}|${r.startMs}"
            // pops from 70 s before the start until 10 min after
            if (now >= r.startMs - 70_000L && now < r.startMs + 600_000L && !LiveTvStore.announced(key)) {
                val isNew = guide?.channels?.firstOrNull { it.id == r.channelId }?.programs
                    ?.firstOrNull { it.startMs == r.startMs }?.isNew == true
                return DueReminder(key, r.channelId, r.channelName, r.channelNum, r.title, r.startMs, isNew)
            }
        } else {
            val ch = guide?.channels?.firstOrNull { it.id == r.channelId } ?: continue
            val p = ch.programs.firstOrNull {
                it.isNew && it.title.equals(r.title, ignoreCase = true) && now >= it.startMs - 70_000L && now < it.startMs + 600_000L
            } ?: continue
            val key = "rule|${r.channelId}|${p.startMs}"
            if (!LiveTvStore.announced(key)) {
                return DueReminder(key, ch.id, ch.name, ch.num, p.title, p.startMs, true)
            }
        }
    }
    return null
}

/**
 * Shows due Live TV reminders anywhere in iGuani ("Survivor starts in 1 min · Switch now / Later").
 * Drawn over the app by MainActivity; checks every 30 s and keeps the guide fresh for "every new episode" rules.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LiveTvReminderOverlay(navController: NavHostController) {
    val context = LocalContext.current
    LiveTvStore.init(context)
    var due by remember { mutableStateOf<DueReminder?>(null) }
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
                if (due == null) {
                    findDue(now)?.let {
                        LiveTvStore.markAnnounced(it.key)
                        due = it
                    }
                }
                LiveTvStore.pruneOld(now)
            }
            delay(30_000)
        }
    }
    val d = due ?: return
    LaunchedEffect(d.key) {
        delay(60_000)                 // the card goes away by itself after a minute
        if (due?.key == d.key) due = null
    }
    val switchFocus = remember(d.key) { FocusRequester() }
    Box(Modifier.fillMaxSize().padding(top = 36.dp, end = 48.dp), contentAlignment = Alignment.TopEnd) {
        Column(
            Modifier.width(470.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFFFAFAFC)).padding(20.dp)
        ) {
            val mins = ((d.startMs - System.currentTimeMillis()) / 60_000L)
            Text("🔔  Reminder", color = Color(0xFF2C7A21), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(
                if (mins >= 1) "${d.title} starts in $mins min" else "${d.title} is starting",
                color = Color(0xFF0C0C10), fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                "Ch ${d.channelNum} · ${d.channelName}" + (if (d.isNew) " · New episode" else "") +
                    " · " + SimpleDateFormat("h:mm a", Locale.US).format(Date(d.startMs)),
                color = Color(0xFF5A5C66), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ReminderButton("Switch now", primary = true, modifier = Modifier.focusRequester(switchFocus)) {
                    due = null
                    val guide = LiveTvRepository.cached
                    val ch = guide?.channels?.firstOrNull { it.id == d.channelId }
                    if (guide != null && ch != null) {
                        LiveTvSession.start(guide.channels, ch)
                        LiveTvStore.recordWatch(ch.id)
                    }
                    navController.navigate(
                        Screen.Stream.createRoute(videoId = d.channelId, contentType = "tv", title = d.channelName, poster = ch?.logo)
                    )
                }
                ReminderButton("Later", primary = false) { due = null }
            }
        }
    }
    LaunchedEffect(d.key) { runCatching { switchFocus.requestFocus() } }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ReminderButton(label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color(0xFF3E9B2E) else Color(0xFFE6E8EE),
            contentColor = if (primary) Color.White else Color(0xFF282A32),
            focusedContainerColor = if (primary) Color(0xFF2C7A21) else Color(0xFFCDD0D8),
            focusedContentColor = if (primary) Color.White else Color(0xFF0C0C10)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f)
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
    }
}
