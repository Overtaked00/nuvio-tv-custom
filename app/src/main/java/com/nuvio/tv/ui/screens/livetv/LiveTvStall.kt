package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.es
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.core.player.LiveLinkRecord
import com.nuvio.tv.core.player.LiveLinkSpeed
import com.nuvio.tv.core.player.LiveLinkWatch
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection
import com.nuvio.tv.ui.screens.player.currentSourceRequestKey
import com.nuvio.tv.ui.screens.player.loadSourceStreams
import com.nuvio.tv.ui.screens.player.switchToSourceStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "LiveTvStall"

/**
 * Plays the next link of this channel / game from the player's source list (loading the list first if needed),
 * skipping links that already failed. Returns false when there is no other link.
 */
internal suspend fun switchToNextLiveLink(controller: PlayerRuntimeController, toast: (String) -> Unit): Boolean {
    // Not the background prefill's list (it leaves the plugin out): this load includes iGuani Live. Its job starts
    // asynchronously, so wait on the job itself, not on the previous load's "completed" flag.
    controller.loadSourceStreams(forceRefresh = false)
    delay(150)
    var waited = 0L
    while (waited < 25_000L) {
        val loading = controller.sourceStreamsJob?.isActive == true || controller._uiState.value.isLoadingSourceStreams
        val ready = controller.sourceStreamsCacheRequestKey == controller.currentSourceRequestKey() &&
            (!loading || liveLinksOf(controller._uiState.value).links.size > 1)
        if (ready) break
        if (waited == 0L) toast(es("Finding another link…", "Buscando otro enlace…"))
        delay(300)
        waited += 300
    }
    val state = controller._uiState.value
    val links = liveLinksOf(state)
    val n = links.links.size
    Log.i(TAG, "switch: links=$n of ${state.sourceAllStreams.size} current=${links.currentIndex} " +
        "key=${controller.currentSourceRequestKey()} listKey=${controller.sourceStreamsCacheRequestKey} " +
        "done=${controller.sourceStreamsFetchCompleted}")
    if (n == 0 || (n == 1 && links.currentIndex == 0)) return false
    val start = links.currentIndex
    val order = (1..n).map { (start + it).mod(n) }.filter { it != start }
    val dead = controller.deadSourceStreamUrls
    val channelId = controller.currentVideoId
    fun alive(i: Int) = SourceFailoverSelection.failoverKey(links.links[i])?.let { it !in dead } ?: true
    // Same rule as the tune: the best language group first (English / RECOMMENDED, then no language word, then
    // another language); within it links measured smooth on this TV (ratio < 0.8) first, the highest quality of those
    // (1080p > 720p > SD/unknown), then the faster; then the other not-slow links (higher quality first, list
    // order); links that stalled here in the last 30 min (LiveLinkSpeed.markSlow) only when nothing else is left.
    fun lang(i: Int) = LiveLinkSpeed.languageRank(links.links[i])
    fun ratio(i: Int) = LiveLinkSpeed.ratioOf(links.links[i].getStreamUrl())
    fun smooth(i: Int) = ratio(i)?.let { it < LiveLinkSpeed.KEEPS_UP } == true
    // iGuani (build 57): manual-only links ("Channel feed · may show another event") are never switched to; the
    // plugin's ✅ RECOMMENDED goes first unless measured slow or stalled here; then ✅ links before unmarked before
    // 🟡/⏳/❔ ones (LiveLinkSpeed.tier), and only inside a tier the language / smooth / quality rule.
    fun manual(i: Int) = LiveLinkSpeed.isManualOnly(links.links[i])
    fun tier(i: Int): Int {
        val t = LiveLinkSpeed.tier(links.links[i])
        return if (t == LiveLinkSpeed.TIER_RECOMMENDED && LiveLinkSpeed.isKnownBad(channelId, links.links[i])) LiveLinkSpeed.TIER_CHECKED else t
    }
    fun ok(i: Int) = !manual(i) && alive(i) && !LiveLinkSpeed.isSlow(channelId, links.links[i].getStreamUrl())
    val rank = compareBy<Int>({ tier(it) }, { lang(it) }, { LiveLinkSpeed.recordRank(links.links[it]) }, { if (smooth(it)) 0 else 1 }, { -LiveLinkSpeed.quality(links.links[it]) },
        { if (smooth(it)) ratio(it) ?: 0.0 else 0.0 })
    val pick = order.filter { ok(it) }.sortedWith(rank).firstOrNull()
        ?: order.filter { !manual(it) && alive(it) }.sortedWith(compareBy<Int>({ tier(it) }, { lang(it) })).firstOrNull()
        ?: run {
            toast(es("No other link for this game right now", "No hay otro enlace para este partido ahora"))
            return false
        }
    val note = LiveLinkSpeed.note(links.links[pick].getStreamUrl())
    toast(es("Switching to link ${pick + 1} of $n", "Cambiando al enlace ${pick + 1} de $n") + (note?.let { " · $it" } ?: ""))
    controller.switchToSourceStream(links.links[pick])
    return true
}

