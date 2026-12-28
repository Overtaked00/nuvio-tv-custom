package com.nuvio.tv.ui.screens.sports

import android.util.Log
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.iguani.es
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/**
 * iGuani: the next games of a sport or a football league, for a page with nothing on (the scoreboard only reaches 18
 * hours ahead).
 * From ESPN's public scoreboards, read only when such a page is on show and kept for [TTL_MS].
 */
object UpcomingGames {
    private const val TAG = "UpcomingGames"
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val TTL_MS = 30 * 60_000L
    private const val MAX_DAYS = 7
    /** F1 rests from December to March. */
    private const val MAX_MONTHS = 4
    /** Enough games on at least two days: no need to read further ahead. */
    private const val ENOUGH = 8
    const val MAX_GAMES = 24

    /** [tag] and [name] as the scoreboard server writes them, so the game page and followed teams work the same. */
    private class League(val id: String, val slug: String, val tag: String, val name: String, val rank: Int = 50, val main: Boolean = true)

    private val LEAGUES = listOf(
        League("700", "eng.1", "EPL", "Premier League", 1), League("740", "esp.1", "LALIGA", "LaLiga", 2),
        League("730", "ita.1", "SERIEA", "Serie A", 3), League("720", "ger.1", "BUND", "Bundesliga", 4),
        League("710", "fra.1", "LIGUE1", "Ligue 1", 5), League("775", "uefa.champions", "UCL", "Champions League", 6),
        League("776", "uefa.europa", "UEL", "Europa League", 7), League("20296", "uefa.europa.conf", "UECL", "Conference League", 8),
        League("770", "usa.1", "MLS", "MLS", 9), League("760", "mex.1", "LIGAMX", "Liga MX", 10),
        League("660", "ecu.1", "LIGAPRO", "LigaPro Ecuador", 1), League("5454", "conmebol.sudamericana", "SUDAM", "Copa Sudamericana", 9),
        League("783", "conmebol.libertadores", "LIBERT", "Copa Libertadores"), League("715", "por.1", "POR", "Liga Portugal"),
        League("725", "ned.1", "ERED", "Eredivisie"), League("630", "bra.1", "BRA", "Brasileirão"),
        League("745", "arg.1", "ARG", "Liga Profesional Argentina"), League("640", "chi.1", "CHI", "Primera División de Chile"),
        League("735", "sco.1", "SPFL", "Scottish Premiership"), League("3946", "tur.1", "TUR", "Süper Lig"),
        League("3922", "fifa.friendly", "FRIENDLY", "International Friendly"),
        // second divisions play a dozen games at once: on their own page only
        League("3921", "esp.2", "LALIGA2", "LaLiga 2", main = false), League("3914", "eng.2", "EFL", "Championship", main = false),
    )

    /** The other sports, by the page's pill: ESPN's path, our tag, and how its schedule is read. */
    private class Sport(val pill: String, val path: String, val tag: String, val by: By, val query: String = "", val event: Boolean = false)
    private enum class By { DAY, MONTH, WHOLE }

    private val SPORTS = listOf(
        Sport("nfl", "football/nfl", "NFL", By.MONTH),
        // answers with the whole bowl season, or the week
        Sport("ncaaf", "football/college-football", "NCAAF", By.WHOLE),
        Sport("nba", "basketball/nba", "NBA", By.DAY),
        Sport("ncaab", "basketball/mens-college-basketball", "NCAAB", By.DAY, "&groups=50&limit=300"),
        Sport("nhl", "hockey/nhl", "NHL", By.DAY),
        Sport("fights", "mma/ufc", "UFC", By.MONTH, event = true),
        Sport("motorsport", "racing/f1", "F1", By.MONTH, event = true),
    )

    private class Kept(val games: List<SportsGame>, val atMs: Long)
    private val kept = ConcurrentHashMap<String, Kept>()

    fun find(gameId: String): SportsGame? = kept.values.firstNotNullOfOrNull { k -> k.games.firstOrNull { it.id == gameId } }

