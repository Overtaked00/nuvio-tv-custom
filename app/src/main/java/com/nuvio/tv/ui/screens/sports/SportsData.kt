package com.nuvio.tv.ui.screens.sports

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.core.sync.IGuaniLocalSync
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

/** How early a game can be started (pre-game shows, warm-ups). */
const val PREGAME_MS = 60 * 60_000L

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
    /** Period (quarter, half, period, inning); 0 when unknown. */
    val period: Int = 0,
    /** Game clock in seconds: time left in the period (soccer: minutes played × 60); null when unknown. */
    val clockSec: Int? = null,
    /** Full league name for section headers ("Premier League"); our league text for games ESPN doesn't list. */
    val leagueName: String = league,
    /** Soccer: 1-10 for the top leagues (Premier League first), 50 for the rest, 99 for games ESPN doesn't list. */
    val rank: Int = 0,
    val leagueLogo: String? = null,
) {
    val isLive get() = state == "in"
    val isUpcoming get() = state == "pre"
    val isFinal get() = state == "post"
    val hasLinks get() = streamId != null && links != 0
    /** Within an hour of the start: the pre-game show is usually on and the sources already carry the stream. */
    val isPregame get() = isUpcoming && (startMs?.let { it - System.currentTimeMillis() <= PREGAME_MS } ?: false)
    /** OK plays it: live (or in its pre-game hour), and a source carries it. */
    val playable get() = (isLive || isPregame) && hasLinks

    /** Keys used for "My teams": league + abbreviation (pro), league + full name (college, soccer). */
    fun teamKeys(): List<Pair<String, String>> = listOfNotNull(away, home).map { teamKey(it) to it.short.ifBlank { it.name } }

    fun teamKey(t: SportsTeam): String {
        val lg = if (league == "NCAAW") "NCAAB" else league
        return if (league in setOf("NFL", "NBA", "NHL", "MLB")) "$lg:${t.abbr}" else "$lg:${t.name}"
    }
}

data class SportsBoard(val games: List<SportsGame>, val loadedAtMs: Long)

object SportsRepository {
    @Volatile private var board: SportsBoard? = null

    /** The last board; in an app in Spanish, its football games only (the language can change while the app runs). */
    var cached: SportsBoard?
        get() = board?.let(::shown)
        internal set(value) { board = value }

    private fun shown(b: SportsBoard): SportsBoard =
        if (SpanishApp.isOn) b.copy(games = b.games.filter(::isFootball)) else b

    /**
     * ESPN's games are football for sure. For the others the server guesses from the league's name, and "Serie A1",
     * "Superliga" or "Bundesliga Women" can be volleyball or basketball: only names that say football stay.
     */
    internal fun isFootball(g: SportsGame): Boolean =
        g.cat == "soccer" && (g.kind != "extra" || FOOTBALL.containsMatchIn(g.leagueName))

    /** "Liga Nacional de Básquet": the server's guess from "Liga" is soccer, the league's own name says otherwise. */
    internal fun isOtherBallGame(g: SportsGame): Boolean = g.kind == "extra" && OTHER_BALL.containsMatchIn("${g.leagueName} ${g.league}")

    private val OTHER_BALL = Regex("""b[aá]squet|basket|baloncesto|v[oó]l[ei]|volley|handball|balonmano""", RegexOption.IGNORE_CASE)

    private val FOOTBALL = Regex(
        """soccer|f[uú]tbol|ecuador|liga ?pro\b|copa|libertadores|sudamericana|conmebol|concacaf|uefa|liga mx|primera|segunda|""" +
            """serie b\b|premier league|championship|\bpro league|ligue|la ?liga\b|eredivisie|\bmls\b|friendl|amistoso|world cup|mundial""",
        RegexOption.IGNORE_CASE
    )

