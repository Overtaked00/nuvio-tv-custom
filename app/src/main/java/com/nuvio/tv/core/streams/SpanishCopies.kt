package com.nuvio.tv.core.streams

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.nuvio.tv.core.debrid.DebridMagnetBuilder
import com.nuvio.tv.core.debrid.LocalDebridAvailabilityService
import com.nuvio.tv.core.debrid.localAvailabilityHash
import com.nuvio.tv.core.locale.SpanishApp
import com.nuvio.tv.core.stream.StreamPrefetchCache
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.remote.api.TorboxApi
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani in Spanish, films only: when no copy in Spanish is ready but one exists, the film's page offers to have the
 * viewer's TorBox download it. Nothing is ever added without that press.
 */
@Singleton
class SpanishCopies @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: DebridSettingsDataStore,
    private val torboxApi: TorboxApi,
    private val availability: LocalDebridAvailabilityService
) {
    sealed interface State {
        /** A copy exists; [failed] when the last try went wrong. */
        data class Offered(val stream: Stream, val failed: Boolean = false) : State
        /** TorBox is downloading it; its own count of the progress comes late, so it is often missing. */
        data class Preparing(val percent: Int?) : State
        data object Ready : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val found = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = found

    /** After a search for [videoId]: offer a copy, or nothing when one in Spanish already plays. */
    suspend fun searched(videoId: String, groups: List<AddonStreams>) {
        val offer = if (!SpanishApp.isOn || SpanishSource.hasReady(groups) ||
            settings.settings.first().let { !it.enabled || it.torboxApiKey.isBlank() }
        ) null else SpanishSource.bestWaiting(videoId)
        found.update { all ->
            when (all[videoId]) {
                is State.Preparing, State.Ready -> all
                else -> if (offer == null) all - videoId else all + (videoId to State.Offered(offer))
            }
        }
    }

    /** The film's page was left: a finished one needs no sign any more. */
    fun left(videoId: String) = found.update { if (it[videoId] == State.Ready) it - videoId else it }

    fun prepare(videoId: String, title: String) {
        var stream: Stream? = null
        found.update { all ->
            val offered = all[videoId] as? State.Offered
            stream = offered?.stream
            if (offered == null) all else all + (videoId to State.Preparing(null))
        }
        val copy = stream ?: return
        scope.launch {
            val ready = try {
                download(videoId, copy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "failed: ${e.javaClass.simpleName}")
                false
            }
            if (ready) StreamPrefetchCache.forget(videoId)
            found.update { it + (videoId to if (ready) State.Ready else State.Offered(copy, failed = true)) }
            say(if (ready) "«$title» ya está lista en español" else "No se pudo preparar «$title» en español")
        }
    }

    private suspend fun download(videoId: String, copy: Stream): Boolean {
        val key = settings.settings.first().torboxApiKey.trim()
        val hash = copy.localAvailabilityHash()
        val magnet = DebridMagnetBuilder.fromStream(copy)
        if (key.isEmpty() || hash == null || magnet == null) return false
        val auth = "Bearer $key"
        val added = torboxApi.createTorrent(auth, magnet.part(), "false".part(), "false".part())
        val id = added.body()?.takeIf { added.isSuccessful && it.success != false }?.data?.resolvedTorrentId()
        Log.i(TAG, "asked: HTTP ${added.code()} id=$id ${added.body()?.detail?.take(80).orEmpty()} ${copy.behaviorHints?.filename.orEmpty()}")
        if (id == null) return false
        val start = System.currentTimeMillis()
        var moved = start
        var last = 0.0
        while (true) {
            val now = System.currentTimeMillis()
            if (orNull { availability.isCached(hash) } == true) {
                Log.i(TAG, "ready after ${(now - start) / 1000}s")
                availability.forget(hash)
                return true
            }
            val item = orNull { torboxApi.getTorrent(auth, id).body()?.data }
            val progress = item?.progress ?: 0.0
            if (progress > last) { last = progress; moved = now }
            Log.i(TAG, "waiting: ${(now - start) / 1000}s state=${item?.downloadState} progress=$progress")
            if (now - moved > STUCK_MS || now - start > LONGEST_MS) return false
            if (last > 0) found.update { it + (videoId to State.Preparing((last * 100).toInt().coerceIn(1, 99))) }
            delay(if (now - start < 5 * 60_000L) 10_000L else 30_000L)
        }
    }

    private fun say(text: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun String.part(): RequestBody = toRequestBody("text/plain".toMediaType())

    private companion object {
        const val TAG = "SpanishCopies"
        const val STUCK_MS = 20 * 60_000L // TorBox itself only counts every 10 minutes
        const val LONGEST_MS = 2 * 60 * 60_000L
    }
}
