package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.iguani.channelsInAppLanguage
import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.gameClockInAppLanguage
import com.nuvio.tv.iguani.leagueInAppLanguage
import com.nuvio.tv.iguani.inAppLanguage
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.animateFloat
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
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

private val LiveRed = Color(0xFFE5262D)
private val Bg = Color(0xFF0B0C10)
private val CardDark = Color(0xFF15161C)
private val HeroDark = Color(0xFF101116)
private val Muted = Color(0xFF8A8E99)
private val Soft = Color(0xFFD7DAE4)

private data class Pill(val id: String, val label: String)

private val ALL_PILLS = listOf(
    Pill("live", "Live now"), Pill("my", "★ My teams"), Pill("all", "All"), Pill("nfl", "NFL"), Pill("ncaaf", "College FB"),
    Pill("nba", "NBA"), Pill("ncaab", "College BB"), Pill("nhl", "NHL"), Pill("soccer", "Soccer"), Pill("fights", "UFC · Boxing"),
    Pill("motorsport", "F1"), Pill("later", "Later today"),
)

/** In Spanish the page is football only, so the other sports' pills are gone. */
private val PILLS: List<Pill>
    get() = if (SpanishApp.isOn) ALL_PILLS.filter { it.id in setOf("live", "my", "soccer", "later") } else ALL_PILLS

private const val LEAGUE = "lg:"

/** Names as the scoreboard writes them, the ones looked for most first. */
private val MAIN_LEAGUES = listOf(
    "LigaPro Ecuador", "Liga MX", "Premier League", "LaLiga", "Champions League", "Copa Libertadores", "Copa Sudamericana",
    "MLS", "Serie A", "Bundesliga", "Ligue 1", "Europa League"
)

/**
 * In Spanish every league has its own pill: the ones with games today first, then the other main ones, so a league is
 * always in the row. "All leagues" after them has the rest.
 */
internal fun footballPillIds(games: List<SportsGame>): List<String> {
    val today = games.filter { it.kind == "team" }.map { it.leagueName }.filter { it.isNotBlank() }.distinct()
    val leagues = MAIN_LEAGUES.filter { it in today } + today.filter { it !in MAIN_LEAGUES }.sorted() + MAIN_LEAGUES.filter { it !in today }
    return listOf("live", "my") + leagues.map { LEAGUE + it } + listOf("soccer", "later")
}

private fun pillsFor(games: List<SportsGame>): List<Pill> =
    if (!SpanishApp.isOn) PILLS else footballPillIds(games).map { id ->
        PILLS.firstOrNull { it.id == id } ?: Pill(id, id.removePrefix(LEAGUE))
    }

/** How long focus rests on a pill before it switches the games (focus-to-select). */
private const val PILL_SELECT_DELAY_MS = 300L

/**
 * The pill a Home sports tile opens: its key comes from the tile's catalog ("sports-nba-live") or picture
 * ("live_nba_hd.jpg"). Exact pill first, else the closest one, else All.
 */
fun sportsPillForKey(key: String?): String {
    val k = key?.lowercase()?.trim().orEmpty()
    if (PILLS.any { it.id == k }) return k
    if (SpanishApp.isOn) return "live"
    return when (k) {
        "f1", "formula1", "nascar", "indycar", "racing", "motogp" -> "motorsport"
        "ufc", "mma", "boxing", "fight", "wrestling", "wwe", "aew" -> "fights"
        "football", "epl", "mls", "ucl", "laliga", "seriea", "bundesliga" -> "soccer"
        "cbb", "ncaam", "ncaaw", "collegebasketball" -> "ncaab"
        "cfb", "collegefootball" -> "ncaaf"
        "livenow", "now" -> "live"
        else -> "all"
    }
}

private fun timeText(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))

/** One line of the grid: a section title (full width) or a game card. */
private sealed class GridRow(val key: String) {
    class Header(val title: String, val sub: String?, val logo: String? = null) : GridRow("h:$title")
    class Game(val game: SportsGame) : GridRow(game.id)
}

