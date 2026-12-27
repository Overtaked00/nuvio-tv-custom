package com.nuvio.tv.ui.screens.livetv

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.sync.IGuaniLocalSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime

/**
 * iGuani Live TV: the channel guide (channels with what's on now / next), plus the viewer's favourites, recent
 * channels, watch counts and reminders. The guide comes from the Sports worker ([GUIDE_URL]); every channel id is a
 * "sports:" id, so the existing stream path (iGuani Live plugin + auto-play with fallback) plays it.
 */
const val GUIDE_URL = "https://nuvio-sports.nuvio-cw.workers.dev/live/guide.json?latino=1"

data class LiveProgram(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val sub: String?,
    val desc: String?,
    val img: String?,
    val isNew: Boolean,
    /** False when the guide gave no isNew flag for this airing (then TMDB's air dates decide, see LiveTvReminders). */
    val newKnown: Boolean = true,
)

/** iGuani in Spanish: a channel with no schedule gets one 12-hour entry with its own name, whose times mean nothing. */
internal fun LiveProgram.hasNoTimes(channel: LiveChannel?): Boolean =
    com.nuvio.tv.core.locale.SpanishApp.isOn && title == channel?.name && endMs - startMs >= 11 * 3_600_000L

data class LiveChannel(
    val id: String,
    val num: Int,
    val name: String,
    val cat: String,
    val logo: String?,
    val live: Boolean,
    val programs: List<LiveProgram>,
    /** Set on the Latin American channels ("Ecuador", "Novelas"...): only an app in Spanish shows them. */
    val region: String? = null,
) {
    /** What is on at [now], or the next thing coming up when nothing is on. */
    fun nowProgram(now: Long): LiveProgram? =
        programs.firstOrNull { it.startMs <= now && now < it.endMs } ?: programs.firstOrNull { it.startMs > now }

    fun upNext(now: Long, count: Int = 3): List<LiveProgram> {
        val cur = nowProgram(now) ?: return emptyList()
        return programs.filter { it.startMs >= cur.endMs }.take(count)
    }
}

/**
 * The programme's OWN picture, or null when it has none: the guide sets img to the channel logo when TMDB has no
 * picture, and a logo drawn as show art (ContentScale.Crop) comes out stretched and cropped. Callers draw the logo
 * centered on a dark panel instead.
 */
fun LiveProgram.ownImage(channel: LiveChannel?): String? {
    val i = img?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val logo = channel?.logo?.trim()?.takeIf { it.isNotEmpty() } ?: return i
    fun norm(u: String) = u.substringAfter("://").trimEnd('/').lowercase()
    return if (norm(i) == norm(logo)) null else i
}

data class LiveGuide(val updatedMs: Long, val categories: List<String>, val channels: List<LiveChannel>)

/** The button for Univision, Telemundo and the other US channels, in an app in Spanish. */
internal const val US_IN_SPANISH = "Estados Unidos"

object LiveTvRepository {
    @Volatile private var guide: LiveGuide? = null

    /** The last guide; in an app in Spanish, the US channels in Spanish and the Latin American ones (the language can change while the app runs). */
    var cached: LiveGuide?
        get() = guide?.let(::shown)
        private set(value) { guide = value }

    internal fun shown(g: LiveGuide): LiveGuide =
        g.copy(channels = if (SpanishApp.isOn) {
            g.channels.filter { it.region != null || it.cat == "Spanish" }.map { if (it.region == null) it.copy(cat = US_IN_SPANISH) else it }
        } else {
            g.channels.filter { it.region == null }
        })
    @Volatile private var cachedAtMs = 0L

