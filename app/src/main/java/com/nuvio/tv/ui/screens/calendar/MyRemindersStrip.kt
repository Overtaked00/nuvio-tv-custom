package com.nuvio.tv.ui.screens.calendar

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.ui.screens.livetv.LiveChannel
import com.nuvio.tv.ui.screens.livetv.LiveTvRepository
import com.nuvio.tv.ui.screens.livetv.LiveTvStore
import com.nuvio.tv.ui.screens.sports.SportsGame
import com.nuvio.tv.ui.screens.sports.SportsRepository
import com.nuvio.tv.ui.screens.sports.SportsStore
import com.nuvio.tv.ui.theme.NuvioTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** iGuani: one entry of "My reminders" (a Live TV programme or a sports game). */
internal sealed class MyReminder(val key: String, val atMs: Long, val title: String, val line: String, val image: String?) {
    /** A series reminder ("every new episode") has [atMs] = its next new airing, or [NO_TIME] when none is listed. */
    class Tv(val reminder: LiveTvStore.Reminder, val channel: LiveChannel?, atMs: Long, title: String) :
        MyReminder("tv|${reminder.key}|$atMs", atMs, title,
            if (reminder.everyNew) listOf("new episodes", channel?.name ?: reminder.channelName).filter { it.isNotBlank() }.joinToString(" · ")
            else reminder.channelName, channel?.logo)

    /**
     * [teamOnly]: no alert of its own, it shows because the viewer follows a team playing. [scheduled]: from the
     * followed team's ESPN schedule (FollowedTeamSchedule), not today's board.
     */
    class Game(val game: SportsGame, val teamOnly: Boolean, val scheduled: Boolean = false) :
        MyReminder("game|${game.id}", game.startMs ?: 0L,
            if (scheduled) FollowedTeamSchedule.titleOf(game) else game.title,
            game.league + (game.network.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            game.home?.logo ?: game.poster)
}

internal const val NO_TIME = Long.MAX_VALUE

internal fun whenText(ms: Long, now: Long): String {
    if (ms == NO_TIME) return "no new airing listed yet"
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val clock = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
    val sameDay = c.get(Calendar.YEAR) == today.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    today.add(Calendar.DAY_OF_YEAR, 1)
    val tomorrow = c.get(Calendar.YEAR) == today.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay && c.get(Calendar.HOUR_OF_DAY) >= 17 -> "tonight $clock"
        sameDay -> "today $clock"
        tomorrow -> "tomorrow $clock"
        else -> SimpleDateFormat("EEE h:mm a", Locale.US).format(Date(ms))
    }
}

/** Future Live TV reminders and sports games with an alert (or a followed team), soonest first. */
internal fun myReminders(now: Long): List<MyReminder> {
    val guide = LiveTvRepository.cached
    val out = ArrayList<MyReminder>()
    for (r in LiveTvStore.reminders()) {
        val ch = guide?.channels?.firstOrNull { it.id == r.channelId }
        if (!r.everyNew) {
            if (r.startMs > now) out += MyReminder.Tv(r, ch, r.startMs, r.title)
        } else {
            // "Every new episode": its next new airing in the guide, when there is one; listed last otherwise.
            val anyChannel = r.channelId.isEmpty()
            val found = if (anyChannel) com.nuvio.tv.ui.screens.livetv.NewEpisodesOnTv.nextAiring(r.title, now)
                else ch?.programs?.firstOrNull { it.isNew && it.title.equals(r.title, true) && it.startMs > now }?.let { ch to it }
            out += MyReminder.Tv(r, found?.first ?: ch, found?.second?.startMs ?: NO_TIME, found?.second?.title ?: r.title)
        }
    }
    val board = SportsRepository.cached
    if (board != null) {
        val close = SportsStore.closeAlerts()
        val remind = SportsStore.reminders()
        val followed = SportsStore.teams()
        for (g in board.games) {
            if (g.isFinal) continue
            val start = g.startMs ?: continue
            if (!g.isLive && start <= now) continue
            val own = g.id in close || g.id in remind
            val mine = SportsStore.isMyGame(g, followed)
            if (own || mine) out += MyReminder.Game(g, teamOnly = !own)
        }
    }
    // followed teams' next 7 days (ESPN schedules), the ones today's board doesn't already list
    val remind = SportsStore.reminders()
    val listed = out.filterIsInstance<MyReminder.Game>().map { it.game.id }.toHashSet()
    for (g in FollowedTeamSchedule.games.value) {
        if (g.id in listed) continue
        val start = g.startMs ?: continue
        if (start <= now && g.state != "in") continue
        out += MyReminder.Game(g, teamOnly = g.id !in remind, scheduled = true)
    }
    return out.sortedBy { it.atMs }
}

