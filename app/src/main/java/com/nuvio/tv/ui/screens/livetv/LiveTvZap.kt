package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.es
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.common.C
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.loadSourceStreams
import com.nuvio.tv.ui.screens.player.onEvent
import com.nuvio.tv.ui.screens.player.switchToSourceStream
import com.nuvio.tv.ui.screens.sports.GameDetail
import com.nuvio.tv.ui.screens.sports.GameRepository
import com.nuvio.tv.ui.screens.sports.SportsGame
import com.nuvio.tv.ui.screens.sports.SportsRepository
import com.nuvio.tv.ui.screens.sports.SportsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tune to [channel] the way the guide does: its stream page (auto-plays iGuani Live's best link). */
fun NavHostController.tuneLiveChannel(channel: LiveChannel, replacePlayback: Boolean) {
    LiveTvSession.currentId?.let { if (it != channel.id) LiveTvSession.lastId = it }
    LiveTvSession.currentId = channel.id
    LiveTvSession.bannerFor = channel.id
    LiveTvStore.recordWatch(channel.id)
    val route = Screen.Stream.createRoute(videoId = channel.id, contentType = "tv", title = channel.name, poster = channel.logo, contentId = channel.id, contentName = channel.name)
    if (replacePlayback) {
        navigate(route) { popUpTo(Screen.Stream.route) { inclusive = true } }
    } else {
        navigate(route)
    }
}

/** Play another live game from inside the player (replaces this playback, like a channel change). */
fun NavHostController.tuneLiveGame(game: SportsGame) {
    val id = game.streamId ?: return
    navigate(Screen.Stream.createRoute(videoId = id, contentType = "tv", title = game.title, poster = game.poster, contentId = id, contentName = game.title)) {
        popUpTo(Screen.Stream.route) { inclusive = true }
    }
}

/** A single sports game (not a "sports:ch:" channel). */
internal fun isLiveGameId(id: String?): Boolean =
    id != null && id.startsWith("sports:", ignoreCase = true) && !id.startsWith("sports:ch:", ignoreCase = true)

/** Rough share of the game played, from period + clock; null when the league's format is unknown. */
private fun gameProgress(g: SportsGame): Float? {
    if (!g.isLive) return if (g.isFinal) 1f else null
    val clock = g.clockSec ?: return null
    if (g.cat == "soccer") return (clock / (90f * 60f)).coerceIn(0f, 1f)
    val (periods, len) = when (g.league) {
        "NBA" -> 4 to 720
        "NCAAW" -> 4 to 600
        "NCAAB" -> 2 to 1200
        "NFL", "NCAAF" -> 4 to 900
        "NHL" -> 3 to 1200
        else -> return null
    }
    if (g.period <= 0) return null
    val done = (g.period - 1).coerceAtMost(periods) * len + (len - clock).coerceIn(0, len)
    return (done.toFloat() / (periods * len)).coerceIn(0f, 1f)
}

private fun gameHeader(g: SportsGame?, detail: GameDetail?, fallbackTitle: String?): LiveGameHeader {
    val away = detail?.away ?: g?.away
    val home = detail?.home ?: g?.home
    val state = detail?.state ?: g?.state
    val title = when {
        away != null && home != null && state == "pre" -> "${away.short.ifBlank { away.name }} vs ${home.short.ifBlank { home.name }}"
        away != null && home != null -> "${away.short.ifBlank { away.name }} ${away.score ?: 0} – ${home.score ?: 0} ${home.short.ifBlank { home.name }}"
        else -> g?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle ?: es("Live game", "Partido en vivo")
    }
    val line = listOfNotNull(
        (detail?.detail ?: g?.detail)?.takeIf { it.isNotBlank() },
        (g?.network ?: detail?.network)?.takeIf { it.isNotBlank() }?.let { es("on $it", "en $it") }
    ).joinToString(" · ")
    return LiveGameHeader(
        league = g?.leagueName?.takeIf { it.isNotBlank() } ?: g?.league.orEmpty(),
        title = title,
        line = line,
        logo = g?.leagueLogo,
        progress = g?.let { gameProgress(it) },
    )
}

/** Live games the Games list offers: playing now (or in their pre-game hour) with links; live first. */
private fun liveGamesOf(games: List<SportsGame>): List<SportsGame> =
    games.filter { it.playable && it.streamId != null }
        .sortedWith(compareBy<SportsGame>({ if (it.isLive) 0 else 1 }, { it.rank }, { it.startMs ?: 0L }))

/**
 * Wraps the player while a Live TV channel plays, cable-box style:
 * - HUD hidden: OK, ▲ or ▼ shows the HUD (focus on Pause), ◀ opens the channel list, CH+/CH− change channel
 *   (with a now/next banner), Back goes back to the last channel once right after a pick from the list, else to the guide.
 * - HUD shown: Back hides it; it hides itself after ~6 s without input (not while paused).
 * The player's own controls, clock and pause screen stay hidden (see [LocalLiveTvHud]); its subtitle and audio
 * pickers are reused. Films, shows and single games pass straight through.
 */
@Composable
fun LiveTvZapBox(navController: NavHostController, backStackEntry: NavBackStackEntry, content: @Composable () -> Unit) {
    val videoId = backStackEntry.arguments?.getString("videoId")
        ?: backStackEntry.arguments?.getString("contentId")
    val isChannel = LiveTvSession.isLiveChannel(videoId)
    // iGuani: a single sports game gets the same bar (Games / Game info / Follow team / Alert if close)
    val isGame = isLiveGameId(videoId)
    if (!isChannel && !isGame) {
        content()
        return
    }
    val id = videoId!!
    val context = LocalContext.current
    LiveTvStore.init(context)
    val playerViewModel: PlayerViewModel = hiltViewModel(backStackEntry)
    val playerState by playerViewModel.uiState.collectAsState()
    val controller = playerViewModel.controller
    val scope = rememberCoroutineScope()
    val hudHost = remember { LiveTvHudHost() }

    var showBanner by remember(id) { mutableStateOf(LiveTvSession.bannerFor == id) }
    var hudVisible by remember(id) { mutableStateOf(false) }
    var hudHasFocus by remember { mutableStateOf(false) }
    var focusKey by remember { mutableStateOf(HudButton.PAUSE) }
    var listOpen by remember(id) { mutableStateOf(false) }
    var listFromHud by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var paused by remember(id) { mutableStateOf(false) }
    var pausedAt by remember(id) { mutableLongStateOf(0L) }
    var behindMs by remember(id) { mutableLongStateOf(0L) }
    var resumedFromBehindAt by remember(id) { mutableLongStateOf(0L) }
    var favorite by remember(id) { mutableStateOf(LiveTvStore.isFavorite(id)) }
    var showTick by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var linksRequested by remember(id) { mutableStateOf(false) }
    // When the link list was last fetched. Live sources post new links during a game (2026-12-02: Lakers–Pelicans links
    // went up at tip-off), so Switch link fetches again when the list is older than 90 s instead of showing the old one.
    var linksAt by remember(id) { mutableLongStateOf(0L) }
    /** The one right-side panel over the bar: PANEL_LINKS / PANEL_INFO / PANEL_FOLLOW, or null. */
    var panel by remember(id) { mutableStateOf<String?>(null) }
    var game by remember(id) { mutableStateOf(if (isGame) SportsRepository.cached?.games?.firstOrNull { it.streamId.equals(id, true) } else null) }
    var gameDetail by remember(id) { mutableStateOf<GameDetail?>(null) }
    var liveGames by remember { mutableStateOf(liveGamesOf(SportsRepository.cached?.games.orEmpty())) }
    var sportsTick by remember { mutableIntStateOf(0) }
    val requesters = remember { HudButton.ALL.associateWith { FocusRequester() } }
    val swallowUp = remember { HashSet<Int>() }
    val lastPassedKeyAt = remember { longArrayOf(0L) }

    val overlayOpen = playerState.showAudioOverlay || playerState.showSubtitleOverlay ||
        playerState.showSubtitleStylePanel || playerState.showSubtitleDelayOverlay || playerState.showSubtitleTimingDialog ||
        playerState.showSourcesPanel || playerState.showSpeedDialog || playerState.showStreamInfoOverlay ||
        playerState.showEpisodesPanel || playerState.showChaptersPanel || playerState.showPartyPanel || playerState.showReportPanel
    val hasError = playerState.error != null
    val hudShown = hudVisible && !overlayOpen && !listOpen && !hasError
    val panelOpen = hudShown && panel != null

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun showHud(focus: String) {
        focusKey = focus
        hudVisible = true
        interaction++
    }
    fun hideHud() {
        hudVisible = false
        panel = null
        hudHost.refocusPlayer++
    }
    fun openPanel(which: String, from: String) {
        focusKey = from
        panel = which
        interaction++
    }
    fun closePanel() {
        // back to the bar, on the button that opened the panel (the focus effect below puts it there)
        panel = null
        interaction++
    }
    fun goToGuide() {
        // The normal player Back goes to the stream picker, which auto-plays the channel again (a loop).
        // Live TV has no picker to go back to: return to the guide.
        LiveTvSession.currentId = null
        if (!navController.popBackStack(Screen.LiveTv.route, inclusive = false)) {
            navController.popBackStack()
        }
    }
    fun zap(delta: Int): Boolean {
        if (!isChannel) return false
        val next = LiveTvSession.neighbour(id, delta)
        if (next == null || next.id == id) return false
        LiveTvSession.backZapAvailable = false          // Back-to-last-channel follows a pick from the list only
        navController.tuneLiveChannel(next, replacePlayback = true)
        return true
    }
    fun lastChannel(): Boolean {
        if (!isChannel) return false
        val last = LiveTvSession.channel(LiveTvSession.lastId)
        if (last == null || last.id == id) return false
        LiveTvSession.backZapAvailable = false          // a second Back leaves the player as usual
        navController.tuneLiveChannel(last, replacePlayback = true)
        return true
    }
    fun backFromHidden() {
        if (!(LiveTvSession.backZapAvailable && lastChannel())) goToGuide()   // Back right after a zap = last channel
    }
    fun pause() {
        if (paused) return
        val exo = playerViewModel.exoPlayer
        if (exo == null || exo.isPlaying) {
            controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
        } else {
            exo.pause()                                    // still buffering: just stop it from starting
        }
        paused = true
        pausedAt = System.currentTimeMillis()
    }
    fun resume() {
        if (!paused) return
        behindMs += (System.currentTimeMillis() - pausedAt).coerceAtLeast(0L)
        paused = false
        val exo = playerViewModel.exoPlayer
        val window = exo?.duration ?: C.TIME_UNSET
        if (exo != null && exo.isCurrentMediaItemLive && window != C.TIME_UNSET && window > 0L &&
            behindMs > window - 15_000L
        ) {
            // The live window has moved past where we paused: just go to live.
            exo.seekToDefaultPosition()
            behindMs = 0L
        }
        resumedFromBehindAt = if (behindMs > 0L) SystemClock.elapsedRealtime() else 0L
        if (exo == null || !exo.isPlaying) controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
    }
    fun backToLive() {
        val exo = playerViewModel.exoPlayer
        behindMs = 0L
        resumedFromBehindAt = 0L
        focusKey = HudButton.PAUSE
        if (exo != null) {
            exo.seekToDefaultPosition()
            if (paused) {
                paused = false
                if (!exo.isPlaying) controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)
            }
        } else {
            paused = false
            controller.onEvent(PlayerEvent.OnRetry, showPlaybackControls = false)
        }
    }
    fun openList(fromHud: Boolean) {
        listFromHud = fromHud
        if (!fromHud) hudVisible = false
        listOpen = true
        interaction++
    }
    fun closeList() {
        listOpen = false
        if (listFromHud && hudVisible) {
            focusKey = HudButton.CHANNELS
            interaction++
        } else {
            hudVisible = false
            hudHost.refocusPlayer++
        }
    }
    fun pickLink(row: LinkRow) {
        panel = null
        if (row.current) {
            hideHud()
            return
        }
        // the same switch the auto-switch (switchToNextLiveLink) makes
        toast(es("Switching to ${row.name}", "Cambiando a ${row.name}"))
        controller.switchToSourceStream(row.stream)
        paused = false
        behindMs = 0L
        hideHud()
    }
    @Suppress("unused")
    fun switchLink() {
        scope.launch {
            if (switchToNextLiveLink(controller) { toast(it) }) {
                paused = false
                behindMs = 0L
                hideHud()
            } else {
                toast(es("No other link for this channel right now", "No hay otro enlace para este canal ahora"))
            }
        }
    }

    LaunchedEffect(id, showBanner) {
        if (showBanner) {
            LiveTvSession.bannerFor = null
            delay(5_000)
            showBanner = false
        }
    }
    // The player shows its own controls on some events (a media key, a picker): keep them hidden, show the HUD
    // instead when the viewer caused it.
    LaunchedEffect(playerState.showControls, overlayOpen, hasError) {
        if (playerState.showControls && !overlayOpen && !hasError) {
            playerViewModel.hideControls()
            // (a picker that just closed keeps the HUD and its button; only a hidden HUD comes up on Pause)
            if (!listOpen && !hudVisible && SystemClock.uptimeMillis() - lastPassedKeyAt[0] < 1_500L) showHud(HudButton.PAUSE)
        }
    }
    // Whenever the HUD is on screen it holds focus (it gets it back after a picker or the player took it).
    LaunchedEffect(hudShown, hudHasFocus, focusKey, panel) {
        if (!hudShown) {
            hudHasFocus = false
            return@LaunchedEffect
        }
        if (hudHasFocus || panel != null) return@LaunchedEffect
        withFrameNanos { }
        repeat(8) { attempt ->
            val key = if (attempt >= 3) HudButton.PAUSE else focusKey
            runCatching { requesters.getValue(key).requestFocus() }
            delay(120)
            if (hudHasFocus) return@LaunchedEffect
        }
    }
    LaunchedEffect(hudShown, interaction, paused, panel) {
        if (!hudShown || (paused && panel == null)) return@LaunchedEffect
        delay(if (panel != null) 25_000 else 6_000)
        if (panel != null) closePanel() else hideHud()
    }
    // game: the scoreboard line, refreshed while the bar or the games list is up
    LaunchedEffect(isGame, hudShown, listOpen) {
        if (!isGame || (!hudShown && !listOpen)) return@LaunchedEffect
        while (true) {
            SportsRepository.load()?.games?.let { all ->
                all.firstOrNull { it.streamId.equals(id, true) }?.let { game = it }
                liveGames = liveGamesOf(all)
            }
            delay(60_000)
        }
    }
    // Game info: the latest plays (the game page's data), every 30 s while it is open
    LaunchedEffect(panel, game?.id) {
        val gid = game?.id
        if (panel != PANEL_INFO || gid == null) return@LaunchedEffect
        while (true) {
            GameRepository.load(gid)?.let { gameDetail = it }
            delay(30_000)
        }
    }
    LaunchedEffect(listOpen, interaction) {
        if (!listOpen) return@LaunchedEffect
        delay(25_000)
        closeList()
    }
    LaunchedEffect(hudShown, paused) {
        if (!hudShown && !paused) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(5_000)
        }
    }
    // The link count needs the channel's source list (normally handed over from the stream page already).
    LaunchedEffect(hudShown) {
        if (hudShown && !linksRequested) {
            linksRequested = true
            linksAt = android.os.SystemClock.elapsedRealtime()
            controller.loadSourceStreams(forceRefresh = false)
        }
        if (hudShown) {
            val st = controller._uiState.value
            val l = liveLinksOf(st)
            android.util.Log.i("LiveTvHud", "links=${l.links.size} of ${st.sourceAllStreams.size} current=${l.currentIndex} " +
                "loading=${st.isLoadingSourceStreams} subs=${st.subtitleTracks.size} audio=${st.audioTracks.size}")
        }
    }
    LaunchedEffect(playerState.isPlaying) {
        if (playerState.isPlaying && paused) {          // resumed from elsewhere (a media session)
            behindMs += (System.currentTimeMillis() - pausedAt).coerceAtLeast(0L)
            paused = false
        } else if (!playerState.isPlaying && !paused && playerViewModel.exoPlayer?.playWhenReady == false) {
            paused = true                                // paused from elsewhere (a keyboard / media key)
            pausedAt = System.currentTimeMillis()
        }
    }
    LaunchedEffect(hasError) {
        if (hasError && resumedFromBehindAt > 0L && SystemClock.elapsedRealtime() - resumedFromBehindAt < 10_000L) {
            // Resuming fell out of the live window: start the stream again at live.
            resumedFromBehindAt = 0L
            behindMs = 0L
            controller.onEvent(PlayerEvent.OnRetry, showPlaybackControls = false)
        }
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            val code = native.keyCode
            if (native.action == AndroidKeyEvent.ACTION_UP) return@onPreviewKeyEvent swallowUp.remove(code)
            if (native.action != AndroidKeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            if (native.repeatCount > 0) return@onPreviewKeyEvent code in swallowUp
            interaction++
            fun consume(): Boolean {
                swallowUp.add(code)
                return true
            }
            fun pass(): Boolean {
                lastPassedKeyAt[0] = SystemClock.uptimeMillis()
                return false
            }
            if (overlayOpen) return@onPreviewKeyEvent pass()      // the player's picker handles its keys
            when (code) {
                AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_PAGE_UP ->
                    return@onPreviewKeyEvent if (zap(-1)) consume() else pass()
                AndroidKeyEvent.KEYCODE_CHANNEL_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN ->
                    return@onPreviewKeyEvent if (zap(1)) consume() else pass()
                AndroidKeyEvent.KEYCODE_LAST_CHANNEL ->
                    return@onPreviewKeyEvent if (lastChannel()) consume() else pass()
                AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
                AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> if (!hasError && !listOpen) {
                    when {
                        code == AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> resume()
                        code == AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> pause()
                        paused -> resume()
                        else -> pause()
                    }
                    showHud(HudButton.PAUSE)
                    return@onPreviewKeyEvent consume()
                }
            }
            if (listOpen) {
                return@onPreviewKeyEvent when (code) {
                    AndroidKeyEvent.KEYCODE_BACK -> {
                        closeList()
                        consume()
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                        swallowUp.add(code)                      // the list closes on this press: keep its release
                        false
                    }
                    else -> false
                }
            }
            if (hasError) {
                return@onPreviewKeyEvent if (code == AndroidKeyEvent.KEYCODE_BACK && isChannel) {
                    backFromHidden()
                    consume()
                } else pass()
            }
            if (panelOpen) {
                // Back closes one layer at a time: panel -> bar -> video
                return@onPreviewKeyEvent when (code) {
                    AndroidKeyEvent.KEYCODE_BACK -> {
                        closePanel()
                        consume()
                    }
                    else -> false                                // the panel moves focus inside itself
                }
            }
            if (hudShown) {
                return@onPreviewKeyEvent when (code) {
                    AndroidKeyEvent.KEYCODE_BACK -> {
                        hideHud()
                        consume()
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN -> consume()  // one row: nothing to move to
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> if (focusKey == HudButton.PAUSE && hudHasFocus) {
                        openList(fromHud = true)                 // ◀ from the leftmost button: the channel list
                        consume()
                    } else false
                    else -> false                                // focus moves / clicks inside the HUD
                }
            }
            when (code) {
                AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                    // OK / ▲ / ▼ only bring up the controls (no pause, no channel change: that's the list or guide)
                    showHud(HudButton.PAUSE)
                    showBanner = false
                    consume()
                }
                AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                    showBanner = false
                    openList(fromHud = false)
                    consume()
                }
                AndroidKeyEvent.KEYCODE_BACK -> if (isChannel) {
                    backFromHidden()
                    consume()
                } else pass()                                    // a game: the player's own Back
                else -> pass()
            }
        }
    ) {
        CompositionLocalProvider(LocalLiveTvHud provides hudHost) {
            content()
        }
        LiveStallGuard(playerViewModel)
        if (isChannel && !isGame && showBanner && !hudShown && !listOpen) {
            LiveTvSession.channel(id)?.let { ChannelBanner(it) }
        }
        if (hudShown) {
            val channel = LiveTvSession.channel(id)
            val links = remember(playerState.sourceAllStreams, playerState.currentStreamUrl) { liveLinksOf(playerState) }
            val behindNow = behindMs + if (paused) (now - pausedAt).coerceAtLeast(0L) else 0L
            val behindMin = behindNow / 60_000L
            val topLine = listOfNotNull(
                when {
                    links.links.isNotEmpty() && links.currentIndex >= 0 -> es("Link ${links.currentIndex + 1} of ${links.links.size}", "Enlace ${links.currentIndex + 1} de ${links.links.size}")
                    links.links.size > 1 -> es("${links.links.size} links", "${links.links.size} enlaces")
                    links.links.size == 1 -> es("1 link", "1 enlace")
                    else -> null
                },
                qualityLabel(playerViewModel.exoPlayer?.videoSize?.height?.takeIf { it > 0 } ?: controller.currentVideoHeight),
                audioLabel(playerState)?.takeIf { it != "Default" && it != "Unknown" }
            ).joinToString(" · ")
            val showOnNow = channel?.programs?.firstOrNull { it.startMs <= now && now < it.endMs }
            val followingShow = remember(showTick, id, showOnNow?.title) {
                showOnNow != null && LiveTvStore.followsShow(id, showOnNow.title)
            }
            val g = game
            val followedTeams = remember(sportsTick, g?.id) { if (isGame) SportsStore.teams() else emptySet() }
            val followedAbbr = g?.let { gm -> listOfNotNull(gm.away, gm.home).firstOrNull { gm.teamKey(it) in followedTeams }?.abbr }
            val gameAlertOn = remember(sportsTick, g?.id, g?.state) {
                g != null && (if (g.isUpcoming) g.id in SportsStore.reminders() else g.id in SportsStore.closeAlerts())
            }
            LiveTvPlayerHud(
                model = LiveHudModel(
                    channel = channel,
                    now = now,
                    topLine = topLine,
                    paused = paused,
                    behindText = when {
                        paused && behindMin >= 1 -> es("Paused · $behindMin min behind live", "En pausa · $behindMin min atrás")
                        paused -> es("Paused", "En pausa")
                        behindMin >= 1 -> es("$behindMin min behind live", "$behindMin min atrás del vivo")
                        else -> null
                    },
                    showBackToLive = paused || behindMs >= 30_000L,
                    subtitleText = if (hasSubtitleTracks(playerState)) subtitleLabel(playerState) else null,
                    audioText = audioLabel(playerState),
                    // a game: the star shows filled for a followed team, like a favorite channel
                    isFavorite = if (isGame) followedAbbr != null else favorite,
                    showTitle = showOnNow?.title,
                    followingShow = followingShow,
                    game = if (isGame) gameHeader(g, gameDetail, playerState.title) else null,
                    favLabel = when {
                        !isGame -> if (favorite) es("Favorited", "En favoritos") else es("Favorite", "Favorito")
                        followedAbbr != null -> es("Following $followedAbbr", "Siguiendo a $followedAbbr")
                        else -> es("Follow team", "Seguir equipo")
                    },
                    remindLabel = when {
                        !isGame -> if (followingShow) es("Reminding: new eps ✓", "Avisando: nuevos ✓") else es("Remind: new eps", "Avisar: nuevos")
                        g?.isUpcoming == true -> if (gameAlertOn) es("Reminder set ✓", "Aviso puesto ✓") else es("Remind at start", "Avisar al empezar")
                        else -> if (gameAlertOn) es("Alert if close ✓", "Aviso si está reñido ✓") else es("Alert if close", "Avisar si está reñido")
                    },
                    remindOn = if (isGame) gameAlertOn else followingShow,
                ),
                actions = LiveHudActions(
                    onPlayPause = { if (paused) resume() else pause() },
                    onBackToLive = { backToLive() },
                    onChannels = { openList(fromHud = true) },
                    onGuide = { if (isGame) openPanel(PANEL_INFO, HudButton.GUIDE) else goToGuide() },
                    onSubtitles = {
                        focusKey = HudButton.SUBS
                        controller.onEvent(PlayerEvent.OnShowSubtitleOverlay, showPlaybackControls = false)
                    },
                    onAudio = {
                        focusKey = HudButton.AUDIO
                        controller.onEvent(PlayerEvent.OnShowAudioOverlay, showPlaybackControls = false)
                    },
                    onSwitchLink = {
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        val stale = linksRequested && nowMs - linksAt > 90_000L &&
                            !controller._uiState.value.isLoadingSourceStreams
                        if (!linksRequested || stale) {
                            linksRequested = true
                            linksAt = nowMs
                            controller.loadSourceStreams(forceRefresh = stale)
                        }
                        openPanel(PANEL_LINKS, HudButton.SWITCH)
                    },
                    onFollowShow = {
                        val p = showOnNow
                        if (isGame) {
                            val gm = game
                            when {
                                gm == null -> toast(es("No score info for this game right now", "No hay marcador de este partido ahora"))
                                gm.isUpcoming -> {
                                    val on = SportsStore.toggleReminder(gm.id)
                                    toast(if (on) es("We'll remind you 5 min before", "Te avisaremos 5 min antes") else es("Reminder removed", "Aviso quitado"))
                                }
                                else -> {
                                    val on = SportsStore.toggleCloseAlert(gm.id)
                                    toast(if (on) es("We'll tell you if it gets close", "Te avisaremos si se pone reñido") else es("Close-game alert off", "Aviso apagado"))
                                }
                            }
                            sportsTick++
                        } else if (p == null) {
                            toast(es("No show info for this channel right now", "No hay información de este canal ahora"))
                        } else {
                            val on = LiveTvStore.toggleFollowShow(id, channel?.name ?: "", channel?.num ?: 0, p.title, p.startMs)
                            showTick++
                            NewEpisodesOnTv.announce(context, scope, on, p.title)
                        }
                    },
                    onFavorite = fav@{
                        if (isGame) {
                            val gm = game
                            if (gm == null || listOfNotNull(gm.away, gm.home).isEmpty()) {
                                toast(es("No teams to follow in this event", "No hay equipos para seguir"))
                            } else {
                                openPanel(PANEL_FOLLOW, HudButton.FAV)
                            }
                            return@fav
                        }
                        favorite = LiveTvStore.toggleFavorite(id)
                        toast(if (favorite) es("★ ${channel?.name ?: "Channel"} added to favorites", "★ ${channel?.name ?: "Canal"} agregado a favoritos") else es("${channel?.name ?: "Channel"} removed from favorites", "${channel?.name ?: "Canal"} quitado de favoritos"))
                    },
                ),
                requesters = requesters,
                onButtonFocused = { focusKey = it },
                modifier = Modifier.onFocusChanged { hudHasFocus = it.hasFocus }.focusGroup()
            )
        }
        if (panelOpen) {
            when (panel) {
                PANEL_LINKS -> {
                    val rows = remember(playerState.sourceAllStreams, playerState.currentStreamUrl, playerState.deadSourceStreamUrls) {
                        linkPanelRows(playerState)
                    }
                    LiveLinkPanel(rows, loading = playerState.isLoadingSourceStreams, onPick = { pickLink(it) },
                        onInteraction = { interaction++ })
                }
                PANEL_INFO -> LiveGameInfoPanel(game, gameDetail, onInteraction = { interaction++ })
                PANEL_FOLLOW -> game?.let { gm ->
                    val followed = remember(sportsTick) { SportsStore.teams() }
                    LiveFollowPanel(gm, followed, onToggle = { key, name ->
                        val on = SportsStore.toggle(key)
                        sportsTick++
                        toast(if (on) es("★ Following $name", "★ Siguiendo a $name") else es("Stopped following $name", "Dejaste de seguir a $name"))
                    }, onInteraction = { interaction++ })
                }
            }
        }
        if (listOpen && !overlayOpen && isGame) {
            LiveGamesListPanel(
                games = liveGames,
                currentStreamId = id,
                onPick = { gm ->
                    if (gm.streamId.equals(id, true)) closeList() else navController.tuneLiveGame(gm)
                },
                onClose = { closeList() },
                onInteraction = { interaction++ }
            )
        } else if (listOpen && !overlayOpen) {
            LiveChannelListPanel(
                currentId = id,
                onTune = { ch, list ->
                    if (ch.id == id) {
                        closeList()
                    } else {
                        LiveTvSession.start(list, ch)               // surf this category from now on
                        LiveTvSession.backZapAvailable = true
                        navController.tuneLiveChannel(ch, replacePlayback = true)
                    }
                },
                onClose = { closeList() },
                onInteraction = { interaction++ }
            )
        }
    }
}

