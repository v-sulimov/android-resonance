package com.vsulimov.resonance.ui.screens.auth

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.libsubsonic.data.result.error.SubsonicError
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.data.credentials.CredentialsRepository
import com.vsulimov.resonance.data.credentials.SubsonicCredentials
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
 * Represents the current status of the authentication process.
 */
@Immutable
sealed class AuthStatus {
    /** Status when the user is inputting credentials and no action is in progress. */
    data object Idle : AuthStatus()

    /** Status when authentication network request is actively in progress. */
    data object Authenticating : AuthStatus()

    /** Status when authentication has completed successfully. */
    data object Success : AuthStatus()

    /**
     * Status when authentication has failed.
     *
     * @property messageResId The string resource ID containing the localized error message.
     */
    data class Error(@param:StringRes val messageResId: Int) : AuthStatus()
}

/**
 * ViewModel responsible for managing the state and logic of the Authentication screen.
 *
 * @param savedStateHandle Navigation state handle containing the target server URL argument.
 * @property credentialsRepository Repository used to persist validated credentials securely.
 * @property createSubsonicClient A factory function to instantiate a [SubsonicClient].
 */
class AuthViewModel(
    savedStateHandle: SavedStateHandle,
    private val credentialsRepository: CredentialsRepository,
    private val createSubsonicClient: (String) -> SubsonicClient
) : ViewModel() {

    /** The server URL decoded from the navigation arguments. */
    val serverUrl: String = requireNotNull(savedStateHandle.get<String>(ARG_SERVER_URL)) {
        "serverUrl navigation argument is missing"
    }.trim()

    init {
        require(serverUrl.isNotBlank()) { "serverUrl navigation argument must not be blank" }
    }

    private val _uiState = MutableStateFlow(AuthUiState())

    /** The current state of the Auth screen. */
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var loginJob: Job? = null

    /**
     * Updates the username state and resets any previous error status when changed.
     *
     * @param newUsername The new username input value.
     */
    fun onUsernameChanged(newUsername: String) {
        val current = _uiState.value
        if (current.status is AuthStatus.Success || newUsername == current.username) return
        if (current.status is AuthStatus.Authenticating) {
            loginJob?.cancel()
            loginJob = null
        }
        _uiState.update { it.copy(username = newUsername, status = AuthStatus.Idle) }
    }

    /**
     * Updates the password state and resets any previous error status when changed.
     *
     * @param newPassword The new password input value.
     */
    fun onPasswordChanged(newPassword: String) {
        val current = _uiState.value
        if (current.status is AuthStatus.Success || newPassword == current.password) return
        if (current.status is AuthStatus.Authenticating) {
            loginJob?.cancel()
            loginJob = null
        }
        _uiState.update { it.copy(password = newPassword, status = AuthStatus.Idle) }
    }

    /** Toggles the visibility state of the password field. */
    fun togglePasswordVisibility() {
        _uiState.update { it.copy(isPasswordVisible = !it.isPasswordVisible) }
    }

    /**
     * Initiates the login process using the provided credentials.
     *
     * Validates that the fields are not empty, configures the [SubsonicClient],
     * and performs a test ping. If successful, saves the credentials securely.
     */
    fun login() {
        val state = _uiState.value
        if (state.status is AuthStatus.Authenticating || state.status is AuthStatus.Success) return

        val currentUsername = state.username.trim()
        val currentPassword = state.password

        if (currentUsername.isEmpty() || currentPassword.isEmpty()) {
            _uiState.update { it.copy(status = AuthStatus.Error(R.string.status_error_empty_fields)) }
            return
        }

        _uiState.update { it.copy(status = AuthStatus.Authenticating) }

        loginJob = viewModelScope.launch {
            val pingResult = try {
                withContext(Dispatchers.IO) {
                    val client = createSubsonicClient(serverUrl)
                    client.setCredentials(currentUsername, currentPassword)
                    client.ping(useDummyAuthIfMissing = false)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Authentication request failed (${e::class.java.simpleName})")
                _uiState.update { it.copy(status = AuthStatus.Error(R.string.status_error_connection)) }
                return@launch
            }

            when (pingResult) {
                is SubsonicResult.Success -> {
                    val credentials = SubsonicCredentials(
                        serverUrl = serverUrl,
                        username = currentUsername,
                        passwordPlain = currentPassword
                    )
                    try {
                        credentialsRepository.saveCredentials(credentials)
                        _uiState.update { it.copy(status = AuthStatus.Success) }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Failed to save credentials (${e::class.java.simpleName})")
                        _uiState.update {
                            it.copy(status = AuthStatus.Error(R.string.status_error_save_credentials))
                        }
                    }
                }

                is SubsonicResult.Failure -> {
                    Log.w(TAG, "Authentication failed with Subsonic error code ${pingResult.error.code}")
                    val errorResId = if (pingResult.error.isAuthenticationFailure()) {
                        R.string.status_error_auth_failed
                    } else {
                        R.string.status_error_connection
                    }
                    _uiState.update { it.copy(status = AuthStatus.Error(errorResId)) }
                }
            }
        }
    }

    /**
     * Determines whether this [SubsonicError] represents a known authentication failure.
     *
     * @return True if the error is due to wrong, unsupported, or unauthorized credentials.
     */
    private fun SubsonicError.isAuthenticationFailure(): Boolean = code == SubsonicErrorCode.WRONG_CREDENTIALS ||
        code == SubsonicErrorCode.WRONG_CREDENTIALS_LEGACY ||
        code == SubsonicErrorCode.TOKEN_AUTH_NOT_SUPPORTED ||
        code == SubsonicErrorCode.NOT_AUTHORIZED

    companion object {
        private const val TAG = "AuthViewModel"
        private const val ARG_SERVER_URL = "serverUrl"

        /** Factory to instantiate [AuthViewModel] with dependencies from the [AppContainer]. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val savedStateHandle = createSavedStateHandle()
                val appContainer = this.appContainer
                AuthViewModel(
                    savedStateHandle = savedStateHandle,
                    credentialsRepository = appContainer.credentialsRepository,
                    createSubsonicClient = { baseUrl -> appContainer.createSubsonicClient(baseUrl) }
                )
            }
        }
    }
}
