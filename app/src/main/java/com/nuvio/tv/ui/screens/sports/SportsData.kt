package com.nuvio.tv.ui.screens.sports

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * iGuani Sports screen data: today's scoreboard from the Sports worker ([SCORES_URL]), which reads ESPN's public
 * scoreboards and matches each game to our stream game ("sports:<key>", plays through the same stream path as the
 * Home sports tiles). Live games we carry that ESPN doesn't list come as simple cards (kind = "extra").
 */
const val SCORES_URL = "https://nuvio-sports.nuvio-cw.workers.dev/scores.json"

data class SportsTeam(
    val name: String,
    val short: String,
    val abbr: String,
    val color: Long?,
    val alt: Long?,
    val logo: String?,
    val score: String?,
)

data class SportsGame(
    val id: String,
    /** League tag shown on the card: NFL, NBA, NCAAB, NCAAW, NHL, EPL, MLS, UCL, MLB, UFC, F1, or our league name. */
    val league: String,
    /** Our category: nfl, nba, ncaab, nhl, soccer, fights, motorsport, mlb, ncaaf, cricket, more… */
    val cat: String,
    /** "team" (two teams), "event" (UFC card, F1 race) or "extra" (a live game ESPN doesn't list). */
    val kind: String,
    /** "pre", "in" or "post". */
    val state: String,
    val detail: String,
    val startMs: Long?,
    val network: String,
    val title: String,
    val away: SportsTeam?,
    val home: SportsTeam?,
    val fighters: List<String>,
    val poster: String?,
    /** "sports:<key>" when we have links for this game. */
    val streamId: String?,
    /** Number of checked links; -1 = has sources, not counted yet; 0 = none. */
    val links: Int,
) {
    val isLive get() = state == "in"
    val isUpcoming get() = state == "pre"
    val isFinal get() = state == "post"
    val hasLinks get() = streamId != null && links != 0
    /** OK plays it: live, and a source carries it. */
    val playable get() = isLive && hasLinks

    /** Keys used for "My teams": league + abbreviation (pro), league + full name (college, soccer). */
    fun teamKeys(): List<Pair<String, String>> = listOfNotNull(away, home).map { teamKey(it) to it.short.ifBlank { it.name } }

    fun teamKey(t: SportsTeam): String {
        val lg = if (league == "NCAAW") "NCAAB" else league
        return if (league in setOf("NFL", "NBA", "NHL", "MLB")) "$lg:${t.abbr}" else "$lg:${t.name}"
    }
}

data class SportsBoard(val games: List<SportsGame>, val loadedAtMs: Long)

object SportsRepository {
    @Volatile var cached: SportsBoard? = null
        private set

    private fun JSONObject.str(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

    private fun parseColor(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        val hex = s.removePrefix("#")
        if (hex.length != 6) return null
        return hex.toLongOrNull(16)?.let { 0xFF000000L or it }
    }

    private fun team(o: JSONObject?): SportsTeam? {
        o ?: return null
        return SportsTeam(
            name = o.optString("name", ""),
            short = o.optString("short", ""),
            abbr = o.optString("abbr", ""),
            color = parseColor(o.str("color")),
            alt = parseColor(o.str("alt")),
            logo = o.str("logo"),
            score = o.str("score"),
        )
    }

    fun parse(text: String): SportsBoard {
        val root = JSONObject(text)
        val arr = root.optJSONArray("games")
        val out = ArrayList<SportsGame>(arr?.length() ?: 0)
        if (arr != null) for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val f = g.optJSONArray("fighters")
            val id = g.optString("id", "")
            if (id.isBlank()) continue
            out += SportsGame(
                id = id,
                league = g.optString("lg", ""),
                cat = g.optString("cat", "more"),
                kind = g.optString("kind", "team"),
                state = g.optString("state", "pre"),
                detail = g.optString("detail", ""),
                startMs = if (g.isNull("start") || !g.has("start")) null else g.optLong("start").takeIf { it > 0 },
                network = g.optString("net", ""),
                title = g.optString("title", ""),
                away = team(g.optJSONObject("away")),
                home = team(g.optJSONObject("home")),
                fighters = if (f == null) emptyList() else (0 until f.length()).map { f.optString(it, "") }.filter { it.isNotBlank() },
                poster = g.str("poster"),
                streamId = g.str("streamId"),
                links = if (g.isNull("links") || !g.has("links")) 0 else g.optInt("links", 0),
            )
        }
        return SportsBoard(out, System.currentTimeMillis())
    }

    /** Today's board; on a network failure the last good copy. */
    suspend fun load(): SportsBoard? = withContext(Dispatchers.IO) {
        val fresh = runCatching {
            val conn = (URL(SCORES_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "iGuani-TV")
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                parse(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (fresh != null && fresh.games.isNotEmpty()) cached = fresh
        fresh?.takeIf { it.games.isNotEmpty() } ?: cached ?: fresh
    }
}

/** The viewer's followed teams (small, so SharedPreferences, like LiveTvStore). */
object SportsStore {
    private const val PREFS = "iguani_sports"
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun teams(): Set<String> = prefs?.getStringSet("teams", emptySet()).orEmpty()

    fun isFollowed(key: String) = key in teams()

    /** Toggles; returns the new state. */
    fun toggle(key: String): Boolean {
        val now = teams().toMutableSet()
        val on = if (key in now) { now.remove(key); false } else { now.add(key); true }
        prefs?.edit()?.putStringSet("teams", now)?.apply()
        return on
    }

    fun isMyGame(g: SportsGame, followed: Set<String> = teams()): Boolean =
        followed.isNotEmpty() && listOfNotNull(g.away, g.home).any { g.teamKey(it) in followed }
}
