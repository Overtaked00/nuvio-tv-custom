package com.nuvio.tv.ui.screens.sports

import com.nuvio.tv.core.sync.IGuaniLocalSync
import com.nuvio.tv.domain.model.Collection
import kotlin.math.pow

/**
 * iGuani: the Home Sports row puts the sports used most first, like the Streaming Services row (Iguani.reorder):
 * every use counts, and counts fade by half every 14 days. A use is opening the sport's Home tile, opening its pill
 * inside Sports, or watching one of its games. Ties and a brand-new profile keep the curated order. Kept per profile
 * in the Sports prefs and synced with them (IGuaniLocalSync "sports.use").
 */
object SportsUsage {
    private const val HALF_LIFE_MS = 14L * 24 * 60 * 60 * 1000
    private const val KEEP_PER_SPORT = 40
    /** Pills that are not a sport. */
    private val NOT_A_SPORT = setOf("live", "my", "all", "later")

    private val prefs get() = IGuaniLocalSync.prefs(IGuaniLocalSync.SPORTS_PREFS)

    /** "nba=t1;t2|nfl=t3" -> map of sport -> use times. */
    private fun read(): Map<String, List<Long>> {
        val raw = prefs?.getString("use", null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return raw.split('|').mapNotNull { part ->
            val key = part.substringBefore('=', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            key to part.substringAfter('=').split(';').mapNotNull { it.toLongOrNull() }
        }.toMap()
    }

    /** One use of a sport (a pill id such as "nba", or any key [sportsPillForKey] understands). */
    fun record(sport: String?) {
        val p = prefs ?: return
        val key = sportsPillForKey(sport)
        if (key in NOT_A_SPORT) return
        val now = System.currentTimeMillis()
        val all = read().toMutableMap()
        all[key] = (all[key].orEmpty().filter { now - it < 8 * HALF_LIFE_MS } + now).takeLast(KEEP_PER_SPORT)
        p.edit().putString("use", all.entries.joinToString("|") { (k, v) -> k + "=" + v.joinToString(";") }).apply()
        IGuaniLocalSync.changed()
    }

    private fun score(times: List<Long>?, now: Long): Double =
        times.orEmpty().sumOf { 0.5.pow((now - it).toDouble() / HALF_LIFE_MS) }

    /** Reorders a Home collection made of Sports Live tiles by use; any other collection is returned as it is. */
    fun reorder(collection: Collection): Collection {
        val keys = collection.folders.map { f -> sportsTileKey(f)?.let(::sportsPillForKey) }
        if (keys.count { it != null } < 2) return collection
        val use = read()
        if (use.isEmpty()) return collection
        val now = System.currentTimeMillis()
        val sorted = collection.folders.withIndex()
            .sortedWith(compareByDescending<IndexedValue<com.nuvio.tv.domain.model.CollectionFolder>> {
                keys[it.index]?.let { k -> score(use[k], now) } ?: 0.0
            }.thenBy { it.index })
            .map { it.value }
        return if (sorted == collection.folders) collection else collection.copy(folders = sorted)
    }
}
