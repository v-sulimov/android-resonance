package com.vsulimov.resonance.core.utils

import com.vsulimov.libsubsonic.data.result.error.SubsonicError
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException

/**
 * Utility object for mapping low-level exceptions and API error codes to localized [UiText] representations.
 */
object ErrorMapper {

    /** Maximum cause chain depth inspected when diagnosing wrapped network or Subsonic errors. */
    private const val MAX_CAUSE_DEPTH = 10

    /** Maximum character length for server-supplied error messages rendered in the UI. */
    private const val MAX_SERVER_MESSAGE_LENGTH = 200

    /** Suffix appended when truncating an overly long server-supplied error message. */
    private const val TRUNCATION_ELLIPSIS = "…"

    /** Lower-cased HTML document markers returned by reverse proxies on 5xx responses. */
    private val HTML_ERROR_MARKERS = listOf("<!doctype", "<html", "</html>", "<head")

    /** Prefix identifying structured error codes persisted in Room download tasks. */
    private const val ENCODED_ERROR_PREFIX = "__RESONANCE_ERR__:"

    /** Encoded error key representing an authentication failure. */
    private const val CODE_AUTH = "${ENCODED_ERROR_PREFIX}AUTH"

    /** Encoded error key representing a network connectivity failure. */
    private const val CODE_NETWORK = "${ENCODED_ERROR_PREFIX}NETWORK"

    /** Encoded error key representing a generic loading failure. */
    private const val CODE_GENERIC = "${ENCODED_ERROR_PREFIX}GENERIC"

    /** Encoded error prefix for sanitized server-supplied error messages. */
    private const val CODE_SERVER_PREFIX = "${ENCODED_ERROR_PREFIX}SERVER:"

    /** Common lower-cased substrings indicating network, DNS, socket, or TLS failures. */
    private val NETWORK_ERROR_KEYWORDS = listOf(
        "unable to resolve host",
        "failed to connect",
        "connection refused",
        "network is unreachable",
        "software caused connection abort",
        "connection reset",
        "timeout",
        "timed out",
        "no route to host",
        "host is unreachable",
        "broken pipe",
        "socket closed",
        "unexpected end of stream",
        "handshake",
        "ssl",
        "certificate",
        "certification",
        "trust anchor",
        "cleartext",
        "hostname"
    )

    /**
     * Maps a [SubsonicError] to a localized [UiText] representation.
     *
     * @param error The [SubsonicError] returned by the API client.
     * @return [UiText] representing the error message.
     */
    fun formatError(error: SubsonicError): UiText = when (error.code) {
        SubsonicErrorCode.WRONG_CREDENTIALS_LEGACY,
        SubsonicErrorCode.WRONG_CREDENTIALS,
        SubsonicErrorCode.NOT_AUTHORIZED
        -> UiText.StringResource(R.string.status_error_auth_failed)

        SubsonicErrorCode.GENERIC_ERROR -> {
            if (isNetworkMessage(error.message)) {
                UiText.StringResource(R.string.error_network_connection)
            } else {
                formatServerMessageOrDefault(error.message)
            }
        }

        else -> formatServerMessageOrDefault(error.message)
    }

    /**
     * Maps a [Throwable] exception to a localized [UiText] representation,
     * walking the `cause` chain safely for Subsonic or network errors.
     * Specific [SubsonicError] codes (such as authentication failures) take precedence
     * over outer transport-layer message heuristics.
     *
     * @param throwable The exception thrown during a network or API operation.
     * @return [UiText] representing the error message.
     */
    fun formatError(throwable: Throwable): UiText {
        val subsonicError = findSubsonicError(throwable)
        if (subsonicError != null && subsonicError.code != SubsonicErrorCode.GENERIC_ERROR) {
            return formatError(subsonicError)
        }

        if (isNetworkError(throwable)) {
            return UiText.StringResource(R.string.error_network_connection)
        }

        return if (subsonicError != null) {
            formatServerMessageOrDefault(subsonicError.message)
        } else {
            UiText.StringResource(R.string.error_loading_failed)
        }
    }

    /**
     * Encodes a [UiText] error representation into a locale-independent storage token
     * safe for persistence in Room without freezing the user's current language.
     *
     * @param uiText The localized [UiText] produced by [formatError].
     * @return Locale-independent encoded string token for persistence.
     */
    fun encodeUiText(uiText: UiText): String = when (uiText) {
        is UiText.StringResource -> when (uiText.resId) {
            R.string.status_error_auth_failed -> CODE_AUTH
            R.string.error_network_connection -> CODE_NETWORK
            else -> CODE_GENERIC
        }

        is UiText.PluralResource -> CODE_GENERIC

        is UiText.DynamicString -> "$CODE_SERVER_PREFIX${uiText.value}"
    }

