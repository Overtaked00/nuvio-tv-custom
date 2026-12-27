package com.nuvio.tv.iguani

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * An alert card over the app opens with OK and closes with Back, without taking focus from what is under it. OK only
 * goes to the card when it is the first thing pressed after the card came up: any arrow means the viewer is busy with
 * the screen below, and so does a press in the first [GRACE_MS] (they had not seen the card yet). From then on the
 * remote is theirs again and the card is still reached with ☰ Menu.
 */
class AlertKeys(private val now: () -> Long = SystemClock::uptimeMillis) {
    enum class Use { OPEN, CLOSE, NONE }

    /** The card takes OK and Back now (its hint says so). */
    var ready by mutableStateOf(false)
        private set
    private var shownAt = 0L

    fun shown() {
        shownAt = now()
        ready = true
    }

    /** What a key that went down does to the card; NONE leaves it to the screen below. */
    fun take(keyCode: Int): Use {
        if (!ready) return Use.NONE
        val use = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> Use.OPEN
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> Use.CLOSE
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> Use.NONE
            else -> return Use.NONE   // volume, play/pause: they say nothing about the card
        }
        ready = false
        return if (now() - shownAt < GRACE_MS) Use.NONE else use
    }

    companion object {
        const val GRACE_MS = 1_000L
    }
}
