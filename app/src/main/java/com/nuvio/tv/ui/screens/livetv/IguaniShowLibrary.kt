package com.nuvio.tv.ui.screens.livetv

import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.repository.LibraryRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ShowLibraryEntryPoint {
    fun tmdbApi(): TmdbApi
    fun libraryRepository(): LibraryRepository
}

/**
 * iGuani: the TMDB side of "Remind me of new episodes". The show goes to the Library (so the Calendar lists its
 * episodes) only on a confident match: a TV show with exactly this title, the most popular one when several have it.
 * The same match gives episode air dates, the fallback rerun check for guide airings without an isNew flag.
 */
object IguaniShowLibrary {
    private const val TAG = "IguaniShowLibrary"
    private val matches = ConcurrentHashMap<String, Int>()   // normalized title -> TMDB id (0 = none)

    private fun entry(context: Context) =
        EntryPointAccessors.fromApplication(context.applicationContext, ShowLibraryEntryPoint::class.java)

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    private suspend fun match(context: Context, title: String): TmdbDiscoverResult? {
        val q = norm(title)
        if (q.isEmpty()) return null
        val results = try {
            entry(context).tmdbApi().searchTv(BuildConfig.TMDB_API_KEY, title).body()?.results.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "search failed: ${e.message}")
            return null
        }
        val best = results
            .filter { r -> listOfNotNull(r.name, r.originalName).any { norm(it) == q } }
            .maxByOrNull { it.popularity ?: 0.0 }
        matches[q] = best?.id ?: 0
        return best
    }

    /** Adds the show to the Library on a confident match; true only when it was added now. */
    suspend fun addIfConfident(context: Context, title: String): Boolean {
        val show = match(context, title) ?: return false
        val itemId = "tmdb:${show.id}"
        val library = entry(context).libraryRepository()
        return try {
            if (library.isInLibrary(itemId, "series").first()) return false
            library.toggleDefault(
                LibraryEntryInput(
                    itemId = itemId,
                    itemType = "series",
                    title = show.name ?: title,
                    year = show.firstAirDate?.take(4)?.toIntOrNull(),
                    tmdbId = show.id,
                    poster = show.posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
                    background = show.backdropPath?.let { "https://image.tmdb.org/t/p/w1280$it" },
                    description = show.overview,
                )
            )
            Log.i(TAG, "added ${show.name} (tmdb ${show.id}) to the Library")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "library add failed: ${e.message}")
            false
        }
    }

    /**
     * Rerun check for an airing the guide doesn't flag: true when TMDB has an episode of [title] airing on [date]
     * (its last or next episode), false when it knows other dates, null when there is no confident match.
     */
    suspend fun airsNewOn(context: Context, title: String, date: LocalDate): Boolean? {
        val q = norm(title)
        val id = matches[q] ?: match(context, title)?.id ?: 0
        if (id == 0) return null
        val details = try {
            entry(context).tmdbApi().getTvDetails(id, BuildConfig.TMDB_API_KEY).body()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        val day = date.toString()
        return listOfNotNull(details.nextEpisodeToAir?.airDate, details.lastEpisodeToAir?.airDate).any { it == day }
    }
}