    /**
     * Decodes a persisted error token produced by [encodeUiText] back into a localized [UiText],
     * falling back gracefully for legacy plain-text error messages.
     *
     * @param stored Persisted error string or null.
     * @return Decoded [UiText] or null if [stored] is null or blank.
     */
    fun decodeUiText(stored: String?): UiText? {
        if (stored.isNullOrBlank()) return null
        return when {
            stored == CODE_AUTH -> UiText.StringResource(R.string.status_error_auth_failed)

            stored == CODE_NETWORK -> UiText.StringResource(R.string.error_network_connection)

            stored == CODE_GENERIC -> UiText.StringResource(R.string.error_loading_failed)

            stored.startsWith(CODE_SERVER_PREFIX) -> {
                val message = stored.removePrefix(CODE_SERVER_PREFIX)
                if (message.isBlank()) {
                    UiText.StringResource(R.string.error_loading_failed)
                } else {
                    UiText.DynamicString(message)
                }
            }

            else -> UiText.DynamicString(stored)
        }
    }

    /**
     * Determines whether the given throwable or its `cause` chain represents a network
     * connectivity failure. Non-generic [SubsonicError] instances (such as auth failures)
     * are never misclassified as network errors.
     *
     * @param throwable The exception or error to check.
     * @return True if the error is caused by missing network or host connection issues.
     */
    private fun isNetworkError(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is SubsonicError) {
                if (current.code == SubsonicErrorCode.GENERIC_ERROR && isNetworkMessage(current.message)) {
                    return true
                }
            } else if (isSingleNetworkException(current)) {
                return true
            }
            val next = current.cause
            if (next === current) break
            current = next
            depth++
        }
        return false
    }

    /**
     * Formats a raw server error message safely for UI display, rejecting HTML proxy pages,
     * bounding excessive length, and falling back to a generic localized loading error if blank.
     *
     * @param message Server-supplied error message.
     * @return Sanitized [UiText] safe for display.
     */
    private fun formatServerMessageOrDefault(message: String): UiText {
        val cleaned = sanitizeErrorMessage(message)
        if (cleaned.isBlank() || isHtmlPayload(cleaned)) {
            return UiText.StringResource(R.string.error_loading_failed)
        }
        val bounded = if (cleaned.length > MAX_SERVER_MESSAGE_LENGTH) {
            cleaned.takeSurrogateSafe(MAX_SERVER_MESSAGE_LENGTH).trimEnd() + TRUNCATION_ELLIPSIS
        } else {
            cleaned
        }
        return UiText.DynamicString(bounded)
    }

    /**
     * Redacts embedded URL credentials, tokens, and headers, then normalizes whitespace/newlines.
     *
     * @param message Raw error message.
     * @return Single-line sanitized message without secrets.
     */
    private fun sanitizeErrorMessage(message: String): String {
        if (message.isBlank()) return ""
        return message.sanitizeSensitiveData().sanitizeForUi("")
    }

    /**
     * Checks whether the sanitized message looks like an HTML document returned by a reverse proxy.
     *
     * @param message Sanitized error message.
     * @return True if HTML markup markers are detected.
     */
    private fun isHtmlPayload(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return HTML_ERROR_MARKERS.any { marker -> lower.contains(marker) }
    }

    /**
     * Searches the `cause` chain up to [MAX_CAUSE_DEPTH] for a [SubsonicError].
     *
     * @param throwable Root throwable to inspect.
     * @return First [SubsonicError] found in the chain, or null.
     */
    private fun findSubsonicError(throwable: Throwable): SubsonicError? {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is SubsonicError) return current
            val next = current.cause
            if (next === current) break
            current = next
            depth++
        }
        return null
    }

    /**
     * Checks whether a single throwable matches well-known network connection exception types.
     *
     * @param throwable Throwable to inspect.
     * @return True if throwable represents a network layer exception.
     */
    private fun isSingleNetworkException(throwable: Throwable): Boolean = throwable is UnknownHostException ||
        throwable is ConnectException ||
        throwable is SocketTimeoutException ||
        throwable is SocketException ||
        throwable is SSLException ||
        throwable is EOFException ||
        throwable is ProtocolException ||
        throwable is InterruptedIOException ||
        (throwable is IOException && isNetworkMessage(throwable.message ?: ""))

    /**
     * Inspects exception message for common network failure patterns.
     *
     * @param message Message string from exception or error.
     * @return True if message indicates a connection, TLS, or host resolution failure.
     */
    private fun isNetworkMessage(message: String): Boolean {
        if (message.isBlank()) return false
        val lower = message.lowercase(Locale.ROOT)
        return NETWORK_ERROR_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }
}