/** My teams first, then games we can play, then the server's order (live by league, upcoming by start time). */
private fun List<SportsGame>.ordered(followed: Set<String>): List<SportsGame> =
    sortedWith(compareBy<SportsGame> { if (SportsStore.isMyGame(it, followed)) 0 else 1 }.thenBy { if (it.hasLinks) 0 else 1 })

private data class Section(val title: String, val games: List<SportsGame>, val logo: String? = null)

private val GENERIC_SOCCER = setOf("", "soccer", "football", "more sports")

/** Soccer by league: Premier League, LaLiga, Serie A, Bundesliga, Ligue 1, UCL, UEL, UECL, MLS, Liga MX, then the rest
 *  A-Z, "Other" last. Inside a league: live, then upcoming by kick-off, then finished. */
private fun soccerSections(list: List<SportsGame>, followed: Set<String>): List<Section> {
    fun nameOf(g: SportsGame): String =
        if (g.kind == "extra" && g.leagueName.trim().lowercase() in GENERIC_SOCCER) "Other" else g.leagueName.ifBlank { "Other" }
    val stateOrder = mapOf("in" to 0, "pre" to 1, "post" to 2)
    return list.groupBy(::nameOf).map { (name, games) ->
        val sorted = games.ordered(followed).sortedWith(compareBy<SportsGame> { stateOrder[it.state] ?: 3 }
            .thenBy { if (it.isUpcoming) it.startMs ?: Long.MAX_VALUE else 0L })
        Section(name, sorted, games.firstNotNullOfOrNull { it.leagueLogo })
    }.sortedWith(compareBy<Section> { s ->
        when {
            s.title == "Other" -> 1000
            else -> s.games.minOf { g -> if (g.rank in 1..10) g.rank else 50 }
        }
    }.thenBy { it.title.lowercase() })
}

private fun sectionsFor(pill: String, all: List<SportsGame>, followed: Set<String>, now: Long): List<Section> {
    // the board reaches into tomorrow: those are not "later today"
    fun later(list: List<SportsGame>): List<Section> = list.filter { it.isUpcoming }.ordered(followed)
        .partition { g -> g.startMs?.let { otherDay(it, now) } == null }
        .let { (today, after) -> listOf(Section("Later today", today), Section(NEXT_GAMES, after)) }
    fun byState(list: List<SportsGame>) = listOf(Section("Live now", list.filter { it.isLive }.ordered(followed))) + later(list) + listOf(
        Section("Final", list.filter { it.isFinal }.ordered(followed)),
    )
    return when (pill) {
        "live" -> listOf(
            Section("Live now", all.filter { it.isLive }.ordered(followed)),
            Section("Starting soon", all.filter { it.isUpcoming && (it.startMs ?: Long.MAX_VALUE) <= now + 3 * 3_600_000L }.ordered(followed)),
        )
        "my" -> byState(all.filter { SportsStore.isMyGame(it, followed) })
        "all" -> byState(all)
        "later" -> later(all)
        "soccer" -> soccerSections(all.filter { it.cat == "soccer" && !SportsRepository.isOtherBallGame(it) }, followed)
        else -> byState(all.filter { if (pill.startsWith(LEAGUE)) it.leagueName == pill.removePrefix(LEAGUE) else it.cat == pill })
    }.filter { it.games.isNotEmpty() }
}

private const val NEXT_GAMES = "Coming up"

/** Pills that are not of one sport. */
private val MIXED = setOf("live", "all", "later")

/** The next games: the board's own first (they know their links), then the [fetched] ones, soonest first. */
internal fun nextGames(pill: String, board: List<SportsGame>, fetched: List<SportsGame>, now: Long): List<SportsGame> {
    val ours = board.filter { it.isUpcoming && (pill in MIXED || it.cat == pill) }
    val known = board.map { it.id }.toSet()
    return (ours + fetched.filter { it.id !in known }).distinctBy { it.id }
        .filter { (it.startMs ?: 0L) > now }.sortedBy { it.startMs }.take(UpcomingGames.MAX_GAMES)
}

