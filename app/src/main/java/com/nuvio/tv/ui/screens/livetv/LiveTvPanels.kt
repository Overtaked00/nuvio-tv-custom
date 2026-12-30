package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.es
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.player.LiveLinkSpeed
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection
import com.nuvio.tv.ui.screens.player.findCurrentStreamIndex
import com.nuvio.tv.ui.screens.sports.GameDetail
import com.nuvio.tv.ui.screens.sports.SportsGame

private val PanelBg = Color(0xF0101116)
private val RowBg = Color(0xE61C1D24)
private val PanelGreen = Color(0xFF3DDC84)
private val PanelSub = Color(0xFFB4B7C3)
private val PanelDark = Color(0xFF0C0C10)

// ---------------------------------------------------------------- links

/** One row of the link panel. */
internal class LinkRow(
    val stream: Stream,
    val name: String,
    val detail: String,
    val current: Boolean,
    /** Shown before "More links": the best link of its quality tier, or the playing one. */
    val primary: Boolean = true,
)

private val MBPS = Regex("""(\d+(?:[.,]\d+)?)\s*Mbps""", RegexOption.IGNORE_CASE)

/** Condense tiers: 1080p (and 4K), 720p, SD / unknown. */
private fun qualityTier(s: Stream): Int = when (LiveLinkSpeed.quality(s)) {
    LiveLinkSpeed.Q_UHD, LiveLinkSpeed.Q_FHD -> 0
    LiveLinkSpeed.Q_HD -> 1
    else -> 2
}

private val LEAD_MARKS = Regex("""^[\s✅🟡⏳❔❌⚠️🔴🟢•·\-]+""")
private val BOLD_RECOMMENDED = Regex("""𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗|\bRECOMMENDED\b""")
private val CHECKED_AT = Regex("""checked\s+\d{1,2}:\d{2}\s*[AaPp]\.?[Mm]\.?""", RegexOption.IGNORE_CASE)
private val SPEED_NOTE = Regex("Smooth on this TV|Should play OK|May buffer on this TV|Slow on this TV")
private val SD_RE = Regex("""\bSD\b""")
private val ENGLISH_RE = Regex("""\benglish\b""", RegexOption.IGNORE_CASE)
private val DEAD_RE = Regex("""^\s*❌|\b(dead|offline|not working|down right now)\b""", RegexOption.IGNORE_CASE)

private fun text(s: Stream) = listOfNotNull(s.name, s.title, s.description).joinToString(" ")

/** "ESPN USA · DaddyLive": the link's name without the plugin's status marks. */
private fun linkName(s: Stream): String {
    val raw = s.name?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: s.title?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: s.addonName
    return raw.replace(BOLD_RECOMMENDED, "").replace(LEAD_MARKS, "").trim().trimEnd('·', '-', ' ').ifBlank { s.addonName }
}

/** "1080p · English · Smooth on this TV · checked 9:41 PM" — only what the link (or this TV's check) says. */
private fun linkDetail(s: Stream): String {
    val t = text(s)
    val quality = when (LiveLinkSpeed.quality(s)) {
        LiveLinkSpeed.Q_UHD -> "4K"
        LiveLinkSpeed.Q_FHD -> "1080p"
        LiveLinkSpeed.Q_HD -> "720p"
        else -> if (SD_RE.containsMatchIn(t)) "SD" else null
    }
    val language = when {
        com.nuvio.tv.core.locale.SpanishApp.isOn && LiveLinkSpeed.isSpanish(s) -> "Español"
        ENGLISH_RE.containsMatchIn(t) -> es("English", "Inglés")
        LiveLinkSpeed.languageRank(s) == LiveLinkSpeed.LANG_OTHER -> es("Other language", "Otro idioma")
        else -> null
    }
    val speed = LiveLinkSpeed.note(s.getStreamUrl()) ?: SPEED_NOTE.find(t)?.value
    // the plugin's measured speed ("1080p · 4.2 Mbps"), when the title has it
    val mbps = MBPS.find(t)?.let { "${it.groupValues[1].replace(',', '.')} Mbps" }
    val checked = CHECKED_AT.find(t)?.value
    val before = when (LiveLinkSpeed.recordRank(s)) {
        0 -> es("Played well before", "Funcionó bien antes")
        2 -> es("Often freezes here", "Se congela a menudo")
        else -> null
    }
    val rec = if (LiveLinkSpeed.isRecommended(s)) es("Recommended", "Recomendado") else null
    return listOfNotNull(quality, mbps, language, speed, before, checked, rec).joinToString(" · ")
}

