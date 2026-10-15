package com.vsulimov.resonance.ui.screens.auth

import androidx.compose.runtime.Immutable

/**
 * State representing the Authentication Screen.
 *
 * @property username The username entered by the user.
 * @property password The password entered by the user.
 * @property isPasswordVisible Whether the password field content is shown in plain text.
 * @property status The current authentication status.
 */
@Immutable
data class AuthUiState(
    val username: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val status: AuthStatus = AuthStatus.Idle
) {
    /**
     * Indicates whether the user can trigger the sign in action.
     *
     * @return True if form is valid and not currently authenticating or already authenticated.
     */
    fun canSubmit(): Boolean = status !is AuthStatus.Authenticating &&
        status !is AuthStatus.Success &&
        username.isNotBlank() &&
        password.isNotEmpty()

    /**
     * Indicates whether the authentication process is currently in progress.
     *
     * @return True if currently authenticating.
     */
    fun isAuthenticating(): Boolean = status is AuthStatus.Authenticating

    /**
     * Returns a redacted string representation without exposing [password].
     */
    override fun toString(): String =
        "AuthUiState(username=$username, password=***, isPasswordVisible=$isPasswordVisible, status=$status)"
}
