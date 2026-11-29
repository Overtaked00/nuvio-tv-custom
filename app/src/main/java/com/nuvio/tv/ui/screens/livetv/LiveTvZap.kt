package com.nuvio.tv.ui.screens.livetv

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
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection
import com.nuvio.tv.ui.screens.player.currentSourceRequestKey
import com.nuvio.tv.ui.screens.player.loadSourceStreams
import com.nuvio.tv.ui.screens.player.onEvent
import com.nuvio.tv.ui.screens.player.switchToSourceStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tune to [channel] the way the guide does: its stream page (auto-plays iGuani Live's best link). */
fun NavHostController.tuneLiveChannel(channel: LiveChannel, replacePlayback: Boolean) {
    LiveTvSession.currentId?.let { if (it != channel.id) LiveTvSession.lastId = it }
    LiveTvSession.currentId = channel.id
    LiveTvSession.bannerFor = channel.id
    LiveTvStore.recordWatch(channel.id)
    val route = Screen.Stream.createRoute(videoId = channel.id, contentType = "tv", title = channel.name, poster = channel.logo)
    if (replacePlayback) {
        navigate(route) { popUpTo(Screen.Stream.route) { inclusive = true } }
    } else {
        navigate(route)
    }
}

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
    if (!LiveTvSession.isLiveChannel(videoId)) {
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
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var linksRequested by remember(id) { mutableStateOf(false) }
    val requesters = remember { HudButton.ALL.associateWith { FocusRequester() } }
    val swallowUp = remember { HashSet<Int>() }
    val lastPassedKeyAt = remember { longArrayOf(0L) }

    val overlayOpen = playerState.showAudioOverlay || playerState.showSubtitleOverlay ||
        playerState.showSubtitleStylePanel || playerState.showSubtitleDelayOverlay || playerState.showSubtitleTimingDialog ||
        playerState.showSourcesPanel || playerState.showSpeedDialog || playerState.showStreamInfoOverlay ||
        playerState.showEpisodesPanel || playerState.showChaptersPanel || playerState.showPartyPanel || playerState.showReportPanel
    val hasError = playerState.error != null
    val hudShown = hudVisible && !overlayOpen && !listOpen && !hasError

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun showHud(focus: String) {
        focusKey = focus
        hudVisible = true
        interaction++
    }
    fun hideHud() {
        hudVisible = false
        hudHost.refocusPlayer++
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
        val next = LiveTvSession.neighbour(id, delta)
        if (next == null || next.id == id) return false
        LiveTvSession.backZapAvailable = false          // Back-to-last-channel follows a pick from the list only
        navController.tuneLiveChannel(next, replacePlayback = true)
        return true
    }
    fun lastChannel(): Boolean {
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
    fun switchLink() {
        scope.launch {
            controller.loadSourceStreams(forceRefresh = false)
            var waited = 0L
            while (waited < 20_000L) {
                val ready = controller.sourceStreamsCacheRequestKey == controller.currentSourceRequestKey() &&
                    (controller.sourceStreamsFetchCompleted || liveLinksOf(controller._uiState.value).links.size > 1)
                if (ready) break
                if (waited == 0L) toast("Finding another link…")
                delay(300)
                waited += 300
            }
            val links = liveLinksOf(controller._uiState.value)
            val n = links.links.size
            if (n == 0 || (n == 1 && links.currentIndex == 0)) {
                toast("No other link for this channel right now")
                return@launch
            }
            val start = links.currentIndex
            val order = (1..n).map { (start + it).mod(n) }.filter { it != start }
            val dead = controller.deadSourceStreamUrls
            val pick = order.firstOrNull { i -> SourceFailoverSelection.failoverKey(links.links[i])?.let { it !in dead } ?: true }
                ?: order.first()
            toast("Switching to link ${pick + 1} of $n")
            paused = false
            behindMs = 0L
            hideHud()
            controller.switchToSourceStream(links.links[pick])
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
    LaunchedEffect(hudShown, hudHasFocus, focusKey) {
        if (!hudShown) {
            hudHasFocus = false
            return@LaunchedEffect
        }
        if (hudHasFocus) return@LaunchedEffect
        withFrameNanos { }
        repeat(8) { attempt ->
            val key = if (attempt >= 3) HudButton.PAUSE else focusKey
            runCatching { requesters.getValue(key).requestFocus() }
            delay(120)
            if (hudHasFocus) return@LaunchedEffect
        }
    }
    LaunchedEffect(hudShown, interaction, paused) {
        if (!hudShown || paused) return@LaunchedEffect
        delay(6_000)
        hideHud()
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
                return@onPreviewKeyEvent if (code == AndroidKeyEvent.KEYCODE_BACK) {
                    backFromHidden()
                    consume()
                } else pass()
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
                AndroidKeyEvent.KEYCODE_BACK -> {
                    backFromHidden()
                    consume()
                }
                else -> pass()
            }
        }
    ) {
        CompositionLocalProvider(LocalLiveTvHud provides hudHost) {
            content()
        }
        if (showBanner && !hudShown && !listOpen) {
            LiveTvSession.channel(id)?.let { ChannelBanner(it) }
        }
        if (hudShown) {
            val channel = LiveTvSession.channel(id)
            val links = remember(playerState.sourceAllStreams, playerState.currentStreamUrl) { liveLinksOf(playerState) }
            val behindNow = behindMs + if (paused) (now - pausedAt).coerceAtLeast(0L) else 0L
            val behindMin = behindNow / 60_000L
            val topLine = listOfNotNull(
                when {
                    links.links.isNotEmpty() && links.currentIndex >= 0 -> "Link ${links.currentIndex + 1} of ${links.links.size}"
                    links.links.size > 1 -> "${links.links.size} links"
                    links.links.size == 1 -> "1 link"
                    else -> null
                },
                qualityLabel(playerViewModel.exoPlayer?.videoSize?.height?.takeIf { it > 0 } ?: controller.currentVideoHeight),
                audioLabel(playerState)?.takeIf { it != "Default" && it != "Unknown" }
            ).joinToString(" · ")
            LiveTvPlayerHud(
                model = LiveHudModel(
                    channel = channel,
                    now = now,
                    topLine = topLine,
                    paused = paused,
                    behindText = when {
                        paused && behindMin >= 1 -> "Paused · $behindMin min behind live"
                        paused -> "Paused"
                        behindMin >= 1 -> "$behindMin min behind live"
                        else -> null
                    },
                    showBackToLive = paused || behindMs >= 30_000L,
                    subtitleText = if (hasSubtitleTracks(playerState)) subtitleLabel(playerState) else null,
                    audioText = audioLabel(playerState),
                    isFavorite = favorite,
                ),
                actions = LiveHudActions(
                    onPlayPause = { if (paused) resume() else pause() },
                    onBackToLive = { backToLive() },
                    onChannels = { openList(fromHud = true) },
                    onGuide = { goToGuide() },
                    onSubtitles = {
                        focusKey = HudButton.SUBS
                        controller.onEvent(PlayerEvent.OnShowSubtitleOverlay, showPlaybackControls = false)
                    },
                    onAudio = {
                        focusKey = HudButton.AUDIO
                        controller.onEvent(PlayerEvent.OnShowAudioOverlay, showPlaybackControls = false)
                    },
                    onSwitchLink = { switchLink() },
                    onFavorite = {
                        favorite = LiveTvStore.toggleFavorite(id)
                        toast(if (favorite) "★ ${channel?.name ?: "Channel"} added to favorites" else "${channel?.name ?: "Channel"} removed from favorites")
                    },
                ),
                requesters = requesters,
                onButtonFocused = { focusKey = it },
                modifier = Modifier.onFocusChanged { hudHasFocus = it.hasFocus }.focusGroup()
            )
        }
        if (listOpen && !overlayOpen) {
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
                    Text("$left min left" + (next?.let { " · Next: ${it.title}" } ?: ""),
                        color = Color(0xFFC8CBD6), fontSize = 15.sp, maxLines = 1)
                } else {
                    Text(channel.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
