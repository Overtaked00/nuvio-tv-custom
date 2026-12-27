package com.nuvio.tv.ui.screens.livetv

import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.inAppLanguage
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection
import com.nuvio.tv.ui.screens.player.TrackInfo
import com.nuvio.tv.ui.screens.player.findCurrentStreamIndex
import com.nuvio.tv.ui.util.languageCodeToName
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lets the player know a Live TV HUD is drawn over it: the player then keeps its own controls, clock and pause
 * screen hidden, and puts key focus back on itself whenever [refocusPlayer] is bumped (the HUD or list closed).
 */
class LiveTvHudHost {
    var refocusPlayer by mutableIntStateOf(0)
}

val LocalLiveTvHud = staticCompositionLocalOf<LiveTvHudHost?> { null }

private val HudGreen = Color(0xFF3DDC84)
private val HudRed = Color(0xFFE6282F)
private val HudGlass = Color(0xCC23252E)
private val HudGlassFocused = Color.White
private val HudDark = Color(0xFF0C0C10)
private val HudSubText = Color(0xFFC8CBD6)

private fun hudTime(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
private fun hudTimeShort(ms: Long): String = SimpleDateFormat("h:mm", Locale.US).format(Date(ms))
private fun hudDate(ms: Long): String = SimpleDateFormat("EEEE, MMM d", Locale.US).format(Date(ms))

/** "3:00 – 4:00 PM", or "11:30 AM – 12:30 PM" across noon/midnight. */
private fun hudRange(startMs: Long, endMs: Long): String {
    val ampm = SimpleDateFormat("a", Locale.US)
    val sameHalf = ampm.format(Date(startMs)) == ampm.format(Date(endMs))
    return (if (sameHalf) hudTimeShort(startMs) else hudTime(startMs)) + " – " + hudTime(endMs)
}

/** The links this channel can switch between (playable entries of the player's source list) and which one plays. */
internal data class LiveLinks(val links: List<Stream>, val currentIndex: Int)

internal fun liveLinksOf(state: PlayerUiState): LiveLinks {
    val all = state.sourceAllStreams
    if (all.isEmpty()) return LiveLinks(emptyList(), -1)
    val links = all.filter { SourceFailoverSelection.isAutoFailoverPlayable(it, null, null) }
    val idx = findCurrentStreamIndex(
        streams = links,
        currentStreamInfoHash = state.currentStreamInfoHash,
        currentStreamFileIdx = state.currentStreamFileIdx,
        currentStreamAddonName = state.currentStreamAddonName,
        currentStreamUrl = state.currentStreamUrl,
        currentStreamName = state.currentStreamName,
        currentStreamDescription = state.currentStreamDescription,
        currentFilename = null
    )
    return LiveLinks(links, idx)
}

private fun trackLanguage(track: TrackInfo?): String? {
    if (track == null) return null
    val lang = track.language?.takeIf { it.isNotBlank() && !it.equals("und", true) }?.let { languageCodeToName(it) }
    return lang ?: track.name.takeIf { it.isNotBlank() }
}

internal fun audioLabel(state: PlayerUiState): String? {
    val tracks = state.serverAudioTracks.ifEmpty { state.audioTracks }
    if (tracks.isEmpty()) return null
    val sel = tracks.firstOrNull { it.isSelected } ?: tracks.getOrNull(state.selectedAudioTrackIndex) ?: tracks.first()
    return sel.language?.takeIf { it.isNotBlank() && !it.equals("und", true) }?.let { languageCodeToName(it) }
        ?: if (tracks.size == 1) "Default" else sel.name
}

/** Subtitle tracks the stream carries (embedded CEA-608/708 captions show up here as text tracks too). */
internal fun hasSubtitleTracks(state: PlayerUiState): Boolean =
    state.subtitleTracks.isNotEmpty() || state.serverSubtitleTracks.isNotEmpty()

internal fun subtitleLabel(state: PlayerUiState): String {
    state.selectedAddonSubtitle?.let { sub ->
        return sub.lang.takeIf { it.isNotBlank() }?.let { languageCodeToName(it) } ?: "On"
    }
    val tracks = state.serverSubtitleTracks.ifEmpty { state.subtitleTracks }
    val sel = if (state.serverSubtitleTracks.isNotEmpty()) tracks.firstOrNull { it.isSelected }
        else tracks.getOrNull(state.selectedSubtitleTrackIndex)
    return trackLanguage(sel) ?: es("Off", "No")
}

internal fun qualityLabel(height: Int?): String? = when {
    height == null || height <= 0 -> null
    height >= 2000 -> "4K"
    height >= 1000 -> "1080p"
    height >= 700 -> "720p"
    else -> "${height}p"
}

/** Everything the HUD shows and does; LiveTvZapBox owns the state. */
internal class LiveHudModel(
    val channel: LiveChannel?,
    val now: Long,
    val topLine: String,
    val paused: Boolean,
    val behindText: String?,
    val showBackToLive: Boolean,
    val subtitleText: String?,
    val audioText: String?,
    val isFavorite: Boolean,
    /** The programme on now, for "Every new episode"; null when the guide has none. */
    val showTitle: String? = null,
    val followingShow: Boolean = false,
    /** A sports game (not a channel): the same 8 spots read Games / Game info / Follow team / Alert if close. */
    val game: LiveGameHeader? = null,
    /** Spot 7: "Favorite" / "Favorited" on a channel, "Follow team" / "Following LAL" on a game. */
    val favLabel: String = if (isFavorite) es("Favorited", "En favoritos") else es("Favorite", "Favorito"),
    /** Spot 8: "Remind: new eps" on a channel, "Alert if close" on a game. */
    val remindLabel: String = if (followingShow) es("Reminding: new eps ✓", "Avisando: nuevos ✓") else es("Remind: new eps", "Avisar: nuevos"),
    val remindOn: Boolean = followingShow,
)

/** What the bar shows for a sports game: "Lakers 88 – 79 Rockets", "3rd · 4:40 · on ESPN", rough game progress. */
internal class LiveGameHeader(
    val league: String,
    val title: String,
    val line: String,
    val logo: String?,
    val progress: Float?,
)

internal class LiveHudActions(
    val onPlayPause: () -> Unit,
    val onBackToLive: () -> Unit,
    val onChannels: () -> Unit,
    val onGuide: () -> Unit,
    val onSubtitles: () -> Unit,
    val onAudio: () -> Unit,
    val onSwitchLink: () -> Unit,
    val onFavorite: () -> Unit,
    val onFollowShow: () -> Unit = {},
)

internal object HudButton {
    const val PAUSE = "pause"
    const val LIVE = "live"
    const val CHANNELS = "channels"
    const val GUIDE = "guide"
    const val SUBS = "subs"
    const val AUDIO = "audio"
    const val SWITCH = "switch"
    const val FAV = "fav"
    const val SHOW = "show"
    val ALL = listOf(PAUSE, LIVE, CHANNELS, GUIDE, SUBS, AUDIO, SWITCH, FAV, SHOW)
}

/**
 * The TV-style player overlay for a Live TV channel: LIVE badge, link/quality/language, clock, channel + programme,
 * guide-time progress, and the button row. [requesters] map [HudButton] names to focus requesters; [onButtonFocused]
 * reports which one has focus so it can be restored after a picker closes.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveTvPlayerHud(
    model: LiveHudModel,
    actions: LiveHudActions,
    requesters: Map<String, FocusRequester>,
    onButtonFocused: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = model.channel
    val now = model.now
    val cur = channel?.nowProgram(now)
    val next = channel?.upNext(now, 1)?.firstOrNull()
    Box(modifier.fillMaxSize()) {
        // plain translucent scrims (no blur: cheap on a 2 GB Fire TV)
        Box(
            Modifier.fillMaxWidth().height(150.dp).align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent)))
        )
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color(0x99000000), 1f to Color(0xEE000000)))
        )

        // top: LIVE + link/quality/language, clock + date
        Row(
            Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 22.dp),
            verticalAlignment = Alignment.Top
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).background(HudRed).padding(horizontal = 9.dp, vertical = 3.dp)
                ) { Text(es("● LIVE", "● EN VIVO"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                if (model.topLine.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(model.topLine, color = HudSubText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(hudTime(now), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(hudDate(now), color = HudSubText, fontSize = 13.sp)
            }
        }

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 32.dp, end = 32.dp, bottom = 20.dp)
        ) {
            val game = model.game
            if (game != null) {
                // game: league, score line, period / clock / network
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (game.logo != null) {
                        Box(
                            Modifier.size(width = 84.dp, height = 46.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x33FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(model = game.logo, contentDescription = game.league, contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(4.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        if (game.league.isNotBlank()) Text(game.league, color = HudSubText, fontSize = 13.sp, maxLines = 1)
                        Text(game.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (game.line.isNotBlank()) {
                            Text(game.line, color = HudSubText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (game.progress != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x55FFFFFF))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(game.progress.coerceIn(0f, 1f)).background(HudGreen))
                    }
                }
            } else {
            // channel + programme
            Row(verticalAlignment = Alignment.CenterVertically) {
                val logo = channel?.logo
                if (logo != null) {
                    Box(
                        Modifier.size(width = 84.dp, height = 46.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x33FFFFFF)),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(model = logo, contentDescription = channel?.name, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(4.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    if (channel != null) {
                        Text("${channel.num} · ${channel.name}", color = HudSubText, fontSize = 13.sp, maxLines = 1)
                    }
                    Text(
                        cur?.title ?: channel?.name ?: es("Live TV", "En vivo"),
                        color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (cur != null && !cur.hasNoTimes(channel)) {
                        val line = buildString {
                            append(hudRange(cur.startMs, cur.endMs))
                            if (next != null) append(es(" · Next: ${next.title} at ${hudTime(next.startMs)}", " · Después: ${next.title} a las ${hudTime(next.startMs)}"))
                        }
                        Text(line, color = HudSubText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // programme progress (guide time, not stream position)
            if (cur != null && cur.startMs <= now && !cur.hasNoTimes(channel)) {
                Spacer(Modifier.height(12.dp))
                val frac = ((now - cur.startMs).toFloat() / (cur.endMs - cur.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                val left = ((cur.endMs - now + 59_999L) / 60_000L).coerceAtLeast(0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(hudTimeShort(cur.startMs), color = HudSubText, fontSize = 12.sp)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x55FFFFFF))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(HudGreen))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(hudTimeShort(cur.endMs), color = HudSubText, fontSize = 12.sp)
                    Spacer(Modifier.width(12.dp))
                    Text(es("$left min left", "faltan $left min"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            }

            if (model.behindText != null) {
                Spacer(Modifier.height(8.dp))
                Text(model.behindText, color = Color(0xFFFFC857), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }

            // buttons
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.Top) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HudRoundButton(
                        icon = if (model.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        description = if (model.paused) es("Play", "Reproducir") else es("Pause", "Pausar"),
                        requester = requesters.getValue(HudButton.PAUSE),
                        onFocused = { onButtonFocused(HudButton.PAUSE) },
                        onClick = actions.onPlayPause
                    )
                    Text(if (model.paused) es("Play", "Reproducir") else es("Pause", "Pausar"), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.width(14.dp))
                Row(
                    // scrolls (focus brings a button into view) if a long language label makes the row too wide
                    Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (model.showBackToLive) {
                        HudPillButton(Icons.Filled.SkipNext, es("Back to live", "Volver al vivo"), requesters.getValue(HudButton.LIVE),
                            { onButtonFocused(HudButton.LIVE) }, actions.onBackToLive, accent = HudRed)
                    }
                    // The same 8 spots, in the same order, for a channel and for a game.
                    val isGame = model.game != null
                    HudPillButton(Icons.AutoMirrored.Filled.List, if (isGame) es("Games", "Partidos") else es("Channels", "Canales"), requesters.getValue(HudButton.CHANNELS),
                        { onButtonFocused(HudButton.CHANNELS) }, actions.onChannels)
                    HudPillButton(if (isGame) Icons.Filled.Info else Icons.Filled.GridView, if (isGame) es("Game info", "Datos") else es("Guide", "Guía"),
                        requesters.getValue(HudButton.GUIDE), { onButtonFocused(HudButton.GUIDE) }, actions.onGuide)
                    HudPillButton(Icons.Filled.ClosedCaption, es("Subtitles: ${model.subtitleText ?: "Off"}", "Subtítulos: ${model.subtitleText ?: "No"}"), requesters.getValue(HudButton.SUBS),
                        { onButtonFocused(HudButton.SUBS) }, actions.onSubtitles)
                    HudPillButton(Icons.AutoMirrored.Filled.VolumeUp, es("Audio: ${model.audioText ?: "Default"}", "Audio: ${model.audioText ?: "Normal"}"), requesters.getValue(HudButton.AUDIO),
                        { onButtonFocused(HudButton.AUDIO) }, actions.onAudio)
                    HudPillButton(Icons.Filled.SwapHoriz, es("Switch link", "Cambiar enlace"), requesters.getValue(HudButton.SWITCH),
                        { onButtonFocused(HudButton.SWITCH) }, actions.onSwitchLink)
                    HudPillButton(if (model.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                        model.favLabel, requesters.getValue(HudButton.FAV),
                        { onButtonFocused(HudButton.FAV) }, actions.onFavorite)
                    // channel: a series reminder for the programme on now; game: a close-game alert
                    HudPillButton(if (model.remindOn) Icons.Filled.Check else if (isGame) Icons.Filled.Notifications else Icons.Filled.Repeat,
                        model.remindLabel, requesters.getValue(HudButton.SHOW),
                        { onButtonFocused(HudButton.SHOW) }, actions.onFollowShow)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                es("OK ${if (model.paused) "play" else "pause"}  ·  ◀ ${if (model.game != null) "live games" else "channel list"}  ·  BACK hide", "OK ${if (model.paused) "reproducir" else "pausar"}  ·  ◀ ${if (model.game != null) "partidos" else "canales"}  ·  ATRÁS ocultar"),
                color = Color(0xFF9EA2AE), fontSize = 12.sp
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HudRoundButton(
    icon: ImageVector,
    description: String,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(52.dp).focusRequester(requester).onFocusChanged { if (it.isFocused) onFocused() },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = HudGlass,
            contentColor = Color.White,
            focusedContainerColor = HudGlassFocused,
            focusedContentColor = HudDark,
            pressedContainerColor = HudGlassFocused,
            pressedContentColor = HudDark
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(28.dp))
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HudPillButton(
    icon: ImageVector,
    label: String,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    accent: Color? = null,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.height(40.dp).focusRequester(requester).onFocusChanged { if (it.isFocused) onFocused() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = accent ?: HudGlass,
            contentColor = Color.White,
            focusedContainerColor = HudGlassFocused,
            focusedContentColor = HudDark,
            pressedContainerColor = HudGlassFocused,
            pressedContentColor = HudDark
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f)
    ) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

private val LIST_PILLS_FIRST: List<String>
    get() = if (SpanishApp.isOn) listOf("All", "★ Favorites") else listOf("All", "News", "Sports", "★ Favorites")

/**
 * Left-side channel list over the playing video: category pills (the guide's categories), then channels with what's
 * on now. Opens on the playing channel; ▲▼ browse, OK tunes, ▶ (on a channel) or Back closes.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveChannelListPanel(
    currentId: String,
    onTune: (LiveChannel, List<LiveChannel>) -> Unit,
    onClose: () -> Unit,
    onInteraction: () -> Unit,
) {
    val all = remember { LiveTvRepository.cached?.channels?.takeIf { it.isNotEmpty() } ?: LiveTvSession.channels }
    val pills = remember(all) {
        LIST_PILLS_FIRST + CATEGORIES.filter { it !in LIST_PILLS_FIRST && channelsFor(it, all).isNotEmpty() }
    }
    var category by remember { mutableStateOf("All") }
    val channels = remember(category, all) {
        val list = channelsFor(category, all)
        if (category == "Recent") list else list.sortedBy { it.num }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val listState = rememberLazyListState()
    val rowRequesters = remember(channels) { channels.associate { it.id to FocusRequester() } }
    val pillRequesters = remember(pills) { pills.associateWith { FocusRequester() } }
    var opened by remember { mutableStateOf(false) }
    // TV-guide style: ▲ on the first channel goes to the selected pill; pills select on focus (300 ms);
    // ▼ from a pill goes back to the list; ◀ ▶ in the list hop to the previous / next category.
    var focusedRow by remember { mutableIntStateOf(-1) }
    var focusedPill by remember { mutableStateOf<String?>(null) }
    var focusListAfterSwitch by remember { mutableStateOf(false) }
    LaunchedEffect(focusedPill) {
        val p = focusedPill ?: return@LaunchedEffect
        if (p == category) return@LaunchedEffect
        delay(CHIP_SELECT_DELAY_MS)
        category = p
        onInteraction()
    }
    LaunchedEffect(channels) {
        if (!opened) return@LaunchedEffect
        listState.scrollToItem(0)
        if (focusListAfterSwitch && channels.isNotEmpty()) {
            focusListAfterSwitch = false
            withFrameNanos { }
            runCatching { rowRequesters.getValue(channels.first().id).requestFocus() }
        }
    }
    fun hop(step: Int): Boolean {
        val i = pills.indexOf(category) + step
        if (i !in pills.indices) return false
        category = pills[i]
        focusListAfterSwitch = true
        onInteraction()
        return true
    }
    LaunchedEffect(Unit) {
        val idx = channels.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        if (channels.isNotEmpty()) {
            listState.scrollToItem((idx - 2).coerceAtLeast(0))
            withFrameNanos { }
            withFrameNanos { }
            runCatching { rowRequesters.getValue(channels[idx].id).requestFocus() }
                .onFailure { runCatching { pillRequesters.getValue(category).requestFocus() } }
        } else {
            runCatching { pillRequesters.getValue(category).requestFocus() }
        }
        opened = true
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxHeight().width(420.dp)
                .background(Brush.horizontalGradient(listOf(Color(0xF0101116), Color(0xCC101116), Color.Transparent)))
        )
        Column(Modifier.fillMaxHeight().width(380.dp).padding(start = 28.dp, top = 22.dp)) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 16.dp, top = 4.dp, bottom = 4.dp)
            ) {
                items(pills, key = { it }) { p ->
                    val selected = p == category
                    Surface(
                        onClick = { category = p; onInteraction() },
                        modifier = Modifier.focusRequester(pillRequesters.getValue(p))
                            .onFocusChanged { if (it.isFocused) focusedPill = p else if (focusedPill == p) focusedPill = null }
                            .onPreviewKeyEvent { e ->
                                val n = e.nativeKeyEvent
                                if (n.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN) {
                                    if (n.action == AndroidKeyEvent.ACTION_DOWN && channels.isNotEmpty()) {
                                        onInteraction()
                                        if (p != category) { category = p; focusListAfterSwitch = true }
                                        else runCatching {
                                            rowRequesters.getValue(channels[listState.firstVisibleItemIndex.coerceIn(0, channels.size - 1)].id).requestFocus()
                                        }
                                    }
                                    true
                                } else false
                            },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (selected) Color.White else Color(0xE622242C),
                            contentColor = if (selected) HudDark else Color(0xFFD7DAE4),
                            focusedContainerColor = Color.White,
                            focusedContentColor = HudDark
                        ),
                        border = ClickableSurfaceDefaults.border(
                            focusedBorder = Border(BorderStroke(2.dp, HudGreen), shape = RoundedCornerShape(50))
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f)
                    ) {
                        Text(p.inAppLanguage(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (channels.isEmpty()) {
                Text(
                    if (category == "★ Favorites") es("No favorites yet. Use ★ Favorite on a channel to add it.", "Aún no hay favoritos. Usa ★ Favorito en un canal para agregarlo.") else es("No channels here right now.", "No hay canales aquí ahora."),
                    color = HudSubText, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp)
                )
            }
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp, end = 8.dp),
                modifier = Modifier.weight(1f).onPreviewKeyEvent { e ->
                    val n = e.nativeKeyEvent
                    val down = n.action == AndroidKeyEvent.ACTION_DOWN
                    when (n.keyCode) {
                        // ◀ ▶ hop category; ▶ on the last category closes the list (as ▶ always did)
                        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (down && opened && !hop(+1)) onClose()
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (down && opened) hop(-1)
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_UP -> if (focusedRow == 0) {
                            if (down) runCatching { pillRequesters.getValue(category).requestFocus() }
                            true
                        } else false
                        else -> false
                    }
                }
            ) {
                itemsIndexed(channels, key = { _, c -> c.id }) { index, ch ->
                    ChannelListRow(ch, now, watching = ch.id == currentId, requester = rowRequesters.getValue(ch.id),
                        onFocused = { focusedRow = index }) {
                        onTune(ch, channels)
                    }
                }
            }
        }
        Text(
            es("▲ at top: categories  ·  ◀▶ change category  ·  OK watch  ·  BACK close", "▲ arriba: categorías  ·  ◀▶ cambiar  ·  OK ver  ·  ATRÁS cerrar"),
            color = Color(0xFFB4B7C3), fontSize = 13.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 22.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChannelListRow(
    channel: LiveChannel, now: Long, watching: Boolean, requester: FocusRequester,
    onFocused: () -> Unit = {}, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val cur = channel.nowProgram(now)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(54.dp).focusRequester(requester).onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (watching) Color(0xF01E3A26) else Color(0xE61C1D24),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = HudDark,
            pressedContainerColor = Color.White,
            pressedContentColor = HudDark
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${channel.num}", fontSize = 13.sp, color = if (focused) Color(0xFF3C3E46) else Color(0xFFB4B7C3),
                modifier = Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(channel.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (watching) {
                        Text(es("  ·  ▶ watching", "  ·  ▶ viendo"), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = if (focused) Color(0xFF1E7A3C) else HudGreen, maxLines = 1)
                    }
                }
                if (cur != null) {
                    Text(cur.title, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (focused) Color(0xFF3C3E46) else HudSubText)
                    if (cur.startMs <= now) {
                        val frac = ((now - cur.startMs).toFloat() / (cur.endMs - cur.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
                        Box(
                            Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(if (focused) Color(0xFFDDE0E6) else Color(0x44FFFFFF))
                        ) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(if (focused) Color(0xFF2EA85A) else HudGreen))
                        }
                    }
                }
            }
        }
    }
}
