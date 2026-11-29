package com.nuvio.tv.ui.screens.livetv

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import kotlinx.coroutines.delay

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
 * Wraps the player while a Live TV channel plays: ▲/▼ (with the player's controls hidden) or CH+/CH− go to the
 * previous / next channel in the guide category, Back right after a channel change goes back to the last channel,
 * and a now/next banner shows on each change. Anything else (films, shows, single games) passes straight through.
 */
@Composable
fun LiveTvZapBox(navController: NavHostController, backStackEntry: NavBackStackEntry, content: @Composable () -> Unit) {
    val videoId = backStackEntry.arguments?.getString("videoId")
    if (!LiveTvSession.isLiveChannel(videoId)) {
        content()
        return
    }
    val id = videoId!!
    val playerViewModel: PlayerViewModel = hiltViewModel(backStackEntry)
    val playerState by playerViewModel.uiState.collectAsState()
    var showBanner by remember(id) { mutableStateOf(LiveTvSession.bannerFor == id) }
    LaunchedEffect(id, showBanner) {
        if (showBanner) {
            LiveTvSession.bannerFor = null
            delay(5_000)
            showBanner = false
        }
    }
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (native.action != AndroidKeyEvent.ACTION_DOWN || native.repeatCount > 0) return@onPreviewKeyEvent false
            val controlsHidden = !playerState.showControls
            val delta = when (native.keyCode) {
                AndroidKeyEvent.KEYCODE_CHANNEL_UP, AndroidKeyEvent.KEYCODE_PAGE_UP -> -1
                AndroidKeyEvent.KEYCODE_CHANNEL_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN -> 1
                AndroidKeyEvent.KEYCODE_DPAD_UP -> if (controlsHidden) -1 else 0
                AndroidKeyEvent.KEYCODE_DPAD_DOWN -> if (controlsHidden) 1 else 0
                AndroidKeyEvent.KEYCODE_LAST_CHANNEL -> 99
                AndroidKeyEvent.KEYCODE_BACK -> when {
                    !controlsHidden -> 0                                   // let the player hide its controls first
                    LiveTvSession.backZapAvailable -> 99                  // Back right after a zap = last channel
                    else -> 98                                            // otherwise straight back to the guide
                }
                else -> 0
            }
            when {
                delta == 0 -> false
                delta == 98 -> {
                    // The normal player Back goes to the stream picker, which auto-plays the channel again (a loop).
                    // Live TV has no picker to go back to: return to the guide.
                    LiveTvSession.currentId = null
                    if (!navController.popBackStack(com.nuvio.tv.ui.navigation.Screen.LiveTv.route, inclusive = false)) {
                        navController.popBackStack()
                    }
                    true
                }
                delta == 99 -> {
                    val last = LiveTvSession.channel(LiveTvSession.lastId)
                    if (last == null || last.id == id) {
                        false
                    } else {
                        LiveTvSession.backZapAvailable = false          // a second Back leaves the player as usual
                        navController.tuneLiveChannel(last, replacePlayback = true)
                        true
                    }
                }
                else -> {
                    val next = LiveTvSession.neighbour(id, delta)
                    if (next == null || next.id == id) {
                        false
                    } else {
                        LiveTvSession.backZapAvailable = true
                        navController.tuneLiveChannel(next, replacePlayback = true)
                        true
                    }
                }
            }
        }
    ) {
        content()
        if (showBanner) {
            LiveTvSession.channel(id)?.let { ChannelBanner(it) }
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
