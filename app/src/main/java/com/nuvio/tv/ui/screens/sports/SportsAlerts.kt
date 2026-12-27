package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.iguani.AlertKeys
import com.nuvio.tv.iguani.channelsInAppLanguage
import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.gameClockInAppLanguage
import com.nuvio.tv.iguani.inAppLanguage
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.ui.navigation.Screen
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * iGuani sports alerts, anywhere in the app: "★ Your team · starts in 5 min" and "🔥 Close game", as a card at the
 * top right that goes away by itself after ~12 s. It never takes focus: OK opens it and Back closes it when
 * pressed first ([AlertKeys]); ☰ Menu "arms" it at any time, then ◀ ▶ pick a button. All of that happens in [sportsAlertKeys] on the app's root,
 * so whatever the viewer was doing keeps its focus. Optional score ticker at the bottom (off by default, never over
 * the player).
 */
object SportsAlerts {
    data class Alert(val key: String, val game: SportsGame, val header: String, val headerColor: Color, val title: String, val line: String)

    val current = mutableStateOf<Alert?>(null)
    val armed = mutableStateOf(false)
    val selected = mutableIntStateOf(0)
    /** Bumped on every key while armed, so the card stays up while being used. */
    val touched = mutableLongStateOf(0L)
    /** Bumped when Mute / Ticker change, so the overlay redraws. */
    val settingsTick = mutableIntStateOf(0)
    /** Set by the overlay: what "Switch to game" does. */
    var onSwitch: ((SportsGame) -> Unit)? = null
    /** Set by the overlay: opens the game's page. */
    var onOpenPage: ((SportsGame) -> Unit)? = null
    val keys = AlertKeys()
    /** Key codes whose key-down we used, so their key-up (which fires Back on Android) is used too. */
    private val swallowUp = HashSet<Key>()

    fun buttons(a: Alert): List<String> =
        when {
            a.game.playable -> listOf("▶  Switch to game", "Later", "Mute alerts")
            a.game.kind == "team" -> listOf("See the game", "Later", "Mute alerts")
            else -> listOf("Later", "Mute alerts")
        }

    /** The button that opens something (the first one), as opposed to Later / Mute. */
    fun opens(label: String) = label.contains("Switch") || label.startsWith("See")

    fun dismiss() {
        current.value = null
        armed.value = false
    }

    fun press(index: Int) {
        val a = current.value ?: return
        val label = buttons(a).getOrNull(index) ?: return
        dismiss()
        when {
            label.contains("Switch") -> onSwitch?.invoke(a.game)
            label.startsWith("See") -> onOpenPage?.invoke(a.game)
            label.startsWith("Mute") -> { SportsStore.muted = true; settingsTick.intValue++ }
        }
    }

    /** Root key handler: returns true for keys the alert used. */
    fun onKey(key: Key, down: Boolean, repeat: Boolean = false): Boolean {
        if (!down) return swallowUp.remove(key)
        if (repeat && key in swallowUp) return true   // still held from the press the card used
        val a = current.value ?: return false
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
        val n = buttons(a).size
        when (key) {
            Key.DirectionLeft -> selected.intValue = (selected.intValue - 1).coerceAtLeast(0)
            Key.DirectionRight -> selected.intValue = (selected.intValue + 1).coerceAtMost(n - 1)
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> press(selected.intValue)
            Key.Back, Key.Escape, Key.Menu -> armed.value = false
            else -> {}   // ▲ ▼ and the rest do nothing while the card is armed
        }
        swallowUp += key
        return true
    }

    private fun margin(g: SportsGame): Int? {
        val a = g.away?.score?.toIntOrNull() ?: return null
        val h = g.home?.score?.toIntOrNull() ?: return null
        return abs(a - h)
    }

    /** Late and close: last 5 min of the 4th (NBA, WNBA-style quarters, NFL, CFB), of the 2nd half (men's college
     *  basketball), of the 3rd period (NHL) — or overtime — or 80'+ in soccer; within 5 / 8 / 1 / 1. */
    fun isClose(g: SportsGame): Boolean {
        if (!g.isLive) return false
        val m = margin(g) ?: return false
        val clock = g.clockSec ?: return false
        return when {
            g.cat == "soccer" -> clock >= 80 * 60 && m <= 1
            g.league == "NBA" || g.league == "NCAAW" -> g.period >= 4 && clock <= 300 && m <= 5
            g.league == "NCAAB" -> g.period >= 2 && clock <= 300 && m <= 5
            g.league == "NFL" || g.league == "NCAAF" -> g.period >= 4 && clock <= 300 && m <= 8
            g.league == "NHL" -> g.period >= 3 && clock <= 300 && m <= 1
            else -> false
        }
    }

