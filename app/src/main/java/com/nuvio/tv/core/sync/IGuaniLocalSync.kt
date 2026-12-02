package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * iGuani's own per-profile data (Live TV favourites / recent channels / reminders, Sports followed teams / game
 * alerts / mute + ticker) kept in SharedPreferences, one file per profile, and carried to the Nuvio account inside
 * the TV profile settings blob (`features.iguani_data`, see [ProfileSettingsSyncService]).
 *
 * Sync state: every item / value has a timestamp, and removals are kept as tombstones, so two copies MERGE instead
 * of one overwriting the other: sets are unioned (newest decision per item wins), single values take the newer
 * timestamp, one-time reminders that are over are dropped. Data that was on the TV before the first sync gets
 * timestamp 1, so it is uploaded and never loses to a real decision made elsewhere.
 */
object IGuaniLocalSync {
    const val FEATURE = "iguani_data"
    private const val TAG = "IGuaniSync"

    const val LIVE_PREFS = "iguani_livetv"
    const val SPORTS_PREFS = "iguani_sports"
    private const val META_PREFS = "iguani_sync"
    private const val GLOBAL_PREFS = "iguani_sync_global"

    private const val SET_FAV = "live.fav"
    private const val SET_REM = "live.rem"
    private const val SET_TEAMS = "sports.teams"
    private const val SET_CLOSE = "sports.close"
    private const val SET_REMIND = "sports.remind"
    /** Titles removed from Continue Watching: "contentId|removedAtMs" (see [IGuaniCwHidden]). */
    private const val SET_CW_HIDDEN = "cw.hidden"
    private const val CW_HIDDEN_KEEP_MS = 400 * 86_400_000L
    private const val VAL_RECENT = "live.recent"
    private const val VAL_MUTED = "sports.muted"
    private const val VAL_TICKER = "sports.ticker"
    /** Home Sports row order: recent use per sport (see SportsUsage). */
    private const val VAL_SPORT_USE = "sports.use"

    private const val DAY_MS = 86_400_000L
    private const val TOMBSTONE_KEEP_MS = 90 * DAY_MS
    private const val GAME_ALERT_KEEP_MS = 10 * DAY_MS

    private val lock = Any()
    @Volatile private var appContext: Context? = null
    /** The active profile, or -1 until the profile store has loaded (stores read nothing until then). */
    @Volatile var profileId: Int = -1
        private set

    /** Called (on the caller's thread) when a profile's synced data changed locally. */
    @Volatile var onLocalChange: ((Int) -> Unit)? = null

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /** The active profile's copy of an iGuani prefs file ([LIVE_PREFS] / [SPORTS_PREFS]). */
    fun prefs(base: String): SharedPreferences? = prefsFor(base, profileId)

    private fun prefsFor(base: String, profile: Int): SharedPreferences? {
        if (profile < 0) return null
        return appContext?.getSharedPreferences("${base}_p$profile", Context.MODE_PRIVATE)
    }

    /**
     * Sets the active profile. The first time ever, the old single (pre-profile) lists move to this profile so
     * nothing the viewer already saved is lost.
     */
    fun setActiveProfile(profile: Int) {
        val ctx = appContext ?: return
        synchronized(lock) {
            val global = ctx.getSharedPreferences(GLOBAL_PREFS, Context.MODE_PRIVATE)
            if (!global.getBoolean("legacy_migrated", false)) {
                listOf(LIVE_PREFS, SPORTS_PREFS).forEach { base ->
                    val legacy = ctx.getSharedPreferences(base, Context.MODE_PRIVATE)
                    val target = ctx.getSharedPreferences("${base}_p$profile", Context.MODE_PRIVATE)
                    if (legacy.all.isNotEmpty() && target.all.isEmpty()) {
                        val e = target.edit()
                        legacy.all.forEach { (k, v) ->
                            @Suppress("UNCHECKED_CAST")
                            when (v) {
                                is String -> e.putString(k, v)
                                is Boolean -> e.putBoolean(k, v)
                                is Int -> e.putInt(k, v)
                                is Long -> e.putLong(k, v)
                                is Float -> e.putFloat(k, v)
                                is Set<*> -> e.putStringSet(k, (v as Set<String>).toSet())
                            }
                        }
                        e.commit()
                        Log.i(TAG, "Moved pre-profile $base data to profile $profile")
                    }
                }
                global.edit().putBoolean("legacy_migrated", true).commit()
            }
            // Record what the TV holds before anything syncs (time 1: uploads, but never beats a real decision).
            if (loadState(profile) == null) saveState(profile, reconcile(profile, JSONObject(), 1L, bootstrap = true))
            profileId = profile
        }
        IGuaniCwHidden.reload()
    }

