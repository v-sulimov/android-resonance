package com.vsulimov.resonance.ui.screens.serverconfig

import androidx.compose.runtime.Immutable
import com.vsulimov.resonance.core.Constants

/**
 * State representing the Server Configuration Screen.
 *
 * @property urlProtocol The currently selected URL protocol (e.g., http://, https://).
 * @property serverHost The server hostname or IP address entered by the user.
 * @property status The current connection testing status.
 */
@Immutable
data class ServerConfigUiState(
    val urlProtocol: String = Constants.PROTOCOL_HTTPS,
    val serverHost: String = "",
    val status: ConnectionStatus = ConnectionStatus.Idle
) {
    /**
     * Full normalized server URL constructed from [urlProtocol] and trimmed [serverHost].
     */
    val fullUrl: String
        get() = "$urlProtocol${serverHost.trimEnd('/')}"

    /**
     * Indicates whether the user can trigger a connection test.
     */
    fun canTestConnection(): Boolean = status !is ConnectionStatus.Testing && serverHost.isNotBlank()

    /**
     * Indicates whether a connection test has completed successfully.
     */
    fun isConnectionSuccessful(): Boolean = status is ConnectionStatus.Success
}
