package com.vsulimov.resonance.ui.screens.serverconfig

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.sanitizeForUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Represents the current status of the server connection test.
 */
@Immutable
sealed class ConnectionStatus {
    /** Idle state, no test is currently running. */
    data object Idle : ConnectionStatus()

    /** A connection test is currently in progress. */
    data object Testing : ConnectionStatus()

    /**
     * The connection test succeeded.
     *
     * @property serverVersion The reported version of the Subsonic server.
     */
    data class Success(val serverVersion: UiText) : ConnectionStatus()

    /**
     * The connection test failed.
     *
     * @property messageResId The string resource ID for the error message.
     */
    data class Error(@param:StringRes val messageResId: Int) : ConnectionStatus()
}

/**
 * ViewModel responsible for managing the state and logic of the Server Configuration screen.
 *
 * @property createSubsonicClient A factory function to instantiate a [SubsonicClient].
 */
class ServerConfigViewModel(private val createSubsonicClient: (String) -> SubsonicClient) : ViewModel() {

    private val _uiState = MutableStateFlow(ServerConfigUiState())

    /** The current UI state of the server config screen. */
    val uiState: StateFlow<ServerConfigUiState> = _uiState.asStateFlow()

    private var protocolManuallySelected = false
    private var testConnectionJob: Job? = null

    /**
     * Updates the URL protocol (http/https) and cancels any in-flight connection test.
     *
     * @param protocol The URL protocol prefix selected by the user.
     */
    fun onProtocolChanged(protocol: String) {
        protocolManuallySelected = true
        if (_uiState.value.urlProtocol == protocol) return
        cancelActiveTest()
        _uiState.update { it.copy(urlProtocol = protocol, status = ConnectionStatus.Idle) }
    }

    /**
     * Updates the server host state. Strips prefixes if the user accidentally pastes a full URL,
     * and automatically selects HTTP for IP addresses/local hosts or HTTPS for domain names.
     *
     * @param host The new host string entered by the user.
     */
    fun onServerHostChanged(host: String) {
        val previous = _uiState.value
        var cleanedHost = host.filterNot { it.isWhitespace() || Character.isSpaceChar(it) || it.isISOControl() }
        var currentProtocol = previous.urlProtocol

        if (cleanedHost.hasHttpsPrefix()) {
            currentProtocol = Constants.PROTOCOL_HTTPS
            cleanedHost = cleanedHost.substring(Constants.PROTOCOL_HTTPS.length)
            protocolManuallySelected = true
        } else if (cleanedHost.hasHttpPrefix()) {
            currentProtocol = Constants.PROTOCOL_HTTP
            cleanedHost = cleanedHost.substring(Constants.PROTOCOL_HTTP.length)
            protocolManuallySelected = true
        } else if (cleanedHost.isEmpty()) {
            if (previous.serverHost.isNotEmpty()) {
                protocolManuallySelected = false
            }
        } else if (!protocolManuallySelected) {
            currentProtocol = if (isIpAddressOrLocal(cleanedHost)) {
                Constants.PROTOCOL_HTTP
            } else {
                Constants.PROTOCOL_HTTPS
            }
        }

        if (cleanedHost == previous.serverHost && currentProtocol == previous.urlProtocol) return

        cancelActiveTest()
        _uiState.update {
            it.copy(
                urlProtocol = currentProtocol,
                serverHost = cleanedHost,
                status = ConnectionStatus.Idle
            )
        }
    }

    /**
     * Determines whether the given host string represents an IP address or local hostname.
     *
     * @param host The hostname string (optionally containing a port or subpath).
     * @return True if the host is an IPv4, IPv6, or local address; false if it appears to be a domain.
     */
    private fun isIpAddressOrLocal(host: String): Boolean {
        if (host.isBlank()) return false
        val authority = host
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
        if (authority.isEmpty()) return false

        if (authority.startsWith('[')) {
            val closingIndex = authority.indexOf(']')
            val ipv6Content = if (closingIndex > 1) {
                authority.substring(1, closingIndex)
            } else {
                authority.substring(1)
            }
            return isValidIpv6Address(ipv6Content)
        }

        if (authority.count { it == ':' } >= IPV6_MIN_COLON_COUNT) {
            return isValidIpv6Address(authority)
        }

        val hostWithoutPort = authority.substringBefore(':')
        if (hostWithoutPort.equals(LOCALHOST_HOST, ignoreCase = true)) return true
        return (
            hostWithoutPort.length > LOCAL_TLD_SUFFIX.length &&
                hostWithoutPort.endsWith(LOCAL_TLD_SUFFIX, ignoreCase = true)
            ) ||
            isValidIpv4Address(hostWithoutPort)
    }

