package com.nuvio.tv.core.player

import android.content.Context
import android.util.Log
import com.nuvio.tv.domain.model.Stream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.pow

/**
 * iGuani: how the live links played on this TV before. The plugin's check sees a few seconds of a link; only a viewer
 * sees that it freezes in the third quarter. A link's address changes every few hours, so the record is kept by its
 * source and channel ("DaddyLive", "Space City Home Network"), and for a game's own links by the source alone.
 * Kept: source, channel, minutes, freezes, height, good and bad evenings. Never what was watched.
 */
object LiveLinkRecord {
    private const val TAG = "LiveLinkRecord"
    private const val PREFS = "iguani_live_link_record"
    private const val SHARED_URL = "https://nuvio-sports.nuvio-cw.workers.dev/links/played"
    private const val SHARED_TTL_MS = 6 * 3600_000L
    private const val HALF_LIFE_DAYS = 30.0
    private const val MAX_ENTRIES = 300
    /** One evening proves little: about five good ones lift a link, three bad ones sink it. */
    private const val GOOD_NEEDED = 4.0
    private const val BAD_NEEDED = 2.5

    /** [channel] is null for a link named after its game. */
    data class Key(val source: String, val channel: String?)

    data class Entry(
        val good: Double = 0.0, val bad: Double = 0.0, val atMs: Long = 0L,
        val minutes: Int = 0, val freezes: Int = 0, val height: Int = 0,
    )

    enum class Verdict { GOOD, BAD }

    /** Good evenings told by the viewer before this record existed: Rockets at Lakers, 2026-12-29. */
    internal val SEEN_BEFORE: Map<String, Entry> = listOf("daddylive|space city home network", "daddylive|")
        .associateWith { Entry(good = 1.0, atMs = 1_798_606_800_000L, height = if (it.endsWith("|")) 0 else 720) }

    private val own = ConcurrentHashMap<String, Entry>()
    @Volatile private var shared: Map<String, Entry> = emptyMap()
    @Volatile private var sharedAtMs = 0L
    @Volatile private var appContext: Context? = null

    // ---- what a link is called ----

