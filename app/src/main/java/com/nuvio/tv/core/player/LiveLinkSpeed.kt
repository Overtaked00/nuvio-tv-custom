package com.nuvio.tv.core.player

import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * iGuani: how well a live link plays on THIS TV's connection, the Kotlin twin of the iGuani Live plugin's speed()
 * (~/ideas/iguani-sports-plugin/live.js). One recent segment is downloaded and its load time compared with its play
 * time: under 0.8 it keeps up, over it will buffer. Also keeps links that stalled on this TV ("slow") for 30 min per
 * channel, so they go last.
 */
object LiveLinkSpeed {
    private const val TAG = "LiveLinkSpeed"
    /** Load time / play time under this keeps up. */
    const val KEEPS_UP = 0.8
    /** A playlist window this long (s) gives the player room; 12-s windows run dry sooner. */
    const val LONG_WINDOW_SEC = 18.0
    private const val RESULT_TTL_MS = 5 * 60_000L
    private const val SLOW_TTL_MS = 30 * 60_000L

    /** [height]: the picture height the check played (the master playlist's best RESOLUTION), 0 when not listed. */
    class Result(val ratio: Double, val windowSec: Double, val atMs: Long, val height: Int = 0)

    private val results = ConcurrentHashMap<String, Result>()
    private val slow = ConcurrentHashMap<String, Long>()

    private fun fresh(url: String): Result? =
        results[url]?.takeIf { SystemClock.elapsedRealtime() - it.atMs < RESULT_TTL_MS }

    fun ratioOf(url: String?): Double? = url?.let { fresh(it)?.ratio }

    /** "Smooth on this TV" / "Slow on this TV" once measured. */
    fun note(url: String?): String? = ratioOf(url)?.let { if (it < KEEPS_UP) "Smooth on this TV" else "Slow on this TV" }

    fun markSlow(channelId: String?, url: String?) {
        if (channelId == null || url == null) return
        slow["$channelId|$url"] = SystemClock.elapsedRealtime()
        Log.i(TAG, "slow for 30 min: $channelId ${url.take(80)}")
    }

    fun isSlow(channelId: String?, url: String?): Boolean {
        if (channelId == null || url == null) return false
        val at = slow["$channelId|$url"] ?: return false
        if (SystemClock.elapsedRealtime() - at > SLOW_TTL_MS) {
            slow.remove("$channelId|$url")
            return false
        }
        return true
    }

    /** English or the plugin's RECOMMENDED pick. */
    const val LANG_ENGLISH = 0
    /** No language word in the link's name/title. */
    const val LANG_UNKNOWN = 1
    /** Names another language (a Chinese or Spanish broadcast of the same game). */
    const val LANG_OTHER = 2

