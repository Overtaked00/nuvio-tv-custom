package com.nuvio.tv.iguani

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Collection
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * iGuani additions to Nuvio:
 *  - Streaming Services order: the services opened most come first (clicks fade by half every 14 days).
 *  - Seasonal themes (Off / Auto by date / Winter / New Year's): snow, fireworks at start, themed backgrounds.
 */
object Iguani {
    /** Set by Home once its rows are on screen (skeleton gone). Seasonal effects wait for it. */
    val homeReady = mutableStateOf(false)
    private const val PREFS = "iguani"
    private const val STREAMING_COLLECTION = "streaming-services"
    private const val HALF_LIFE_MS = 14L * 24 * 60 * 60 * 1000
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    // ---------- most-opened services first ----------
    private fun opens(folderId: String): List<Long> =
        prefs?.getString("opens_$folderId", null)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()

    fun recordOpen(folderId: String) {
        if (!folderId.startsWith("svc-")) return
        val now = System.currentTimeMillis()
        val kept = (opens(folderId).filter { now - it < 8 * HALF_LIFE_MS } + now).takeLast(200)
        prefs?.edit()?.putString("opens_$folderId", kept.joinToString(","))?.apply()
    }

    private fun score(folderId: String, now: Long): Double =
        opens(folderId).sumOf { 0.5.pow((now - it).toDouble() / HALF_LIFE_MS) }

    /** Reorders the Streaming Services tiles by use; ties keep the collection's own order. */
    fun reorder(collection: Collection): Collection {
        if (collection.id != STREAMING_COLLECTION || prefs == null) return collection
        val now = System.currentTimeMillis()
        val sorted = collection.folders.withIndex()
            .sortedWith(compareByDescending<IndexedValue<com.nuvio.tv.domain.model.CollectionFolder>> { score(it.value.id, now) }
                .thenBy { it.index })
            .map { it.value }
        return if (sorted == collection.folders) collection else collection.copy(folders = sorted)
    }

    // ---------- one-time switch to Classic home (rows stack like the Mac app) ----------
    fun needsClassicLayout(): Boolean = prefs?.getBoolean("classic_layout_set", false) == false
    fun classicLayoutDone() { prefs?.edit()?.putBoolean("classic_layout_set", true)?.apply() }

    // ---------- seasonal themes ----------
    enum class Theme(val label: String) { OFF("Off"), AUTO("Auto (by date)"), WINTER("Winter Wonderland"), NEW_YEAR("New Year's Eve") }

    var themeState by mutableStateOf(Theme.AUTO)
        private set

    fun loadTheme() {
        themeState = runCatching { Theme.valueOf(prefs?.getString("theme", null) ?: "AUTO") }.getOrDefault(Theme.AUTO)
    }

    fun setTheme(t: Theme) {
        themeState = t
        prefs?.edit()?.putString("theme", t.name)?.apply()
    }

    fun nextTheme() = setTheme(Theme.values()[(themeState.ordinal + 1) % Theme.values().size])

    /** The theme actually showing: Auto = Winter Dec 1-25, New Year's Dec 26-Jan 2, otherwise none. */
    fun activeTheme(t: Theme = themeState, cal: Calendar = Calendar.getInstance()): Theme {
        if (t != Theme.AUTO) return t
        val md = (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
        return when {
            md >= 1226 || md <= 102 -> Theme.NEW_YEAR
            md >= 1201 -> Theme.WINTER
            else -> Theme.OFF
        }
    }

    fun themeSummary(): String {
        val t = themeState
        return if (t == Theme.AUTO) "Auto → " + activeTheme(t).let { if (it == Theme.OFF) "none today" else it.label } else t.label
    }
}

/** Themed background for streaming-service pages (Winter picture, New Year's night sky). Null = no theme. */
@Composable
fun IguaniServiceBackground(modifier: Modifier = Modifier): Boolean {
    when (Iguani.activeTheme()) {
        Iguani.Theme.WINTER -> Box(modifier.fillMaxSize()) {
            Image(painterResource(R.drawable.iguani_winter_bg), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Color(0x5906141A), 0.5f to Color(0x9906141A), 1f to Color(0xE0040C10))))
        }
        Iguani.Theme.NEW_YEAR -> Box(modifier.fillMaxSize().background(
            Brush.radialGradient(listOf(Color(0xFF1B1536), Color(0xFF06060B)), center = Offset(960f, 0f), radius = 1400f)))
        else -> return false
    }
    return true
}

