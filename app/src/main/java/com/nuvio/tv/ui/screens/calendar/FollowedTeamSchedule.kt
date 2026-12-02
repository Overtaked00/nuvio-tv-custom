package com.nuvio.tv.ui.screens.calendar

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import com.nuvio.tv.ui.screens.sports.SportsGame
import com.nuvio.tv.ui.screens.sports.SportsRepository
import com.nuvio.tv.ui.screens.sports.SportsStore
import com.nuvio.tv.ui.screens.sports.SportsTeam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime

/**
 * iGuani: the next 7 days of games of the viewer's followed teams (SportsStore.teams(), keys like "NBA:LAL" or
 * "NCAAB:Duke Blue Devils"), from ESPN's public team schedule (site.api.espn.com/…/teams/<team>/schedule).
 * One request per followed team, only when the Calendar opens and that team's copy on disk is older than 6 h.
 * College / soccer keys carry a team NAME: its ESPN id is looked up once from the league's team list and kept.
 */
object FollowedTeamSchedule {
    private const val TAG = "FollowedSchedule"
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val TTL_MS = 6 * 60 * 60_000L
    private const val DAYS_MS = 7 * 24 * 60 * 60_000L

    /** Upcoming games (soonest first) of followed teams; the Calendar strip and week view read it. */
    val games = mutableStateOf<List<SportsGame>>(emptyList())

    /** Our league tag -> ESPN sport/league path and our sports category. */
    private val LEAGUES = mapOf(
        "NFL" to ("football/nfl" to "nfl"),
        "NBA" to ("basketball/nba" to "nba"),
        "WNBA" to ("basketball/wnba" to "nba"),
        "NHL" to ("hockey/nhl" to "nhl"),
        "MLB" to ("baseball/mlb" to "mlb"),
        "NCAAF" to ("football/college-football" to "ncaaf"),
        "NCAAB" to ("basketball/mens-college-basketball" to "ncaab"),
        "EPL" to ("soccer/eng.1" to "soccer"),
        "MLS" to ("soccer/usa.1" to "soccer"),
        "UCL" to ("soccer/uefa.champions" to "soccer"),
    )
    /** Leagues whose team keys hold the abbreviation, which ESPN takes as the team in the URL. */
    private val BY_ABBR = setOf("NFL", "NBA", "WNBA", "NHL", "MLB")

    private fun dir(context: Context) = File(context.cacheDir, "followed_schedule").apply { mkdirs() }
    private fun safe(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_")

    private fun get(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "iGuani-TV")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.onFailure { Log.w(TAG, "fetch failed: $url (${it.message})") }.getOrNull()

    /** The ESPN team id for a team NAME (college, soccer); looked up once per league, then kept on disk. */
    private fun teamIdByName(context: Context, league: String, path: String, name: String): String? {
        val idFile = File(dir(context), "id_${safe(league)}_${safe(name)}.txt")
        idFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val text = get("${BASE}$path/teams?limit=1000") ?: return null
        val teams = runCatching {
            JSONObject(text).optJSONArray("sports")?.optJSONObject(0)?.optJSONArray("leagues")?.optJSONObject(0)?.optJSONArray("teams")
        }.getOrNull() ?: return null
        val wanted = name.trim()
        var best: String? = null
        for (i in 0 until teams.length()) {
            val t = teams.optJSONObject(i)?.optJSONObject("team") ?: continue
            val id = t.optString("id").takeIf { it.isNotBlank() } ?: continue
            if (t.optString("displayName").equals(wanted, true)) { best = id; break }
            if (best == null && (t.optString("location").equals(wanted, true) || t.optString("shortDisplayName").equals(wanted, true) ||
                    t.optString("name").equals(wanted, true))) best = id
        }
        best?.let { idFile.writeText(it) }
        return best
    }

    private fun parseTime(s: String): Long? =
        runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(s.removeSuffix("Z") + ":00Z").toEpochMilli() }.getOrNull()