/**
 * The links the panel offers: every link the player could play (channel feeds included, unlike the auto-switch),
 * minus dead ones and ones labelled with another language; "Channel feed · may show another event" links only
 * when nothing else is left. The playing link always stays in the list.
 */
internal fun linkPanelRows(state: PlayerUiState): List<LinkRow> {
    val all = state.sourceAllStreams.filter { s ->
        SourceFailoverSelection.isAutoFailoverPlayable(s, null, null) ||
            (LiveLinkSpeed.isManualOnly(s) && !s.isExternal() && !s.getStreamUrl().isNullOrBlank())
    }
    if (all.isEmpty()) return emptyList()
    val cur = findCurrentStreamIndex(
        streams = all,
        currentStreamInfoHash = state.currentStreamInfoHash,
        currentStreamFileIdx = state.currentStreamFileIdx,
        currentStreamAddonName = state.currentStreamAddonName,
        currentStreamUrl = state.currentStreamUrl,
        currentStreamName = state.currentStreamName,
        currentStreamDescription = state.currentStreamDescription,
        currentFilename = null
    )
    val dead = state.deadSourceStreamUrls
    fun isDead(s: Stream) = SourceFailoverSelection.failoverKey(s)?.let { it in dead } == true || DEAD_RE.containsMatchIn(text(s))
    val usable = all.withIndex().filter { (i, s) ->
        i == cur || (!isDead(s) && LiveLinkSpeed.languageRank(s) != LiveLinkSpeed.LANG_OTHER)
    }
    val normal = usable.filter { (i, s) -> i == cur || !LiveLinkSpeed.isManualOnly(s) }
    val shown = if (normal.any { (i, _) -> i != cur }) normal else usable
    // Condense: ONE best link per quality tier (1080p, 720p, SD) — best = the plugin's order with ✅ RECOMMENDED /
    // measured-smooth links first — plus the playing link; the rest go behind "More links (N)".
    fun smooth(s: Stream) = LiveLinkSpeed.ratioOf(s.getStreamUrl())?.let { it < LiveLinkSpeed.KEEPS_UP } == true
    val ranked = shown.sortedWith(compareBy<IndexedValue<Stream>>({ (_, s) -> qualityTier(s) }, { (_, s) -> LiveLinkSpeed.tier(s) },
        { (_, s) -> LiveLinkSpeed.recordRank(s) }, { (_, s) -> if (smooth(s)) 0 else 1 }, { (i, _) -> i }))
    val best = ranked.groupBy { (_, s) -> qualityTier(s) }.values.map { it.first().index }.toSet()
    val primary = ranked.filter { (i, _) -> i in best || i == cur }
    val rest = shown.filter { (i, _) -> i !in best && i != cur }
    return primary.map { (i, s) -> LinkRow(s, linkName(s), linkDetail(s), i == cur, primary = true) } +
        rest.map { (i, s) -> LinkRow(s, linkName(s), linkDetail(s), i == cur, primary = false) }
}

/**
 * Right-side link list over the playing video, the same for a channel and a game (modelled on the player's Sources
 * list): ▶ marks the playing link, OK on a row switches to it. Opens on the playing link.
 */
