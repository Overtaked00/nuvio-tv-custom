package com.nuvio.tv.ui.screens.livetv

import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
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
        if (waited == 0L) toast("Finding another link…")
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
    val pick = order.firstOrNull { i -> SourceFailoverSelection.failoverKey(links.links[i])?.let { it !in dead } ?: true }
        ?: order.first()
    toast("Switching to link ${pick + 1} of $n")
    controller.switchToSourceStream(links.links[pick])
    return true
}

/**
 * Live games and channels only: counts rebuffers once the stream has played. Three within a minute on a stream with
 * several qualities caps the picture one step lower; on a single-quality stream it moves to the next link (twice at
 * most per screen).
 */
@Composable
internal fun LiveStallGuard(playerViewModel: PlayerViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by playerViewModel.uiState.collectAsState()
    val stalls = remember { ArrayDeque<Long>() }
    val played = remember { booleanArrayOf(false) }
    val autoSwitches = remember { intArrayOf(0) }
    LaunchedEffect(state.isPlaying) { if (state.isPlaying) played[0] = true }
    LaunchedEffect(state.currentStreamUrl) {
        stalls.clear()
        played[0] = false
    }
    // A link that fails outright (dead, 404, 416, blocked…) on a live game/channel: go to the next link by itself
    // instead of stopping on an error screen — up to 4 times per screen, then the error shows as usual.
    val errorSwitches = remember { intArrayOf(0) }
    LaunchedEffect(state.error) {
        if (state.error == null || errorSwitches[0] >= 4) return@LaunchedEffect
        errorSwitches[0]++
        Log.i(TAG, "link failed (${state.error}): trying the next link (#${errorSwitches[0]})")
        val ok = switchToNextLiveLink(playerViewModel.controller) {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
        }
        if (!ok) Log.i(TAG, "no other link to try")
    }
    LaunchedEffect(state.isBuffering) {
        if (!state.isBuffering || !played[0] || state.error != null) return@LaunchedEffect
        val exo = playerViewModel.exoPlayer ?: return@LaunchedEffect
        if (!exo.playWhenReady) return@LaunchedEffect                 // paused by the viewer, not a stall
        val now = SystemClock.elapsedRealtime()
        stalls.addLast(now)
        while (stalls.isNotEmpty() && now - stalls.first() > 60_000L) stalls.removeFirst()
        Log.i(TAG, "rebuffer #${stalls.size} in the last minute")
        if (stalls.size < 3) return@LaunchedEffect
        stalls.clear()
        val heights = exo.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it).height } }
            .filter { it > 0 }
            .distinct()
            .sorted()
        val current = exo.videoSize.height.takeIf { it > 0 } ?: heights.lastOrNull() ?: 0
        val lower = heights.lastOrNull { it < current }
        if (lower != null) {
            Log.i(TAG, "capping video at ${lower}p (was ${current}p, variants=$heights)")
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE, lower)
                .build()
            Toast.makeText(context, "Lowering the picture to ${lower}p to keep it smooth", Toast.LENGTH_SHORT).show()
        } else if (autoSwitches[0] < 2) {
            autoSwitches[0]++
            Log.i(TAG, "single quality (${heights}) keeps stalling: trying the next link")
            scope.launch {
                switchToNextLiveLink(playerViewModel.controller) {
                    Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
