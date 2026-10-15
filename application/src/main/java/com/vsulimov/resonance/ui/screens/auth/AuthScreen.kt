package com.vsulimov.resonance.ui.screens.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.ResonanceTheme
import kotlinx.coroutines.flow.first

/** Width of the stroke for the authenticating progress indicator. */
private val PROGRESS_INDICATOR_STROKE_WIDTH = 2.dp

/** Maximum number of lines for the primary action button label before ellipsis. */
private const val BUTTON_TEXT_MAX_LINES = 2

/**
 * Authentication Screen allowing the user to enter their credentials for the Subsonic server.
 *
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param onAuthSuccess Callback triggered when authentication finishes successfully.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel managing authentication input and logic.
 */
@Composable
fun AuthScreen(
    onBackClick: () -> Unit,
    onAuthSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = viewModel(factory = AuthViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnAuthSuccess by rememberUpdatedState(onAuthSuccess)

    LaunchedEffect(uiState.status, lifecycleOwner) {
        if (uiState.status is AuthStatus.Success) {
            lifecycleOwner.lifecycle.currentStateFlow.first { state ->
                state.isAtLeast(Lifecycle.State.RESUMED)
            }
            currentOnAuthSuccess()
        }
    }

    AuthContent(
        serverUrl = viewModel.serverUrl,
        uiState = uiState,
        onUsernameChanged = viewModel::onUsernameChanged,
        onPasswordChanged = viewModel::onPasswordChanged,
        onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
        onSignInClick = viewModel::login,
        onBackClick = onBackClick,
        modifier = modifier
    )
}

/**
 * Stateless content layout for the Authentication screen.
 *
 * @param serverUrl Normalized Subsonic server URL displayed as target context.
 * @param uiState Current [AuthUiState] rendered by the screen.
 * @param onUsernameChanged Callback invoked when the username input text changes.
 * @param onPasswordChanged Callback invoked when the password input text changes.
 * @param onTogglePasswordVisibility Callback invoked to toggle password visibility.
 * @param onSignInClick Callback invoked to start authentication.
 * @param onBackClick Callback invoked when the user navigates back.
 * @param modifier The modifier to be applied to the root layout.
 */
@Composable
fun AuthContent(
    serverUrl: String,
    uiState: AuthUiState,
    onUsernameChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onSignInClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    var lastErrorStatus by remember { mutableStateOf<AuthStatus.Error?>(value = null) }

    LaunchedEffect(uiState.status) {
        val status = uiState.status
        if (status is AuthStatus.Error) {
            lastErrorStatus = status
        } else if (status is AuthStatus.Success) {
            focusManager.clearFocus()
        }
    }

    val inputsEnabled = uiState.status !is AuthStatus.Success

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                windowInsets = WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                ),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                    )
                )
                .padding(horizontal = Dimens.paddingLarge)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(Dimens.paddingLarge))

                Text(
                    text = stringResource(R.string.auth_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = stringResource(R.string.auth_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Text(
                        text = serverUrl,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = Dimens.paddingMedium,
                            vertical = Dimens.paddingSmall
                        )
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.paddingExtraLarge))

                OutlinedTextField(
                    value = uiState.username,
                    onValueChange = onUsernameChanged,
                    enabled = inputsEnabled,
                    label = {
                        Text(
                            text = stringResource(R.string.auth_username_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next
                    ),
                    isError = uiState.status is AuthStatus.Error
                )

                Spacer(modifier = Modifier.height(Dimens.paddingMedium))

                val passwordState = remember { TextFieldState(initialText = uiState.password) }
                LaunchedEffect(passwordState) {
                    snapshotFlow { passwordState.text.toString() }.collect { password ->
                        onPasswordChanged(password)
                    }
                }

                OutlinedSecureTextField(
                    state = passwordState,
                    enabled = inputsEnabled,
                    textObfuscationMode = if (uiState.isPasswordVisible) {
                        TextObfuscationMode.Visible
                    } else {
                        TextObfuscationMode.Hidden
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.auth_password_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    onKeyboardAction = {
                        if (uiState.canSubmit()) {
                            focusManager.clearFocus()
                            onSignInClick()
                        }
                    },
                    trailingIcon = {
                        val image = if (uiState.isPasswordVisible) {
                            Icons.Default.Visibility
                        } else {
                            Icons.Default.VisibilityOff
                        }
                        val description = if (uiState.isPasswordVisible) {
                            stringResource(R.string.cd_hide_password)
                        } else {
                            stringResource(R.string.cd_show_password)
                        }

                        IconButton(onClick = onTogglePasswordVisibility) {
                            Icon(imageVector = image, contentDescription = description)
                        }
                    },
                    isError = uiState.status is AuthStatus.Error
                )

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))

                AnimatedVisibility(
                    visible = uiState.status is AuthStatus.Error,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    val displayedError = (uiState.status as? AuthStatus.Error) ?: lastErrorStatus
                    displayedError?.let { error ->
                        StatusCard(status = error)
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Button(
                onClick = {
                    if (uiState.canSubmit()) {
                        focusManager.clearFocus()
                        onSignInClick()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.paddingLarge)
                    .heightIn(min = Dimens.buttonHeight),
                enabled = uiState.canSubmit()
            ) {
                if (uiState.isAuthenticating()) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(Dimens.iconMedium),
                        strokeWidth = PROGRESS_INDICATOR_STROKE_WIDTH,
                        color = LocalContentColor.current
                    )
                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                }

                val buttonText = if (uiState.isAuthenticating()) {
                    stringResource(R.string.status_authenticating)
                } else {
                    stringResource(R.string.btn_sign_in)
                }

                Text(
                    text = buttonText,
                    textAlign = TextAlign.Center,
                    maxLines = BUTTON_TEXT_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Status feedback banner displaying error messages during authentication.
 *
 * @param status Current authentication status.
 * @param modifier The modifier to be applied to the banner container.
 */
@Composable
private fun StatusCard(status: AuthStatus.Error, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.errorContainer)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(Dimens.paddingMedium)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer
            )

            Spacer(modifier = Modifier.width(Dimens.paddingSmall))

            Text(
                text = stringResource(status.messageResId),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/**
 * Preview for [AuthContent].
 */
@Preview(showBackground = true)
@Composable
private fun AuthScreenPreview() {
    ResonanceTheme {
        AuthContent(
            serverUrl = "https://music.example.com",
            uiState = AuthUiState(
                username = "alex",
                status = AuthStatus.Error(R.string.status_error_auth_failed)
            ),
            onUsernameChanged = {},
            onPasswordChanged = {},
            onTogglePasswordVisibility = {},
            onSignInClick = {},
            onBackClick = {}
        )
    }
}