@Composable
internal fun LiveLinkPanel(
    rows: List<LinkRow>,
    loading: Boolean,
    onPick: (LinkRow) -> Unit,
    onInteraction: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val primary = rows.filter { it.primary }
    val more = rows.size - primary.size
    // condensed: the tier bests + a "More links (N)" row that expands in place (focus moves to the first new link)
    val visible = if (expanded || more == 0) rows else primary
    val showMoreRow = !expanded && more > 0
    val count = visible.size + if (showMoreRow) 1 else 0
    val start = if (expanded && more > 0) primary.size else visible.indexOfFirst { it.current }.coerceAtLeast(0)
    HudSidePanel(
        title = if (rows.isEmpty()) es("Links", "Enlaces") else es("Links · ${rows.size}", "Enlaces · ${rows.size}"),
        empty = if (rows.isEmpty()) (if (loading) es("Finding links…", "Buscando enlaces…") else es("No other link right now", "No hay otro enlace ahora")) else null,
        count = count,
        startIndex = start,
        focusKey = expanded,
        // index in the key: two sources can list the same address (2026-12-02: "CH 1" and "SD SERVER" were one stream),
        // and a duplicate list key crashes the app when "More links" expands
        key = { if (it >= visible.size) "more" else "$it|${visible[it].stream.getStreamUrl().orEmpty()}" },
        onInteraction = onInteraction,
    ) { index, requester, focused ->
        if (index >= visible.size) {
            PanelRow(
                title = es("More links ($more)", "Más enlaces ($more)"),
                detail = es("Other links for this channel", "Otros enlaces de este canal"),
                highlight = false,
                requester = requester,
                onFocused = focused,
                onClick = { expanded = true; onInteraction() }
            )
            return@HudSidePanel
        }
        val r = visible[index]
        PanelRow(
            title = (if (r.current) "▶ " else "") + r.name,
            detail = r.detail,
            highlight = r.current,
            requester = requester,
            onFocused = focused,
            onClick = { onPick(r) }
        )
    }
}

// ---------------------------------------------------------------- game info / follow

/** Score and the latest plays (from the game page's data), in the same right-side panel. */
@Composable
internal fun LiveGameInfoPanel(game: SportsGame?, detail: GameDetail?, onInteraction: () -> Unit) {
    val away = detail?.away ?: game?.away
    val home = detail?.home ?: game?.home
    val plays = detail?.plays.orEmpty().take(8)
    val status = listOfNotNull(
        (detail?.detail ?: game?.detail)?.takeIf { it.isNotBlank() },
        game?.network?.takeIf { it.isNotBlank() }?.let { es("on $it", "en $it") }
    ).joinToString(" · ")
    HudSidePanel(
        title = listOfNotNull(game?.league?.takeIf { it.isNotBlank() }, es("Game info", "Datos del partido")).joinToString(" · "),
        header = {
            if (away != null && home != null) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TeamScore(away.logo, away.abbr.ifBlank { away.short }, away.score, Modifier.weight(1f))
                    Text("–", color = PanelSub, fontSize = 22.sp, modifier = Modifier.padding(horizontal = 10.dp))
                    TeamScore(home.logo, home.abbr.ifBlank { home.short }, home.score, Modifier.weight(1f), end = true)
                }
            } else if (game != null) {
                Text(game.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 6.dp))
            }
            if (status.isNotBlank()) Text(status, color = PanelSub, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(bottom = 8.dp))
            Text(es("Latest plays", "Últimas jugadas"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        },
        empty = if (plays.isEmpty()) (if (detail == null) es("Loading…", "Cargando…") else es("No plays yet", "Aún sin jugadas")) else null,
        count = plays.size,
        startIndex = 0,
        key = { "play$it" },
        onInteraction = onInteraction,
    ) { index, requester, focused ->
        val p = plays[index]
        PanelRow(
            title = p.text,
            detail = listOf(p.clock, p.period, p.score).filter { it.isNotBlank() }.joinToString(" · "),
            highlight = false,
            requester = requester,
            onFocused = focused,
            onClick = {}
        )
    }
}

