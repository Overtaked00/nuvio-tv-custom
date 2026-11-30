package com.nuvio.tv.ui.v2.quality

/**
 * Smoothness measures for small TVs (Fire TV class: 2 GB RAM, Mali-G31). All are on by default.
 *
 * `adb shell setprop debug.iguani.perf_off <mask>` and an app restart turns single ones off, so each one can be
 * measured on a real TV without a new build (read once at start; unset or 0 = everything on).
 */
object PerfSwitches {
    private val off: Int = runCatching {
        val properties = Class.forName("android.os.SystemProperties")
        val get = properties.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, "debug.iguani.perf_off", "0") as String).trim().toInt()
    }.getOrDefault(0)

    private fun on(bit: Int) = (off and bit) == 0

    /**
     * A redrawn layer that does not clip tells the renderer it may have painted anywhere, so the whole screen is
     * repainted. The hero and the rows list are clipped already (offscreen buffer / clipToBounds); saying so on
     * their layers keeps a hero crossfade or a row scroll to its own part of the screen.
     */
    val clipHeroDamage = on(1)
    val clipRowsDamage = on(2)

    /** Each Home row records into its own layer, so a row scrolling does not re-record the whole rows list. */
    val rowLayers = on(4)

    /** The hero crossfade fades each picture's own paint instead of an offscreen copy of the hero. */
    val heroModulateAlpha = on(8)

    /** Small TVs: the hero picture comes as TMDB w1280 and is not blown up when decoded. */
    val smallHeroPicture = on(16)

    /** Small TVs: tile animations and the service slideshow start once focus rests, never while passing by. */
    val motionWaitsForRest = on(32)

    /** Set at app start: under 2.5 GB of RAM or a low-RAM device (the same line as the Performance look). */
    @Volatile var smallTv: Boolean = false
        private set

    fun init(totalRamBytes: Long, lowRamDevice: Boolean) {
        smallTv = lowRamDevice || (totalRamBytes in 1 until 2_500_000_000L)
    }

    /** How long focus has to rest on a tile before its animation or the service slideshow starts. */
    const val REST_BEFORE_MOTION_MS = 1_000L
}
