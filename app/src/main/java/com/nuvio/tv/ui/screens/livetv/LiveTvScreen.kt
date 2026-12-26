package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.inAppLanguage
import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Green = Color(0xFF3E9B2E)
private val GreenText = Color(0xFF2C7A21)
private val LiveRed = Color(0xFFE6282F)

private val ALL_CATEGORIES = listOf(
    "Recent", "★ Favorites", "All", "News", "Sports", "Entertainment", "Reality", "Food", "Kids", "Movies", "Live Games"
)

/** In Spanish all the channels are Spanish ones, too few to split up. */
internal val CATEGORIES: List<String>
    get() = if (SpanishApp.isOn) listOf("All", "★ Favorites", "Recent") else ALL_CATEGORIES

/** How long focus rests on a category chip before it switches the content (focus-to-select). */
internal const val CHIP_SELECT_DELAY_MS = 300L

private fun timeText(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
private fun timeShort(ms: Long): String = SimpleDateFormat("h:mm", Locale.US).format(Date(ms))

/** Channels for a chip, "your channels first" (most watched), then by channel number. */
internal fun channelsFor(category: String, all: List<LiveChannel>): List<LiveChannel> {
    val byUse = compareByDescending<LiveChannel> { LiveTvStore.watchCount(it.id) }.thenBy { it.num }
    return when (category) {
        "Recent" -> LiveTvStore.recent().mapNotNull { id -> all.firstOrNull { it.id == id } }
        "★ Favorites" -> all.filter { LiveTvStore.isFavorite(it.id) }.sortedWith(byUse)
        "All" -> all.sortedWith(byUse)
        "Live Games" -> all.filter { !it.id.startsWith("sports:ch:") || it.cat.equals("Live Games", true) }.sortedBy { it.num }
        else -> all.filter { it.cat.equals(category, ignoreCase = true) }.sortedWith(byUse)
    }
}

// TODO(iGuani): muted live preview in the focused now-card (needs stream resolution ~7-20 s via the plugin +
//  a small muted ExoPlayer); and a "still watching" mini player when the guide is opened from a playing channel.
/**
 * iGuani Live TV guide: channels as columns, the focused one wider with what's on now, the next shows below it.
 * OK on the now card plays the channel; OK on a later show offers reminders; long-press the now card to favourite.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LiveTvScreen(onPlay: (channel: LiveChannel, surfList: List<LiveChannel>) -> Unit) {
    val context = LocalContext.current
    LiveTvStore.init(context)
    var guide by remember { mutableStateOf(LiveTvRepository.cached) }
    var failed by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var reloadTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(reloadTick) {
        failed = false
        // Stale-while-revalidate: the guide saved last time paints at once, the fresh one replaces it.
        if (guide == null) LiveTvRepository.diskCopy(context)?.let { guide = it }
        // Nothing after 8 s (or a failure): say so, with Try again.
        val slow = launch { delay(8_000); if (guide == null) failed = true }
        while (true) {
            val g = LiveTvRepository.load(context)
            slow.cancel()
            if (g != null) { guide = g; failed = false } else failed = guide == null
            repeat(10) { delay(30_000); now = System.currentTimeMillis() }   // tick every 30 s, refresh every 5 min
        }
    }
    val g = guide
    var category by remember { mutableStateOf("All") }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var storeTick by remember { mutableIntStateOf(0) }       // bumps when favourites / reminders change
    var menuFor by remember { mutableStateOf<Pair<LiveChannel, LiveProgram>?>(null) }
    val menuScope = androidx.compose.runtime.rememberCoroutineScope()

    val channels = remember(g, category, storeTick) { if (g == null) emptyList() else channelsFor(category, g.channels) }
    val focused = channels.getOrNull(focusedIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))
    val ambient = focused?.nowProgram(now)?.ownImage(focused)   // never a blurred, blown-up channel logo

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF09090C))) {
        // ambient background: the focused show's picture, blurred and darkened
        if (ambient != null) {
            AsyncImage(
                model = ambient,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(60.dp).alpha(0.45f)
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color(0x99090A0E), 0.6f to Color(0xDD090A0E), 1f to Color(0xFF090A0E))
            )
        )

        Column(modifier = Modifier.fillMaxSize().padding(start = 48.dp, top = 28.dp)) {
            // header: What's on / Today + category chips
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(es("What's on", "En la tele"), color = Color(0xFFC8CBD6), fontSize = 14.sp)
                    Text(es("Today", "Hoy"), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(36.dp))
                val chipRequesters = remember { CATEGORIES.associateWith { FocusRequester() } }
                // Focus selects, like a streaming app's category tabs: the chip that keeps focus for
                // CHIP_SELECT_DELAY_MS switches the channels below, so sliding past chips loads none of them.
                var focusedChip by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(focusedChip) {
                    val c = focusedChip ?: return@LaunchedEffect
                    if (c == category) return@LaunchedEffect
                    delay(CHIP_SELECT_DELAY_MS)
                    category = c
                    focusedIndex = 0
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 8.dp, end = 48.dp, top = 6.dp, bottom = 6.dp),
                    // coming up from a channel column lands on the selected category, not the first chip
                    modifier = Modifier.focusProperties {
                        onEnter = { runCatching { chipRequesters.getValue(category).requestFocus() } }
                    }
                ) {
                    itemsIndexed(CATEGORIES) { _, c ->
                        LiveChip(
                            label = c.inAppLanguage(), selected = c == category, requester = chipRequesters.getValue(c),
                            onFocus = { has -> if (has) focusedChip = c else if (focusedChip == c) focusedChip = null }
                        ) {
                            category = c
                            focusedIndex = 0
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            when {
                g == null && failed -> LoadFailed { reloadTick++ }
                g == null -> GuideSkeleton()
                channels.isEmpty() -> Message(
                    when (category) {
                        "Recent" -> es("Channels you watch will show up here.", "Aquí aparecerán los canales que veas.")
                        "★ Favorites" -> es("Long-press a channel's card to add it to your favorites.", "Mantén presionado un canal para agregarlo a favoritos.")
                        else -> es("No channels in $category right now.", "No hay canales aquí ahora.")
                    }
                )
                else -> {
                    val listState = rememberLazyListState()
                    LazyRow(
                        state = listState,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(end = 120.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(channels, key = { _, c -> c.id }) { index, ch ->
                            ChannelColumn(
                                channel = ch,
                                now = now,
                                isFocusedColumn = index == focusedIndex,
                                onColumnFocused = { focusedIndex = index },
                                onPlay = { onPlay(ch, channels) },
                                onFavorite = {
                                    val on = LiveTvStore.toggleFavorite(ch.id)
                                    storeTick++
                                    Toast.makeText(context, if (on) es("★ ${ch.name} added to favorites", "★ ${ch.name} agregado a favoritos") else es("${ch.name} removed from favorites", "${ch.name} quitado de favoritos"), Toast.LENGTH_SHORT).show()
                                },
                                onLaterShow = { p -> menuFor = ch to p },
                                storeTick = storeTick
                            )
                        }
                        if (SpanishApp.isOn && category == "All") item(key = "coming") { ComingSoonColumn() }
                    }
                }
            }
        }
    }

    menuFor?.let { (ch, p) ->
        ReminderMenu(
            channel = ch,
            program = p,
            onDismiss = { menuFor = null },
            onChoice = { choice ->
                when (choice) {
                    0 -> if (LiveTvStore.hasReminder(ch.id, p.title, p.startMs)) {
                        // Removes this airing's reminder and an "every new episode" rule that covers it.
                        LiveTvStore.reminders()
                            .filter { it.channelId == ch.id && (it.startMs == p.startMs || (it.everyNew && it.title == p.title)) }
                            .forEach { LiveTvStore.removeReminder(it.key) }
                        Toast.makeText(context, es("Reminder removed", "Aviso quitado"), Toast.LENGTH_LONG).show()
                    } else {
                        LiveTvStore.addReminder(LiveTvStore.Reminder(ch.id, ch.name, ch.num, p.title, p.startMs, everyNew = false, setAtMs = System.currentTimeMillis()))
                        Toast.makeText(context, es("Reminder set · ${p.title} · ${timeText(p.startMs)}\nI'll pop up 5 min before it starts", "Aviso puesto · ${p.title} · ${timeText(p.startMs)}\nTe avisaré 5 min antes"), Toast.LENGTH_LONG).show()
                    }
                    1 -> {
                        val on = LiveTvStore.toggleFollowShow(ch.id, ch.name, ch.num, p.title, p.startMs)
                        NewEpisodesOnTv.announce(context, menuScope, on, p.title)
                    }
                    2 -> {
                        val on = LiveTvStore.toggleFavorite(ch.id)
                        Toast.makeText(context, if (on) es("★ ${ch.name} added to favorites", "★ ${ch.name} agregado a favoritos") else es("${ch.name} removed from favorites", "${ch.name} quitado de favoritos"), Toast.LENGTH_SHORT).show()
                    }
                }
                storeTick++
                menuFor = null
            }
        )
    }
}

/** iGuani in Spanish: the last column says which channels come next. It takes focus so the remote can reach it. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ComingSoonColumn() {
    Surface(
        onClick = {},
        modifier = Modifier.padding(top = 60.dp).width(260.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF1C1E26), contentColor = Color.White,
            focusedContainerColor = Color(0xFF2A2D37), focusedContentColor = Color.White,
            pressedContainerColor = Color(0xFF2A2D37)
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("PRÓXIMAMENTE", color = Color(0xFFAEEABA), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("Más canales en español", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Ecuador, novelas, noticias y más deportes.", color = Color(0xFFB4B7C3), fontSize = 13.sp)
        }
    }
}

/** Placeholder channel columns while the guide loads: grey rounded blocks under one shared, cheap alpha pulse. */
@Composable
private fun GuideSkeleton() {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(
        0.35f, 0.7f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    Row(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(6) { i ->
            Column(Modifier.width(if (i == 0) 330.dp else 220.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF22242C)))
                Box(Modifier.fillMaxWidth().height(if (i == 0) 230.dp else 180.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF22242C)))
                repeat(3) { Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1E26))) }
            }
        }
    }
}