@Composable
private fun ChannelBanner(channel: LiveChannel) {
    val now = System.currentTimeMillis()
    val cur = channel.nowProgram(now)
    val next = channel.upNext(now, 1).firstOrNull()
    Box(Modifier.fillMaxSize().padding(start = 48.dp, bottom = 48.dp), contentAlignment = Alignment.BottomStart) {
        Row(
            Modifier.widthIn(max = 760.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xE6101116)).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (channel.logo != null) {
                AsyncImage(model = channel.logo, contentDescription = channel.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.width(110.dp).height(44.dp))
                Spacer(Modifier.width(16.dp))
            }
            Column {
                Text("${channel.num}  ·  ${channel.name}", color = Color(0xFFB4B7C3), fontSize = 15.sp)
                if (cur != null) {
                    val left = ((cur.endMs - now) / 60_000L).coerceAtLeast(0)
                    Text(cur.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text((if (cur.hasNoTimes(channel)) es("Live channel", "Canal en vivo") else es("$left min left", "faltan $left min")) + (next?.takeUnless { cur.hasNoTimes(channel) }?.let { es(" · Next: ", " · Después: ") + it.title } ?: ""),
                        color = Color(0xFFC8CBD6), fontSize = 15.sp, maxLines = 1)
                } else {
                    Text(channel.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private const val PANEL_LINKS = "links"
private const val PANEL_INFO = "info"
private const val PANEL_FOLLOW = "follow"
