/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.input.key

import androidx.compose.ui.input.pointer.PointerKeyboardModifiers

/** Modifier bits as reported by cwl (CWL_MOD_*). */
internal object LinuxModifiers {
    const val SHIFT = 1
    const val CTRL = 2
    const val ALT = 4
    const val META = 8
    const val CAPS = 16
    const val NUM = 32
}

internal fun linuxKeyboardModifiers(mods: Int) =
    PointerKeyboardModifiers(
        isCtrlPressed = mods and LinuxModifiers.CTRL != 0,
        isMetaPressed = mods and LinuxModifiers.META != 0,
        isAltPressed = mods and LinuxModifiers.ALT != 0,
        isShiftPressed = mods and LinuxModifiers.SHIFT != 0,
        isCapsLockOn = mods and LinuxModifiers.CAPS != 0,
        isNumLockOn = mods and LinuxModifiers.NUM != 0,
    )

/**
 * Builds a Compose [KeyEvent] from a Wayland key event.
 *
 * @param keycode evdev key code ([Key.keyCode] uses the same numbering)
 * @param text the UTF-8 text xkbcommon produced for the key press, if any
 */
internal fun linuxKeyEvent(
    keycode: Int,
    pressed: Boolean,
    text: String,
    mods: Int,
    nativeEvent: Any? = null,
): KeyEvent {
    val codePoint = text.firstCodePointOrZero().takeIf { it >= 0x20 && it != 0x7f } ?: 0
    return KeyEvent(
        nativeKeyEvent =
            InternalKeyEvent(
                key = Key(keycode.toLong()),
                type = if (pressed) KeyEventType.KeyDown else KeyEventType.KeyUp,
                codePoint = codePoint,
                modifiers = linuxKeyboardModifiers(mods),
                nativeEvent = nativeEvent,
            )
    )
}

private fun String.firstCodePointOrZero(): Int {
    if (isEmpty()) return 0
    val high = this[0]
    if (high.isHighSurrogate() && length > 1 && this[1].isLowSurrogate()) {
        return ((high - Char.MIN_HIGH_SURROGATE) shl SURROGATE_BITS) +
            (this[1] - Char.MIN_LOW_SURROGATE) +
            SUPPLEMENTARY_PLANE_START
    }
    return high.code
}

private const val SURROGATE_BITS = 10
private const val SUPPLEMENTARY_PLANE_START = 0x10000