    /** Stores call this after every edit; it records what changed (with a timestamp) and asks for a sync. */
    fun changed() {
        val profile = profileId
        if (profile < 0) return
        val changed = synchronized(lock) {
            val before = loadState(profile)
            val after = reconcile(profile, JSONObject(before?.toString() ?: "{}"), System.currentTimeMillis(), before == null)
            val differs = before == null || canon(before) != canon(after)
            if (differs) saveState(profile, after)
            differs
        }
        if (changed) onLocalChange?.invoke(profile)
    }

    /** The profile's sync state for upload (null when there is no context yet). */
    fun export(profile: Int): JSONObject? {
        if (appContext == null || profile < 0) return null
        return synchronized(lock) {
            val before = loadState(profile)
            val now = System.currentTimeMillis()
            val state = prune(reconcile(profile, JSONObject(before?.toString() ?: "{}"), now, before == null), now)
            writeStores(profile, state)   // pruned items leave the stores too, or they would come back as new
            saveState(profile, state)
            state
        }
    }

    /**
     * Merges the account's copy ([remote], may be null) into the profile's local data and writes the result to the
     * stores. Returns true when the account copy is missing something the TV has, i.e. the TV should push.
     */
    fun mergeRemote(profile: Int, remote: JSONObject?): Boolean {
        if (appContext == null || profile < 0) return false
        return synchronized(lock) {
            val now = System.currentTimeMillis()
            val before = loadState(profile)
            val local = reconcile(profile, JSONObject(before?.toString() ?: "{}"), now, before == null)
            val merged = prune(merge(local, remote ?: JSONObject()), now)
            writeStores(profile, merged)
            saveState(profile, merged)
            val remoteCanon = remote?.let { canon(prune(JSONObject(it.toString()), now)) }
            val needsPush = remoteCanon != canon(merged) && !(remote == null && isEmpty(merged))
            Log.i(
                TAG,
                "profile=$profile remote=${remote?.let(::summary) ?: "none"} local=${summary(local)} " +
                    "merged=${summary(merged)} push=$needsPush"
            )
            needsPush
        }
    }

    fun summary(state: JSONObject): String {
        fun on(group: String) = state.optJSONObject("sets")?.optJSONObject(group)?.let { g ->
            g.keys().asSequence().count { g.optJSONArray(it)?.optInt(0) == 1 }
        } ?: 0
        val vals = state.optJSONObject("vals")
        return "fav=${on(SET_FAV)} rem=${on(SET_REM)} teams=${on(SET_TEAMS)} close=${on(SET_CLOSE)} " +
            "remind=${on(SET_REMIND)} cwHidden=${on(SET_CW_HIDDEN)} recent=${vals?.optJSONArray(VAL_RECENT)?.optString(0).orEmpty().split('\n').count { it.isNotBlank() }} " +
            "muted=${vals?.optJSONArray(VAL_MUTED)?.optBoolean(0)} ticker=${vals?.optJSONArray(VAL_TICKER)?.optBoolean(0)}"
    }

    // ---------------------------------------------------------------- state <-> stores