private class Flake(var x: Float, var y: Float, val r: Float, val vy: Float, val vx: Float, val w: Float)
private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Color)

/**
 * Theme effects drawn over Home and the service pages (never over the player or details):
 * Winter = gentle snow that keeps falling; New Year's = fireworks for the first few seconds only.
 */
@Composable
fun IguaniThemeEffects(route: String?) {
    val theme = Iguani.activeTheme()
    val show = route != null && (route.startsWith("home") || route.startsWith("folder_detail"))
    if (!show || theme == Iguani.Theme.OFF || theme == Iguani.Theme.AUTO) return
    // Don't snow over a loading screen: wait until Home's rows are up, give the pictures ~2.5 s to arrive,
    // then fade the effect in over 1.5 s (seen on the Fire TV: snow fell on the black loading tiles).
    val ready by Iguani.homeReady
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(ready) { if (ready && !settled) { kotlinx.coroutines.delay(2500); settled = true } }
    if (!settled) return
    val fadeStart = remember { System.nanoTime() }

    var frame by remember { mutableLongStateOf(0L) }
    val start = remember(theme) { System.nanoTime() }
    val flakes = remember { mutableListOf<Flake>() }
    val sparks = remember { mutableListOf<Spark>() }
    val rnd = remember { Random(System.nanoTime()) }
    var fireworksDone by remember(theme) { mutableStateOf(false) }

    LaunchedEffect(theme) {
        // Winter snow keeps going; New Year's fireworks stop after the opening show.
        while (theme == Iguani.Theme.WINTER || !fireworksDone) { withFrameNanos { frame = it } }
    }

    Canvas(Modifier.fillMaxSize()) {
        @Suppress("UNUSED_EXPRESSION") frame
        val w = size.width; val h = size.height
        when (theme) {
            Iguani.Theme.WINTER -> {
                if (flakes.isEmpty()) repeat(110) {
                    flakes += Flake(rnd.nextFloat() * w, rnd.nextFloat() * 2 * h - h, 1.5f + rnd.nextFloat() * 4f,
                        0.6f + rnd.nextFloat() * 1.4f, -0.4f + rnd.nextFloat() * 0.8f, rnd.nextFloat() * 6f)
                }
                val t = (System.nanoTime() - start) / 1e9f
                flakes.forEach { f ->
                    f.y += f.vy * 1.6f; f.x += f.vx + sin((t * 60 + f.w * 50) / 60f) * 0.4f
                    if (f.y > h + 6) { f.y = -6f; f.x = rnd.nextFloat() * w }
                    val fade = ((System.nanoTime() - fadeStart) / 1.5e9f).coerceIn(0f, 1f)
                    drawCircle(Color.White.copy(alpha = 0.85f * fade), f.r, Offset(f.x, f.y))
                }
            }
            Iguani.Theme.NEW_YEAR -> {
                val secs = (System.nanoTime() - start) / 1e9f
                val palette = listOf(Color(0xFFFFD76A), Color(0xFFFFF3C4), Color(0xFFFF9DF5), Color(0xFF8AE9FF))
                if (secs < 6f && rnd.nextFloat() < 0.06f) {        // bursts only during the first 6 seconds
                    val cx = w * (0.15f + rnd.nextFloat() * 0.7f); val cy = h * (0.12f + rnd.nextFloat() * 0.35f)
                    val c = palette[rnd.nextInt(palette.size)]
                    repeat(60) { i ->
                        val a = (i / 60f) * 2 * PI.toFloat(); val sp = 2.5f + rnd.nextFloat() * 3.5f
                        sparks += Spark(cx, cy, cos(a) * sp, sin(a) * sp, 1f, c)
                    }
                }
                val it = sparks.iterator()
                while (it.hasNext()) {
                    val s = it.next()
                    s.x += s.vx; s.y += s.vy; s.vy += 0.05f; s.vx *= 0.985f; s.life -= 0.012f
                    if (s.life <= 0f) it.remove() else drawCircle(s.color.copy(alpha = s.life), 2.6f, Offset(s.x, s.y))
                }
                if (secs >= 6f && sparks.isEmpty()) fireworksDone = true
            }
            else -> {}
        }
    }
}