    /** The next games of a pill of the English page ("nfl", "fights"…), soonest first; soccer is [load]'s. */
    suspend fun loadSport(pill: String): List<SportsGame> = withContext(Dispatchers.IO) {
        if (pill == "soccer") return@withContext load(null)
        val sport = SPORTS.firstOrNull { it.pill == pill } ?: return@withContext emptyList()
        val now = System.currentTimeMillis()
        val key = "sport:$pill"
        kept[key]?.takeIf { now - it.atMs < TTL_MS }?.let { return@withContext it.games }
        val today = LocalDate.now(ZoneId.of("America/New_York"))
        val dates = when (sport.by) {
            By.DAY -> (0L until MAX_DAYS).map { compact(today.plusDays(it)) }
            By.MONTH -> (0L until MAX_MONTHS).map { compact(today.withDayOfMonth(1).plusMonths(it)).take(6) }
            By.WHOLE -> listOf("")
        }
        val found = ArrayList<SportsGame>()
        var answered = false
        for (date in dates) {
            val ask = (if (date.isEmpty()) "" else "dates=$date") + sport.query
            val text = get("${sport.path}/scoreboard?$ask") ?: break
            answered = true
            found += parseSport(text, now, pill)
            if (found.size >= if (sport.event) 1 else ENOUGH) break
        }
        val games = found.distinctBy { it.id }.sortedBy { it.startMs }.take(MAX_GAMES)
        if (answered) kept[key] = Kept(games, now)
        games
    }

    /** The next football games, soonest first: of one league by its [leagueName], or of all the main ones when null. */
    suspend fun load(leagueName: String?): List<SportsGame> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val key = leagueName.orEmpty()
        kept[key]?.takeIf { now - it.atMs < TTL_MS }?.let { return@withContext it.games }
        val today = LocalDate.now(ZoneId.of("America/New_York"))   // the days ESPN's scoreboards go by
        val found = ArrayList<SportsGame>()
        var answered = false
        if (leagueName == null) {
            for (d in 0 until MAX_DAYS) {
                val text = get("soccer/all/scoreboard?dates=${compact(today.plusDays(d.toLong()))}&limit=300") ?: break
                answered = true
                found += parse(text, now, null)
                if (found.size >= ENOUGH && found.mapNotNull { it.startMs?.let(::dayOf) }.distinct().size >= 2) break
            }
        } else {
            val league = LEAGUES.firstOrNull { it.name == leagueName } ?: return@withContext emptyList()
            for (m in 0..1) {
                val text = get("soccer/${league.slug}/scoreboard?dates=${compact(today.withDayOfMonth(1).plusMonths(m.toLong())).take(6)}") ?: continue
                answered = true
                found += parse(text, now, leagueName)
                if (found.size >= ENOUGH) break
            }
        }
        val games = found.distinctBy { it.id }.sortedBy { it.startMs }.take(MAX_GAMES)
        if (answered) kept[key] = Kept(games, now)
        games
    }

    private fun compact(d: LocalDate) = d.toString().replace("-", "")

    private fun get(path: String): String? = runCatching {
        val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "iGuani-TV")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.onFailure { Log.w(TAG, "$path: ${it.message}") }.getOrNull()

    /** Games of [text] that start after [now], in the leagues we know ([leagueName] only, or all the main ones). */
    internal fun parse(text: String, now: Long, leagueName: String?): List<SportsGame> {
        val events = runCatching { JSONObject(text).optJSONArray("events") }.getOrNull() ?: return emptyList()
        return (0 until events.length()).mapNotNull { i ->
            val e = events.optJSONObject(i) ?: return@mapNotNull null
            val leagueId = Regex("""~l:(\d+)""").find(e.optString("uid"))?.groupValues?.get(1)
            val league = LEAGUES.firstOrNull { it.id == leagueId } ?: return@mapNotNull null
            if (if (leagueName == null) !league.main else league.name != leagueName) return@mapNotNull null
            if (!willBePlayed(e)) return@mapNotNull null
            teamGame(e, league.tag, "soccer", now)?.copy(leagueName = league.name, rank = league.rank)
        }
    }

    internal fun parseSport(text: String, now: Long, pill: String): List<SportsGame> {
        val sport = SPORTS.firstOrNull { it.pill == pill } ?: return emptyList()
        val events = runCatching { JSONObject(text).optJSONArray("events") }.getOrNull() ?: return emptyList()
        return (0 until events.length()).mapNotNull { i ->
            val e = events.optJSONObject(i)?.takeIf(::willBePlayed) ?: return@mapNotNull null
            if (sport.event) eventGame(e, sport, now) else teamGame(e, sport.tag, sport.pill, now)
        }
    }

    private fun willBePlayed(e: JSONObject): Boolean {
        val status = e.optJSONObject("status")?.optJSONObject("type") ?: return false
        return status.optString("state") == "pre" && !OFF.containsMatchIn(status.optString("description"))
    }

    private val OFF = Regex("postponed|cancell?ed", RegexOption.IGNORE_CASE)

    private fun channel(comp: JSONObject) =
        comp.optJSONArray("broadcasts")?.optJSONObject(0)?.optJSONArray("names")?.optString(0).orEmpty()

    private fun teamGame(e: JSONObject, tag: String, cat: String, now: Long): SportsGame? {
        val start = time(e.optString("date"))?.takeIf { it > now } ?: return null
        val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val sides = comp.optJSONArray("competitors") ?: return null
        val both = (0 until sides.length()).mapNotNull { sides.optJSONObject(it) }
        val away = team(both.firstOrNull { it.optString("homeAway") == "away" }) ?: return null
        val home = team(both.firstOrNull { it.optString("homeAway") == "home" }) ?: return null
        return SportsGame(
            id = "espn:$tag:${e.optString("id")}", league = tag, cat = cat, kind = "team", state = "pre", detail = "", startMs = start,
            network = channel(comp), title = e.optString("name"), away = away, home = home, fighters = emptyList(), poster = null,
            streamId = null, links = 0,
        )
    }

    /** A UFC card (its main event is listed last) or a Grand Prix (the race, not the practice it opens with). */
    private fun eventGame(e: JSONObject, sport: Sport, now: Long): SportsGame? {
        val comps = e.optJSONArray("competitions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        val race = comps.firstOrNull { it.optJSONObject("type")?.optString("abbreviation").equals("Race", ignoreCase = true) }
        val main = race ?: comps.lastOrNull() ?: return null
        val start = time((race ?: e).optString("date"))?.takeIf { it > now } ?: return null
        val names = main.optJSONArray("competitors")?.takeIf { race == null }?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("athlete")?.optString("displayName")?.takeIf(String::isNotBlank) }
        }.orEmpty()
        return SportsGame(
            id = "espn:${sport.tag}:${e.optString("id")}", league = sport.tag, cat = sport.pill, kind = "event", state = "pre", detail = "",
            startMs = start, network = channel(main), title = e.optString("name"), away = null, home = null, fighters = names.take(2),
            poster = null, streamId = null, links = 0,
        )
    }

    private fun time(s: String): Long? = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

    private fun team(c: JSONObject?): SportsTeam? {
        val t = c?.optJSONObject("team") ?: return null
        fun color(key: String) = t.optString(key).takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000L or it }
        return SportsTeam(
            name = t.optString("displayName"), short = t.optString("shortDisplayName").ifBlank { t.optString("displayName") },
            abbr = t.optString("abbreviation"), color = color("color"), alt = color("alternateColor"),
            // the small size the scoreboard server asks for too
            logo = t.optString("logo").takeIf { it.isNotBlank() }
                ?.replace("https://a.espncdn.com/i/", "https://a.espncdn.com/combiner/i?img=/i/")
                ?.let { if ("combiner" in it) "$it&w=160&h=160" else it },
            score = null,
        )
    }
}