    private fun parseTime(s: String?): Long {
        if (s.isNullOrBlank()) return 0L
        return runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .recoverCatching { Instant.parse(s).toEpochMilli() }
            .getOrDefault(0L)
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

    fun parse(text: String): LiveGuide {
        val parseNow = System.currentTimeMillis()
        val root = JSONObject(text)
        val cats = root.optJSONArray("categories") ?: JSONArray()
        val chans = root.optJSONArray("channels") ?: JSONArray()
        val channels = ArrayList<LiveChannel>(chans.length())
        for (i in 0 until chans.length()) {
            val c = chans.optJSONObject(i) ?: continue
            val progs = c.optJSONArray("programs") ?: JSONArray()
            val list = ArrayList<LiveProgram>(progs.length())
            for (j in 0 until progs.length()) {
                val p = progs.optJSONObject(j) ?: continue
                val start = parseTime(p.optStringOrNull("start"))
                val end = parseTime(p.optStringOrNull("end"))
                if (start <= 0L || end <= start) continue
                if (end <= parseNow) continue          // already over (a saved guide can be hours old)
                list += LiveProgram(
                    startMs = start,
                    endMs = end,
                    title = p.optString("title", "").ifBlank { "Live" },
                    sub = p.optStringOrNull("sub"),
                    desc = p.optStringOrNull("desc"),
                    img = p.optStringOrNull("img"),
                    isNew = p.optBoolean("isNew", false),
                    newKnown = p.has("isNew") && !p.isNull("isNew"),
                )
            }
            val id = c.optString("id", "")
            if (id.isBlank()) continue
            channels += LiveChannel(
                id = id,
                num = c.optInt("num", 0),
                name = c.optString("name", "").ifBlank { id },
                cat = c.optString("cat", ""),
                logo = c.optStringOrNull("logo"),
                live = c.optBoolean("live", false),
                programs = list.sortedBy { it.startMs },
                region = c.optStringOrNull("region"),
            )
        }
        return LiveGuide(
            updatedMs = parseTime(root.optStringOrNull("updated")),
            categories = (0 until cats.length()).mapNotNull { cats.optString(it, "").takeIf { s -> s.isNotBlank() } },
            channels = channels.sortedBy { it.num },
        )
    }

    private const val DISK_FILE = "livetv_guide.json"

    /**
     * The last guide saved on this TV, for an instant first paint (stale-while-revalidate): programmes already over
     * are left out, and it counts as old, so the next [load] still fetches a fresh one. Null when there is none.
     */
    suspend fun diskCopy(context: Context): LiveGuide? = withContext(Dispatchers.IO) {
        cached?.let { return@withContext it }
        val file = java.io.File(context.filesDir, DISK_FILE)
        if (!file.exists()) return@withContext null
        runCatching { parse(file.readText()) }.getOrNull()?.takeIf { it.channels.isNotEmpty() }?.also {
            if (cached == null) { cached = it; cachedAtMs = 0L }
        }?.let(::shown)
    }

    /** The guide, at most [maxAgeMs] old. On a network failure: the last good copy, or (debug builds) the sample. */
    suspend fun load(context: Context, maxAgeMs: Long = 10 * 60_000L, force: Boolean = false): LiveGuide? =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            cached?.let { if (!force && now - cachedAtMs < maxAgeMs) return@withContext it }
            val fresh = runCatching {
                val conn = (URL(GUIDE_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "iGuani-TV")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    parse(text).also { g ->
                        if (g.channels.isNotEmpty()) runCatching {
                            val tmp = java.io.File(context.filesDir, "$DISK_FILE.tmp")
                            tmp.writeText(text)
                            tmp.renameTo(java.io.File(context.filesDir, DISK_FILE))
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            val latest = fresh?.takeIf { it.channels.isNotEmpty() }?.let(::shown)
                ?: cached
                ?: if (BuildConfig.DEBUG) runCatching {
                    parse(context.assets.open("livetv_sample.json").bufferedReader().use { it.readText() })
                }.getOrNull() else null
            if (fresh != null && fresh.channels.isNotEmpty()) {
                cached = fresh
                cachedAtMs = now
            }
            latest
        }
}

/**
 * Favourites, recent channels, watch counts and reminders (small, so SharedPreferences), one copy per profile.
 * Favourites, recent channels and reminders sync to the Nuvio account through [IGuaniLocalSync].
 */
object LiveTvStore {
    private val prefs: SharedPreferences? get() = IGuaniLocalSync.prefs(IGuaniLocalSync.LIVE_PREFS)

    fun init(context: Context) = IGuaniLocalSync.init(context)

    private fun set(key: String): Set<String> = prefs?.getStringSet(key, emptySet()).orEmpty()

    fun favorites(): Set<String> = set("favorites")

    fun isFavorite(id: String) = id in favorites()

    /** Toggles; returns the new state. */
    fun toggleFavorite(id: String): Boolean {
        val now = favorites().toMutableSet()
        val on = if (id in now) { now.remove(id); false } else { now.add(id); true }
        prefs?.edit()?.putStringSet("favorites", now)?.apply()
        IGuaniLocalSync.changed()
        return on
    }

    fun recent(): List<String> =
        prefs?.getString("recent", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    fun watchCount(id: String): Int = prefs?.getInt("count_$id", 0) ?: 0

    fun recordWatch(id: String) {
        val list = (listOf(id) + recent().filter { it != id }).take(8)
        prefs?.edit()
            ?.putString("recent", list.joinToString("\n"))
            ?.putInt("count_$id", watchCount(id) + 1)
            ?.apply()
        IGuaniLocalSync.changed()
    }

    // ---------- reminders ----------
    data class Reminder(
        val channelId: String,
        val channelName: String,
        val channelNum: Int,
        val title: String,
        val startMs: Long,
        /** "Every new episode": matches any NEW airing of [title] on this channel. */
        val everyNew: Boolean,
        /** When it was set (0 = unknown): set less than 5 min before the start, it pops at the start. */
        val setAtMs: Long = 0L,
    ) {
        val key: String get() = if (everyNew) "rule|$channelId|$title" else "once|$channelId|$startMs"
    }

    fun reminders(): List<Reminder> {
        val raw = prefs?.getString("reminders", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Reminder(
                    channelId = o.optString("channelId"),
                    channelName = o.optString("channelName"),
                    channelNum = o.optInt("channelNum"),
                    title = o.optString("title"),
                    startMs = o.optLong("startMs"),
                    everyNew = o.optBoolean("everyNew"),
                    setAtMs = o.optLong("setAt", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(list: List<Reminder>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("channelId", r.channelId); put("channelName", r.channelName); put("channelNum", r.channelNum)
                put("title", r.title); put("startMs", r.startMs); put("everyNew", r.everyNew)
                if (r.setAtMs > 0L) put("setAt", r.setAtMs)
            })
        }
        prefs?.edit()?.putString("reminders", arr.toString())?.apply()
        IGuaniLocalSync.changed()
    }

    fun addReminder(r: Reminder) = save(reminders().filter { it.key != r.key } + r)

    fun removeReminder(key: String) = save(reminders().filter { it.key != key })

    /** A series reminder ("every new episode") for [title] on this channel is set. */
    fun followsShow(channelId: String, title: String): Boolean =
        reminders().any { it.everyNew && it.channelId == channelId && it.title.equals(title, true) }

    /** Turns the series reminder for [title] on this channel on or off; returns the new state. */
    fun toggleFollowShow(channelId: String, channelName: String, channelNum: Int, title: String, startMs: Long): Boolean {
        if (followsShow(channelId, title)) {
            save(reminders().filterNot { it.everyNew && it.channelId == channelId && it.title.equals(title, true) })
            return false
        }
        addReminder(Reminder(channelId, channelName, channelNum, title, startMs, everyNew = true))
        return true
    }

    fun hasReminder(channelId: String, title: String, startMs: Long): Boolean = reminders().any {
        it.channelId == channelId && (it.startMs == startMs || (it.everyNew && it.title == title))
    }

    /** One-time reminders whose show has started more than an hour ago are dropped. */
    fun pruneOld(now: Long) = save(reminders().filter { it.everyNew || it.startMs > now - 3_600_000L })

    // already-announced airings, so a reminder pops once
    fun announced(airingKey: String): Boolean = airingKey in set("announced")

    fun markAnnounced(airingKey: String) {
        val s = (set("announced") + airingKey).toList().takeLast(200).toSet()
        prefs?.edit()?.putStringSet("announced", s)?.apply()
    }
}

/**
 * The channel list the viewer is surfing (the current guide category), so the player can go to the
 * previous / next channel and back to the last one.
 */
object LiveTvSession {
    @Volatile var channels: List<LiveChannel> = emptyList()
    @Volatile var currentId: String? = null
    @Volatile var lastId: String? = null
    /** True right after a ▲/▼ channel change: one Back then returns to the last channel instead of leaving. */
    @Volatile var backZapAvailable: Boolean = false
    /** Set when a channel was reached by zapping, so the player shows its now/next banner once. */
    @Volatile var bannerFor: String? = null

    fun start(list: List<LiveChannel>, channel: LiveChannel) {
        channels = list
        backZapAvailable = false
        if (currentId != null && currentId != channel.id) lastId = currentId
        currentId = channel.id
    }

    /** Any iGuani Live id: a 24/7 channel or a single live game ("sports:…"). */
    fun isLiveId(videoId: String?): Boolean = videoId?.startsWith("sports:", ignoreCase = true) == true

    fun isLiveChannel(videoId: String?): Boolean =
        videoId != null && videoId.startsWith("sports:", ignoreCase = true) && channels.any { it.id == videoId }

    fun channel(id: String?): LiveChannel? = channels.firstOrNull { it.id == id }

    /** The channel [delta] places from [fromId] in the surfing list (wraps around). */
    fun neighbour(fromId: String, delta: Int): LiveChannel? {
        val list = channels
        if (list.isEmpty()) return null
        val i = list.indexOfFirst { it.id == fromId }
        if (i < 0) return list.first()
        return list[((i + delta) % list.size + list.size) % list.size]
    }
}
