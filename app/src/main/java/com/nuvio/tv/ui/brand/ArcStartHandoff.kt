package com.nuvio.tv.ui.brand

import androidx.compose.ui.unit.dp

/**
 * The start window on Android 8 to 11 shows the brand on the green glow while the app loads, and the first Compose
 * screens keep drawing that same picture until a real screen (or the entrance) takes its place.
 *
 * iGuani: the window carries the full lockup (iguana icon + "iGuani" wordmark + green TV badge, the same art as the
 * "Who's watching?" header) centered at [LockupHeight] (res/drawable-*dpi/start_window_lockup.png, 303 x 96 dp).
 * Compose screens that stand in for it draw [com.nuvio.tv.ui.components.BrandWordmark] centered at the same height,
 * so nothing jumps when the window hands off.
 */
object ArcStartHandoff {
    /** Height of the centered lockup in the start window; Compose stand-ins use the same so the hand-off is still. */
    val LockupHeight = 96.dp

    /** The stage and the mark settle from the window's colours into the theme's together, over this long. */
    const val CrossfadeSeconds = 0.3f
    private const val PlateFadeSeconds = 0.9f

    /** Android 12 and newer draw their own splash icon, and Android 7 cannot place the art by gravity. */
    fun windowCarriesMark(sdkInt: Int): Boolean = sdkInt in 26..30

    /** Opacity of the whole frame [elapsed] seconds after the first one. */
    fun frameAlpha(elapsed: Float, handoff: Boolean, reducedMotion: Boolean): Float =
        if (handoff || reducedMotion) ArcIgnitionScene.smooth(elapsed / CrossfadeSeconds) else 1f

    /**
     * Strength of the logo plate at intro time [clock]. iGuani: the window now shows the centered lockup, not the
     * plate in the intro's place, so the plate always fades in (the lockup cross-fades into the intro instead of a
     * plate popping up somewhere else).
     */
    @Suppress("UNUSED_PARAMETER")
    fun plateFade(clock: Float, handoff: Boolean): Float =
        ArcIgnitionScene.smooth(clock / PlateFadeSeconds)
}