private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private val DAYS_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTHS_EN = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val DAYS = listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")
private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** "tomorrow" or "Tue Dec 29" ("mañana", "mar 29 dic") for a game on another day; null for today's. */
internal fun otherDay(ms: Long, now: Long = System.currentTimeMillis()): String? {
    val day = dayOf(ms)
    return when (ChronoUnit.DAYS.between(dayOf(now), day)) {
        0L -> null
        1L -> es("tomorrow", "mañana")
        else -> if (!SpanishApp.isOn) "${DAYS_EN[day.dayOfWeek.value - 1]} ${MONTHS_EN[day.monthValue - 1]} ${day.dayOfMonth}" else "${DAYS[day.dayOfWeek.value - 1]} ${day.dayOfMonth} ${MONTHS[day.monthValue - 1]}"
    }
}

/** "at 2:30 PM", "tomorrow at 1:00 PM" or "Tue Dec 29 at 2:30 PM"; "mañana a las 1:00 PM", "el mar 29 dic a las 2:30 PM" or "a las 2:30 PM"; [time] is the clock time already written. */
internal fun startsWhen(ms: Long, time: String): String = if (!SpanishApp.isOn) listOfNotNull(otherDay(ms), "at $time").joinToString(" ") else when (val day = otherDay(ms)) {
    null -> "a las $time"
    "mañana" -> "mañana a las $time"
    else -> "el $day a las $time"
}
