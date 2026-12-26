package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.inAppLanguage
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * Full-screen "tuning in" view shown while a Live TV channel's stream is being found and started,
 * instead of the generic stream-picker loading screen (which blew the channel logo up as a backdrop).
 */
@Composable
fun LiveTvTuningScreen(
    channelId: String?,
    modifier: Modifier = Modifier,
    /** For a live game (no guide channel): its title, card picture and league, from the stream page / player. */
    gameTitle: String? = null,
    gameImage: String? = null,
    gameLeague: String? = null,
) {
    val channel = LiveTvSession.channel(channelId)
    if (channel == null && LiveTvSession.isLiveId(channelId)) {
        LiveGameTuning(channelId, gameTitle, gameImage, gameLeague, modifier)
        return
    }
    val now = remember { System.currentTimeMillis() }
    val program = channel?.nowProgram(now)
    var step by remember(channelId) { mutableIntStateOf(0) }
    LaunchedEffect(channelId) {
        while (step < STEPS.size - 1) { delay(2_500); step++ }
    }
    val sweep = rememberInfiniteTransition(label = "tune")
    val x by sweep.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "x")

    Box(modifier.fillMaxSize().background(Color(0xFF09090C)), contentAlignment = Alignment.Center) {
        // soft ambient picture of what's on, if we have one
        program?.ownImage(channel)?.let {   // not the channel logo blown up
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(50.dp).alpha(0.35f))
        }
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x66090A0E), Color(0xF2090A0E)))))

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (channel?.logo != null) {
                AsyncImage(model = channel.logo, contentDescription = channel.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.height(72.dp).width(220.dp))
                Spacer(Modifier.height(18.dp))
            }
            Text(
                text = channel?.let { "${it.num}  ·  ${it.name}" } ?: es("Live TV", "En vivo"),
                color = Color(0xFFB4B7C3), fontSize = 16.sp
            )
            if (program != null) {
                Text(program.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp).width(640.dp))
            }
            Spacer(Modifier.height(28.dp))
            // indeterminate bar
            Box(Modifier.width(280.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(
                    Modifier.fillMaxHeight().width(90.dp)
                        .offset(x = (280 + 90).dp * x - 90.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF3DDC84))
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(STEPS[step].inAppLanguage(), color = Color(0xFFC8CBD6), fontSize = 14.sp)
        }
    }
}

private val STEPS = listOf(
    "Tuning in…",
    "Checking the best link…",
    "Starting the picture…",
    "Trying a backup link…",
    "Almost there…",
)

/** The same tuning-in view for a single live game: its card picture (small, not blown up), LIVE + title, league. */
@Composable
private fun LiveGameTuning(id: String?, title: String?, image: String?, league: String?, modifier: Modifier) {
    var step by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id) {
        while (step < STEPS.size - 1) { delay(2_500); step++ }
    }
    val sweep = rememberInfiniteTransition(label = "tuneGame")
    val x by sweep.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "xg")
    Box(modifier.fillMaxSize().background(Color(0xFF09090C)), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF1A1C24), Color(0xFF09090C)))))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (!image.isNullOrBlank()) {
                AsyncImage(
                    model = image, contentDescription = title, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(320.dp).height(180.dp).clip(RoundedCornerShape(16.dp))
                )
                Spacer(Modifier.height(20.dp))
            }
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFE6282F)).padding(horizontal = 10.dp, vertical = 3.dp)
            ) { Text(es("● LIVE", "● EN VIVO"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            Text(
                title?.takeIf { it.isNotBlank() } ?: es("Live game", "Partido en vivo"),
                color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp).width(720.dp)
            )
            if (!league.isNullOrBlank()) {
                Text(league, color = Color(0xFFB4B7C3), fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.height(26.dp))
            Box(Modifier.width(280.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(
                    Modifier.fillMaxHeight().width(90.dp)
                        .offset(x = (280 + 90).dp * x - 90.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF3DDC84))
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(STEPS[step].inAppLanguage(), color = Color(0xFFC8CBD6), fontSize = 14.sp)
        }
    }
}