/** A team colour that white text stays readable on. */
private fun teamTint(argb: Long?, fallback: Color): Color {
    val c = argb?.let { Color(it) } ?: return fallback
    return if (c.luminance() > 0.35f) lerp(c, Color.Black, 0.5f) else c
}

private fun gameBrush(g: SportsGame, dark: Color, alpha: Float): Brush {
    val neutral = Color(0xFF2A2D38)
    val a = teamTint(g.away?.color, neutral).copy(alpha = alpha)
    val b = teamTint(g.home?.color, neutral).copy(alpha = alpha)
    return Brush.horizontalGradient(0f to a, 0.48f to dark, 0.52f to dark, 1f to b)
}

/**
 * iGuani Sports: today's games as scoreboard cards. A pill row (Live now, My teams, leagues, Later today), a featured
 * game on top (the focused card's game) and a 4-column grid that scrolls down. OK on a live game with links opens its
 * streams exactly like the Home sports tiles; games without links still show their score, greyed.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SportsScreen(onPlay: (SportsGame) -> Unit, onOpenGame: (SportsGame) -> Unit = onPlay, initialPill: String? = null) {
    val context = LocalContext.current
    SportsStore.init(context)
    var board by remember { mutableStateOf(SportsRepository.cached) }
    var failed by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // refresh every 60 s, only while the screen is on show
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var reloadTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle, reloadTick) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            failed = false
            // nothing after 8 s (or a failure): Try again instead of an empty wait
            val slow = launch { delay(8_000); if (board == null) failed = true }
            while (true) {
                val b = SportsRepository.load()
                slow.cancel()
                if (b != null) { board = b; failed = false } else failed = board == null
                now = System.currentTimeMillis()
                delay(60_000)
            }
        }
    }

    val startPill = initialPill?.takeIf { id -> PILLS.any { it.id == id } }
    var pill by remember { mutableStateOf(startPill ?: "live") }
    var storeTick by remember { mutableIntStateOf(0) }
    var heroId by remember { mutableStateOf<String?>(null) }
    var lastCardId by remember { mutableStateOf<String?>(null) }
    var followFor by remember { mutableStateOf<SportsGame?>(null) }

    val games = board?.games.orEmpty()
    val followed = remember(storeTick) { SportsStore.teams() }
    val onBoard = remember(board, pill, storeTick, now) { sectionsFor(pill, games, followed, now) }
    // a page with nothing on or coming shows the next games instead of an empty screen
    val wantsNext = board != null && pill != "my" && onBoard.none { s -> s.games.any { it.isLive || it.isUpcoming } }
    var next by remember { mutableStateOf<Pair<String, List<SportsGame>>?>(null) }
    LaunchedEffect(pill, wantsNext, now) {
        if (wantsNext) next = pill to when {
            SpanishApp.isOn -> UpcomingGames.load(pill.takeIf { it.startsWith(LEAGUE) }?.removePrefix(LEAGUE))
            // every sport together: the board nearly always has something later today
            pill in MIXED -> if (games.any { it.isUpcoming }) emptyList() else UpcomingGames.loadSport("nba") + UpcomingGames.loadSport("nfl")
            else -> UpcomingGames.loadSport(pill)
        }
    }
    val sections = remember(onBoard, wantsNext, next) {
        val later = if (!wantsNext) emptyList() else nextGames(pill, games, next?.takeIf { it.first == pill }?.second.orEmpty(), now)
        if (later.isEmpty()) onBoard else listOf(Section(NEXT_GAMES, later)) + onBoard
    }
    val rows = remember(sections) {
        buildList {
            sections.forEachIndexed { i, sec ->
                val sub = when {
                    i == 0 && sec.title == "Live now" -> es("scores update every minute · ▼ to see more", "los marcadores se actualizan cada minuto · ▼ ver más")
                    sec.title == NEXT_GAMES && pill == "live" -> es("no games on right now", "no hay partidos en este momento")
                    else -> null
                }
                add(GridRow.Header(sec.title, sub, sec.logo))
                sec.games.forEach { add(GridRow.Game(it)) }
            }
        }
    }
    val visible = remember(sections) { sections.flatMap { it.games } }
    // the featured game follows focus; before that, the first live game (a league page may open on a final)
    val hero = visible.firstOrNull { it.id == heroId } ?: visible.firstOrNull { it.isLive } ?: visible.firstOrNull()
    val liveCount = games.count { it.isLive }

    val pills = remember(board) { pillsFor(games) }
    // Kept by id: the leagues with games can change with a refresh.
    val pillRequesters = remember { HashMap<String, FocusRequester>() }
    fun requesterOf(id: String) = pillRequesters.getOrPut(id) { FocusRequester() }
    val pillListState = rememberLazyListState()
    // Opened from a Home sports tile: that sport's pill is selected and focused.
    if (startPill != null) LaunchedEffect(Unit) {
        pillListState.scrollToItem(pills.indexOfFirst { it.id == startPill }.coerceAtLeast(0))
        repeat(10) {
            if (runCatching { requesterOf(startPill).requestFocus() }.isSuccess) return@LaunchedEffect
            delay(50)
        }
    }
    // Focus selects, like a streaming app's category tabs: the pill that keeps focus for PILL_SELECT_DELAY_MS
    // switches the games below, so sliding past pills loads none of them. OK still selects at once.
    var focusedPill by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedPill) {
        val id = focusedPill ?: return@LaunchedEffect
        if (id == pill) return@LaunchedEffect
        delay(PILL_SELECT_DELAY_MS)
        pill = id
        SportsUsage.record(id)
        heroId = null
        lastCardId = null
    }
    val watchRequester = remember { FocusRequester() }
    val cardRequesters = remember { HashMap<String, FocusRequester>() }

    var settings by remember { mutableIntStateOf(0) }
    fun play(g: SportsGame) {
        when {
            g.playable -> { SportsUsage.record(g.cat); onPlay(g) }
            g.isUpcoming -> Toast.makeText(context, g.startMs?.let { es("Starts ${startsWhen(it, timeText(it))} · you can tune in from ${timeText(it - PREGAME_MS)}", "Empieza ${startsWhen(it, timeText(it))} · puedes entrar desde las ${timeText(it - PREGAME_MS)}") } ?: es("Not started yet", "Todavía no empieza"), Toast.LENGTH_SHORT).show()
            g.isFinal -> Toast.makeText(context, es("This game has finished", "Este partido ya terminó"), Toast.LENGTH_SHORT).show()
            else -> Toast.makeText(context, es("No link yet for this game · scores only", "Aún no hay enlace para este partido · solo marcador"), Toast.LENGTH_SHORT).show()
        }
    }
    // OK on a card: a two-team game opens its game page; other cards play (or say why not)
    fun open(g: SportsGame) = if (g.kind == "team") onOpenGame(g) else play(g)

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 28.dp, top = 22.dp)) {
            Text(es("Sports", "Fútbol"), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            LazyRow(
                state = pillListState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 10.dp, end = 40.dp),
                // coming up from the featured game lands on the selected pill, not the nearest one
                modifier = Modifier.focusProperties {
                    onEnter = { runCatching { requesterOf(pill).requestFocus() } }
                }
            ) {
                items(pills, key = { it.id }) { p ->
                    SportsPill(
                        label = p.label.leagueInAppLanguage(),
                        count = if (p.id == "live" && liveCount > 0) liveCount else null,
                        selected = p.id == pill,
                        requester = requesterOf(p.id),
                        down = if (hero != null) watchRequester else null,
                        onFocus = { has -> if (has) focusedPill = p.id else if (focusedPill == p.id) focusedPill = null },
                    ) {
                        if (pill != p.id) {
                            pill = p.id
                            SportsUsage.record(p.id)
                            heroId = null
                            lastCardId = null
                        }
                    }
                }
                // settings: alerts on/off (long-press: show a sample alert), score ticker on/off
                item(key = "alerts") {
                    settings
                    val muted = SportsStore.muted
                    SportsPill(
                        label = if (muted) es("🔕 Alerts off", "🔕 Alertas apagadas") else es("🔔 Alerts on", "🔔 Alertas activas"),
                        count = null, selected = false, requester = remember { FocusRequester() },
                        onLongClick = {
                            val sample = games.firstOrNull { it.isLive && it.kind == "team" }
                            if (sample != null) SportsAlerts.show(SportsAlerts.closeAlert(sample).copy(key = "test|${System.currentTimeMillis()}"))
                        }
                    ) {
                        SportsStore.muted = !muted
                        settings++
                        SportsAlerts.settingsTick.intValue++
                        Toast.makeText(context, if (muted) es("Sports alerts on", "Alertas activadas") else es("Sports alerts muted", "Alertas silenciadas"), Toast.LENGTH_SHORT).show()
                    }
                }
                item(key = "ticker") {
                    settings
                    val on = SportsStore.ticker
                    SportsPill(label = if (on) es("Ticker on", "Marcador activo") else es("Ticker off", "Marcador apagado"), count = null, selected = false, requester = remember { FocusRequester() }) {
                        SportsStore.ticker = !on
                        settings++
                        SportsAlerts.settingsTick.intValue++
                        Toast.makeText(context, if (on) es("Score ticker off", "Marcador apagado") else es("Score ticker on: your teams' live scores at the bottom", "Marcador activo: los resultados de tus equipos abajo"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            when {
                board == null && failed -> LoadFailed { reloadTick++ }
                board == null -> BoardSkeleton()
                // the next games are on their way: neither "no games" nor today's finals first (they go above them, which
                // left the list scrolled down)
                wantsNext && next?.first != pill -> BoardSkeleton()
                hero == null -> {
                    // keep the hero's focus anchor out of the way; nothing to show
                    Message(
                        when (pill) {
                            "my" -> es("Follow a team from a game's ★ Follow team button and its games show up here.", "Sigue a un equipo con el botón ★ Seguir equipo de un partido y sus partidos aparecerán aquí.")
                            "later" -> es("Nothing else on today.", "No hay nada más hoy.")
                            "live" -> es("No games on right now.", "No hay partidos en este momento.")
                            else -> es("No ${pills.firstOrNull { it.id == pill }?.label.orEmpty()} games today.", "Hoy no hay partidos.")
                        }
                    )
                }
                else -> {
                    Hero(
                        game = hero,
                        followed = followed,
                        watchRequester = watchRequester,
                        onWatch = { play(hero) },
                        onFollow = { followFor = hero },
                    )
                    Spacer(Modifier.height(4.dp))
                    val gridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        state = gridState,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 40.dp),
                        // coming down from the featured game returns to the card that was focused last
                        modifier = Modifier.fillMaxSize().focusProperties {
                            onEnter = { lastCardId?.let { id -> runCatching { cardRequesters[id]?.requestFocus() } } }
                        }
                    ) {
                        items(rows, key = { it.key }, span = { if (it is GridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { row ->
                            when (row) {
                                is GridRow.Header -> SectionHeader(row.title, row.sub, row.logo)
                                is GridRow.Game -> {
                                    val g = row.game
                                    val req = cardRequesters.getOrPut(g.id) { FocusRequester() }
                                    GameCard(
                                        game = g,
                                        mine = SportsStore.isMyGame(g, followed),
                                        requester = req,
                                        onFocused = { heroId = g.id; lastCardId = g.id },
                                        onClick = { open(g) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    followFor?.let { g ->
        FollowMenu(
            game = g,
            onDismiss = { followFor = null },
            onToggle = { key, name ->
                val on = SportsStore.toggle(key)
                storeTick++
                Toast.makeText(context, if (on) es("★ Following $name", "★ Siguiendo a $name") else es("Stopped following $name", "Dejaste de seguir a $name"), Toast.LENGTH_SHORT).show()
                followFor = null
            }
        )
    }
}

/** Placeholder hero and game cards while the scores load: one shared, cheap alpha pulse. */
@Composable
private fun BoardSkeleton() {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(
        0.35f, 0.7f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    Column(Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF22242C)))
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(4) { Box(Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1E26))) }
            }
        }
    }
}