    private fun scoreLine(g: SportsGame): String {
        val a = g.away
        val h = g.home
        return if (a != null && h != null) "${a.abbr} ${a.score ?: 0} – ${h.score ?: 0} ${h.abbr}" else g.title
    }

    fun closeAlert(g: SportsGame) = Alert(
        key = "close|${g.id}", game = g, header = "🔥  CLOSE GAME · ${g.league}", headerColor = Color(0xFFFF6B5E),
        title = scoreLine(g),
        line = listOfNotNull(g.detail.takeIf { it.isNotBlank() }?.gameClockInAppLanguage(), g.network.takeIf { it.isNotBlank() }?.let { es("on $it", "en ${it.channelsInAppLanguage()}") }).joinToString(" · ")
    )

    private fun startAlert(g: SportsGame, mine: Boolean): Alert {
        val a = g.away
        val h = g.home
        val names = if (a != null && h != null) "${a.short.ifBlank { a.abbr }} vs ${h.short.ifBlank { h.abbr }}" else g.title
        val time = g.startMs?.let { SimpleDateFormat("h:mm a", Locale.US).format(Date(it)) }
        val links = when {
            g.links > 0 -> es("${g.links} links ready", "${g.links} enlaces listos")
            g.links < 0 -> es("links ready", "enlaces listos")
            else -> null
        }
        return Alert(
            key = "start|${g.id}", game = g,
            header = if (mine) es("★  YOUR TEAM · STARTS IN 5 MIN", "★  TU EQUIPO · EMPIEZA EN 5 MIN") else es("🔔  REMINDER · STARTS IN 5 MIN", "🔔  AVISO · EMPIEZA EN 5 MIN"), headerColor = Color(0xFF3FD07A),
            title = listOfNotNull(names, time).joinToString(" · "),
            line = listOfNotNull(g.network.takeIf { it.isNotBlank() }?.channelsInAppLanguage(), links).joinToString(" · ")
        )
    }

    /** The next alert due on this board (once per game and kind). */
    fun findDue(board: SportsBoard, now: Long, watchingId: String? = null): Alert? {
        val followed = SportsStore.teams()
        val close = SportsStore.closeAlerts()
        val remind = SportsStore.reminders()
        for (g in board.games) {
            // Never alert about the game on screen: streams run behind live, so a "close game" card with the score
            // spoils it (user report, Lakers game 2026-11-30). Mark it as told so it doesn't pop up right after either.
            if (watchingId != null && g.streamId.equals(watchingId, true)) {
                SportsStore.markAnnounced("close|${g.id}"); SportsStore.markAnnounced("start|${g.id}")
                continue
            }
            val mine = SportsStore.isMyGame(g, followed)
            if (g.isUpcoming && (mine || g.id in remind)) {
                val start = g.startMs ?: continue
                if (start - now in 0..330_000L && !SportsStore.announced("start|${g.id}")) return startAlert(g, mine)
            }
            if (g.isLive && (mine || g.id in close) && isClose(g) && !SportsStore.announced("close|${g.id}")) return closeAlert(g)
        }
        return null
    }

    fun show(a: Alert) {
        SportsStore.markAnnounced(a.key)
        armed.value = false
        selected.intValue = 0
        current.value = a
        if (opens(buttons(a).first())) keys.shown()
    }
}

/** Put on the app's root box: lets ☰ Menu reach an alert card without moving focus. */
fun Modifier.sportsAlertKeys(): Modifier = onPreviewKeyEvent { e ->
    when (e.type) {
        KeyEventType.KeyDown -> SportsAlerts.onKey(e.key, down = true, repeat = e.nativeKeyEvent.repeatCount > 0) ||
            com.nuvio.tv.ui.screens.livetv.LiveTvReminderAlerts.onKey(e.key, down = true, repeat = e.nativeKeyEvent.repeatCount > 0)
        KeyEventType.KeyUp -> SportsAlerts.onKey(e.key, down = false) ||
            com.nuvio.tv.ui.screens.livetv.LiveTvReminderAlerts.onKey(e.key, down = false)
        else -> false
    }
}