    /** In Spanish the server also sends Ecuador's league and the Sudamericana. */
    private fun scoresUrl(): String = if (SpanishApp.isOn) "$SCORES_URL?lang=es" else SCORES_URL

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
                period = g.optInt("period", 0),
                clockSec = if (!g.has("clock") || g.isNull("clock")) null else g.optInt("clock"),
                leagueName = g.str("lgName") ?: g.optString("lg", ""),
                rank = g.optInt("rank", 0),
                leagueLogo = g.str("lgLogo"),
            )
        }
        return SportsBoard(out, System.currentTimeMillis())
    }

    /** The scoreboard game a "sports:…" stream id belongs to (search results know games by that id). */
    suspend fun gameForStreamId(streamId: String): SportsGame? {
        cached?.games?.firstOrNull { it.streamId.equals(streamId, true) }?.let { return it }
        return load()?.games?.firstOrNull { it.streamId.equals(streamId, true) }
    }

    /** Today's board; on a network failure the last good copy. */
    suspend fun load(): SportsBoard? = withContext(Dispatchers.IO) {
        val fresh = runCatching {
            val conn = (URL(scoresUrl()).openConnection() as HttpURLConnection).apply {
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
        fresh?.takeIf { it.games.isNotEmpty() }?.let(::shown) ?: cached ?: fresh
    }
}

/**
 * The viewer's followed teams, game alerts and alert settings (small, so SharedPreferences, like LiveTvStore), one
 * copy per profile; synced to the Nuvio account through [IGuaniLocalSync] (all but the announced list).
 */
object SportsStore {
    private val prefs: SharedPreferences? get() = IGuaniLocalSync.prefs(IGuaniLocalSync.SPORTS_PREFS)

    fun init(context: Context) = IGuaniLocalSync.init(context)

    fun teams(): Set<String> = prefs?.getStringSet("teams", emptySet()).orEmpty()

    fun isFollowed(key: String) = key in teams()

    /** Toggles; returns the new state. */
    fun toggle(key: String): Boolean {
        val now = teams().toMutableSet()
        val on = if (key in now) { now.remove(key); false } else { now.add(key); true }
        prefs?.edit()?.putStringSet("teams", now)?.apply()
        IGuaniLocalSync.changed()
        return on
    }

    fun isMyGame(g: SportsGame, followed: Set<String> = teams()): Boolean =
        followed.isNotEmpty() && listOfNotNull(g.away, g.home).any { g.teamKey(it) in followed }

    private fun toggleIn(name: String, id: String): Boolean {
        val now = prefs?.getStringSet(name, emptySet()).orEmpty().toMutableSet()
        val on = if (id in now) { now.remove(id); false } else { now.add(id); true }
        prefs?.edit()?.putStringSet(name, now)?.apply()
        IGuaniLocalSync.changed()
        return on
    }

    /** Games the viewer asked "Alert me if it's close" for (ESPN game ids). */
    fun closeAlerts(): Set<String> = prefs?.getStringSet("close", emptySet()).orEmpty()
    fun toggleCloseAlert(id: String) = toggleIn("close", id)

    /** Games the viewer asked "Remind me at kick-off" for. */
    fun reminders(): Set<String> = prefs?.getStringSet("remind", emptySet()).orEmpty()
    fun toggleReminder(id: String) = toggleIn("remind", id)

    var muted: Boolean
        get() = prefs?.getBoolean("muted", false) ?: false
        set(v) { prefs?.edit()?.putBoolean("muted", v)?.apply(); IGuaniLocalSync.changed() }

    /** Optional score ticker at the bottom of the app (off by default). */
    var ticker: Boolean
        get() = prefs?.getBoolean("ticker", false) ?: false
        set(v) { prefs?.edit()?.putBoolean("ticker", v)?.apply(); IGuaniLocalSync.changed() }

    /** Something to watch for: followed teams, alerts, reminders or the ticker. */
    fun anythingWatched(): Boolean = teams().isNotEmpty() || closeAlerts().isNotEmpty() || reminders().isNotEmpty() || ticker

    fun announced(key: String): Boolean = key in prefs?.getStringSet("announced", emptySet()).orEmpty()

    fun markAnnounced(key: String) {
        val s = (prefs?.getStringSet("announced", emptySet()).orEmpty() + key).toList().takeLast(200).toSet()
        prefs?.edit()?.putStringSet("announced", s)?.apply()
    }
}

// ---------- game page ----------

data class GameLeader(val team: String, val stat: String, val value: String, val name: String, val headshot: String?)
data class GamePlay(val text: String, val clock: String, val period: String, val score: String)

data class GameDetail(
    val state: String,
    val detail: String,
    val startMs: Long?,
    val network: String,
    val away: SportsTeam?,
    val home: SportsTeam?,
    /** Home team's chance to win, 0-100, when ESPN has it. */
    val winHome: Double?,
    val odds: String?,
    val leaders: List<GameLeader>,
    val plays: List<GamePlay>,
)

object GameRepository {
    private const val BASE = "https://nuvio-sports.nuvio-cw.workers.dev/game/"

    private fun JSONObject.str(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

    private fun team(o: JSONObject?): SportsTeam? {
        o ?: return null
        val c = o.str("color")?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000L or it }
        return SportsTeam(o.optString("name", ""), o.optString("short", ""), o.optString("abbr", ""), c, null, o.str("logo"), o.str("score"))
    }

    /** [gameId] is the scoreboard id "espn:<LEAGUE>:<event>". */
    suspend fun load(gameId: String): GameDetail? = withContext(Dispatchers.IO) {
        val parts = gameId.split(":")
        if (parts.size != 3 || parts[0] != "espn") return@withContext null
        runCatching {
            val conn = (URL("$BASE${parts[1]}/${parts[2]}.json").openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "iGuani-TV")
            }
            try {
                if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val ls = o.optJSONArray("leaders")
                val ps = o.optJSONArray("plays")
                GameDetail(
                    state = o.optString("state", "pre"),
                    detail = o.optString("detail", ""),
                    startMs = if (o.isNull("start")) null else o.optLong("start").takeIf { it > 0 },
                    network = o.optString("net", ""),
                    away = team(o.optJSONObject("away")),
                    home = team(o.optJSONObject("home")),
                    winHome = if (o.isNull("winHome") || !o.has("winHome")) null else o.optDouble("winHome"),
                    odds = o.str("odds"),
                    leaders = if (ls == null) emptyList() else (0 until ls.length()).mapNotNull { i ->
                        val l = ls.optJSONObject(i) ?: return@mapNotNull null
                        GameLeader(l.optString("team"), l.optString("stat"), l.optString("value"), l.optString("name"), l.str("headshot"))
                    },
                    plays = if (ps == null) emptyList() else (0 until ps.length()).mapNotNull { i ->
                        val p = ps.optJSONObject(i) ?: return@mapNotNull null
                        GamePlay(p.optString("text"), p.optString("clock"), p.optString("period"), p.optString("score"))
                    },
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