/** The guide did not come in 8 s (or failed): a clear message and a focused Try again. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    val retry = remember { FocusRequester() }
    Column(Modifier.fillMaxWidth().padding(top = 110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(es("Couldn't load channels", "No se pudieron cargar los canales"), color = Color(0xFFD7DAE4), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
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
            Text(es("Try again", "Reintentar"), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 26.dp, vertical = 10.dp))
        }
    }
    LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
}

private val ArtPanel = Color(0xFF20222C)

/**
 * A programme's picture. When it has none of its own (no img, or img is just the channel logo), the channel logo is
 * drawn centered on a dark panel at [logoFraction] of the panel height (ContentScale.Fit) instead of cropped to fill;
 * no logo either: the channel name.
 */
@Composable
private fun ProgramArt(channel: LiveChannel, p: LiveProgram?, modifier: Modifier, logoFraction: Float, logoPadding: Dp) {
    val own = p?.ownImage(channel)
    if (own != null) {
        AsyncImage(model = own, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
        return
    }
    Box(modifier.background(ArtPanel).padding(logoPadding), contentAlignment = Alignment.Center) {
        val logo = channel.logo
        if (logo != null) {
            AsyncImage(
                model = logo, contentDescription = channel.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxHeight(logoFraction).fillMaxWidth(0.8f)
            )
        } else {
            Text(channel.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 120.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = Color(0xFFB4B7C3), fontSize = 20.sp)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LiveChip(
    label: String, selected: Boolean, requester: FocusRequester,
    onFocus: (Boolean) -> Unit = {}, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.focusRequester(requester).onFocusChanged {
            if (focused != it.isFocused) onFocus(it.isFocused)
            focused = it.isFocused
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Color.White else Color(0xFF22242C),
            focusedContainerColor = if (selected) Color.White else Color(0xFF3A3D48),
            pressedContainerColor = Color(0xFF3A3D48)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(50))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFF0C0C10) else if (label == "Recent") Color(0xFFAEEABA) else Color(0xFFD7DAE4),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelColumn(
    channel: LiveChannel,
    now: Long,
    isFocusedColumn: Boolean,
    onColumnFocused: () -> Unit,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onLaterShow: (LiveProgram) -> Unit,
    storeTick: Int,
) {
    val width by animateDpAsState(if (isFocusedColumn) 240.dp else 180.dp, label = "colWidth")
    val dim by animateFloatAsState(if (isFocusedColumn) 1f else 0.62f, label = "colDim")
    val cur = channel.nowProgram(now)
    val next = channel.upNext(now, 40)          // the whole schedule we have (~14 h); the column scrolls
    LazyColumn(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .onFocusChanged { if (it.hasFocus) onColumnFocused() },
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
      item {
        // channel logo + number · name
        Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
            if (channel.logo != null) {
                AsyncImage(
                    model = channel.logo,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.height(32.dp).width(120.dp).alpha(if (isFocusedColumn) 1f else 0.7f)
                )
            } else {
                Text(channel.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Text(
            text = "${channel.num}  ·  ${if (LiveTvStore.isFavorite(channel.id)) "★ " else ""}${channel.name}",
            color = if (isFocusedColumn) Color(0xFFE6E8F0) else Color(0xFF969AA6),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
      }
      item {
        NowCard(channel, cur, now, isFocusedColumn, dim, onPlay, onFavorite)
        Spacer(Modifier.height(6.dp))
      }
      items(next, key = { it.startMs }) { p ->
        UpNextTile(p, isFocusedColumn, dim, channel, storeTick) { onLaterShow(p) }
        Spacer(Modifier.height(6.dp))
      }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NowCard(
    channel: LiveChannel,
    p: LiveProgram?,
    now: Long,
    isFocusedColumn: Boolean,
    dim: Float,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onPlay,
        onLongClick = onFavorite,
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isFocusedColumn) 250.dp else 230.dp)
            .alpha(dim)
            .onFocusChanged { focused = it.isFocused },
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = 1.02f),
        border = CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(border = BorderStroke(4.dp, Color.White), shape = shape)
        ),
        colors = CardDefaults.colors(containerColor = Color.White, focusedContainerColor = Color.White)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(if (isFocusedColumn) 120.dp else 108.dp)) {
                ProgramArt(channel, p, Modifier.fillMaxSize(), logoFraction = 0.45f, logoPadding = 16.dp)
                Box(
                    Modifier.padding(12.dp).clip(RoundedCornerShape(8.dp)).background(LiveRed)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) { Text(es("● LIVE", "● EN VIVO"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                if (focused) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(18.dp)).background(Green)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text(es("▶  Watch", "▶  Ver"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 12.dp)) {
                if (p != null) {
                    val started = p.startMs <= now
                    Text(
                        if (started) "${timeShort(p.startMs)} – ${timeText(p.endMs)}" else es("Starts ${timeText(p.startMs)}", "Empieza ${timeText(p.startMs)}"),
                        color = GreenText, fontSize = 14.sp, fontWeight = FontWeight.Bold
                    )
                    Text(p.title, color = Color(0xFF0C0C10), fontSize = if (isFocusedColumn) 16.sp else 14.sp,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp))
                    val line = p.sub ?: p.desc
                    if (line != null) {
                        Text(line, color = Color(0xFF555863), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (started) {
                        val frac = ((now - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                        val left = ((p.endMs - now) / 60_000L).coerceAtLeast(0)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFDDE0E6))) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(Green))
                            }
                            Text(es("  $left min left", "  faltan $left min"), color = Color(0xFF3C3E46), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    Text(channel.name, color = Color(0xFF0C0C10), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(es("Live channel", "Canal en vivo"), color = Color(0xFF555863), fontSize = 13.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun UpNextTile(p: LiveProgram, isFocusedColumn: Boolean, dim: Float, channel: LiveChannel, storeTick: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val reminded = remember(storeTick, p.startMs) { LiveTvStore.hasReminder(channel.id, p.title, p.startMs) }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(56.dp).alpha(dim),
        shape = CardDefaults.shape(shape = shape),
        scale = CardDefaults.scale(focusedScale = 1.02f),
        border = CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(border = BorderStroke(3.dp, Color.White), shape = shape)
        ),
        colors = CardDefaults.colors(
            containerColor = if (isFocusedColumn) Color(0xFF24262F) else Color(0xFF1C1E26),
            focusedContainerColor = Color(0xFF30333E)
        )
    ) {
        Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (p.img != null || channel.logo != null) {
                ProgramArt(channel, p, Modifier.width(70.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp)),
                    logoFraction = 0.6f, logoPadding = 4.dp)
                Spacer(Modifier.width(12.dp))
            } else Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text((if (reminded) "🔔 " else "") + timeText(p.startMs), color = Color(0xFFB4B7C3), fontSize = 13.sp)
                Text(p.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (p.isNew) {
                Box(Modifier.clip(RoundedCornerShape(7.dp)).background(Green).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text(es("NEW", "NUEVO"), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ReminderMenu(channel: LiveChannel, program: LiveProgram, onDismiss: () -> Unit, onChoice: (Int) -> Unit) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(460.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1B1D25)).padding(24.dp)
        ) {
            Text(program.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(es("${timeText(program.startMs)}  ·  Ch ${channel.num} ${channel.name}", "${timeText(program.startMs)}  ·  Canal ${channel.num} ${channel.name}"), color = Color(0xFFB4B7C3), fontSize = 15.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            val reminded = remember { LiveTvStore.hasReminder(channel.id, program.title, program.startMs) }
            val options = listOf(
                if (reminded) es("🔕  Remove reminder", "🔕  Quitar aviso") else es("🔔  Remind me", "🔔  Avísame"),
                if (LiveTvStore.followsShow(channel.id, program.title)) es("🔕  Stop new-episode reminders", "🔕  No avisar más de capítulos nuevos") else es("🔁  Remind me of new episodes", "🔁  Avísame de capítulos nuevos"),
                if (LiveTvStore.isFavorite(channel.id)) es("★  Remove channel from favorites", "★  Quitar canal de favoritos") else es("★  Favorite channel", "★  Canal favorito")
            )
            options.forEachIndexed { i, label ->
                MenuRow(label, if (i == 0) Modifier.focusRequester(first) else Modifier) { onChoice(i) }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MenuRow(label: String, modifier: Modifier, onClick: () -> Unit) {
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
        Text(
            label,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
        )
    }
}
