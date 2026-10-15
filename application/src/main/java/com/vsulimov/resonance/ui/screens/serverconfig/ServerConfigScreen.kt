package com.vsulimov.resonance.ui.screens.serverconfig

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.ResonanceTheme

/** Width of the stroke for the testing progress indicator. */
private val PROGRESS_INDICATOR_STROKE_WIDTH = 2.dp

/** Maximum number of lines for the primary action button label before ellipsis. */
private const val BUTTON_TEXT_MAX_LINES = 2

/**
 * Server Configuration screen for entering server host address and testing Subsonic API connection.
 *
 * @param onContinue Callback triggered when connection test passes and user proceeds to authentication.
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel managing server host input validation and connection testing state.
 */
@Composable
fun ServerConfigScreen(
    onContinue: (serverUrl: String) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerConfigViewModel = viewModel(factory = ServerConfigViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    ServerConfigContent(
        uiState = uiState,
        onProtocolChanged = viewModel::onProtocolChanged,
        onServerHostChanged = viewModel::onServerHostChanged,
        onClearServerHost = viewModel::clearServerHost,
        onTestConnection = viewModel::testConnection,
        onContinue = onContinue,
        onBackClick = onBackClick,
        modifier = modifier
    )
}

/**
 * Stateless content layout for the Server Configuration screen.
 *
 * @param uiState Current [ServerConfigUiState] rendered by the screen.
 * @param onProtocolChanged Callback invoked when the user chooses a URL protocol scheme.
 * @param onServerHostChanged Callback invoked when the server host input text changes.
 * @param onClearServerHost Callback invoked when the clear button is tapped.
 * @param onTestConnection Callback invoked to test the Subsonic server connection.
 * @param onContinue Callback invoked with the normalized URL once the connection test succeeds.
 * @param onBackClick Callback invoked when the user navigates back.
 * @param modifier The modifier to be applied to the root layout.
 */
@Composable
fun ServerConfigContent(
    uiState: ServerConfigUiState,
    onProtocolChanged: (String) -> Unit,
    onServerHostChanged: (String) -> Unit,
    onClearServerHost: () -> Unit,
    onTestConnection: () -> Unit,
    onContinue: (serverUrl: String) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    var protocolDropdownExpanded by remember { mutableStateOf(value = false) }
    var lastVisibleStatus by remember { mutableStateOf<ConnectionStatus?>(value = null) }

    LaunchedEffect(uiState.status) {
        if (uiState.status !is ConnectionStatus.Idle) {
            lastVisibleStatus = uiState.status
        }
        if (uiState.status is ConnectionStatus.Success) {
            focusManager.clearFocus()
        }
    }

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

                Icon(
                    imageVector = Icons.Default.Link,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconExtraLarge),
                    tint = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(Dimens.paddingMedium))

                Text(
                    text = stringResource(R.string.server_config_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                Text(
                    text = stringResource(R.string.server_config_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(Dimens.paddingExtraLarge))

                OutlinedTextField(
                    value = uiState.serverHost,
                    onValueChange = onServerHostChanged,
                    label = {
                        Text(
                            text = stringResource(R.string.server_url_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.server_url_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    maxLines = 1,
                    leadingIcon = {
                        Box {
                            Row(
                                modifier = Modifier
                                    .heightIn(min = Dimens.iconExtraLarge)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(role = Role.DropdownList) {
                                        protocolDropdownExpanded = true
                                    }
                                    .padding(
                                        start = Dimens.paddingMedium,
                                        end = Dimens.paddingSmall
                                    ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = uiState.urlProtocol,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = stringResource(R.string.cd_protocol_dropdown),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = protocolDropdownExpanded,
                                onDismissRequest = { protocolDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.server_config_protocol_https)) },
                                    onClick = {
                                        onProtocolChanged(Constants.PROTOCOL_HTTPS)
                                        protocolDropdownExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.server_config_protocol_http)) },
                                    onClick = {
                                        onProtocolChanged(Constants.PROTOCOL_HTTP)
                                        protocolDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (uiState.canTestConnection()) {
                                focusManager.clearFocus()
                                onTestConnection()
                            }
                        }
                    ),
                    trailingIcon = {
                        if (uiState.serverHost.isNotEmpty()) {
                            IconButton(onClick = onClearServerHost) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = stringResource(R.string.cd_clear_text),
                                    modifier = Modifier.size(Dimens.iconSmall)
                                )
                            }
                        }
                    },
                    isError = uiState.status is ConnectionStatus.Error
                )

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))

                AnimatedVisibility(
                    visible = uiState.status !is ConnectionStatus.Idle,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    val displayedStatus = if (uiState.status !is ConnectionStatus.Idle) {
                        uiState.status
                    } else {
                        lastVisibleStatus
                    }
                    displayedStatus?.let { status ->
                        StatusCard(status = status)
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.paddingLarge))
            }

            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            Button(
                onClick = {
                    if (uiState.isConnectionSuccessful()) {
                        onContinue(uiState.fullUrl)
                    } else {
                        focusManager.clearFocus()
                        onTestConnection()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.paddingLarge)
                    .heightIn(min = Dimens.buttonHeight),
                enabled = uiState.canTestConnection()
            ) {
                if (uiState.status is ConnectionStatus.Testing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(Dimens.iconMedium),
                        strokeWidth = PROGRESS_INDICATOR_STROKE_WIDTH,
                        color = LocalContentColor.current
                    )
                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                }

                val buttonText = if (uiState.isConnectionSuccessful()) {
                    stringResource(R.string.btn_continue)
                } else {
                    stringResource(R.string.btn_test_connection)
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
 * Status feedback banner displaying connection state, error messages, or server version on success.
 *
 * @param status Current connection status.
 * @param modifier The modifier to be applied to the banner container.
 */
@Composable
private fun StatusCard(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val backgroundColor = when (status) {
        is ConnectionStatus.Success -> MaterialTheme.colorScheme.primaryContainer
        is ConnectionStatus.Error -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    val contentColor = when (status) {
        is ConnectionStatus.Success -> MaterialTheme.colorScheme.onPrimaryContainer
        is ConnectionStatus.Error -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(backgroundColor)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(Dimens.paddingMedium)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (status) {
                is ConnectionStatus.Success -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = contentColor
                    )
                }

                is ConnectionStatus.Error -> {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = contentColor
                    )
                }

                else -> {}
            }

            if (status !is ConnectionStatus.Testing) {
                Spacer(modifier = Modifier.width(Dimens.paddingSmall))
            }

            val text = when (status) {
                is ConnectionStatus.Testing -> stringResource(R.string.status_testing)
                is ConnectionStatus.Success -> stringResource(R.string.status_success, status.serverVersion.asString())
                is ConnectionStatus.Error -> stringResource(status.messageResId)
                ConnectionStatus.Idle -> ""
            }

            Text(
                text = text,
                color = contentColor,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/**
 * Preview for [ServerConfigContent].
 */
@Preview(showBackground = true)
@Composable
private fun ServerConfigScreenPreview() {
    ResonanceTheme {
        ServerConfigContent(
            uiState = ServerConfigUiState(
                serverHost = "music.example.com",
                status = ConnectionStatus.Success(UiText.DynamicString("1.16.1"))
            ),
            onProtocolChanged = {},
            onServerHostChanged = {},
            onClearServerHost = {},
            onTestConnection = {},
            onContinue = {},
            onBackClick = {}
        )
    }
}
