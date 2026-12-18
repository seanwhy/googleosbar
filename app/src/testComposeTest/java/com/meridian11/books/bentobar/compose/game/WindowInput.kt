package com.meridian11.books.bentobar.compose.game

import android.app.Activity
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/**
 * Input as the system delivers it to a window: through its view root's input stages, so that what the platform does
 * before the activity sees a key happens here too (a window in touch mode spends a navigation key, Space among them, on
 * leaving it when nothing has the focus yet). Robolectric's own injection, and a Compose test's key input, hand the
 * event straight to a view and skip those stages. The view root's entry is hidden, so it is reached by reflection.
 */
internal object WindowInput {
    /** Sends [event] into [activity]'s window, as its input channel would; the caller lets the main looper run. */
    fun send(activity: Activity, event: InputEvent) {
        val root = View::class.java.getMethod("getViewRootImpl").invoke(activity.window.decorView)
            ?: error("the window has no view root")
        root.javaClass.getMethod("dispatchInputEvent", InputEvent::class.java).invoke(root, event)
    }

    /** A key from a keyboard, pressed and let go: the down and the up, in that order. */
    fun key(code: Int): List<KeyEvent> {
        val at = SystemClock.uptimeMillis()
        fun event(action: Int) = KeyEvent(at, at, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        return listOf(event(KeyEvent.ACTION_DOWN), event(KeyEvent.ACTION_UP))
    }

    /** A finger's tap at ([x], [y]) in the window's pixels: the down and the up. */
    fun tap(x: Float, y: Float): List<MotionEvent> {
        val at = SystemClock.uptimeMillis()
        fun event(action: Int) = MotionEvent.obtain(at, at, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        return listOf(event(MotionEvent.ACTION_DOWN), event(MotionEvent.ACTION_UP))
    }
}