    /**
     * Checks whether the given string is a valid IPv4 address.
     *
     * @param host The host segment without port or path.
     * @return True if all four octets are valid integers in `0..255`.
     */
    private fun isValidIpv4Address(host: String): Boolean {
        if (!IPV4_REGEX.matches(host)) return false
        val parts = host.split('.')
        return parts.all { part -> part.toIntOrNull()?.let { it in IPV4_OCTET_MIN..IPV4_OCTET_MAX } == true }
    }

    /**
     * Checks whether the given string is a plausible IPv6 address body (with optional `%zone` suffix).
     *
     * @param ipv6Body The IPv6 address string without surrounding square brackets.
     * @return True if the address body contains valid IPv6 hexadecimal/colon characters.
     */
    private fun isValidIpv6Address(ipv6Body: String): Boolean {
        if (ipv6Body.isEmpty()) return false
        val zoneSeparatorIndex = ipv6Body.indexOf('%')
        val addressPart = if (zoneSeparatorIndex >= 0) {
            val zoneId = ipv6Body.substring(zoneSeparatorIndex + 1)
            if (zoneId.isEmpty()) return false
            ipv6Body.substring(0, zoneSeparatorIndex)
        } else {
            ipv6Body
        }
        return addressPart.contains(':') &&
            !addressPart.contains(TRIPLE_COLON) &&
            addressPart.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    }

