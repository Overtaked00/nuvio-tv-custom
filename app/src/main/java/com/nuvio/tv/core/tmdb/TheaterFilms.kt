package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbTheaterFacts
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani: films that are still only in theaters. What the indexes list for them is recorded in a theater or fake (a
 * 3:51 "Werwulf.2026.1080p.WEB" on Christmas week), so Play asks first instead of picking one.
 */
@Singleton
class TheaterFilms @Inject constructor(
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService
) {
    /** False whenever it can't be told: Play then works as always. */
    suspend fun isTheaterOnly(id: String, imdbId: String?): Boolean = try {
        val tmdbId = tmdbService.ensureTmdbId(id, "movie", fallbackImdbId = imdbId)?.toIntOrNull()
        val facts = tmdbId?.let { tmdbApi.getTheaterFacts(it, tmdbService.apiKey()).body() }
        facts != null && theaterOnly(facts, LocalDate.now())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

/**
 * Opened in theaters lately, with no digital, disc or TV release anywhere so far and no service that rents or streams it.
 * A store that only sells it doesn't count: they take pre-orders. An older film without those dates is one TMDB knows
 * little about, not one still in theaters.
 */
internal fun theaterOnly(facts: TmdbTheaterFacts, today: LocalDate): Boolean {
    val releases = facts.releaseDates?.results.orEmpty().flatMap { it.releaseDates.orEmpty() }.mapNotNull { item ->
        val date = item.releaseDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (date == null || date.isAfter(today)) null else item.type to date
    }
    val opened = releases.filter { it.first in THEATRICAL }.minOfOrNull { it.second } ?: return false
    return !opened.isBefore(today.minusDays(THEATER_DAYS)) &&
        releases.none { it.first in AT_HOME } &&
        facts.providers?.results.orEmpty().values.none { it.hasIt }
}

private const val THEATER_DAYS = 200L
private val THEATRICAL = setOf(2, 3)
private val AT_HOME = setOf(4, 5, 6)