    private val ENGLISH = Regex("""\benglish\b|recommended|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗""", RegexOption.IGNORE_CASE)
    private val SPANISH = Regex("""\b(spanish|espa[nñ]ol|deportes|tudn|univision|unim[aá]s|telemundo|universo)\b""", RegexOption.IGNORE_CASE)
    private val RECOMMENDED_WORD = Regex("""recommended|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗""", RegexOption.IGNORE_CASE)
    private val OTHER_LANGUAGE = Regex(
        """\b(spanish|espa[nñ]ol|latino|castellano|chinese|mandarin|cantonese|portuguese|portugu[eê]s|""" +
            """arabic|french|fran[cç]ais|german|deutsch|italian|italiano|russian|polish|polski|turkish|t[uü]rk[cç]e|""" +
            """hindi|tamil|telugu|bengali|urdu|korean|japanese|vietnamese|thai|indonesian|malay|dutch|greek|hebrew|""" +
            """persian|farsi|czech|bulgarian|romanian|hungarian|serbian|croatian|ukrainian|swedish|norwegian|danish|""" +
            """finnish)\b|中文|普通话|國語|国语|粤语|español|عربي""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Language group of a link, from its name/title/description: English (or the RECOMMENDED pick) first, no
     * language word next, another language last. [pluginFirst]: the plugin's own first link (its ✅ RECOMMENDED),
     * counted as English. In an app in Spanish, Spanish takes the first place and English the second.
     */
    fun languageRank(s: Stream, pluginFirst: Boolean = false): Int {
        if (pluginFirst) return LANG_ENGLISH
        val text = listOfNotNull(s.name, s.title, s.description).joinToString(" ")
        if (com.nuvio.tv.core.locale.SpanishApp.isOn) return when {
            RECOMMENDED_WORD.containsMatchIn(text) || isSpanish(s) -> LANG_ENGLISH
            ENGLISH.containsMatchIn(text) -> LANG_UNKNOWN
            OTHER_LANGUAGE.containsMatchIn(text) -> LANG_OTHER
            else -> LANG_UNKNOWN
        }
        return when {
            ENGLISH.containsMatchIn(text) -> LANG_ENGLISH
            OTHER_LANGUAGE.containsMatchIn(text) -> LANG_OTHER
            else -> LANG_UNKNOWN
        }
    }

    fun isSpanish(s: Stream): Boolean = SPANISH.containsMatchIn(listOfNotNull(s.name, s.title, s.description).joinToString(" "))

    const val Q_SD = 0
    const val Q_HD = 1
    const val Q_FHD = 2
    const val Q_UHD = 3

    private val Q_UHD_RE = Regex("""\b(2160p?|4k|uhd)\b""", RegexOption.IGNORE_CASE)
    private val Q_FHD_RE = Regex("""\b(1080[pi]?|fhd|full ?hd)\b""", RegexOption.IGNORE_CASE)
    private val Q_HD_RE = Regex("""\b(720p?|hd)\b""", RegexOption.IGNORE_CASE)

    /**
     * Picture quality of a link: the RESOLUTION this TV's check saw in its playlist when it has one, else the
     * name/title (1080p / FHD > 720p / HD > SD or unknown).
     */
    fun quality(s: Stream): Int {
        val h = s.getStreamUrl()?.let(::fresh)?.height?.takeIf { it > 0 } ?: LiveLinkRecord.heightOf(s)
        if (h > 0) return when {
            h >= 2000 -> Q_UHD
            h >= 1000 -> Q_FHD
            h >= 700 -> Q_HD
            else -> Q_SD
        }
        val text = listOfNotNull(s.name, s.title, s.description).joinToString(" ")
        return when {
            Q_UHD_RE.containsMatchIn(text) -> Q_UHD
            Q_FHD_RE.containsMatchIn(text) -> Q_FHD
            Q_HD_RE.containsMatchIn(text) -> Q_HD
            else -> Q_SD
        }
    }

    private val MANUAL_ONLY = Regex("""may show another event|channel feed""", RegexOption.IGNORE_CASE)
    private val RECOMMENDED = Regex("""recommended|𝗥𝗘𝗖𝗢𝗠𝗠𝗘𝗡𝗗𝗘𝗗""", RegexOption.IGNORE_CASE)

    private fun text(s: Stream) = listOfNotNull(s.name, s.title, s.description).joinToString(" ")

    /**
     * A link the plugin lists for a manual choice only: a channel's own feed that may be showing another event
     * ("Channel feed · may show another event"). Never started automatically (tune, fallback, auto-switch): a 1080p
     * beIN channel feed that wasn't carrying Jazz–Warriors once won the quality-first rule.
     */
    fun isManualOnly(s: Stream): Boolean = MANUAL_ONLY.containsMatchIn(text(s))

    fun isRecommended(s: Stream): Boolean = RECOMMENDED.containsMatchIn(text(s))

    const val TIER_RECOMMENDED = 0
    const val TIER_CHECKED = 1
    const val TIER_UNMARKED = 2
    const val TIER_UNSURE = 3
    const val TIER_MANUAL = 9

    /**
     * Where a link may start from: the plugin's ✅ RECOMMENDED, then its other ✅ links (checked, working), then links
     * with no mark (other add-ons), then 🟡 / ⏳ / ❔ ones (slow or unchecked), and manual-only links never.
     */
    fun tier(s: Stream): Int {
        if (isManualOnly(s)) return TIER_MANUAL
        if (isRecommended(s)) return TIER_RECOMMENDED
        val name = s.name.orEmpty().trimStart()
        return when {
            name.startsWith("✅") -> TIER_CHECKED
            name.startsWith("🟡") || name.startsWith("⏳") || name.startsWith("❔") -> TIER_UNSURE
            else -> TIER_UNMARKED
        }
    }

    /** This TV's past evenings with the link's channel: 0 played well, 1 nothing known, 2 kept freezing. */
    fun recordRank(s: Stream): Int = when (LiveLinkRecord.ofChannel(s)) {
        LiveLinkRecord.Verdict.GOOD -> 0
        LiveLinkRecord.Verdict.BAD -> 2
        null -> 1
    }

    /** Measured too slow on this TV (ratio >= [KEEPS_UP]) or stalled here in the last 30 min. */
    fun isKnownBad(channelId: String?, s: Stream): Boolean {
        val url = s.getStreamUrl() ?: return false
        if (isSlow(channelId, url)) return true
        return (fresh(url)?.ratio ?: return false) >= KEEPS_UP
    }

    /**
     * Tune order. 1) The plugin's ✅ RECOMMENDED starts unless this TV measured it slow or it stalled here. 2) Then
     * the other links by [tier]: ✅ before unmarked before 🟡/⏳/❔ (a bad RECOMMENDED drops among the ✅ ones).
     * 3) Inside a tier, by language (speed never lifts a link above a better language group), then links that keep
     * up first — the HIGHEST quality of those, then a long playlist window, then the faster — then unmeasured ones
     * in their order, then links measured too slow, links that stalled on this TV last. 4) Manual-only links
     * ([isManualOnly]) go to the very end and are never auto-picked (see StreamAutoPlaySelector).
     * What earlier evenings showed ([LiveLinkRecord]) counts too: a ✅ link of the best language, in HD, that played well
     * here again and again starts before the plugin's pick, and a pick that kept freezing here drops among the ✅ ones.
     * [pluginOrder]: the list is a plugin's, whose first link is its RECOMMENDED. Measured links get their note.
     */
    fun order(channelId: String?, streams: List<Stream>, pluginOrder: Boolean = false): List<Stream> {
        LiveLinkRecord.remember(streams)
        if (streams.size < 2 && streams.none { note(it.getStreamUrl()) != null }) return streams
        fun bucket(s: Stream): Int {
            val url = s.getStreamUrl()
            if (isSlow(channelId, url)) return 3
            val r = fresh(url ?: return 1) ?: return 1
            return if (r.ratio < KEEPS_UP) 0 else 2
        }
        class Ranked(val index: Int, val stream: Stream, val lang: Int, val bucket: Int, val tier: Int, val record: Int)
        val ranked = streams.mapIndexed { i, st ->
            val b = bucket(st)
            var t = tier(st)
            val record = recordRank(st)
            val lang = languageRank(st, pluginOrder && i == 0)
            if (t == TIER_RECOMMENDED && (b >= 2 || record == 2)) t = TIER_CHECKED        // measured slow / stalled: no longer first
            if (t == TIER_CHECKED && record == 0 && b <= 1 && lang == LANG_ENGLISH && quality(st) >= Q_HD) t = TIER_RECOMMENDED
            Ranked(i, st, lang, if (record == 0 && b == 1) 0 else b, t, record)
        }
        // Per tier, the best language group with a link that is not known to be bad leads.
        val leadLang = ranked.filter { it.bucket <= 1 }.groupBy { it.tier }.mapValues { (_, rs) -> rs.minOf { it.lang } }
        val sorted = ranked.sortedWith(compareBy<Ranked>({ it.tier }, { r ->
            if (leadLang[r.tier] == r.lang) -1 else r.lang
        }, { it.record }, { it.bucket }, { r ->
            if (r.bucket == 0) -quality(r.stream) else 0
        }, { LiveLinkRecord.hint(it.stream) }, { r ->
            val m = r.stream.getStreamUrl()?.let(::fresh)
            if (m != null && m.ratio < KEEPS_UP) (if (m.windowSec >= LONG_WINDOW_SEC) 0 else 1) else 0
        }, { r ->
            val m = r.stream.getStreamUrl()?.let(::fresh)
            if (m != null && m.ratio < KEEPS_UP) m.ratio else 0.0
        }, { it.index })).map { it.stream }
        return sorted.map { st -> annotate(st) }
    }

    private val PLUGIN_NOTES = Regex("Smooth on this TV|Should play OK|May buffer on this TV|Slow on this TV")

    private fun annotate(s: Stream): Stream {
        val note = note(s.getStreamUrl()) ?: return s
        val title = s.title.orEmpty()
        val next = when {
            title.contains(note) -> return s
            PLUGIN_NOTES.containsMatchIn(title) -> title.replace(PLUGIN_NOTES, note)
            title.isBlank() -> note
            else -> "$title · $note"
        }
        return s.copy(title = next)
    }

    /**
     * Measures up to [count] links at once within [budgetMs] in all (the plugin's own check comes first, so this
     * stays short). Results are kept a few minutes, so the second list load of a tune does not measure again.
     */
    suspend fun measure(streams: List<Stream>, count: Int = 3, budgetMs: Long = 2_500L) {
        val todo = streams.asSequence()
            .mapNotNull { s -> s.getStreamUrl()?.let { it to s } }
            .filter { (url, _) -> url.startsWith("http") && fresh(url) == null }
            .distinctBy { it.first }
            .take(count)
            .toList()
        if (todo.isEmpty()) return
        val started = SystemClock.elapsedRealtime()
        withTimeoutOrNull(budgetMs) {
            coroutineScope {
                todo.map { (url, s) ->
                    async(Dispatchers.IO) {
                        runCatching { speedOf(url, s.behaviorHints?.proxyHeaders?.request.orEmpty(), started + budgetMs) }
                            .getOrNull()?.let { results[url] = it }
                    }
                }.awaitAll()
            }
        }
        Log.i(TAG, "measured ${todo.size} links in ${SystemClock.elapsedRealtime() - started} ms: " +
            todo.joinToString { (u, _) -> fresh(u)?.let { "%.2f/%.0fs".format(it.ratio, it.windowSec) } ?: "-" })
    }

    private class Fetched(val body: ByteArray, val finalUrl: String)

    private fun get(url: String, headers: Map<String, String>, deadline: Long): Fetched? {
        val left = (deadline - SystemClock.elapsedRealtime()).toInt()
        if (left < 200) return null
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = left
            readTimeout = left
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (headers.keys.none { it.equals("User-Agent", true) }) setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else Fetched(conn.inputStream.use { it.readBytes() }, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }

    private fun resolve(ref: String, base: String): String = runCatching { URL(URL(base), ref).toString() }.getOrDefault(ref)

    private val EXTINF = Regex("""#EXTINF:([\d.]+)[^\n]*\n\s*([^#\s][^\n]*)""")

    private suspend fun speedOf(url: String, headers: Map<String, String>, deadline: Long): Result? = withContext(Dispatchers.IO) {
        var pl = get(url, headers, deadline) ?: return@withContext null
        var text = String(pl.body)
        var base = pl.finalUrl
        var playedHeight = 0
        if (text.contains("#EXT-X-STREAM-INF")) {                 // master playlist: the best variant, as the plugin does
            val lines = text.lines()
            var best: String? = null
            var bestHeight = -1
            lines.forEachIndexed { i, line ->
                if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
                val h = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val u = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (u.isNotEmpty() && !u.startsWith("#") && h >= bestHeight) { bestHeight = h; best = u }
            }
            playedHeight = bestHeight.coerceAtLeast(0)
            val variant = resolve(best ?: return@withContext null, base)
            pl = get(variant, headers, deadline) ?: return@withContext null
            text = String(pl.body)
            base = pl.finalUrl
        }
        val entries = EXTINF.findAll(text.replace("\r", "")).map { it.groupValues[1].toDouble() to it.groupValues[2].trim() }.toList()
        if (entries.isEmpty()) return@withContext null
        val window = entries.sumOf { it.first }
        val k = (entries.size - 2).coerceAtLeast(0)             // a recent segment, not the very newest (still growing)
        val t0 = SystemClock.elapsedRealtime()
        val seg = get(resolve(entries[k].second, base), headers, deadline) ?: return@withContext null
        if (seg.body.isEmpty()) return@withContext null
        val took = (SystemClock.elapsedRealtime() - t0) / 1000.0
        val dur = entries[k].first.takeIf { it > 0 } ?: 6.0
        Result(took / dur, window, SystemClock.elapsedRealtime(), height = playedHeight)
    }
}
