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
import androidx.compose.runtime.mutableIntStateOf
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
        // The guide saved last time answers at once; the fresh one follows (no blank wait for the row).
        if (guide == null) LiveTvRepository.diskCopy(context)?.let { guide = it }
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

/** A programme starting this soon shows "starts in N min · 8:00 PM" in yellow. */
private const val SOON_MS = 15 * 60_000L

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
    var dialogFor by remember { mutableStateOf<LiveTvHit?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Bumped when a reminder changes, so the cards and the dialog read the new state.
    var reminderTick by remember { mutableIntStateOf(0) }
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
                val reminded = remember(reminderTick, hit) {
                    !hit.onNow && LiveTvStore.hasReminder(hit.channel.id, hit.program.title, hit.program.startMs)
                }
                LiveTvHitCard(hit, now, reminded) { dialogFor = hit }
            }
        }
    }
    dialogFor?.let { hit ->
        val p = hit.program
        val ch = hit.channel
        val state = remember(reminderTick, hit) {
            ReminderState(
                once = !hit.onNow && LiveTvStore.reminders().any { !it.everyNew && it.channelId == ch.id && it.startMs == p.startMs },
                series = LiveTvStore.followsShow(ch.id, p.title)
            )
        }
        AiringDialog(
            hit = hit,
            state = state,
            onDismiss = { dialogFor = null },
            onRemindOnce = {
                if (state.once) {
                    LiveTvStore.removeReminder(LiveTvStore.Reminder(ch.id, ch.name, ch.num, p.title, p.startMs, everyNew = false).key)
                    Toast.makeText(context, "Reminder removed", Toast.LENGTH_LONG).show()
                } else {
                    LiveTvStore.addReminder(
                        LiveTvStore.Reminder(ch.id, ch.name, ch.num, p.title, p.startMs, everyNew = false, setAtMs = System.currentTimeMillis())
                    )
                    Toast.makeText(context, "Reminder set · ${p.title} · ${clock(p.startMs)}\nI'll pop up 5 min before it starts", Toast.LENGTH_LONG).show()
                }
                reminderTick++
                dialogFor = null
            },
            onNewEpisodes = {
                // A series reminder: the reminder card pops 5 min before each NEW airing of the show on this
                // channel (reruns, which the guide does not mark new, are skipped). Synced per profile.
                val on = LiveTvStore.toggleFollowShow(ch.id, ch.name, ch.num, p.title, p.startMs)
                com.nuvio.tv.ui.screens.livetv.NewEpisodesOnTv.announce(context, scope, on, p.title)
                reminderTick++
                dialogFor = null
            },
            onWatchNow = {
                dialogFor = null
                onTune(ch)
            }
        )
    }
}

private class ReminderState(val once: Boolean, val series: Boolean)

private val Yellow = Color(0xFFFFD24A)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LiveTvHitCard(hit: LiveTvHit, now: Long, reminded: Boolean, onClick: () -> Unit) {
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
                val p = hit.program
                when {
                    hit.onNow -> {
                        val left = ((p.endMs - now) / 60_000L).coerceAtLeast(1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tag("LIVE", LiveRed, Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text("on now · $left min left", color = LiveRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val frac = ((now - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF3A3D48))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(LiveRed))
                        }
                    }
                    reminded -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag("🔔", Yellow, Color(0xFF0C0C10))
                        Spacer(Modifier.width(6.dp))
                        Text("${clock(p.startMs)} · reminder set", color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    p.startMs - now <= SOON_MS -> {
                        val mins = ((p.startMs - now + 59_999L) / 60_000L).coerceAtLeast(1)
                        Text("starts in $mins min · ${clock(p.startMs)}", color = Yellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    else -> Text(laterText(p.startMs), color = Color(0xFFB4B7C3), fontSize = 12.sp, maxLines = 1)
                }
                Text(hit.channel.name, color = Color(0xFF8A8E99), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Tag(text: String, bg: Color, fg: Color) {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 5.dp, vertical = 1.dp)) {
        Text(text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** First button focused. Later: Remind me / Remind me of new episodes / Watch what's on now. On now: Watch now / new
 *  episodes. Already set: Cancel reminder / new episodes (or Stop new-episode reminders) / Watch what's on now. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AiringDialog(
    hit: LiveTvHit, state: ReminderState, onDismiss: () -> Unit,
    onRemindOnce: () -> Unit, onNewEpisodes: () -> Unit, onWatchNow: () -> Unit
) {
    val first = remember { FocusRequester() }
    val newEpisodes = if (state.series) "🔕  Stop new-episode reminders" else "🔁  Remind me of new episodes"
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(460.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B1D25)).padding(24.dp)) {
            Text(hit.program.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text((if (hit.onNow) "on now" else laterText(hit.program.startMs)) + "  ·  ${hit.channel.name}",
                color = Color(0xFFB4B7C3), fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            if (hit.onNow) {
                DialogRow("▶  Watch now", Modifier.focusRequester(first), onWatchNow)
                Spacer(Modifier.height(8.dp))
                DialogRow(newEpisodes, Modifier, onNewEpisodes)
            } else {
                DialogRow(if (state.once) "🔕  Cancel reminder" else "🔔  Remind me", Modifier.focusRequester(first), onRemindOnce)
                Spacer(Modifier.height(8.dp))
                DialogRow(newEpisodes, Modifier, onNewEpisodes)
                Spacer(Modifier.height(8.dp))
                DialogRow("▶  Watch what's on ${hit.channel.name} now", Modifier, onWatchNow)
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