@Composable
private fun TeamScore(logo: String?, name: String, score: String?, modifier: Modifier, end: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (end) Arrangement.End else Arrangement.Start) {
        if (!end && logo != null) {
            AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(8.dp))
        }
        Column(horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
            Text(name, color = PanelSub, fontSize = 12.sp, maxLines = 1)
            Text(score ?: "0", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
        }
        if (end && logo != null) {
            Spacer(Modifier.width(8.dp))
            AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(30.dp))
        }
    }
}

/** "★ Follow team": the game's two teams, OK follows / unfollows (the same as the game page's Follow buttons). */
@Composable
internal fun LiveFollowPanel(game: SportsGame, followed: Set<String>, onToggle: (String, String) -> Unit, onInteraction: () -> Unit) {
    val teams = listOfNotNull(game.away, game.home)
    HudSidePanel(
        title = es("Follow team", "Seguir equipo"),
        empty = if (teams.isEmpty()) es("No teams to follow in this event", "No hay equipos para seguir") else null,
        count = teams.size,
        startIndex = 0,
        key = { "team$it" },
        onInteraction = onInteraction,
    ) { index, requester, focused ->
        val t = teams[index]
        val key = game.teamKey(t)
        val on = key in followed
        PanelRow(
            title = (if (on) es("★ Following ", "★ Siguiendo a ") else es("☆ Follow ", "☆ Seguir a ")) + t.name,
            detail = if (on) es("Alerts when they start and when it's close", "Avisos cuando empiezan y cuando está reñido") else es("Get start and close-game alerts", "Recibe avisos de inicio y de partido reñido"),
            highlight = on,
            requester = requester,
            onFocused = focused,
            onClick = { onToggle(key, t.name) }
        )
    }
}

// ---------------------------------------------------------------- live games list (left)

/**
 * "◀ Games": live games we have links for (the Sports scoreboard), left side like the channel list.
 * Opens on the game playing; OK switches to a game, ▶ or Back closes.
 */
