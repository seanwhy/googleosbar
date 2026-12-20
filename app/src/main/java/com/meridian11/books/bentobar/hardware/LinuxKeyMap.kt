package com.meridian11.books.bentobar.hardware

import android.view.KeyEvent

/**
 * Pure JVM-testable mapping from Linux evdev `EV_KEY` codes to Android [KeyEvent] key codes
 * and modifier meta bits for exclusive keyboard proxy forwarding.
 */
object LinuxKeyMap {
    private const val LINUX_KEY_ESC = 1
    private const val LINUX_KEY_LEFTCTRL = 29
    private const val LINUX_KEY_RIGHTCTRL = 97
    private const val LINUX_KEY_LEFTSHIFT = 42
    private const val LINUX_KEY_RIGHTSHIFT = 54
    private const val LINUX_KEY_LEFTALT = 56
    private const val LINUX_KEY_RIGHTALT = 100
    private const val LINUX_KEY_LEFTMETA = 125
    private const val LINUX_KEY_RIGHTMETA = 126

    private val TOP_ROW_TO_FN = mapOf(
        158 to KeyEvent.KEYCODE_F1,  // KEY_BACK
        172 to KeyEvent.KEYCODE_F2,  // KEY_HOMEPAGE
        120 to KeyEvent.KEYCODE_F3,  // KEY_SCALE (Overview)
        372 to KeyEvent.KEYCODE_F4,  // KEY_FULL_SCREEN
        99 to KeyEvent.KEYCODE_F5,   // KEY_SYSRQ (Screenshot)
        224 to KeyEvent.KEYCODE_F6,  // KEY_BRIGHTNESSDOWN
        225 to KeyEvent.KEYCODE_F7,  // KEY_BRIGHTNESSUP
        228 to KeyEvent.KEYCODE_F8,  // KEY_KBDILLUMTOGGLE
        248 to KeyEvent.KEYCODE_F9,  // KEY_MICMUTE
        113 to KeyEvent.KEYCODE_F10, // KEY_MUTE
        114 to KeyEvent.KEYCODE_F11, // KEY_VOLUMEDOWN
        115 to KeyEvent.KEYCODE_F12, // KEY_VOLUMEUP
    )

    private val MAP = mapOf(
        LINUX_KEY_ESC to KeyEvent.KEYCODE_ESCAPE,
        2 to KeyEvent.KEYCODE_1,
        3 to KeyEvent.KEYCODE_2,
        4 to KeyEvent.KEYCODE_3,
        5 to KeyEvent.KEYCODE_4,
        6 to KeyEvent.KEYCODE_5,
        7 to KeyEvent.KEYCODE_6,
        8 to KeyEvent.KEYCODE_7,
        9 to KeyEvent.KEYCODE_8,
        10 to KeyEvent.KEYCODE_9,
        11 to KeyEvent.KEYCODE_0,
        12 to KeyEvent.KEYCODE_MINUS,
        13 to KeyEvent.KEYCODE_EQUALS,
        14 to KeyEvent.KEYCODE_DEL,
        15 to KeyEvent.KEYCODE_TAB,
        16 to KeyEvent.KEYCODE_Q,
        17 to KeyEvent.KEYCODE_W,
        18 to KeyEvent.KEYCODE_E,
        19 to KeyEvent.KEYCODE_R,
        20 to KeyEvent.KEYCODE_T,
        21 to KeyEvent.KEYCODE_Y,
        22 to KeyEvent.KEYCODE_U,
        23 to KeyEvent.KEYCODE_I,
        24 to KeyEvent.KEYCODE_O,
        25 to KeyEvent.KEYCODE_P,
        26 to KeyEvent.KEYCODE_LEFT_BRACKET,
        27 to KeyEvent.KEYCODE_RIGHT_BRACKET,
        28 to KeyEvent.KEYCODE_ENTER,
        LINUX_KEY_LEFTCTRL to KeyEvent.KEYCODE_CTRL_LEFT,
        30 to KeyEvent.KEYCODE_A,
        31 to KeyEvent.KEYCODE_S,
        32 to KeyEvent.KEYCODE_D,
        33 to KeyEvent.KEYCODE_F,
        34 to KeyEvent.KEYCODE_G,
        35 to KeyEvent.KEYCODE_H,
        36 to KeyEvent.KEYCODE_J,
        37 to KeyEvent.KEYCODE_K,
        38 to KeyEvent.KEYCODE_L,
        39 to KeyEvent.KEYCODE_SEMICOLON,
        40 to KeyEvent.KEYCODE_APOSTROPHE,
        41 to KeyEvent.KEYCODE_GRAVE,
        LINUX_KEY_LEFTSHIFT to KeyEvent.KEYCODE_SHIFT_LEFT,
        43 to KeyEvent.KEYCODE_BACKSLASH,
        44 to KeyEvent.KEYCODE_Z,
        45 to KeyEvent.KEYCODE_X,
        46 to KeyEvent.KEYCODE_C,
        47 to KeyEvent.KEYCODE_V,
        48 to KeyEvent.KEYCODE_B,
        49 to KeyEvent.KEYCODE_N,
        50 to KeyEvent.KEYCODE_M,
        51 to KeyEvent.KEYCODE_COMMA,
        52 to KeyEvent.KEYCODE_PERIOD,
        53 to KeyEvent.KEYCODE_SLASH,
        LINUX_KEY_RIGHTSHIFT to KeyEvent.KEYCODE_SHIFT_RIGHT,
        LINUX_KEY_LEFTALT to KeyEvent.KEYCODE_ALT_LEFT,
        57 to KeyEvent.KEYCODE_SPACE,
        58 to KeyEvent.KEYCODE_CAPS_LOCK,
        59 to KeyEvent.KEYCODE_F1,
        60 to KeyEvent.KEYCODE_F2,
        61 to KeyEvent.KEYCODE_F3,
        62 to KeyEvent.KEYCODE_F4,
        63 to KeyEvent.KEYCODE_F5,
        64 to KeyEvent.KEYCODE_F6,
        65 to KeyEvent.KEYCODE_F7,
        66 to KeyEvent.KEYCODE_F8,
        67 to KeyEvent.KEYCODE_F9,
        68 to KeyEvent.KEYCODE_F10,
        87 to KeyEvent.KEYCODE_F11,
        88 to KeyEvent.KEYCODE_F12,
        LINUX_KEY_RIGHTCTRL to KeyEvent.KEYCODE_CTRL_RIGHT,
        LINUX_KEY_RIGHTALT to KeyEvent.KEYCODE_ALT_RIGHT,
        102 to KeyEvent.KEYCODE_MOVE_HOME,
        99 to KeyEvent.KEYCODE_SYSRQ,
        103 to KeyEvent.KEYCODE_DPAD_UP,
        104 to KeyEvent.KEYCODE_PAGE_UP,
        105 to KeyEvent.KEYCODE_DPAD_LEFT,
        106 to KeyEvent.KEYCODE_DPAD_RIGHT,
        107 to KeyEvent.KEYCODE_MOVE_END,
        108 to KeyEvent.KEYCODE_DPAD_DOWN,
        109 to KeyEvent.KEYCODE_PAGE_DOWN,
        110 to KeyEvent.KEYCODE_INSERT,
        111 to KeyEvent.KEYCODE_FORWARD_DEL,
        113 to KeyEvent.KEYCODE_VOLUME_MUTE,
        114 to KeyEvent.KEYCODE_VOLUME_DOWN,
        115 to KeyEvent.KEYCODE_VOLUME_UP,
        LINUX_KEY_LEFTMETA to KeyEvent.KEYCODE_META_LEFT,
        LINUX_KEY_RIGHTMETA to KeyEvent.KEYCODE_META_RIGHT,
        158 to KeyEvent.KEYCODE_BACK,
        159 to KeyEvent.KEYCODE_FORWARD,
        172 to KeyEvent.KEYCODE_HOME,
        224 to KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
        225 to KeyEvent.KEYCODE_BRIGHTNESS_UP,
    )

