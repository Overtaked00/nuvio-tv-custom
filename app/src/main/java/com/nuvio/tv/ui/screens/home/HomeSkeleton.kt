package com.nuvio.tv.ui.screens.home

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.v2.components.sidebarPageContent

/**
 * Home's outline while the first rows load (e.g. right after picking a profile): a hero-sized block, a title bar
 * and two rows of four tiles, all under ONE shared alpha pulse read in the draw layer (no recomposition per frame,
 * no per-tile shimmer) — the same cheap pulse as the Live TV / Sports placeholders.
 */
@Composable
internal fun HomeSkeleton(modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "homeSkeleton")
    val alpha by pulse.animateFloat(
        0.35f, 0.7f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "homeSkeletonAlpha"
    )
    val block = Color(0xFF22242C)
    val tile = Color(0xFF1C1E26)
    Column(
        modifier
            .fillMaxSize()
            .sidebarPageContent()
            .padding(start = 40.dp, end = 40.dp, top = 28.dp)
            .graphicsLayer { this.alpha = alpha }
    ) {
        Box(
            Modifier.fillMaxWidth().height(210.dp)
                .clip(RoundedCornerShape(18.dp)).background(block)
        )
        Spacer(Modifier.height(22.dp))
        Box(Modifier.width(180.dp).height(16.dp).clip(RoundedCornerShape(8.dp)).background(block))
        Spacer(Modifier.height(14.dp))
        repeat(2) { r ->
            if (r > 0) Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) {
                    Box(
                        Modifier.weight(1f).height(96.dp)
                            .clip(RoundedCornerShape(12.dp)).background(tile)
                    )
                }
            }
        }
    }
}
