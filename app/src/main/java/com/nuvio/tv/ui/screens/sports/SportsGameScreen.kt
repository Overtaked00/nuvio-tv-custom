package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.iguani.channelsInAppLanguage
import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.gameClockInAppLanguage
import com.nuvio.tv.iguani.leagueInAppLanguage
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PageBg = Color(0xFF0B0C10)
private val Panel = Color(0xFF16171D)

private fun hm(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))

private fun tint(argb: Long?): Color {
    val c = argb?.let { Color(it) } ?: return Color(0xFF2A2D38)
    return if (c.luminance() > 0.35f) lerp(c, Color.Black, 0.5f) else c
}

/**
 * iGuani game page (OK on a scoreboard card): big score, Watch live / close-game alert / follow / other links,
 * win probability, top performers and the latest plays. Refreshes every 30 s while on screen.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SportsGameScreen(gameId: String, onWatch: (SportsGame) -> Unit, onLinks: (SportsGame) -> Unit) {
    val context = LocalContext.current
    SportsStore.init(context)
    remember(gameId) { pageOpenedAt = android.os.SystemClock.uptimeMillis(); 0 }
    var game by remember { mutableStateOf(SportsRepository.cached?.games?.firstOrNull { it.id == gameId } ?: UpcomingGames.find(gameId)) }
    var detail by remember { mutableStateOf<GameDetail?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, gameId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var n = 0
            while (true) {
                GameRepository.load(gameId)?.let { detail = it }
                if (game == null || n % 2 == 1) SportsRepository.load()?.games?.firstOrNull { it.id == gameId }?.let { game = it }
                n++
                delay(30_000)
            }
        }
    }
    val g = game
    val d = detail
    val away = d?.away ?: g?.away
    val home = d?.home ?: g?.home
    val state = d?.state ?: g?.state ?: "pre"
    val statusText = (d?.detail?.takeIf { it.isNotBlank() } ?: g?.detail.orEmpty()).gameClockInAppLanguage()
    val network = (g?.network?.takeIf { it.isNotBlank() } ?: d?.network.orEmpty()).channelsInAppLanguage()
    val startMs = g?.startMs ?: d?.startMs
    val league = g?.let { es(it.league, it.leagueName.leagueInAppLanguage().uppercase()) } ?: gameId.split(":").getOrNull(1).orEmpty()

    Column(Modifier.fillMaxSize().background(PageBg)) {
        // ---- scoreboard header ----
        Box(
            Modifier.fillMaxWidth().height(168.dp).background(
                Brush.horizontalGradient(0f to tint(away?.color), 0.42f to Color(0xFF121318), 0.58f to Color(0xFF121318), 1f to tint(home?.color))
            )
        ) {
            val badge = when (state) { "in" -> es("● LIVE · $league", "● EN VIVO · $league") to Color(0xFFE5262D); "post" -> "FINAL · $league" to Color(0xFF2A2C35); else -> (startMs?.let { otherDay(it)?.uppercase() } ?: es("UPCOMING", "PRÓXIMO")) + " · $league" to Color(0xFF2A2C35) }
            Box(Modifier.padding(start = 30.dp, top = 18.dp).clip(RoundedCornerShape(6.dp)).background(badge.second).padding(horizontal = 9.dp, vertical = 3.dp)) {
                Text(badge.first, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            Row(Modifier.align(Alignment.Center).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                PageTeam(away)
                Column(Modifier.padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state == "pre") {
                        Text(startMs?.let { hm(it) } ?: es("Later", "Más tarde"), color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Black)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(away?.score ?: "0", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Black)
                            Text("–", color = Color(0xFF9A9EAA), fontSize = 44.sp, modifier = Modifier.padding(horizontal = 14.dp))
                            Text(home?.score ?: "0", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    val line = listOfNotNull(statusText.takeIf { it.isNotBlank() && state != "pre" }, network.takeIf { it.isNotBlank() }?.let { es("on $it", "en $it") }).joinToString(" · ")
                    if (line.isNotBlank()) Text(line, color = Color(0xFFE8E9EE), fontSize = 13.sp, maxLines = 1)
                }
                PageTeam(home)
            }
        }

        // ---- buttons ----
        val first = remember { FocusRequester() }
        Row(Modifier.padding(start = 30.dp, end = 30.dp).offset(y = (-18).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val playable = g?.playable == true
            val watchLabel = when {
                playable && state == "pre" -> startMs?.let { es("▶  Watch pre-game · starts ${hm(it)}", "▶  Ver la previa · empieza ${hm(it)}") } ?: es("▶  Watch pre-game", "▶  Ver la previa")
                playable -> es("▶  Watch live", "▶  Ver en vivo")
                state == "pre" -> startMs?.let { es("Starts ${startsWhen(it, hm(it)).removePrefix("at ")}", "Empieza ${startsWhen(it, hm(it))}") } ?: es("Not started", "No ha empezado")
                state == "post" -> es("Final", "Terminado")
                else -> es("No link yet", "Aún sin enlace")
            }
            PageButton(watchLabel, primary = true, modifier = Modifier.focusRequester(first)) {
                when {
                    g != null && playable -> { SportsUsage.record(g.cat); onWatch(g) }
                    state == "pre" -> Toast.makeText(context, startMs?.let { es("Starts ${startsWhen(it, hm(it))} · you can tune in from ${hm(it - PREGAME_MS)}", "Empieza ${startsWhen(it, hm(it))} · puedes entrar desde las ${hm(it - PREGAME_MS)}") } ?: es("Not started yet", "Todavía no empieza"), Toast.LENGTH_SHORT).show()
                    state == "post" -> Toast.makeText(context, es("This game has finished", "Este partido ya terminó"), Toast.LENGTH_SHORT).show()
                    else -> Toast.makeText(context, es("No link yet for this game · scores only", "Aún no hay enlace para este partido · solo marcador"), Toast.LENGTH_SHORT).show()
                }
            }
            if (state == "in") {
                val on = remember(tick) { gameId in SportsStore.closeAlerts() }
                PageButton(if (on) es("🔔  Close-game alert on", "🔔  Aviso activado") else es("🔔  Alert me if it's close", "🔔  Avísame si está reñido"), primary = false) {
                    val now = SportsStore.toggleCloseAlert(gameId)
                    tick++
                    Toast.makeText(context, if (now) es("We'll tell you if it gets close", "Te avisaremos si se pone reñido") else es("Close-game alert off", "Aviso apagado"), Toast.LENGTH_SHORT).show()
                }
            } else if (state == "pre") {
                val on = remember(tick) { gameId in SportsStore.reminders() }
                PageButton(if (on) es("🔔  Reminder set", "🔔  Aviso puesto") else es("🔔  Remind me at kick-off", "🔔  Avísame al empezar"), primary = false) {
                    val now = SportsStore.toggleReminder(gameId)
                    tick++
                    Toast.makeText(context, if (now) es("We'll remind you 5 min before", "Te avisaremos 5 min antes") else es("Reminder removed", "Aviso quitado"), Toast.LENGTH_SHORT).show()
                }
            }
            if (g != null && g.kind == "team") {
                listOfNotNull(g.away, g.home).forEach { t ->
                    val key = g.teamKey(t)
                    val on = remember(tick, key) { SportsStore.isFollowed(key) }
                    PageButton(if (on) es("★  Following ${t.abbr}", "★  Siguiendo a ${t.abbr}") else es("☆  Follow ${t.abbr}", "☆  Seguir a ${t.abbr}"), primary = false) {
                        val now = SportsStore.toggle(key)
                        tick++
                        Toast.makeText(context, if (now) es("★ Following ${t.name}", "★ Siguiendo a ${t.name}") else es("Stopped following ${t.name}", "Dejaste de seguir a ${t.name}"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (g != null && g.hasLinks && state != "post") {
                PageButton(if (g.links > 0) es("Other links · ${g.links}", "Otros enlaces · ${g.links}") else es("Other links", "Otros enlaces"), primary = false) { onLinks(g) }
            }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

        Column(Modifier.fillMaxWidth().padding(horizontal = 30.dp)) {
            if (state == "pre") {
                Text(es("Kick-off", "Inicio"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                InfoLine(listOfNotNull(startMs?.let { es("Starts ${startsWhen(it, hm(it))}", "Empieza ${startsWhen(it, hm(it))}") }, network.takeIf { it.isNotBlank() }?.let { es("on $it", "en $it") }).joinToString(" · "))
                d?.odds?.let { InfoLine(es("Odds · $it", "Momios · $it")) }
                if (g != null && g.hasLinks) InfoLine(if (g.links > 0) es("${g.links} links found so far", "${g.links} enlaces encontrados") else es("Links found", "Enlaces encontrados"))
                return@Column
            }
            // ---- win probability ----
            val wh = d?.winHome
            if (wh != null && away != null && home != null) {
                val ha = (100 - wh).coerceIn(0.0, 100.0)
                Row(Modifier.fillMaxWidth()) {
                    Text("${away.abbr} ${ha.toInt()}%", color = Color(0xFFD7DAE4), fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text(es("Win probability", "Probabilidad de ganar"), color = Color(0xFFB4B7C3), fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${home.abbr} ${wh.toInt()}%", color = Color(0xFFD7DAE4), fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp))) {
                    if (ha > 0.5) Box(Modifier.weight(ha.toFloat()).height(6.dp).background(tint(away.color).let { if (it.luminance() < 0.03f) Color(0xFF5A5D68) else it }))
                    if (wh > 0.5) Box(Modifier.weight(wh.toFloat()).height(6.dp).background(tint(home.color).let { if (it.luminance() < 0.03f) Color(0xFF8A8E99) else it }))
                }
                Spacer(Modifier.height(10.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.45f)) {
                    Text(es("Top performers", "Mejores jugadores"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    val leaders = d?.leaders.orEmpty().take(4)
                    if (leaders.isEmpty()) InfoLine(if (d == null) es("Loading…", "Cargando…") else es("No stats yet", "Aún sin estadísticas"))
                    leaders.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { l -> LeaderCard(l, Modifier.weight(1f)) }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Column(Modifier.weight(0.55f)) {
                    Text(es("Latest plays", "Últimas jugadas"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    val plays = d?.plays.orEmpty().take(6)
                    if (plays.isEmpty()) InfoLine(if (d == null) es("Loading…", "Cargando…") else es("No plays yet", "Aún sin jugadas"))
                    plays.forEach { p ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = 5.dp).clip(RoundedCornerShape(8.dp)).background(Panel)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(listOf(p.clock, p.period).filter { it.isNotBlank() }.joinToString(" · "), color = Color(0xFF8A8E99), fontSize = 9.sp,
                                maxLines = 1, modifier = Modifier.width(64.dp))
                            Text(p.text, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (p.score.isNotBlank()) Text(p.score, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(text: String) {
    if (text.isBlank()) return
    Text(text, color = Color(0xFFB4B7C3), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Img(url: String?, box: Dp, px: Int, modifier: Modifier = Modifier) {
    if (url == null) { Spacer(modifier.size(box)); return }
    val context = LocalContext.current
    val req = remember(url) { ImageRequest.Builder(context).data(url).size(px).build() }
    AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.size(box))
}

@Composable
private fun PageTeam(t: SportsTeam?) {
    Column(Modifier.width(190.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Img(t?.logo, 78.dp, 200)
        Text(t?.name.orEmpty(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun LeaderCard(l: GameLeader, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(10.dp)).background(Panel).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF22242C))) { Img(l.headshot, 40.dp, 120) }
        Column(Modifier.padding(start = 8.dp)) {
            Text(l.value, color = Color.White, fontSize = if (l.value.length <= 4) 16.sp else 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(l.name, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${l.stat} · ${l.team}", color = Color(0xFF8A8E99), fontSize = 9.sp, maxLines = 1)
        }
    }
}

/** When this page opened: the OK that opened it can arrive here as a key-up and must not press "Watch live". */
private var pageOpenedAt = 0L

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PageButton(label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = { if (android.os.SystemClock.uptimeMillis() - pageOpenedAt > 900) onClick() },
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color.White else Color(0xFF22242C),
            contentColor = if (primary) Color(0xFF0C0C10) else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0C0C10),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0C0C10)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color(0xFF3FD07A)), shape = RoundedCornerShape(50))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
}