/** Scores did not come in 8 s (or failed): a clear message and a focused Try again. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    val retry = remember { FocusRequester() }
    Column(Modifier.fillMaxWidth().padding(top = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(es("Couldn't load games", "No se pudieron cargar los partidos"), color = Color(0xFFD7DAE4), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(14.dp))
        Surface(
            onClick = onRetry,
            modifier = Modifier.focusRequester(retry),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0xFF2A2D37), contentColor = Color.White,
                focusedContainerColor = Color.White, focusedContentColor = Color(0xFF0C0C10)
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
        ) {
            Text(es("Try again", "Reintentar"), fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp))
        }
    }
    LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 100.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = Color(0xFFB4B7C3), fontSize = 18.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SectionHeader(title: String, sub: String?, logo: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            Logo(logo, 20.dp, 48)
            Spacer(Modifier.width(8.dp))
        }
        Text(title.leagueInAppLanguage(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text("   $sub", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(bottom = 1.dp))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SportsPill(label: String, count: Int?, selected: Boolean, requester: FocusRequester, down: FocusRequester? = null,
                       onFocus: ((Boolean) -> Unit)? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.focusRequester(requester).focusProperties { if (down != null) this.down = down }
            .then(if (onFocus != null) Modifier.onFocusChanged { onFocus(it.isFocused) } else Modifier),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Color.White else Color(0xFF1E2028),
            focusedContainerColor = if (selected) Color.White else Color(0xFF3A3D48),
            pressedContainerColor = Color(0xFF3A3D48)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(50))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = if (selected) Color(0xFF0C0C10) else Soft, fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold)
            if (count != null) Text(" $count", color = LiveRed, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun Logo(url: String?, box: Dp, px: Int) {
    if (url == null) {
        Spacer(Modifier.size(box))
        return
    }
    val context = LocalContext.current
    // ESPN logos are fetched at 160 px (see the worker); decode them at the size shown
    val req = remember(url) { ImageRequest.Builder(context).data(url).size(px).build() }
    AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(box))
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color = Color.White, fontSize: Int = 9) {
    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, color = fg, fontSize = fontSize.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** Links come on the day of the game: a later one is not missing them. */
