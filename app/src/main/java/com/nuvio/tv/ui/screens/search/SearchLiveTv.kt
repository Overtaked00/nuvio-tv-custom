package com.nuvio.tv.ui.screens.search

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.tv.ui.screens.livetv.LiveChannel
import com.nuvio.tv.ui.screens.livetv.LiveGuide
import com.nuvio.tv.ui.screens.livetv.LiveProgram
import com.nuvio.tv.ui.screens.livetv.LiveTvRepository
import com.nuvio.tv.ui.screens.livetv.LiveTvStore
import com.nuvio.tv.ui.theme.NuvioTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** iGuani search: a programme in the Live TV guide that matches the search, on now or later today. */
data class LiveTvHit(val channel: LiveChannel, val program: LiveProgram, val onNow: Boolean)

private fun norm(s: String) = s.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

/**
 * Guide programmes whose title matches [query] (whole words, so "survivor" finds "Survivor" and "Survivor 49" but
 * not "Survivorman"... unless typed), airing now or later today. One card per channel and title (its next airing),
 * on-now first, then by start time.
 */
internal fun liveTvHits(guide: LiveGuide?, query: String, now: Long): List<LiveTvHit> {
    val q = norm(query)
    if (guide == null || q.length < 2) return emptyList()
    val endOfDay = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
    }.timeInMillis
    val pattern = Regex("(^| )" + Regex.escape(q) + "( |$)")
    val hits = ArrayList<LiveTvHit>()
    for (ch in guide.channels) {
        val seen = HashSet<String>()
        for (p in ch.programs) {
            if (p.endMs <= now || p.startMs > endOfDay) continue
            val title = norm(p.title)
            if (!pattern.containsMatchIn(title)) continue
            if (!seen.add(title)) continue
            hits += LiveTvHit(ch, p, onNow = p.startMs <= now)
        }
    }
    return hits.sortedWith(compareBy<LiveTvHit> { if (it.onNow) 0 else 1 }.thenBy { it.program.startMs }.thenBy { it.channel.num })
        .take(MAX_LIVE_TV_HITS)
}

private const val MAX_LIVE_TV_HITS = 20

/** The guide for search (cached copy first; loaded once if the Live TV page was never opened). */
@Composable
internal fun rememberLiveTvGuide(): LiveGuide? {
    val context = LocalContext.current
    var guide by remember { mutableStateOf(LiveTvRepository.cached) }
    LaunchedEffect(Unit) {
        LiveTvStore.init(context)
        LiveTvRepository.load(context)?.let { guide = it }
    }
    return guide
}

private fun clock(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))

private fun laterText(startMs: Long): String {
    val hour = Calendar.getInstance().apply { timeInMillis = startMs }.get(Calendar.HOUR_OF_DAY)
    return (if (hour >= 17) "tonight " else "today ") + clock(startMs)
}

private val LiveRed = Color(0xFFE6282F)

/** A programme starting this soon shows "starts in N min" in yellow. */
private const val SOON_MS = 10 * 60_000L