    fun toAndroidKeyCode(linuxCode: Int, topRowAsFn: Boolean = false): Int =
        (if (topRowAsFn) TOP_ROW_TO_FN[linuxCode] else null)
            ?: MAP[linuxCode]
            ?: KeyEvent.KEYCODE_UNKNOWN

    fun modifierMaskForHeld(heldLinuxCodes: Set<Int>): Int {
        var meta = 0
        if (LINUX_KEY_LEFTCTRL in heldLinuxCodes || LINUX_KEY_RIGHTCTRL in heldLinuxCodes) {
            meta = meta or KeyEvent.META_CTRL_ON
            if (LINUX_KEY_LEFTCTRL in heldLinuxCodes) meta = meta or KeyEvent.META_CTRL_LEFT_ON
            if (LINUX_KEY_RIGHTCTRL in heldLinuxCodes) meta = meta or KeyEvent.META_CTRL_RIGHT_ON
        }
        if (LINUX_KEY_LEFTALT in heldLinuxCodes || LINUX_KEY_RIGHTALT in heldLinuxCodes) {
            meta = meta or KeyEvent.META_ALT_ON
            if (LINUX_KEY_LEFTALT in heldLinuxCodes) meta = meta or KeyEvent.META_ALT_LEFT_ON
            if (LINUX_KEY_RIGHTALT in heldLinuxCodes) meta = meta or KeyEvent.META_ALT_RIGHT_ON
        }
        if (LINUX_KEY_LEFTSHIFT in heldLinuxCodes || LINUX_KEY_RIGHTSHIFT in heldLinuxCodes) {
            meta = meta or KeyEvent.META_SHIFT_ON
            if (LINUX_KEY_LEFTSHIFT in heldLinuxCodes) meta = meta or KeyEvent.META_SHIFT_LEFT_ON
            if (LINUX_KEY_RIGHTSHIFT in heldLinuxCodes) meta = meta or KeyEvent.META_SHIFT_RIGHT_ON
        }
        if (LINUX_KEY_LEFTMETA in heldLinuxCodes || LINUX_KEY_RIGHTMETA in heldLinuxCodes) {
            meta = meta or KeyEvent.META_META_ON
            if (LINUX_KEY_LEFTMETA in heldLinuxCodes) meta = meta or KeyEvent.META_META_LEFT_ON
            if (LINUX_KEY_RIGHTMETA in heldLinuxCodes) meta = meta or KeyEvent.META_META_RIGHT_ON
        }
        return meta
    }
}
