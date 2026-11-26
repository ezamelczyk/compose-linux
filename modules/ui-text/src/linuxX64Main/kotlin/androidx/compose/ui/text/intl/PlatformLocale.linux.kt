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

package androidx.compose.ui.text.intl

import androidx.compose.runtime.Immutable
import kotlinx.cinterop.toKString
import platform.posix.getenv

/**
 * Linux has no system locale object, so [Locale] holds a parsed BCP 47 tag
 * (language[-script][-region]). The user's preferences come from the POSIX environment: LANGUAGE (a
 * colon-separated priority list), then LC_ALL, LC_MESSAGES and LANG.
 */
internal actual fun createPlatformLocaleDelegate(): PlatformLocaleDelegate =
    object : PlatformLocaleDelegate {
        override val current: LocaleList
            get() = LocaleList(userLocales().map { Locale(it) })
    }

private fun env(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotBlank() }

/** "pl_PL.UTF-8@euro" -> "pl-PL"; "C"/"POSIX" -> null. */
internal fun posixToLanguageTag(posix: String): String? {
    val base = posix.substringBefore('.').substringBefore('@')
    if (base.isEmpty() || base == "C" || base == "POSIX") return null
    return base.replace('_', '-')
}

private fun userLocales(): List<String> {
    val tags = LinkedHashSet<String>()
    env("LANGUAGE")?.split(':')?.mapNotNullTo(tags, ::posixToLanguageTag)
    listOf("LC_ALL", "LC_MESSAGES", "LANG")
        .firstNotNullOfOrNull(::env)
        ?.let(::posixToLanguageTag)
        ?.let(tags::add)
    if (tags.isEmpty()) tags += "en-US"
    return tags.toList()
}

@Immutable
actual class Locale
internal constructor(
    actual val language: String,
    actual val script: String,
    actual val region: String,
) {
    private val languageTag: String = buildString {
        append(language)
        if (script.isNotEmpty()) append('-').append(script)
        if (region.isNotEmpty()) append('-').append(region)
    }

    actual fun toLanguageTag(): String = languageTag

    actual override operator fun equals(other: Any?): Boolean {
        if (other == null) return false
        if (other !is Locale) return false
        if (this === other) return true
        return toLanguageTag() == other.toLanguageTag()
    }

    actual override fun hashCode(): Int = toLanguageTag().hashCode()

    actual override fun toString(): String = toLanguageTag()

    actual companion object {
        actual val current: Locale
            get() = platformLocaleDelegate.current[0]
    }

    actual constructor(languageTag: String) : this(parse(languageTag))

    private constructor(
        parts: Triple<String, String, String>
    ) : this(parts.first, parts.second, parts.third)
}

/** BCP 47 subtag lengths: script "Latn", region "PL" or "419". */
private const val SCRIPT_LENGTH = 4
private const val REGION_ALPHA_LENGTH = 2
private const val REGION_NUMERIC_LENGTH = 3

private fun parse(tag: String): Triple<String, String, String> {
    val parts = tag.replace('_', '-').split('-').filter { it.isNotEmpty() }
    val language = parts.firstOrNull()?.lowercase() ?: "und"
    var script = ""
    var region = ""
    for (part in parts.drop(1)) {
        when {
            script.isEmpty() &&
                region.isEmpty() &&
                part.length == SCRIPT_LENGTH &&
                part.all(Char::isLetter) ->
                script = part.lowercase().replaceFirstChar(Char::uppercaseChar)
            region.isEmpty() &&
                ((part.length == REGION_ALPHA_LENGTH && part.all(Char::isLetter)) ||
                    (part.length == REGION_NUMERIC_LENGTH && part.all(Char::isDigit))) ->
                region = part.uppercase()
            else -> break // variants and extensions are not modelled
        }
    }
    return Triple(language, script, region)
}

// Same list as AWT's ComponentOrientation and the web target.
private val rtlLanguages =
    setOf("ar", "fa", "he", "iw", "ji", "ur", "yi", "ps", "sd", "ug", "dv", "ckb")

internal actual fun Locale.isRtl(): Boolean = language in rtlLanguages
