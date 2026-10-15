package com.vsulimov.resonance.core.utils

import com.vsulimov.resonance.core.Constants
import java.security.MessageDigest

/** Replacement token used when redacting sensitive credentials from logs and error messages. */
private const val REDACTED_PLACEHOLDER = "[REDACTED]"

/** Lookup table for lowercase hexadecimal encoding of MD5 digests. */
private val HEX_CHARS = "0123456789abcdef".toCharArray()

/** Per-thread [MessageDigest] instance for lock-free MD5 hashing. */
private val md5DigestTL = object : ThreadLocal<MessageDigest>() {
    override fun initialValue(): MessageDigest = MessageDigest.getInstance(Constants.ALGORITHM_MD5)
}

/** Matches URL userinfo credentials such as `https://user:pass@host` per RFC 3986 authority boundaries. */
private val URL_USERINFO_REGEX = Regex("""(https?://)[^/?#\s]+@""", RegexOption.IGNORE_CASE)

/** Matches sensitive Subsonic or authentication query parameters. */
private val SENSITIVE_QUERY_PARAM_REGEX = Regex(
    """([?&](?:p|password|t|token|s|salt|u|username|apiKey)=)[^&\s]+""",
    RegexOption.IGNORE_CASE
)

/** Matches HTTP Authorization and Proxy-Authorization header values. */
private val AUTHORIZATION_HEADER_REGEX = Regex(
    """((?:Proxy-)?Authorization\s*:\s*(?:Basic|Bearer)\s+)\S+""",
    RegexOption.IGNORE_CASE
)

/** Matches sensitive HTTP headers whose values may span until end-of-line. */
private val SENSITIVE_HEADER_VALUE_REGEX = Regex(
    """((?:Set-)?Cookie\s*:\s*|X-API-Key\s*:\s*)[^\r\n]+""",
    RegexOption.IGNORE_CASE
)

/** Matches key-value or JSON fields carrying sensitive credentials (e.g., `password=secret` or `"token":"abc"`). */
private val SENSITIVE_KEY_VALUE_REGEX = Regex(
    """(["']?(?:password|token|salt|apiKey|secret)["']?\s*[:=]\s*["']?)([^"',}\])\s]+)""",
    RegexOption.IGNORE_CASE
)

/**
 * Sanitizes a string coming from an external source (like an API) for UI display.
 * Trims surrounding whitespace, strips NUL characters, collapses control line/tab separators
 * (`\r`, `\n`, `\t`, `\u000B`, `\u000C`, `\u2028`, `\u2029`) and adjacent spaces into single
 * spaces, and returns [fallback] if the resulting string is null or blank.
 *
 * @param fallback The string to return if the current string is null or blank.
 * @return A sanitized, single-line string ready for UI display.
 */
fun String?.sanitizeForUi(fallback: String): String {
    if (this.isNullOrBlank()) return fallback
    val trimmed = trim()
    var needsSanitization = false
    for (index in trimmed.indices) {
        if (trimmed[index].isUnsafeUiChar()) {
            needsSanitization = true
            break
        }
    }
    if (!needsSanitization) return trimmed

    val sanitized = buildString(trimmed.length) {
        var lastWasControlSpace = false
        for (ch in trimmed) {
            when {
                ch == '\u0000' -> Unit

                ch.isControlWhitespace() -> {
                    if (!lastWasControlSpace) {
                        if (isEmpty() || this[length - 1] != ' ') {
                            append(' ')
                        }
                        lastWasControlSpace = true
                    }
                }

                ch == ' ' && lastWasControlSpace -> Unit

                else -> {
                    append(ch)
                    lastWasControlSpace = false
                }
            }
        }
    }.trim()
    return sanitized.ifEmpty { fallback }
}

/**
 * Redacts URL userinfo, Subsonic credential query parameters, credential key-value pairs,
 * and sensitive HTTP headers from diagnostic or error text.
 *
 * @return Sanitized text safe for display, error messages, or crash reports.
 */
fun String.sanitizeSensitiveData(): String {
    var sanitized = URL_USERINFO_REGEX.replace(this, "$1$REDACTED_PLACEHOLDER@")
    sanitized = SENSITIVE_QUERY_PARAM_REGEX.replace(sanitized, "$1$REDACTED_PLACEHOLDER")
    sanitized = AUTHORIZATION_HEADER_REGEX.replace(sanitized, "$1$REDACTED_PLACEHOLDER")
    sanitized = SENSITIVE_HEADER_VALUE_REGEX.replace(sanitized, "$1$REDACTED_PLACEHOLDER")
    sanitized = SENSITIVE_KEY_VALUE_REGEX.replace(sanitized, "$1$REDACTED_PLACEHOLDER")
    return sanitized
}

/**
 * Truncates this string to at most [maxLength] characters without splitting a trailing
 * UTF-16 high-surrogate code unit.
 *
 * @param maxLength Maximum character count to retain (non-negative).
 * @return Truncated string guaranteed not to end on an unpaired high surrogate.
 */
fun String.takeSurrogateSafe(maxLength: Int): String {
    if (maxLength <= 0) return ""
    if (length <= maxLength) return this
    val cut = take(maxLength)
    return if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) {
        cut.dropLast(1)
    } else {
        cut
    }
}

/**
 * Checks whether this character is a control line/tab separator or NUL character
 * that must be sanitized before UI display.
 */
private fun Char.isUnsafeUiChar(): Boolean = this == '\u0000' || isControlWhitespace()

/**
 * Checks whether this character is a control line break, tab, or Unicode line/paragraph separator.
 */
private fun Char.isControlWhitespace(): Boolean = this == '\n' ||
    this == '\r' ||
    this == '\t' ||
    this == '\u000B' ||
    this == '\u000C' ||
    this == '\u2028' ||
    this == '\u2029'

/**
 * Computes a lowercase hexadecimal MD5 hash of [input] encoded as UTF-8.
 *
 * Uses a thread-local [MessageDigest] and preallocated hex lookup table to minimize allocations.
 *
 * @param input The input string to hash.
 * @return A 32-character lowercase hexadecimal MD5 digest.
 */
fun md5Hex(input: String): String {
    val digest = md5DigestTL.get() ?: MessageDigest.getInstance(Constants.ALGORITHM_MD5)
    digest.reset()
    val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
    val result = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
        val b = bytes[i].toInt() and 0xFF
        result[i * 2] = HEX_CHARS[b ushr 4]
        result[i * 2 + 1] = HEX_CHARS[b and 0x0F]
    }
    return String(result)
}
