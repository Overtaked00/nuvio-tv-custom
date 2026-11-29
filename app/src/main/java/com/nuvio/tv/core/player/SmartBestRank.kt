package com.nuvio.tv.core.player

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.domain.model.DebridStreamLanguage
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamQuality
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamDebridCacheState

/**
 * iGuani "best for this TV": the auto-pick for a Fire TV on home Wi-Fi (2 GB RAM). It wants the
 * source that starts at once and plays smoothly, not the biggest file, so a 60 GB 4K remux loses to
 * a 6 GB 1080p WEB-DL. Used only by StreamAutoPlayMode.SMART_BEST; the list order is untouched.
 *
 * Order, best first:
 *  1. dropped: CAM/TS/TC/SCR/telesync, trailers/samples/extras, another episode's file
 *  2. English (or multi, or no language tag) before foreign-only / dubbed-only audio
 *  3. starts at once (debrid cached, direct link, media server) before unknown, before uncached/P2P
 *  4. fits: not a remux and within the size cap (movie 25 GB, episode 4 GB) before remux/over the cap
 *  5. 4K/1080p before 720p before lower/unknown
 *  6. movies 4-15 GB / episodes 0.4-2.5 GB (the smooth band) before other sizes
 *  7. resolution (4K before 1080p), then WEB-DL/BluRay encode before WEBRip before others
 *  8. the stock facts: HDR/DV, audio, channels; AV1 last when the TV has no AV1 hardware decoder
 *  9. size: largest first inside the cap, smallest first over it; ties keep incoming order
 */
object SmartBestRank {
    private const val TAG = "SmartBest"
    private const val GB = 1024L * 1024L * 1024L
    private const val MOVIE_CAP = 25L * GB
    private const val EPISODE_CAP = 4L * GB
    private const val MOVIE_BAND_MIN = 4L * GB
    private const val MOVIE_BAND_MAX = 15L * GB
    private const val EPISODE_BAND_MIN = 400L * 1024L * 1024L
    private const val EPISODE_BAND_MAX = 2560L * 1024L * 1024L

    private val DEFAULT_PREFERENCES = DebridStreamPreferences()