/** "On Live TV": channel logo, programme title, and on now (time left) or the time it airs. Nothing when no match. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveTvSearchSection(
    hits: List<LiveTvHit>,
    now: Long,
    onTune: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier
) {
    if (hits.isEmpty()) return
    val context = LocalContext.current
    var laterFor by remember { mutableStateOf<LiveTvHit?>(null) }
    Column(modifier.fillMaxWidth()) {
        Text(
            text = "On Live TV",
            style = MaterialTheme.typography.headlineMedium,
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(start = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.md)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, top = 4.dp, bottom = 8.dp)
        ) {
            items(hits, key = { "${it.channel.id}|${it.program.startMs}" }) { hit ->
                LiveTvHitCard(hit, now) {
                    laterFor = hit   // on now: Watch now / Every new episode; later: Remind me too
                }
            }
        }
    }
    laterFor?.let { hit ->
        LaterAiringDialog(
            hit = hit,
            onDismiss = { laterFor = null },
            onRemind = { everyNew ->
                val p = hit.program
                LiveTvStore.addReminder(
                    LiveTvStore.Reminder(hit.channel.id, hit.channel.name, hit.channel.num, p.title, p.startMs, everyNew = everyNew)
                )
                if (everyNew) {
                    // A series reminder: the reminder overlay pops for each NEW airing on this channel (reruns,
                    // which the guide does not mark new, are skipped). Synced per profile with the Live TV lists.
                    Toast.makeText(context, "Reminder set · every new ${p.title} on ${hit.channel.name}", Toast.LENGTH_LONG).show()
                    laterFor = null
                    return@LaterAiringDialog
                }
                // A short confirmation at the bottom (a long toast is ~3.5 s).
                Toast.makeText(context, "Reminder set · ${p.title} · ${clock(p.startMs)}", Toast.LENGTH_LONG).show()
                laterFor = null
            },
            onWatchNow = {
                laterFor = null
                onTune(hit.channel)
            }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LiveTvHitCard(hit: LiveTvHit, now: Long, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val context = LocalContext.current
    Card(
        onClick = onClick,
        modifier = Modifier.width(300.dp).height(96.dp),
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = 1.05f),
        border = CardDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(3.dp, Color.White), shape = shape)),
        colors = CardDefaults.colors(containerColor = Color(0xFF1C1E26), focusedContainerColor = Color(0xFF2C2F3A))
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFF2F3F5)).padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                val logo = hit.channel.logo
                if (logo != null) {
                    // Small logos: decoded at the size shown.
                    val req = remember(logo) { ImageRequest.Builder(context).data(logo).size(144).build() }
                    AsyncImage(model = req, contentDescription = hit.channel.name, contentScale = ContentScale.Fit, modifier = Modifier.size(56.dp))
                } else {
                    Text(hit.channel.name.take(3).uppercase(), color = Color(0xFF0C0C10), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(hit.program.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                if (hit.onNow) {
                    val left = ((hit.program.endMs - now) / 60_000L).coerceAtLeast(1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(LiveRed).padding(horizontal = 5.dp, vertical = 1.dp)) {
                            Text("LIVE", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("on now · $left min left", color = LiveRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val p = hit.program
                    val frac = ((now - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF3A3D48))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(LiveRed))
                    }
                } else if (hit.program.startMs - now <= SOON_MS) {
                    val mins = ((hit.program.startMs - now + 59_999L) / 60_000L).coerceAtLeast(1)
                    Text("starts in $mins min", color = Color(0xFFFFD24A), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                } else {
                    Text(laterText(hit.program.startMs), color = Color(0xFFB4B7C3), fontSize = 12.sp, maxLines = 1)
                }
                Text("${hit.channel.name}", color = Color(0xFF8A8E99), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LaterAiringDialog(hit: LiveTvHit, onDismiss: () -> Unit, onRemind: (everyNew: Boolean) -> Unit, onWatchNow: () -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(440.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B1D25)).padding(24.dp)) {
            Text(hit.program.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text((if (hit.onNow) "on now" else laterText(hit.program.startMs)) + "  ·  ${hit.channel.name}",
                color = Color(0xFFB4B7C3), fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            if (hit.onNow) {
                DialogRow("▶  Watch now", Modifier.focusRequester(first), onWatchNow)
                Spacer(Modifier.height(8.dp))
                DialogRow("🔁  Every new episode", Modifier) { onRemind(true) }
            } else {
                DialogRow("🔔  Remind me", Modifier.focusRequester(first)) { onRemind(false) }
                Spacer(Modifier.height(8.dp))
                DialogRow("🔁  Every new episode", Modifier) { onRemind(true) }
                Spacer(Modifier.height(8.dp))
                DialogRow("▶  Watch ${hit.channel.name} now", Modifier, onWatchNow)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DialogRow(label: String, modifier: Modifier, onClick: () -> Unit) {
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
        )
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
    }
}