@Composable
fun SportsAlertOverlay(navController: NavHostController) {
    val context = LocalContext.current
    SportsStore.init(context)
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route.orEmpty()
    val onPlayer = route.startsWith("player")
    // the sports game being watched right now (stream / player screens carry its id), so its own alerts stay quiet
    val watchingId: () -> String? = {
        val e = navController.currentBackStackEntry
        val r = e?.destination?.route.orEmpty()
        if (r.startsWith("player") || r.startsWith("stream")) {
            val a = e?.arguments
            (a?.getString("contentId") ?: a?.getString("videoId"))?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                ?.takeIf { it.startsWith("sports:") }
        } else null
    }
    var board by remember { mutableStateOf(SportsRepository.cached) }
    SportsAlerts.onSwitch = { g ->
        g.streamId?.let { navController.navigate(Screen.Stream.createRoute(videoId = it, contentType = "tv", title = g.title, poster = g.poster, contentId = it, contentName = g.title)) }
    }
    SportsAlerts.onOpenPage = { g -> navController.navigate(Screen.SportsGame.createRoute(g.id)) }
    // poll once a minute, only while the app is in the foreground and something is followed / alerted / ticked
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (SportsStore.anythingWatched()) {
                    val b = SportsRepository.load()
                    if (b != null) {
                        board = b
                        if (!SportsStore.muted && SportsAlerts.current.value == null) {
                            SportsAlerts.findDue(b, System.currentTimeMillis(), watchingId())?.let { SportsAlerts.show(it) }
                        }
                    }
                }
                delay(60_000)
            }
        }
    }

    val alert = SportsAlerts.current.value
    val armed = SportsAlerts.armed.value
    val touched = SportsAlerts.touched.longValue
    if (alert != null) {
        LaunchedEffect(alert.key, armed, touched) {
            delay(if (armed) 20_000 else 12_000)
            if (SportsAlerts.current.value?.key == alert.key) SportsAlerts.dismiss()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (alert != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 26.dp)) { AlertCard(alert, armed, SportsAlerts.selected.intValue) }
        }
        SportsAlerts.settingsTick.intValue
        val b = board ?: SportsRepository.cached
        if (SportsStore.ticker && !onPlayer && b != null) {
            val followed = SportsStore.teams()
            val close = SportsStore.closeAlerts()
            val live = b.games.filter { it.isLive && it.kind == "team" && (SportsStore.isMyGame(it, followed) || it.id in close) }
            if (live.isNotEmpty()) Ticker(live.take(6), Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun AlertLogo(url: String?, px: Int, modifier: Modifier) {
    if (url == null) return
    val context = LocalContext.current
    val req = remember(url) { ImageRequest.Builder(context).data(url).size(px).build() }
    AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier)
}

@Composable
private fun AlertCard(a: SportsAlerts.Alert, armed: Boolean, selected: Int) {
    val keys = SportsAlerts.keys
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.width(380.dp).clip(shape).background(Color(0xF2141519))
            .border(BorderStroke(if (armed) 2.dp else 1.dp, if (armed) Color.White else Color(0x33FFFFFF)), shape)
    ) {
        Box(Modifier.width(4.dp).height(118.dp).background(a.headerColor))
        Row(Modifier.padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AlertLogo(a.game.home?.logo ?: a.game.poster, 96, Modifier.size(40.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(a.header, color = a.headerColor, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(a.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (a.line.isNotBlank()) Text(a.line, color = Color(0xFFD7DAE4), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SportsAlerts.buttons(a).forEachIndexed { i, label ->
                        val on = if (armed) i == selected else keys.ready && i == 0
                        val primary = SportsAlerts.opens(label)
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (on || (!armed && primary)) Color.White else Color(0xFF2A2C35))
                                .border(BorderStroke(if (on) 2.dp else 0.dp, if (on) Color(0xFF3FD07A) else Color.Transparent), RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(label.inAppLanguage(), color = if (on || (!armed && primary)) Color(0xFF0C0C10) else Color.White, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
                if (!armed) Text(if (keys.ready) es("OK to open · Back to close", "OK para abrir · Atrás para cerrar") else es("☰ Menu to choose", "☰ Menú para elegir"), color = Color(0xFF8A8E99), fontSize = 9.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun Ticker(games: List<SportsGame>, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().height(34.dp).background(Color(0xF00B0C10)).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        Box(Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFE5262D)).padding(horizontal = 7.dp, vertical = 2.dp)) {
            Text(es("● LIVE", "● EN VIVO"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
        }
        games.forEach { g ->
            val a = g.away ?: return@forEach
            val h = g.home ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlertLogo(a.logo, 48, Modifier.size(16.dp))
                Text(" ${a.abbr} ${a.score ?: 0} – ${h.score ?: 0} ${h.abbr} ", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                AlertLogo(h.logo, 48, Modifier.size(16.dp))
                Text("  ${g.detail.gameClockInAppLanguage()}", color = Color(0xFF8A8E99), fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}
