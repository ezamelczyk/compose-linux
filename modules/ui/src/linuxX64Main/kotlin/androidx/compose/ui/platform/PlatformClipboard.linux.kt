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

@file:OptIn(ExperimentalForeignApi::class)

package androidx.compose.ui.platform

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.window.LinuxWindows
import cwl.cwl_clipboard_get
import cwl.cwl_clipboard_set
import cwl.cwl_free
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString

/**
 * The Wayland selection (Ctrl+C / Ctrl+V clipboard) as plain UTF-8 text. Wayland only lets the
 * focused client set or read it, so this goes through the window that last had keyboard focus.
 */
actual class NativeClipboard internal constructor() {
    fun getText(): String? {
        val window = LinuxWindows.clipboardWindow ?: return null
        val raw = cwl_clipboard_get(window) ?: return null
        return try {
            raw.toKString()
        } finally {
            cwl_free(raw)
        }
    }

    fun setText(text: String?) {
        val window = LinuxWindows.clipboardWindow ?: return
        cwl_clipboard_set(window, text ?: "")
    }
}

private val sharedClipboard = NativeClipboard()

@Suppress("DEPRECATION")
private class LinuxClipboardManager : ClipboardManager {
    override fun getText(): AnnotatedString? =
        sharedClipboard.getText()?.let { AnnotatedString(it) }

    override fun setText(annotatedString: AnnotatedString) =
        sharedClipboard.setText(annotatedString.text)

    override fun hasText(): Boolean = !sharedClipboard.getText().isNullOrEmpty()

    override fun getClip(): ClipEntry? =
        sharedClipboard.getText()?.let { ClipEntry.withPlainText(it) }

    @Suppress("GetterSetterNames")
    override fun setClip(clipEntry: ClipEntry?) = sharedClipboard.setText(clipEntry?.plainText)
}

internal class LinuxPlatformClipboard : Clipboard {
    override suspend fun getClipEntry(): ClipEntry? =
        sharedClipboard.getText()?.takeIf { it.isNotEmpty() }?.let { ClipEntry.withPlainText(it) }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) =
        sharedClipboard.setText(clipEntry?.plainText)

    override val nativeClipboard: NativeClipboard
        get() = sharedClipboard
}

@Suppress("DEPRECATION")
internal actual fun createPlatformClipboardManager(): ClipboardManager = LinuxClipboardManager()

internal actual fun createPlatformClipboard(): Clipboard = LinuxPlatformClipboard()

/** Clipboard contents; on Linux only plain text is supported. */
actual class ClipEntry internal constructor() {
    actual val clipMetadata: ClipMetadata
        get() = TODO("ClipMetadata is not implemented on Linux")

    internal var plainText: String? = null

    @ExperimentalComposeUiApi fun getPlainText(): String? = plainText

    companion object {
        @ExperimentalComposeUiApi
        fun withPlainText(text: String): ClipEntry = ClipEntry().apply { plainText = text }
    }
}