/**
 * "My reminders" at the top of the Calendar: one lazy row of small cards; hidden when there are none.
 * OK opens a menu: Watch now (tune the channel / open the game page) and Remove reminder.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun MyRemindersStrip(
    onTuneChannel: (LiveChannel) -> Unit,
    onOpenGame: (SportsGame) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        LiveTvStore.init(context)
        SportsStore.init(context)
        tick++
        val needGuide = LiveTvStore.reminders().isNotEmpty() && LiveTvRepository.cached == null
        if (needGuide) LiveTvRepository.load(context)
        if (SportsStore.anythingWatched()) SportsRepository.load()
        now = System.currentTimeMillis()
        tick++
        // followed teams' schedules: one request per team, only when its copy is older than 6 h
        if (SportsStore.teams().isNotEmpty()) FollowedTeamSchedule.refresh(context)
        tick++
    }
    val schedule = FollowedTeamSchedule.games.value
    val entries = remember(tick, now, schedule) { myReminders(now) }
    if (entries.isEmpty()) return
    var menuFor by remember { mutableStateOf<MyReminder?>(null) }
    Column(modifier.fillMaxWidth()) {
        Text("My reminders", style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(entries, key = { it.key }) { item ->
                ReminderCard(item, now) {
                    if (item is MyReminder.Game && (item.scheduled || item.teamOnly)) {
                        // a followed team's game: its page when it's today / on the board, else "Alert me" on/off
                        FollowedTeamSchedule.press(context, item.game, onOpenGame)
                        tick++
                    } else menuFor = item
                }
            }
        }
    }
    menuFor?.let { item ->
        ReminderItemMenu(
            item = item,
            now = now,
            onDismiss = { menuFor = null },
            onWatch = {
                menuFor = null
                when (item) {
                    is MyReminder.Tv -> item.channel?.let(onTuneChannel)
                        ?: Toast.makeText(context, "${item.reminder.channelName} isn't in the guide right now", Toast.LENGTH_SHORT).show()
                    is MyReminder.Game -> onOpenGame(item.game)
                }
            },
            onRemove = {
                menuFor = null
                when (item) {
                    is MyReminder.Tv -> LiveTvStore.removeReminder(item.reminder.key)
                    is MyReminder.Game -> {
                        val g = item.game
                        if (g.id in SportsStore.closeAlerts()) SportsStore.toggleCloseAlert(g.id)
                        if (g.id in SportsStore.reminders()) SportsStore.toggleReminder(g.id)
                        if (item.teamOnly) {
                            // Only a followed team brings it here: stop following the team(s) playing.
                            val followed = SportsStore.teams()
                            listOfNotNull(g.away, g.home).map { g.teamKey(it) }.filter { it in followed }.forEach { SportsStore.toggle(it) }
                        }
                    }
                }
                Toast.makeText(context, "Reminder removed", Toast.LENGTH_LONG).show()
                tick++
            }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ReminderCard(item: MyReminder, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val context = LocalContext.current
    Card(
        onClick = onClick,
        modifier = modifier.width(280.dp).height(72.dp),
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = 1.04f),
        border = CardDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = shape)),
        colors = CardDefaults.colors(containerColor = Color(0xFF1C1E26), focusedContainerColor = Color(0xFF2C2F3A))
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val pair = (item as? MyReminder.Game)?.game?.let { g -> g.away?.logo?.let { a -> g.home?.logo?.let { h -> a to h } } }
            if (pair != null) {
                // both teams' logos
                Row(Modifier.height(50.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF2F3F5)).padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    listOf(pair.first, pair.second).forEach { url ->
                        val req = remember(url) { ImageRequest.Builder(context).data(url).size(80).build() }
                        AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(30.dp))
                    }
                }
            } else
            Box(Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF2F3F5)).padding(5.dp), contentAlignment = Alignment.Center) {
                val url = item.image
                if (url != null) {
                    val req = remember(url) { ImageRequest.Builder(context).data(url).size(100).build() }
                    AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(40.dp))
                } else {
                    Text(if (item is MyReminder.Game) "🏆" else "📺", fontSize = 18.sp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val live = item is MyReminder.Game && item.game.isLive
                val sched = item as? MyReminder.Game
                Text(
                    if (sched != null && sched.scheduled) {
                        // "Wed 7:30 PM · ESPN · 🔔"
                        listOfNotNull(if (live) "live now" else whenText(item.atMs, now), sched.game.network.takeIf { it.isNotBlank() },
                            if (!sched.teamOnly) "🔔" else null).joinToString(" · ")
                    } else if (item.atMs == NO_TIME) item.line else "${item.line} · " + if (live) "live now" else whenText(item.atMs, now),
                    color = if (live) Color(0xFFFF5A5F) else Color(0xFFB4B7C3), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ReminderItemMenu(item: MyReminder, now: Long, onDismiss: () -> Unit, onWatch: () -> Unit, onRemove: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(420.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF1B1D25)).padding(22.dp)) {
            Text(item.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(if (item.atMs == NO_TIME) item.line else "${item.line} · ${whenText(item.atMs, now)}", color = Color(0xFFB4B7C3), fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            MenuButton(if (item is MyReminder.Game) "▶  Open game" else "▶  Watch now", Modifier.focusRequester(first), onWatch)
            Spacer(Modifier.height(8.dp))
            val series = item is MyReminder.Tv && item.reminder.everyNew
            MenuButton(if (series) "🔕  Stop reminders for this show" else "🔕  Remove reminder", Modifier, onRemove)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MenuButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF2A2D37), contentColor = Color.White,
            focusedContainerColor = Color.White, focusedContentColor = Color(0xFF0C0C10), pressedContainerColor = Color.White
        )
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp))
    }
}