/** Rebuffer watchdog limits (measured on a Fire TV: a TLC link loading 3-s segments in 1.2-1.5x real time). */
private const val STALL_WINDOW_MS = 90_000L
private const val STALLS_TO_SWITCH = 3
private const val LONG_STALL_MS = 8_000L
private const val MAX_STALL_SWITCHES = 4

/**
 * Live games and channels only. After the stream first plays, a link that can't keep up — three rebuffers within
 * 90 s, or one stall over 8 s — is remembered as slow on this channel for 30 min and playback moves to the next link
 * ("Switched to a smoother link"), at most 4 times per tune. A link that fails outright moves on too (up to 4 times).
 */
@Composable
internal fun LiveStallGuard(playerViewModel: PlayerViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by playerViewModel.uiState.collectAsState()
    val stalls = remember { ArrayDeque<Long>() }
    val played = remember { booleanArrayOf(false) }
    val stallSwitches = remember { intArrayOf(0) }
    val errorSwitches = remember { intArrayOf(0) }
    val switching = remember { booleanArrayOf(false) }
    LaunchedEffect(state.isPlaying) { if (state.isPlaying) played[0] = true }
    // How each link really plays, for the next game (LiveLinkRecord)
    val watch = remember { LiveLinkWatch(LiveLinkRecord::mark) { key, minutes, freezes, height -> LiveLinkRecord.watched(key, minutes, freezes, height) } }
    LaunchedEffect(Unit) {
        LiveLinkRecord.refreshShared()
        while (true) {
            delay(1_000L)
            val s = playerViewModel.uiState.value
            val exo = playerViewModel.exoPlayer
            val wanted = exo?.playWhenReady == true && s.error == null
            watch.tick(
                nowMs = SystemClock.elapsedRealtime(), game = s.currentVideoId,
                link = LiveLinkRecord.keyOfUrl(s.currentStreamUrl)
                    ?: s.sourceAllStreams.firstOrNull { it.getStreamUrl() == s.currentStreamUrl }?.let(LiveLinkRecord::keyOf),
                playing = wanted && s.isPlaying, buffering = wanted && s.isBuffering, height = exo?.videoSize?.height ?: 0,
            )
        }
    }
    DisposableEffect(Unit) { onDispose { watch.stop() } }
    LaunchedEffect(state.currentStreamUrl) {
        stalls.clear()
        played[0] = false
    }
    // a new channel / game is a new tune: its own switch budget
    LaunchedEffect(state.currentVideoId) {
        stallSwitches[0] = 0
        errorSwitches[0] = 0
    }
    // A link that fails outright (dead, 404, 416, blocked…) on a live game/channel: go to the next link by itself
    // instead of stopping on an error screen — up to 4 times per screen, then the error shows as usual.
    LaunchedEffect(state.error) {
        if (state.error == null || errorSwitches[0] >= 4) return@LaunchedEffect
        errorSwitches[0]++
        Log.i(TAG, "link failed (${state.error}): trying the next link (#${errorSwitches[0]})")
        val ok = switchToNextLiveLink(playerViewModel.controller) {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
        }
        if (!ok) Log.i(TAG, "no other link to try")
    }
    fun switchForStalls(reason: String) {
        if (switching[0] || stallSwitches[0] >= MAX_STALL_SWITCHES) return
        stallSwitches[0]++
        switching[0] = true
        val controller = playerViewModel.controller
        LiveLinkSpeed.markSlow(controller.currentVideoId, state.currentStreamUrl)
        Log.i(TAG, "$reason: moving to the next link (#${stallSwitches[0]})")
        stalls.clear()
        scope.launch {
            try {
                // quiet while it looks; one toast once it switched
                if (switchToNextLiveLink(controller) { }) {
                    Toast.makeText(context, es("Switched to a smoother link", "Cambiamos a un enlace más fluido"), Toast.LENGTH_SHORT).show()
                }
            } finally {
                switching[0] = false
            }
        }
    }
    LaunchedEffect(state.isBuffering) {
        if (!state.isBuffering || !played[0] || state.error != null) return@LaunchedEffect
        val exo = playerViewModel.exoPlayer ?: return@LaunchedEffect
        if (!exo.playWhenReady) return@LaunchedEffect                 // paused by the viewer, not a stall
        val now = SystemClock.elapsedRealtime()
        stalls.addLast(now)
        while (stalls.isNotEmpty() && now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
        Log.i(TAG, "rebuffer #${stalls.size} in the last 90 s")
        if (stalls.size >= STALLS_TO_SWITCH) {
            switchForStalls("${stalls.size} rebuffers in 90 s")
            return@LaunchedEffect
        }
        // one long stall: still buffering after 8 s (this effect is cancelled as soon as it plays again)
        delay(LONG_STALL_MS)
        if (playerViewModel.uiState.value.isBuffering && exo.playWhenReady) switchForStalls("stalled over 8 s")
    }
}