    private val BAD_SOURCE = Regex(
        "(?<![a-z0-9])(cam|camrip|hdcam|hd-cam|ts|hdts|hd-ts|telesync|tc|hdtc|telecine|scr|screener|dvdscr|pdvd|predvd)(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val NOT_THE_TITLE = Regex(
        "(?<![a-z0-9])(trailer|teaser|sample|featurette|extras|behind[ ._-]the[ ._-]scenes|deleted[ ._-]scenes)(?![a-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val EPISODE_TAG = Regex("(?<![a-z0-9])s(\\d{1,2})[ ._-]?e(\\d{1,3})(?:[ ._-]?-?e?(\\d{1,3}))?", RegexOption.IGNORE_CASE)
    private val DUBBED = Regex("(?<![a-z0-9])(dubbed|dub)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val UNCACHED = Regex(
        "\\[(rd|ad|pm|tb|dl|ed|oc|pd|pk|tr|eb)\\s*download\\]|uncached|not cached|⏳",
        RegexOption.IGNORE_CASE
    )
    private val CACHED = Regex(
        "\\[(rd|ad|pm|tb|dl|ed|oc|pd|pk|tr|eb)\\+\\]|⚡|instant|(?<![a-z])cached",
        RegexOption.IGNORE_CASE
    )

    /** Season and episode the viewer pressed Play on, when it is an episode. */
    data class Target(val season: Int?, val episode: Int?) {
        val isEpisode: Boolean get() = episode != null
    }

    private class Scored(
        val index: Int,
        val stream: Stream,
        val facts: DirectDebridStreamFilter.StreamFacts,
        val episodeSized: Boolean,
        val dropReason: String?,
        val languageTier: Int,
        val startTier: Int,
        val fitTier: Int,
        val resolutionGroup: Int,
        val bandTier: Int,
        val qualityTier: Int,
        val encodeTier: Int
    )

    /** Best-first; streams rule 1 drops are left out, so an all-CAM list comes back empty (the list opens). */
    fun rank(
        streams: List<Stream>,
        preferences: DebridStreamPreferences? = null,
        target: Target? = null,
        log: Boolean = true
    ): List<Stream> {
        if (streams.isEmpty()) return streams
        val effective = preferences ?: DEFAULT_PREFERENCES
        val scored = streams.mapIndexed { index, stream -> score(index, stream, effective, target) }
        // When most of the list reads as an "extra", the word is in the title itself (Trailer Park Boys).
        val extrasAreTitle = scored.count { it.dropReason == "extra" } * 2 > scored.size
        val (dropped, kept) = scored.partition {
            it.dropReason != null && !(extrasAreTitle && it.dropReason == "extra")
        }
        val ranked = kept.sortedWith(order)
        if (log) logRanking(ranked, dropped, target)
        return ranked.map { it.stream }
    }

    private val order: Comparator<Scored> =
        compareBy<Scored> { it.languageTier }
            .thenBy { it.startTier }
            .thenBy { it.fitTier }
            .thenBy { it.resolutionGroup }
            .thenBy { it.bandTier }
            .thenBy { it.facts.resolutionRank }
            .thenBy { it.qualityTier }
            .thenBy { it.encodeTier }
            .thenBy { it.facts.visualRank }
            .thenBy { it.facts.audioRank }
            .thenBy { it.facts.channelRank }
            .thenComparator { a, b ->
                val sa = a.facts.size ?: -1L
                val sb = b.facts.size ?: -1L
                // Over the cap the smallest acceptable wins; inside it the larger (better bitrate) does.
                if (a.fitTier == 1 && b.fitTier == 1) sa.compareTo(sb) else sb.compareTo(sa)
            }
            .thenBy { it.index }

    private fun score(index: Int, stream: Stream, preferences: DebridStreamPreferences, target: Target?): Scored {
        val facts = DirectDebridStreamFilter.factsFor(stream, preferences)
        val text = textOf(stream)
        val episodeTags = EPISODE_TAG.findAll(text).toList()
        val episodeSized = target?.isEpisode == true || (target == null && episodeTags.isNotEmpty())
        val dropReason = when {
            facts.quality in BAD_QUALITIES || BAD_SOURCE.containsMatchIn(text) -> "cam/ts"
            NOT_THE_TITLE.containsMatchIn(text) -> "extra"
            target?.isEpisode == true && episodeTags.isNotEmpty() &&
                episodeTags.none { matchesEpisode(it, target) } -> "other episode"
            else -> null
        }
        val languages = facts.languages
        val hasEnglish = DebridStreamLanguage.EN in languages || DebridStreamLanguage.MULTI in languages
        val languageTier = when {
            hasEnglish -> 0
            languages.isEmpty() || languages.all { it == DebridStreamLanguage.UNKNOWN } ->
                if (DUBBED.containsMatchIn(text)) 1 else 0
            else -> 1
        }
        val size = facts.size
        val cap = if (episodeSized) EPISODE_CAP else MOVIE_CAP
        val isRemux = facts.quality == DebridStreamQuality.BLURAY_REMUX
        val fitTier = if (isRemux || (size != null && size > cap)) 1 else 0
        val resolutionGroup = when (facts.resolution) {
            DebridStreamResolution.P2160, DebridStreamResolution.P1440, DebridStreamResolution.P1080 -> 0
            DebridStreamResolution.P720 -> 1
            else -> 2
        }
        val bandTier = when {
            size == null -> 1
            episodeSized -> if (size in EPISODE_BAND_MIN..EPISODE_BAND_MAX) 0 else 1
            else -> if (size in MOVIE_BAND_MIN..MOVIE_BAND_MAX) 0 else 1
        }
        val qualityTier = when (facts.quality) {
            DebridStreamQuality.WEB_DL, DebridStreamQuality.BLURAY -> 0
            DebridStreamQuality.WEBRIP -> 1
            DebridStreamQuality.UNKNOWN, DebridStreamQuality.HDRIP, DebridStreamQuality.HD_RIP,
            DebridStreamQuality.HDTV -> 2
            DebridStreamQuality.BLURAY_REMUX -> 3
            else -> 4
        }
        val encodeTier = when (facts.encode) {
            DebridStreamEncode.HEVC, DebridStreamEncode.AVC, DebridStreamEncode.UNKNOWN -> 0
            DebridStreamEncode.AV1 -> if (DeviceAv1Support.hasHardwareDecoder) 0 else 2
            else -> 1
        }
        return Scored(
            index = index,
            stream = stream,
            facts = facts,
            episodeSized = episodeSized,
            dropReason = dropReason,
            languageTier = languageTier,
            startTier = startTier(stream, text),
            fitTier = fitTier,
            resolutionGroup = resolutionGroup,
            bandTier = bandTier,
            qualityTier = qualityTier,
            encodeTier = encodeTier
        )
    }

    private val BAD_QUALITIES = setOf(
        DebridStreamQuality.CAM, DebridStreamQuality.TS, DebridStreamQuality.TC, DebridStreamQuality.SCR
    )

    private fun matchesEpisode(match: MatchResult, target: Target): Boolean {
        val season = match.groupValues[1].toIntOrNull()
        val first = match.groupValues[2].toIntOrNull() ?: return false
        val last = match.groupValues[3].toIntOrNull()?.takeIf { it >= first } ?: first
        val episode = target.episode ?: return true
        if (target.season != null && season != null && season != target.season) return false
        return episode in first..last
    }

    /** 0 = starts at once, 1 = unknown, 2 = has to download first (uncached debrid, P2P torrent). */
    private fun startTier(stream: Stream, text: String): Int {
        if (stream.serverTarget != null) return 0
        when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CACHED -> return 0
            StreamDebridCacheState.NOT_CACHED -> return 2
            else -> Unit
        }
        if (stream.clientResolve?.isCached == true) return 0
        if (stream.clientResolve?.isCached == false) return 2
        val label = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
        if (UNCACHED.containsMatchIn(label)) return 2
        if (CACHED.containsMatchIn(label)) return 0
        if (stream.isTorrent()) return 2
        if (stream.getStreamUrl() != null) return 0
        return 1
    }