    private val VIA = Regex("""\bvia ([^\n(·]+)""", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("""[✅🟡⏳❔❌🔴🟢]|⚠️?|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗|\brecommended\b""", RegexOption.IGNORE_CASE)
    private val SIDE_WORDS = Regex("""^(?:english|spanish|feed \d+|backup|hd|fhd|sd|\d{3,4}p)$""", RegexOption.IGNORE_CASE)
    // "Lakers vs Rockets", "Jazz @ Suns", "NBA: Houston Rockets", "… (2026-12-29 22:00)": the name of one game
    private val ONE_GAME = Regex("""\bvs?\b\.?|\s@\s|\b\d{4}-\d{2}-\d{2}\b|^[A-Z]{2,5}: """, RegexOption.IGNORE_CASE)
    private val GENERIC = Regex("""^(?:home|away|national|main|stream|live|link|server|in-prem|ch|channel)\b.{0,8}$""", RegexOption.IGNORE_CASE)

    fun keyOf(name: String?, details: String?): Key? {
        val first = name?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: return null
        val parts = first.replace(MARKS, "").split('·').map { it.trim() }.filter { it.isNotEmpty() }
        val source = VIA.find(details.orEmpty())?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: return null
        val channel = parts.firstOrNull { !it.equals(source, ignoreCase = true) && !SIDE_WORDS.matches(it) }
            ?.takeIf { it.length in 2..60 && !ONE_GAME.containsMatchIn(it) && !GENERIC.matches(it) }
        return Key(source, channel)
    }

    fun keyOf(s: Stream): Key? = keyOf(s.name, listOfNotNull(s.title, s.description).joinToString("\n"))

    // The player keeps a link's address and name but not the line that says its source, so that is noted from the list.
    private val byUrl = ConcurrentHashMap<String, Key>()

    fun remember(streams: List<Stream>) {
        if (byUrl.size > 500) byUrl.clear()
        for (s in streams) byUrl[s.getStreamUrl() ?: continue] = keyOf(s) ?: continue
    }

    fun keyOfUrl(url: String?): Key? = url?.let { byUrl[it] }

    private fun id(source: String, channel: String?) = (source + "|" + channel.orEmpty()).lowercase().replace(Regex("[\t\n]"), " ")

    // ---- the rules ----

    private fun faded(e: Entry, nowMs: Long): Entry {
        val f = 0.5.pow((nowMs - e.atMs).coerceAtLeast(0L) / 86_400_000.0 / HALF_LIFE_DAYS)
        return e.copy(good = e.good * f, bad = e.bad * f)
    }

    internal fun verdict(entry: Entry?, nowMs: Long): Verdict? {
        val e = faded(entry ?: return null, nowMs)
        return when {
            e.bad >= BAD_NEEDED && e.bad > e.good -> Verdict.BAD
            e.good >= GOOD_NEEDED && e.good >= 4 * e.bad -> Verdict.GOOD
            else -> null
        }
    }

    /** What this TV knows about the very channel of [s]: the only thing that moves a link past the plugin's pick. */
    fun ofChannel(s: Stream, nowMs: Long = System.currentTimeMillis()): Verdict? {
        if (own.isEmpty()) return null
        val k = keyOf(s) ?: return null
        return k.channel?.let { verdict(own[id(k.source, it)], nowMs) }
    }

    /**
     * A small push among otherwise equal links: -1 good, 1 bad. From this TV's record of the source, else what the
     * family's other TVs saw of the channel, then of the source.
     */
    fun hint(s: Stream, nowMs: Long = System.currentTimeMillis()): Int {
        if (own.isEmpty() && shared.isEmpty()) return 0
        val k = keyOf(s) ?: return 0
        val v = verdict(own[id(k.source, null)], nowMs)
            ?: k.channel?.let { verdict(shared[id(k.source, it)], nowMs) }
            ?: verdict(shared[id(k.source, null)], nowMs)
        return when (v) { Verdict.GOOD -> -1; Verdict.BAD -> 1; null -> 0 }
    }

    /** The picture height this channel played with here, 0 when unknown. */
    fun heightOf(s: Stream): Int {
        if (own.isEmpty()) return 0
        val k = keyOf(s) ?: return 0
        return k.channel?.let { own[id(k.source, it)]?.height } ?: 0
    }

    // ---- writing ----

    private fun change(key: Key, nowMs: Long, how: (Entry) -> Entry) {
        for (i in setOfNotNull(key.channel?.let { id(key.source, it) }, id(key.source, null))) {
            own.compute(i) { _, old -> how(faded(old ?: Entry(atMs = nowMs), nowMs)).copy(atMs = nowMs) }
        }
        if (own.size > MAX_ENTRIES) own.entries.sortedBy { it.value.atMs }.take(own.size - MAX_ENTRIES).forEach { own.remove(it.key) }
        save()
    }

    fun watched(key: Key, minutes: Int, freezes: Int, height: Int, nowMs: Long = System.currentTimeMillis()) =
        change(key, nowMs) { it.copy(minutes = it.minutes + minutes, freezes = it.freezes + freezes, height = if (height > 0) height else it.height) }

    fun mark(key: Key, good: Boolean, nowMs: Long = System.currentTimeMillis()) {
        change(key, nowMs) { if (good) it.copy(good = it.good + 1) else it.copy(bad = it.bad + 1) }
        runCatching { Log.i(TAG, "${if (good) "good" else "bad"}: ${key.source} / ${key.channel}") }
        if (appContext != null) thread(name = "live-link-report") { runCatching { report(key, good) } }
    }

    // ---- keeping ----

    internal fun encode(entries: Map<String, Entry>): String = entries.entries.joinToString("\n") { (k, e) ->
        listOf(k, e.good, e.bad, e.atMs, e.minutes, e.freezes, e.height).joinToString("\t")
    }

    internal fun decode(text: String): Map<String, Entry> = text.lineSequence().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size < 4 || p[0].isBlank()) return@mapNotNull null
        val at = p[3].toLongOrNull() ?: return@mapNotNull null
        p[0] to Entry(
            good = p[1].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: 0.0,
            bad = p[2].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: 0.0, atMs = at,
            minutes = p.getOrNull(4)?.toIntOrNull() ?: 0, freezes = p.getOrNull(5)?.toIntOrNull() ?: 0,
            height = p.getOrNull(6)?.toIntOrNull() ?: 0,
        )
    }.toMap()

    internal fun replaceAll(mine: Map<String, Entry>, family: Map<String, Entry> = emptyMap()) {
        own.clear()
        own.putAll(mine)
        shared = family
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        thread(name = "live-link-record") {
            runCatching {
                val text = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("own", null)
                (if (text == null) SEEN_BEFORE else decode(text)).forEach { (k, e) -> own.putIfAbsent(k, e) }
            }
        }
    }

    private fun save() {
        val app = appContext ?: return
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("own", encode(own)).apply()
    }

    /** The family's records, asked for when something live is watched, at most every 6 hours. */
    fun refreshShared() {
        val now = System.currentTimeMillis()
        if (appContext == null || now - sharedAtMs < SHARED_TTL_MS) return
        sharedAtMs = now
        thread(name = "live-link-shared") { runCatching { http(SHARED_URL, "GET")?.let { shared = decode(it) } } }
    }

    private fun report(key: Key, good: Boolean) {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        http("$SHARED_URL?source=${enc(key.source)}&channel=${enc(key.channel.orEmpty())}&good=${if (good) 1 else 0}", "POST")
    }

    private fun http(url: String, method: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode in 200..299) conn.inputStream.use { it.readBytes().decodeToString() } else null
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Judges the links of one game or channel as they are watched. Ten minutes with at most one freeze is a good evening
 * for a link. A link left early, or left for its freezes, is only suspected: it counts as bad once another link of the
 * same game plays five clean minutes. When every link freezes it is this TV's connection, and none is blamed.
 */