    private fun loadState(profile: Int): JSONObject? {
        val raw = appContext?.getSharedPreferences("${META_PREFS}_p$profile", Context.MODE_PRIVATE)
            ?.getString("state", null) ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun saveState(profile: Int, state: JSONObject) {
        appContext?.getSharedPreferences("${META_PREFS}_p$profile", Context.MODE_PRIVATE)
            ?.edit()?.putString("state", state.toString())?.apply()
    }

    private fun JSONObject.obj(key: String): JSONObject = optJSONObject(key) ?: JSONObject().also { put(key, it) }

    private fun entry(on: Boolean, t: Long) = JSONArray().put(if (on) 1 else 0).put(t)

    /** What the stores hold now, per group. */
    private class Snapshot(
        val sets: Map<String, Set<String>>,
        val reminders: Map<String, JSONObject>,
        val vals: Map<String, Any>,
    )

    private fun snapshot(profile: Int): Snapshot {
        val live = prefsFor(LIVE_PREFS, profile)
        val sports = prefsFor(SPORTS_PREFS, profile)
        val cw = prefsFor(IGuaniCwHidden.PREFS, profile)
        val reminders = LinkedHashMap<String, JSONObject>()
        live?.getString("reminders", null)?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    reminders[reminderKey(o)] = o
                }
            }
        }
        return Snapshot(
            sets = mapOf(
                SET_FAV to live?.getStringSet("favorites", null).orEmpty().toSet(),
                SET_REM to reminders.keys.toSet(),
                SET_TEAMS to sports?.getStringSet("teams", null).orEmpty().toSet(),
                SET_CLOSE to sports?.getStringSet("close", null).orEmpty().toSet(),
                SET_REMIND to sports?.getStringSet("remind", null).orEmpty().toSet(),
                SET_CW_HIDDEN to cw?.getStringSet(IGuaniCwHidden.KEY, null).orEmpty().toSet(),
            ),
            reminders = reminders,
            vals = mapOf(
                VAL_RECENT to (live?.getString("recent", null) ?: ""),
                VAL_MUTED to (sports?.getBoolean("muted", false) ?: false),
                VAL_TICKER to (sports?.getBoolean("ticker", false) ?: false),
                VAL_SPORT_USE to (sports?.getString("use", null) ?: ""),
            ),
        )
    }

    /** Same key as LiveTvStore.Reminder.key. */
    private fun reminderKey(o: JSONObject): String =
        if (o.optBoolean("everyNew")) "rule|${o.optString("channelId")}|${o.optString("title")}"
        else "once|${o.optString("channelId")}|${o.optLong("startMs")}"

    /**
     * Brings [state] up to date with the stores: an item that appeared is "on" at [now], one that disappeared is a
     * tombstone at [now], a changed value gets [now]. With [bootstrap] (no state saved yet) everything present is
     * recorded at time 1, so it uploads but loses to any real decision from the account.
     */
    private fun reconcile(profile: Int, state: JSONObject, now: Long, bootstrap: Boolean): JSONObject {
        val snap = snapshot(profile)
        val t = if (bootstrap) 1L else now
        state.put("v", 1)
        val sets = state.obj("sets")
        snap.sets.forEach { (group, present) ->
            val g = sets.obj(group)
            present.forEach { id ->
                if (g.optJSONArray(id)?.optInt(0) != 1) g.put(id, entry(true, t))
            }
            g.keys().asSequence().toList().forEach { id ->
                if (id !in present && g.optJSONArray(id)?.optInt(0) == 1) g.put(id, entry(false, now))
            }
        }
        val data = state.obj("remData")
        snap.reminders.forEach { (k, o) -> data.put(k, o) }
        val vals = state.obj("vals")
        snap.vals.forEach { (key, value) ->
            val cur = vals.optJSONArray(key)
            val same = cur != null && cur.opt(0) == value
            if (!same) {
                // A default value with no history is not a decision; record it at time 0 so any real one wins.
                val isDefault = cur == null && (value == false || value == "")
                vals.put(key, JSONArray().put(value).put(if (isDefault) 0L else t))
            }
        }
        return state
    }

    private fun merge(local: JSONObject, remote: JSONObject): JSONObject {
        val out = JSONObject().put("v", 1)
        val outSets = out.obj("sets")
        val ls = local.optJSONObject("sets") ?: JSONObject()
        val rs = remote.optJSONObject("sets") ?: JSONObject()
        (ls.keys().asSequence() + rs.keys().asSequence()).toSet().forEach { group ->
            val lg = ls.optJSONObject(group) ?: JSONObject()
            val rg = rs.optJSONObject(group) ?: JSONObject()
            val og = outSets.obj(group)
            (lg.keys().asSequence() + rg.keys().asSequence()).toSet().forEach { id ->
                val l = lg.optJSONArray(id)
                val r = rg.optJSONArray(id)
                val win = when {
                    l == null -> r
                    r == null -> l
                    r.optLong(1) > l.optLong(1) -> r
                    r.optLong(1) < l.optLong(1) -> l
                    else -> if (r.optInt(0) == 1) r else l   // same time: keeping it beats losing it
                }
                if (win != null) og.put(id, entry(win.optInt(0) == 1, win.optLong(1)))
            }
        }
        val outData = out.obj("remData")
        val ld = local.optJSONObject("remData") ?: JSONObject()
        val rd = remote.optJSONObject("remData") ?: JSONObject()
        rd.keys().forEach { outData.put(it, rd.get(it)) }
        ld.keys().forEach { outData.put(it, ld.get(it)) }
        val outVals = out.obj("vals")
        val lv = local.optJSONObject("vals") ?: JSONObject()
        val rv = remote.optJSONObject("vals") ?: JSONObject()
        (lv.keys().asSequence() + rv.keys().asSequence()).toSet().forEach { key ->
            val l = lv.optJSONArray(key)
            val r = rv.optJSONArray(key)
            val win = when {
                l == null -> r
                r == null -> l
                r.optLong(1) > l.optLong(1) -> r
                else -> l
            }
            if (win != null) outVals.put(key, win)
        }
        return out
    }

    /** Drops over one-time reminders, game alerts older than 10 days and tombstones older than 90 days. */
    private fun prune(state: JSONObject, now: Long): JSONObject {
        val sets = state.optJSONObject("sets") ?: return state
        val data = state.optJSONObject("remData")
        sets.keys().asSequence().toList().forEach { group ->
            val g = sets.optJSONObject(group) ?: return@forEach
            g.keys().asSequence().toList().forEach { id ->
                val e = g.optJSONArray(id) ?: return@forEach
                val on = e.optInt(0) == 1
                val t = e.optLong(1)
                val drop = when {
                    !on && t < now - TOMBSTONE_KEEP_MS -> true
                    group == SET_REM && id.startsWith("once|") ->
                        (id.substringAfterLast('|').toLongOrNull() ?: 0L) <= now - 3_600_000L
                    (group == SET_CLOSE || group == SET_REMIND) && on && t in 2 until now - GAME_ALERT_KEEP_MS -> true
                    group == SET_CW_HIDDEN ->
                        (id.substringAfterLast('|').toLongOrNull() ?: 0L) < now - CW_HIDDEN_KEEP_MS
                    else -> false
                }
                if (drop) g.remove(id)
            }
        }
        data?.keys()?.asSequence()?.toList()?.forEach { k ->
            if (sets.optJSONObject(SET_REM)?.optJSONArray(k)?.optInt(0) != 1) data.remove(k)
        }
        return state
    }

    private fun onIds(state: JSONObject, group: String): Set<String> {
        val g = state.optJSONObject("sets")?.optJSONObject(group) ?: return emptySet()
        return g.keys().asSequence().filter { g.optJSONArray(it)?.optInt(0) == 1 }.toSet()
    }

    private fun writeStores(profile: Int, state: JSONObject) {
        val live = prefsFor(LIVE_PREFS, profile) ?: return
        val sports = prefsFor(SPORTS_PREFS, profile) ?: return
        val vals = state.optJSONObject("vals") ?: JSONObject()
        val data = state.optJSONObject("remData") ?: JSONObject()
        // keep the current order of reminders, add new ones by start time
        val existing = snapshot(profile).reminders.keys.toList()
        val keep = onIds(state, SET_REM)
        val ordered = existing.filter { it in keep } +
            keep.filter { it !in existing }.sortedBy { data.optJSONObject(it)?.optLong("startMs") ?: 0L }
        val arr = JSONArray()
        ordered.forEach { k -> data.optJSONObject(k)?.let { arr.put(it) } }
        live.edit()
            .putStringSet("favorites", onIds(state, SET_FAV))
            .putString("recent", vals.optJSONArray(VAL_RECENT)?.optString(0) ?: "")
            .putString("reminders", arr.toString())
            .commit()
        sports.edit()
            .putStringSet("teams", onIds(state, SET_TEAMS))
            .putStringSet("close", onIds(state, SET_CLOSE))
            .putStringSet("remind", onIds(state, SET_REMIND))
            .putBoolean("muted", vals.optJSONArray(VAL_MUTED)?.optBoolean(0) ?: false)
            .putBoolean("ticker", vals.optJSONArray(VAL_TICKER)?.optBoolean(0) ?: false)
            .putString("use", vals.optJSONArray(VAL_SPORT_USE)?.optString(0) ?: "")
            .commit()
        prefsFor(IGuaniCwHidden.PREFS, profile)?.edit()
            ?.putStringSet(IGuaniCwHidden.KEY, onIds(state, SET_CW_HIDDEN))
            ?.commit()
        if (profile == profileId) IGuaniCwHidden.reload()
    }

    private fun isEmpty(state: JSONObject): Boolean {
        val sets = state.optJSONObject("sets")
        val anySet = sets?.keys()?.asSequence()?.any { (sets.optJSONObject(it)?.length() ?: 0) > 0 } == true
        val vals = state.optJSONObject("vals")
        val anyVal = vals?.keys()?.asSequence()?.any { (vals.optJSONArray(it)?.optLong(1) ?: 0L) > 0L } == true
        return !anySet && !anyVal
    }

    /** Key-sorted JSON text, so two equal states compare equal whatever their key order. */
    private fun canon(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "${JSONObject.quote(it)}:${canon(v.opt(it))}" }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.opt(it)) }
        is String -> JSONObject.quote(v)
        is Number -> if (v.toDouble() == v.toLong().toDouble()) v.toLong().toString() else v.toString()
        null, JSONObject.NULL -> "null"
        else -> v.toString()
    }
}