    private fun team(c: JSONObject?): SportsTeam? {
        val t = c?.optJSONObject("team") ?: return null
        val logo = t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.isNotBlank() }
            ?: t.optString("logo").takeIf { it.isNotBlank() }
        return SportsTeam(
            name = t.optString("displayName"),
            short = t.optString("shortDisplayName").ifBlank { t.optString("name") },
            abbr = t.optString("abbreviation"),
            color = null, alt = null, logo = logo, score = null,
        )
    }

    private fun network(comp: JSONObject): String {
        val b: JSONArray = comp.optJSONArray("broadcasts") ?: return ""
        // national TV first (ESPN, TNT…), then any TV, then streaming / local
        val list = (0 until b.length()).mapNotNull { b.optJSONObject(it) }
        fun rank(o: JSONObject): Int {
            val national = o.optJSONObject("market")?.optString("type").equals("National", true)
            val tv = o.optJSONObject("type")?.optString("shortName").equals("TV", true)
            return (if (national) 0 else 2) + (if (tv) 0 else 1)
        }
        for (o in list.sortedBy { rank(it) }) {
            val n = o.optJSONObject("media")?.optString("shortName")?.takeIf { it.isNotBlank() }
                ?: o.optJSONArray("names")?.optString(0)?.takeIf { it.isNotBlank() }
            if (n != null) return n
        }
        return ""
    }

    private fun parse(text: String, league: String, cat: String, now: Long): List<SportsGame> {
        val events = runCatching { JSONObject(text).optJSONArray("events") }.getOrNull() ?: return emptyList()
        val out = ArrayList<SportsGame>()
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val id = e.optString("id").takeIf { it.isNotBlank() } ?: continue
            val start = parseTime(e.optString("date")) ?: continue
            if (start < now - 4 * 60 * 60_000L || start > now + DAYS_MS) continue
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val state = comp.optJSONObject("status")?.optJSONObject("type")?.optString("state")?.takeIf { it.isNotBlank() } ?: "pre"
            if (state == "post") continue
            val cs = comp.optJSONArray("competitors") ?: continue
            var away: SportsTeam? = null
            var home: SportsTeam? = null
            for (k in 0 until cs.length()) {
                val c = cs.optJSONObject(k) ?: continue
                if (c.optString("homeAway") == "home") home = team(c) else away = team(c)
            }
            out += SportsGame(
                id = "espn:$league:$id",
                league = league,
                cat = cat,
                kind = "team",
                state = state,
                detail = "",
                startMs = start,
                network = network(comp),
                title = e.optString("shortName").ifBlank { e.optString("name") },
                away = away,
                home = home,
                fighters = emptyList(),
                poster = null,
                streamId = null,
                links = 0,
            )
        }
        return out
    }

    /** Loads (from disk when fresh, else ESPN) every followed team's next 7 days into [games]. */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        SportsStore.init(context)
        val now = System.currentTimeMillis()
        val all = LinkedHashMap<String, SportsGame>()
        for (key in SportsStore.teams()) {
            val league = key.substringBefore(':')
            val who = key.substringAfter(':', "").trim()
            val (path, cat) = LEAGUES[league] ?: continue
            if (who.isEmpty()) continue
            val file = File(dir(context), "sched_${safe(key)}.json")
            val text = if (file.exists() && now - file.lastModified() < TTL_MS) {
                runCatching { file.readText() }.getOrNull()
            } else {
                val team = if (league in BY_ABBR) who.lowercase() else teamIdByName(context, league, path, who)
                team?.let { get("${BASE}$path/teams/$it/schedule") }?.also { runCatching { file.writeText(it) } }
                    ?: runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()   // stale copy beats nothing
            } ?: continue
            parse(text, league, cat, now).forEach { all.putIfAbsent(it.id, it) }
        }
        games.value = all.values.sortedBy { it.startMs ?: Long.MAX_VALUE }
    }

    /** "Lakers vs Rockets": the followed team first. */
    fun titleOf(g: SportsGame): String {
        val a = g.away
        val h = g.home
        if (a == null || h == null) return g.title
        val followed = SportsStore.teams()
        val (first, second) = if (g.teamKey(h) in followed && g.teamKey(a) !in followed) h to a else a to h
        return "${first.short.ifBlank { first.name }} vs ${second.short.ifBlank { second.name }}"
    }

    /** The scoreboard's copy of a game (today's board), when it has one. */
    fun onBoard(g: SportsGame): SportsGame? = SportsRepository.cached?.games?.firstOrNull { it.id == g.id }

    /**
     * OK on a followed team's game: its game page when it is today or on the board, otherwise "Alert me"
     * (the 5-min start reminder) on / off.
     */
    fun press(context: Context, g: SportsGame, onOpenGame: (SportsGame) -> Unit) {
        val board = onBoard(g)
        val today = g.startMs?.let {
            val c = java.util.Calendar.getInstance()
            val d = java.util.Calendar.getInstance().apply { timeInMillis = it }
            c.get(java.util.Calendar.YEAR) == d.get(java.util.Calendar.YEAR) &&
                c.get(java.util.Calendar.DAY_OF_YEAR) == d.get(java.util.Calendar.DAY_OF_YEAR)
        } == true
        if (board != null || today) {
            onOpenGame(board ?: g)
            return
        }
        val on = SportsStore.toggleReminder(g.id)
        Toast.makeText(context, if (on) "🔔 We'll remind you 5 min before ${titleOf(g)}" else "Reminder removed", Toast.LENGTH_SHORT).show()
    }
}