class LiveLinkWatch(
    private val mark: (LiveLinkRecord.Key, Boolean) -> Unit,
    private val watched: (LiveLinkRecord.Key, minutes: Int, freezes: Int, height: Int) -> Unit,
) {
    private var game: String? = null
    private var link: LiveLinkRecord.Key? = null
    private var playedMs = 0L
    private var freezes = 0
    private var savedMinutes = 0
    private var savedFreezes = 0
    private var height = 0
    private var frozen = false
    private var lastMs = 0L
    private val suspects = LinkedHashSet<LiveLinkRecord.Key>()
    private val marked = HashSet<Pair<LiveLinkRecord.Key, Boolean>>()

    /** Called every second or so. [playing]: the picture moves; [buffering]: it stopped by itself, not paused. */
    fun tick(nowMs: Long, game: String?, link: LiveLinkRecord.Key?, playing: Boolean, buffering: Boolean, height: Int) {
        if (game != this.game) {
            save()
            this.game = game
            suspects.clear()
            marked.clear()
            start(link, nowMs)
        } else if (link != this.link && link != null) {
            save()
            this.link?.let { left -> if (playedMs < EARLY_MS || freezes * 5 * MINUTE > playedMs) suspects += left }
            start(link, nowMs)
        }
        val step = (nowMs - lastMs).coerceIn(0L, 5_000L)
        lastMs = nowMs
        val current = this.link ?: return
        if (height > 0) this.height = height
        if (playing && !buffering) playedMs += step
        if (buffering && !frozen && playedMs > 0) freezes++
        frozen = buffering
        if (playedMs / MINUTE > savedMinutes) save()
        if (suspects.isNotEmpty() && playedMs >= CLEAN_MS && freezes <= 1) {
            suspects.filter { it != current }.forEach { once(it, false) }
            suspects.clear()
        }
        if (playedMs >= GOOD_MS && freezes * GOOD_MS <= playedMs) once(current, true)
    }

    fun stop() = save()

    private fun once(key: LiveLinkRecord.Key, good: Boolean) {
        if (marked.add(key to good)) mark(key, good)
    }

    private fun start(link: LiveLinkRecord.Key?, nowMs: Long) {
        this.link = link
        playedMs = 0L
        freezes = 0
        savedMinutes = 0
        savedFreezes = 0
        height = 0
        frozen = false
        lastMs = nowMs
    }

    private fun save() {
        val key = link ?: return
        val minutes = (playedMs / MINUTE).toInt()
        if (minutes > savedMinutes || freezes > savedFreezes) watched(key, minutes - savedMinutes, freezes - savedFreezes, height)
        savedMinutes = minutes
        savedFreezes = freezes
    }

    private companion object {
        const val MINUTE = 60_000L
        const val EARLY_MS = 5 * MINUTE
        const val CLEAN_MS = 5 * MINUTE
        const val GOOD_MS = 10 * MINUTE
    }
}