    /**
     * Validates that the full server URL has a supported scheme, a well-formed host and optional port,
     * and contains no embedded userinfo credentials, query parameters, fragments, or whitespace.
     *
     * @param url The full URL candidate.
     * @return True if the URL is safe and syntactically valid for Subsonic requests.
     */
    private fun isValidServerUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.any { it.isWhitespace() || Character.isSpaceChar(it) || it.isISOControl() }) return false

        val afterScheme = when {
            url.hasHttpsPrefix() -> url.substring(Constants.PROTOCOL_HTTPS.length)
            url.hasHttpPrefix() -> url.substring(Constants.PROTOCOL_HTTP.length)
            else -> return false
        }

        if (afterScheme.contains('?') || afterScheme.contains('#')) return false

        val authority = afterScheme.substringBefore('/')
        if (authority.isEmpty() || authority.contains('@')) return false

        return if (authority.startsWith('[')) {
            val closingIndex = authority.indexOf(']')
            if (closingIndex <= 1) return false
            val ipv6Body = authority.substring(1, closingIndex)
            if (!isValidIpv6Address(ipv6Body)) return false
            val remainder = authority.substring(closingIndex + 1)
            remainder.isEmpty() || (remainder.startsWith(':') && isValidPort(remainder.substring(1)))
        } else {
            val colonIndex = authority.indexOf(':')
            if (colonIndex == -1) {
                isValidHostLabel(authority)
            } else {
                if (authority.indexOf(':', colonIndex + 1) != -1) return false
                val hostPart = authority.substring(0, colonIndex)
                val portPart = authority.substring(colonIndex + 1)
                isValidHostLabel(hostPart) && isValidPort(portPart)
            }
        }
    }

    /**
     * Validates a hostname or IPv4 literal segment.
     *
     * @param host The host segment without port.
     * @return True if the host is syntactically valid.
     */
    private fun isValidHostLabel(host: String): Boolean {
        if (host.isEmpty() || host.startsWith('.') || host.endsWith('.')) return false
        if (host.contains(DOUBLE_DOT)) return false
        if (host.any { it == ':' || it == '\\' || it == '[' || it == ']' }) return false

        if (IPV4_REGEX.matches(host)) {
            return isValidIpv4Address(host)
        }
        val lastLabel = host.substringAfterLast('.')
        if (lastLabel.all { it.isDigit() }) return false

        return true
    }

    /**
     * Validates that a port string represents an integer within `1..65535`.
     *
     * @param portStr The port string following `:`.
     * @return True if valid, false otherwise.
     */
    private fun isValidPort(portStr: String): Boolean {
        if (portStr.isEmpty() || !portStr.all { it.isDigit() }) return false
        val port = portStr.toIntOrNull() ?: return false
        return port in MIN_PORT..MAX_PORT
    }

    /**
     * Checks if the given string starts with the HTTPS protocol prefix.
     *
     * @return True if it has the HTTPS prefix, false otherwise.
     */
    private fun String.hasHttpsPrefix(): Boolean = startsWith(Constants.PROTOCOL_HTTPS, ignoreCase = true)

    /**
     * Checks if the given string starts with the HTTP protocol prefix.
     *
     * @return True if it has the HTTP prefix, false otherwise.
     */
    private fun String.hasHttpPrefix(): Boolean = startsWith(Constants.PROTOCOL_HTTP, ignoreCase = true)

    /**
     * Cancels any currently running connection test coroutine.
     */
    private fun cancelActiveTest() {
        testConnectionJob?.cancel()
        testConnectionJob = null
    }

    /**
     * Initiates a connection test to the current full URL.
     *
     * Validates the URL format before launching a coroutine to ping the server.
     * Updates the UI state based on the result.
     */
    fun testConnection() {
        val state = _uiState.value
        if (state.status is ConnectionStatus.Testing) return

        val currentUrl = state.fullUrl
        if (state.serverHost.isBlank() || !isValidServerUrl(currentUrl)) {
            _uiState.update { it.copy(status = ConnectionStatus.Error(R.string.status_error_invalid_url)) }
            return
        }

        _uiState.update { it.copy(status = ConnectionStatus.Testing) }

        testConnectionJob = viewModelScope.launch {
            val pingResult = try {
                withContext(Dispatchers.IO) {
                    createSubsonicClient(currentUrl).ping()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Connection test failed (${e::class.java.simpleName})")
                updateStatusIfCurrent(currentUrl, ConnectionStatus.Error(R.string.status_error_connection))
                return@launch
            }

            when (pingResult) {
                is SubsonicResult.Success -> {
                    val sanitizedServerVersion = pingResult.data.serverVersion.sanitizeForUi("")
                    val sanitizedApiVersion = pingResult.data.apiVersion.sanitizeForUi("")
                    val version = when {
                        sanitizedServerVersion.isNotBlank() -> UiText.DynamicString(sanitizedServerVersion)
                        sanitizedApiVersion.isNotBlank() -> UiText.DynamicString(sanitizedApiVersion)
                        else -> UiText.StringResource(R.string.status_unknown_version)
                    }
                    updateStatusIfCurrent(currentUrl, ConnectionStatus.Success(version))
                }

                is SubsonicResult.Failure -> {
                    Log.w(TAG, "Connection test failed with Subsonic error code ${pingResult.error.code}")
                    updateStatusIfCurrent(currentUrl, ConnectionStatus.Error(R.string.status_error_connection))
                }
            }
        }
    }

    /**
     * Updates connection status only if the active input still matches [testedUrl] and a test is active.
     *
     * @param testedUrl The URL that was tested.
     * @param newStatus The resulting [ConnectionStatus].
     */
    private fun updateStatusIfCurrent(testedUrl: String, newStatus: ConnectionStatus) {
        _uiState.update { current ->
            if (current.fullUrl == testedUrl && current.status is ConnectionStatus.Testing) {
                current.copy(status = newStatus)
            } else {
                current
            }
        }
    }

    /**
     * Clears the current host input and cancels any active connection test.
     */
    fun clearServerHost() {
        protocolManuallySelected = false
        cancelActiveTest()
        _uiState.update { it.copy(serverHost = "", status = ConnectionStatus.Idle) }
    }

    companion object {
        private const val TAG = "ServerConfigViewModel"
        private const val LOCALHOST_HOST = "localhost"
        private const val LOCAL_TLD_SUFFIX = ".local"
        private const val DOUBLE_DOT = ".."
        private const val TRIPLE_COLON = ":::"
        private const val IPV6_MIN_COLON_COUNT = 2
        private const val IPV4_OCTET_MIN = 0
        private const val IPV4_OCTET_MAX = 255
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535
        private val IPV4_REGEX = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")

        /** Factory to instantiate [ServerConfigViewModel] with dependencies from the [AppContainer]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                ServerConfigViewModel(
                    createSubsonicClient = { baseUrl -> appContainer.createSubsonicClient(baseUrl) }
                )
            }
        }
    }
}