private val SportsGame.isAnotherDay get() = isUpcoming && startMs?.let { otherDay(it) } != null

private fun statusBadge(g: SportsGame): Pair<String, Color> = when {
    g.isLive -> es("● LIVE", "● EN VIVO") to LiveRed
    g.isPregame && g.hasLinks -> es("PRE-GAME", "PREVIA") to Color(0xFFB7791F)
    g.isFinal -> es("FINAL", "FINAL") to Color(0xFF2A2C35)
    else -> (g.startMs?.let { otherDay(it)?.uppercase() ?: timeText(it) } ?: es("LATER", "MÁS TARDE")) to Color(0xFF2A2C35)
}

/** "4:16 - 1st · Fox" for a live game, "CBS" for an upcoming one, "No link yet" when nobody carries it. */
private fun bottomLine(g: SportsGame): String {
    val parts = mutableListOf<String>()
    if (g.kind == "extra") {
        parts += g.league
        if (g.links > 0) parts += es("${g.links} links", "${g.links} enlaces")
    } else {
        if (!g.isUpcoming && g.detail.isNotBlank()) parts += g.detail.gameClockInAppLanguage()
        if (g.network.isNotBlank()) parts += g.network.channelsInAppLanguage()
    }
    if (!g.isFinal && !g.hasLinks && !g.isAnotherDay) parts += es("No link yet", "Aún sin enlace")
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun GameCard(game: SportsGame, mine: Boolean, requester: FocusRequester, onFocused: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val dim = if (game.hasLinks || game.isFinal || game.isAnotherDay) 1f else 0.55f
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = 1.03f),
        border = CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(border = BorderStroke(2.dp, Color.White), shape = shape)
        ),
        colors = CardDefaults.colors(containerColor = CardDark, focusedContainerColor = CardDark)
    ) {
        Box(Modifier.fillMaxSize().background(gameBrush(game, CardDark, 0.8f))) {
            Column(Modifier.fillMaxSize().alpha(dim).padding(horizontal = 9.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, color) = statusBadge(game)
                    Badge(label, color)
                    if (mine) Text("  ★", color = Color(0xFFFFD54A), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text((if (game.cat == "soccer" && game.kind == "team") game.leagueName.leagueInAppLanguage() else game.league).uppercase(), color = Color(0xFFC8CBD6), fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (game.kind == "team" && game.away != null && game.home != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CardTeam(game.away)
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (game.isUpcoming) {
                                    Text(game.startMs?.let { timeText(it) } ?: es("TBA", "Por definir"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                                } else {
                                    val score = "${game.away.score ?: "0"} – ${game.home.score ?: "0"}"
                                    Text(score, color = Color.White, fontSize = if (score.length > 7) 15.sp else 19.sp,
                                        fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                                }
                            }
                            CardTeam(game.home)
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(game.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            if (game.fighters.size == 2) {
                                Text("${game.fighters[0]} vs ${game.fighters[1]}", color = Soft, fontSize = 9.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Text(bottomLine(game), color = Soft, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CardTeam(t: SportsTeam) {
    Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(t.logo, 28.dp, 72)
        Text(t.abbr.ifBlank { t.short }, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Hero(
    game: SportsGame,
    followed: Set<String>,
    watchRequester: FocusRequester,
    onWatch: () -> Unit,
    onFollow: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp))
            .background(gameBrush(game, HeroDark, 1f))
    ) {
        val (label, color) = statusBadge(game)
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { Badge("$label · ${es(game.league, game.leagueName.leagueInAppLanguage().uppercase())}", color, fontSize = 10) }
        Row(
            Modifier.fillMaxSize().padding(start = 22.dp, end = 390.dp, top = 22.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (game.kind == "team" && game.away != null && game.home != null) {
                HeroTeam(game.away)
                Column(Modifier.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (game.isUpcoming) {
                        Text(game.startMs?.let { timeText(it) } ?: es("Later", "Más tarde"), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Black)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(game.away.score ?: "0", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Black)
                            Text("–", color = Color(0xFF9A9EAA), fontSize = 40.sp, fontWeight = FontWeight.Light,
                                modifier = Modifier.padding(horizontal = 10.dp))
                            Text(game.home.score ?: "0", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    val status = listOfNotNull(
                        game.detail.takeIf { it.isNotBlank() && !game.isUpcoming }?.gameClockInAppLanguage(),
                        game.network.takeIf { it.isNotBlank() }?.let { es("on $it", "en ${it.channelsInAppLanguage()}") }
                    ).joinToString(" · ")
                    if (status.isNotBlank()) Text(status, color = Color(0xFFE8E9EE), fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.width(190.dp), textAlign = TextAlign.Center)
                }
                HeroTeam(game.home)
            } else {
                if (game.poster != null) {
                    AsyncImage(
                        model = game.poster, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(150.dp).height(84.dp).clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    // one team per line (never split mid-word); a long name ends in "…"
                    val parts = game.title.split(Regex("\\s+(?:vs\\.?|v|at|@)\\s+", RegexOption.IGNORE_CASE))
                    if (parts.size == 2) {
                        Text(parts[0], color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 1,
                            softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("vs  " + parts[1], color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 1,
                            softWrap = false, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(game.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    val sub = listOfNotNull(
                        game.fighters.takeIf { it.size == 2 }?.let { "${it[0]} vs ${it[1]}" },
                        game.league.takeIf { game.kind == "extra" },
                        game.detail.takeIf { it.isNotBlank() && game.kind != "extra" },
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) Text(sub, color = Color(0xFFE8E9EE), fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Spacer(Modifier.weight(1f))
        }
        // buttons: Up from the grid lands on "Watch live"
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 16.dp)
                .focusProperties { onEnter = { runCatching { watchRequester.requestFocus() } } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val watchLabel = when {
                game.playable && game.isPregame -> es("▶  Watch pre-game", "▶  Ver la previa")
                game.playable -> es("▶  Watch live", "▶  Ver en vivo")
                // the time stands between the two teams already, and a longer button would cover the second one's name
                game.isUpcoming && game.kind == "team" && game.isAnotherDay -> otherDay(game.startMs!!)!!.let { day ->
                    es("Starts $day", if (day == "mañana") "Empieza $day" else "Empieza el $day")
                }
                game.isUpcoming -> game.startMs?.let { es("Starts ${startsWhen(it, timeText(it)).removePrefix("at ")}", "Empieza ${startsWhen(it, timeText(it))}") } ?: es("Not started", "No ha empezado")
                game.isFinal -> es("Final", "Terminado")
                else -> es("No link yet", "Aún sin enlace")
            }
            HeroButton(watchLabel, primary = game.playable, modifier = Modifier.focusRequester(watchRequester), onClick = onWatch)
            if (game.kind == "team" && game.away != null && game.home != null) {
                val names = listOf(game.away, game.home).filter { game.teamKey(it) in followed }.map { it.short.ifBlank { it.name } }
                HeroButton(if (names.isEmpty()) es("★  Follow team", "★  Seguir equipo") else es("★  Following ${names.joinToString(" & ")}", "★  Siguiendo a ${names.joinToString(" y ")}"), primary = false, onClick = onFollow)
            }
            if (game.hasLinks && !game.isFinal) {
                HeroButton(if (game.links > 0) es("Links · ${game.links}", "Enlaces · ${game.links}") else es("Links", "Enlaces"), primary = false, onClick = onWatch)
            }
        }
    }
}

@Composable
private fun HeroTeam(t: SportsTeam) {
    Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(t.logo, 76.dp, 160)
        Text(t.short.ifBlank { t.name }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroButton(label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color.White else Color(0x73000000),
            contentColor = if (primary) Color(0xFF0C0C10) else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0C0C10),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0C0C10)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(BorderStroke(3.dp, Color(0xFF3FD07A)), shape = RoundedCornerShape(50))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FollowMenu(game: SportsGame, onDismiss: () -> Unit, onToggle: (key: String, name: String) -> Unit) {
    val first = remember { FocusRequester() }
    val teams = listOfNotNull(game.away, game.home)
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(420.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B1D25)).padding(24.dp)) {
            Text(es("Follow a team", "Seguir a un equipo"), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(es("Their games show first everywhere, and under ★ My teams.", "Sus partidos salen primero, y también en ★ Mis equipos."), color = Color(0xFFB4B7C3), fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            teams.forEachIndexed { i, t ->
                val key = game.teamKey(t)
                val on = SportsStore.isFollowed(key)
                FollowRow(
                    team = t,
                    label = if (on) es("★  Unfollow ${t.name}", "★  Dejar de seguir a ${t.name}") else es("☆  Follow ${t.name}", "☆  Seguir a ${t.name}"),
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier
                ) { onToggle(key, t.name) }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FollowRow(team: SportsTeam, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF2A2D37),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0C0C10),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0C0C10)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(team.logo, 30.dp, 80)
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
        }
    }
}