    private fun textOf(stream: Stream): String = listOfNotNull(
        stream.behaviorHints?.filename,
        stream.name,
        stream.title,
        stream.description
    ).joinToString(" ")

    private fun logRanking(ranked: List<Scored>, dropped: List<Scored>, target: Target?) {
        runCatching {
            val head = ranked.take(5).mapIndexed { i, s ->
                "#${i + 1} ${s.facts.resolution.label} ${s.facts.quality.label} ${sizeLabel(s.facts.size) ?: "?"} " +
                    "lang=${s.facts.languages.joinToString("+") { it.code }.ifEmpty { "-" }} " +
                    "tiers[lang=${s.languageTier} start=${s.startTier} fit=${s.fitTier} res=${s.resolutionGroup} " +
                    "band=${s.bandTier} q=${s.qualityTier} enc=${s.encodeTier}] " +
                    "${s.stream.addonName} | ${(s.stream.behaviorHints?.filename ?: s.stream.title ?: s.stream.name).orEmpty().replace('\n', ' ').take(90)}"
            }
            android.util.Log.i(
                TAG,
                "SMART_BEST in=${ranked.size + dropped.size} kept=${ranked.size} dropped=${dropped.size} " +
                    "(${dropped.groupingBy { it.dropReason }.eachCount()}) target=$target av1hw=${DeviceAv1Support.hasHardwareDecoder}"
            )
            head.forEach { android.util.Log.i(TAG, "  $it") }
        }
    }

    /** "1080p · WEB-DL · 6.2 GB · English" for a picked stream; null when nothing is known about it. */
    fun pickLine(stream: Stream, preferences: DebridStreamPreferences? = null): String? =
        runCatching { pickLine(DirectDebridStreamFilter.factsFor(stream, preferences ?: DEFAULT_PREFERENCES)) }.getOrNull()

    fun pickLine(facts: DirectDebridStreamFilter.StreamFacts, sizeBytes: Long? = null): String? {
        val parts = listOfNotNull(
            facts.resolution.takeIf { it != DebridStreamResolution.UNKNOWN }?.label,
            facts.quality.takeIf { it != DebridStreamQuality.UNKNOWN }?.label,
            sizeLabel(sizeBytes ?: facts.size),
            when {
                DebridStreamLanguage.EN in facts.languages -> DebridStreamLanguage.EN.label
                DebridStreamLanguage.MULTI in facts.languages -> DebridStreamLanguage.MULTI.label
                else -> facts.languages.firstOrNull { it != DebridStreamLanguage.UNKNOWN }?.label
            }
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** The pick line for what the player was started with (name, description, file name and size). */
    fun pickLine(name: String?, description: String?, filename: String?, sizeBytes: Long?): String? {
        if (name.isNullOrBlank() && description.isNullOrBlank() && filename.isNullOrBlank()) return null
        return pickLine(
            Stream(
                name = name,
                title = null,
                description = description,
                url = null,
                ytId = null,
                infoHash = null,
                fileIdx = null,
                externalUrl = null,
                behaviorHints = StreamBehaviorHints(
                    notWebReady = null,
                    bingeGroup = null,
                    countryWhitelist = null,
                    proxyHeaders = null,
                    videoSize = sizeBytes?.takeIf { it > 0 },
                    filename = filename
                ),
                addonName = "",
                addonLogo = null
            )
        )
    }

    private fun sizeLabel(bytes: Long?): String? {
        if (bytes == null || bytes <= 0) return null
        return if (bytes >= GB) {
            String.format(java.util.Locale.US, "%.1f GB", bytes.toDouble() / GB)
        } else {
            "${bytes / (1024L * 1024L)} MB"
        }
    }
}

/** Whether this TV has a hardware AV1 decoder; asked once. Software AV1 stutters on a Fire TV. */
internal object DeviceAv1Support {
    val hasHardwareDecoder: Boolean by lazy {
        runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                !info.isEncoder &&
                    info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) } &&
                    isHardware(info)
            }
        }.getOrDefault(false)
    }

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated
        val name = info.name.lowercase()
        return !name.startsWith("omx.google.") && !name.startsWith("c2.android.") && !name.contains("dav1d") &&
            !name.contains("libgav1") && !name.contains(".sw.")
    }
}
