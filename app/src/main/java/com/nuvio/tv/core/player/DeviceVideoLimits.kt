package com.nuvio.tv.core.player

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.nuvio.tv.domain.model.DebridStreamResolution

/**
 * What this device's video chip says it can decode; asked once. A 1080p Fire TV Stick answers
 * 1920x1088. The screen is not asked: many 4K TVs report a 1080p screen mode, and a 4K stick plays
 * 4K on a 1080p TV by scaling it down.
 */
internal object DeviceVideoLimits {
    private val MIMES = listOf("video/hevc", "video/av01", "video/x-vnd.on2.vp9", "video/avc")

    private val decodes2160: Boolean by lazy { decodes(3840, 2160) }
    private val decodes1440: Boolean by lazy { decodes(2560, 1440) }

    fun canPlay(resolution: DebridStreamResolution): Boolean = when (resolution) {
        DebridStreamResolution.P2160 -> decodes2160
        DebridStreamResolution.P1440 -> decodes1440
        else -> true
    }

    /** True as well when the chip can't be asked, so a capable TV is never held back by mistake. */
    private fun decodes(width: Int, height: Int): Boolean = runCatching {
        val chips = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && DeviceAv1Support.isHardware(it) }
            .flatMap { info -> videoCapabilities(info) }
        chips.isEmpty() || chips.any { it.isSizeSupported(width, height) }
    }.getOrDefault(true)

    private fun videoCapabilities(info: MediaCodecInfo): List<MediaCodecInfo.VideoCapabilities> =
        info.supportedTypes
            .filter { type -> MIMES.any { it.equals(type, ignoreCase = true) } }
            .mapNotNull { type -> runCatching { info.getCapabilitiesForType(type).videoCapabilities }.getOrNull() }
}
