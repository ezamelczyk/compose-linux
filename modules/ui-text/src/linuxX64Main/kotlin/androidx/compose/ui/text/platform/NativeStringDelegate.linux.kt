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

package androidx.compose.ui.text.platform

import androidx.compose.ui.text.PlatformStringDelegate
import androidx.compose.ui.text.intl.Locale

/**
 * Case mapping via the Kotlin stdlib (Unicode default case mapping). The only locale-specific rules
 * that matter in practice are Turkish/Azeri dotted and dotless i, handled explicitly.
 */
internal class LinuxStringDelegate : PlatformStringDelegate {
    private fun turkic(locale: Locale) = locale.language == "tr" || locale.language == "az"

    override fun toUpperCase(string: String, locale: Locale): String =
        if (turkic(locale)) string.replace('i', 'İ').uppercase() else string.uppercase()

    override fun toLowerCase(string: String, locale: Locale): String =
        if (turkic(locale)) string.replace('I', 'ı').replace("İ", "i").lowercase()
        else string.lowercase()

    override fun capitalize(string: String, locale: Locale): String = string.replaceFirstChar {
        if (it.isLowerCase()) toUpperCase(it.toString(), locale) else it.toString()
    }

    override fun decapitalize(string: String, locale: Locale): String = string.replaceFirstChar {
        toLowerCase(it.toString(), locale)
    }
}

@Suppress("FunctionNaming") // name fixed by the common expect declaration
internal actual fun ActualStringDelegate(): PlatformStringDelegate = LinuxStringDelegate()