@Composable
internal fun LiveGamesListPanel(
    games: List<SportsGame>,
    currentStreamId: String,
    onPick: (SportsGame) -> Unit,
    onClose: () -> Unit,
    onInteraction: () -> Unit,
) {
    val listState = rememberLazyListState()
    val requesters = remember(games) { games.map { FocusRequester() } }
    val start = games.indexOfFirst { it.streamId.equals(currentStreamId, true) }.coerceAtLeast(0)
    LaunchedEffect(games.size) {
        if (games.isEmpty()) return@LaunchedEffect
        listState.scrollToItem((start - 2).coerceAtLeast(0))
        withFrameNanos { }
        withFrameNanos { }
        runCatching { requesters[start].requestFocus() }
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxHeight().width(420.dp)
                .background(Brush.horizontalGradient(listOf(Color(0xF0101116), Color(0xCC101116), Color.Transparent)))
        )
        Column(Modifier.fillMaxHeight().width(380.dp).padding(start = 28.dp, top = 22.dp)) {
            Text(es("Live games", "Partidos en vivo"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            if (games.isEmpty()) Text(es("Loading live games…", "Cargando partidos…"), color = PanelSub, fontSize = 14.sp)
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp, end = 8.dp),
                modifier = Modifier.weight(1f).onPreviewKeyEvent { e ->
                    val n = e.nativeKeyEvent
                    when (n.keyCode) {
                        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (n.action == AndroidKeyEvent.ACTION_DOWN) onClose()
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> true
                        else -> { onInteraction(); false }
                    }
                }
            ) {
                itemsIndexed(games, key = { _, g -> g.id }) { index, g ->
                    val watching = g.streamId.equals(currentStreamId, true)
                    val a = g.away
                    val h = g.home
                    val title = if (a != null && h != null) {
                        if (g.isLive) "${a.abbr} ${a.score ?: 0} – ${h.score ?: 0} ${h.abbr}" else "${a.abbr} vs ${h.abbr}"
                    } else g.title
                    PanelRow(
                        title = (if (watching) "▶ " else "") + title,
                        detail = listOfNotNull(g.league.takeIf { it.isNotBlank() }, g.detail.takeIf { it.isNotBlank() },
                            g.network.takeIf { it.isNotBlank() }).joinToString(" · "),
                        highlight = watching,
                        requester = requesters[index],
                        onFocused = {},
                        onClick = { onPick(g) }
                    )
                }
            }
        }
        Text(
            es("OK watch  ·  BACK close", "OK ver  ·  ATRÁS cerrar"),
            color = Color(0xFFB4B7C3), fontSize = 13.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 22.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

// ---------------------------------------------------------------- shared pieces

/**
 * The one right-side panel (top right, above the bar): plain solid background, no blur. Focus opens on
 * [startIndex]; ▲ ▼ stay inside it, ◀ ▶ do nothing (Back is handled by the player box: panel → bar → video).
 */
@Composable
private fun HudSidePanel(
    title: String,
    empty: String?,
    count: Int,
    startIndex: Int,
    key: (Int) -> Any,
    onInteraction: () -> Unit,
    /** A change moves focus to [startIndex] again (the link list after "More links" expands). */
    focusKey: Any? = null,
    header: @Composable () -> Unit = {},
    row: @Composable (index: Int, requester: FocusRequester, onFocused: () -> Unit) -> Unit,
) {
    val listState = rememberLazyListState()
    val requesters = remember(count) { List(count) { FocusRequester() } }
    val placeholder = remember { FocusRequester() }
    var focusedRow by remember { mutableIntStateOf(-1) }
    var opened by remember { mutableStateOf(false) }
    val focusedFor = remember { arrayOf<Any?>(focusKey) }
    LaunchedEffect(count, focusKey) {
        if (count == 0) {
            withFrameNanos { }
            runCatching { placeholder.requestFocus() }
            return@LaunchedEffect
        }
        if (opened && focusedRow >= 0 && focusedFor[0] == focusKey) return@LaunchedEffect
        focusedFor[0] = focusKey
        val i = startIndex.coerceIn(0, count - 1)
        listState.scrollToItem((i - 1).coerceAtLeast(0))
        withFrameNanos { }
        withFrameNanos { }
        runCatching { requesters[i].requestFocus() }
        opened = true
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 32.dp).width(400.dp).heightIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp)).background(PanelBg).padding(14.dp)
                .onPreviewKeyEvent { e ->
                    val n = e.nativeKeyEvent
                    if (n.action == AndroidKeyEvent.ACTION_DOWN) onInteraction()
                    when (n.keyCode) {
                        // ▲ ▼ stay inside the panel, ◀ ▶ do nothing (the bar below is not reachable from here)
                        AndroidKeyEvent.KEYCODE_DPAD_UP -> focusedRow <= 0
                        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> focusedRow >= count - 1
                        AndroidKeyEvent.KEYCODE_DPAD_LEFT, AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                }
        ) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
            header()
            if (empty != null) {
                // focusable so the panel holds focus (Back still closes it) while the list loads
                Surface(
                    onClick = {},
                    modifier = Modifier.fillMaxWidth().focusRequester(placeholder),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = RowBg, focusedContainerColor = RowBg,
                        contentColor = PanelSub, focusedContentColor = PanelSub),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                ) {
                    Text(empty, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                }
            }
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(count, key = key) { index ->
                    row(index, requesters[index]) { focusedRow = index }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PanelRow(
    title: String,
    detail: String,
    highlight: Boolean,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = RowBg,
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = PanelDark,
            pressedContainerColor = Color.White,
            pressedContentColor = PanelDark
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = when {
                    focused -> PanelDark
                    highlight -> PanelGreen
                    else -> Color.White
                })
            if (detail.isNotBlank()) {
                Text(detail, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (focused) Color(0xFF3C3E46) else PanelSub)
            }
        }
    }
}
