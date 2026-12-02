package com.vsulimov.resonance.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.FileUtils
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.core.utils.sanitizeSensitiveData
import com.vsulimov.resonance.data.settings.AppAccentColor
import com.vsulimov.resonance.data.settings.AppThemeMode
import com.vsulimov.resonance.data.settings.AudioCacheSize
import com.vsulimov.resonance.ui.components.ActionLoadingDialog
import com.vsulimov.resonance.ui.components.ConfigureBottomSheetSystemBars
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens
import com.vsulimov.resonance.ui.theme.darkColorScheme
import com.vsulimov.resonance.ui.theme.lightColorScheme

/** Diameter of accent color preview circles in settings rows and picker sheet. */
private val SWATCH_SIZE = 36.dp

/** Outline thickness around accent color swatches for surface separation. */
private val SWATCH_BORDER_WIDTH = 1.dp

/** Minimum height of modal bottom sheet header rows. */
private val SHEET_HEADER_MIN_HEIGHT = 48.dp

/** Minimum height of modal bottom sheet option rows to meet Material 3 touch target guidelines. */
private val SHEET_OPTION_MIN_HEIGHT = 48.dp

/** Minimum container width required before rendering accent options in two columns. */
private val ACCENT_TWO_COLUMN_MIN_WIDTH = 360.dp

/** Number of columns in the standard accent color picker grid. */
private const val ACCENT_GRID_COLUMNS = 2

/** Font scale threshold above which accent options stack into a single column for readability. */
private const val ACCENT_SINGLE_COLUMN_FONT_SCALE = 1.5f

/** Alpha applied to disabled settings rows and swatches. */
private const val DISABLED_CONTENT_ALPHA = 0.38f

/** Alpha applied to supporting text in destructive sign-out row. */
private const val ERROR_SUPPORTING_ALPHA = 0.8f

/** Maximum lines for settings list item titles. */
private const val TITLE_MAX_LINES = 2

/** Maximum lines for settings list item supporting descriptions. */
private const val SUPPORTING_TEXT_MAX_LINES = 3

/** Maximum lines for displaying the connected Subsonic server URL. */
private const val ACCOUNT_SERVER_MAX_LINES = 2

/** Maximum lines for option labels inside modal bottom sheets. */
private const val SHEET_OPTION_MAX_LINES = 2

/**
 * Stateful entry composable for the Settings & Profile Screen.
 *
 * @param innerPadding Padding values provided by root Scaffold.
 * @param onBackClick Callback triggered when back navigation button is tapped.
 * @param onLoggedOut Callback triggered upon confirmed user logout to reset app router.
 * @param modifier The modifier to be applied to the layout.
 * @param onDownloadsClick Callback triggered to navigate to the Downloads overview screen.
 * @param onManageDownloadsClick Callback triggered to navigate to the Manage Downloads sub-screen.
 * @param onServerScanClick Callback triggered to navigate to the Server Library Scan screen.
 * @param viewModel ViewModel holding and managing screen state.
 */
@Composable
fun SettingsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onLoggedOut: () -> Unit,
    modifier: Modifier = Modifier,
    onDownloadsClick: () -> Unit = {},
    onManageDownloadsClick: () -> Unit = {},
    onServerScanClick: () -> Unit = {},
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    SettingsContent(
        uiState = uiState,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onToggleThemeBottomSheet = viewModel::openThemeBottomSheet,
        onDynamicColorToggle = viewModel::onDynamicColorToggled,
        onToggleAccentColorBottomSheet = viewModel::openAccentColorBottomSheet,
        onScrobblingToggle = viewModel::onScrobblingToggled,
        onToggleAudioCacheBottomSheet = viewModel::openAudioCacheBottomSheet,
        onClearCacheClick = viewModel::onClearCacheClick,
        onClearAudioCacheClick = viewModel::onClearAudioCacheClick,
        onDownloadLibraryClick = viewModel::openDownloadLibraryDialog,
        onDownloadsClick = onDownloadsClick,
        onManageDownloadsClick = onManageDownloadsClick,
        onServerScanClick = onServerScanClick,
        onTurnOffOfflineMode = viewModel::turnOffOfflineMode,
        onSignOutClick = viewModel::onSignOutClick,
        modifier = modifier
    )

    if (!uiState.isSigningOut) {
        if (uiState.isDownloadLibraryDialogOpen && !uiState.isOfflineMode) {
            DownloadLibraryConfirmDialog(
                isConfirmEnabled = !uiState.hasActiveDownloads && !uiState.isBuildingQueue,
                onConfirm = viewModel::confirmDownloadEntireLibrary,
                onDismiss = viewModel::dismissDownloadLibraryDialog
            )
        }

        if (uiState.isThemeBottomSheetOpen) {
            ThemeBottomSheet(
                selectedThemeMode = uiState.themeMode,
                onThemeModeSelect = viewModel::onThemeModeChanged,
                onDismissRequest = viewModel::dismissThemeBottomSheet
            )
        }

        if (uiState.isAccentColorBottomSheetOpen) {
            AccentColorBottomSheet(
                selectedAccentColor = uiState.accentColor,
                isDarkTheme = isAppDarkTheme(uiState.themeMode),
                onAccentColorSelect = viewModel::onAccentColorChanged,
                onDismissRequest = viewModel::dismissAccentColorBottomSheet
            )
        }

        if (uiState.isAudioCacheBottomSheetOpen) {
            AudioCacheBottomSheet(
                selectedSize = uiState.audioCacheSize,
                onSizeSelect = viewModel::onAudioCacheSizeChanged,
                onDismissRequest = viewModel::dismissAudioCacheBottomSheet
            )
        }

        if (uiState.isSignOutDialogVisible) {
            SignOutConfirmDialog(
                onConfirm = { viewModel.onConfirmSignOut(onLoggedOut) },
                onDismiss = viewModel::onDismissSignOutDialog
            )
        }
    } else {
        ActionLoadingDialog(
            message = stringResource(R.string.settings_signing_out_loading)
        )
    }
}

/**
 * Stateless content composable for Material 3 grouped Settings list items and controls.
 *
 * @param uiState Current UI state containing preferences and user info.
 * @param innerPadding Padding values provided by root Scaffold.
 * @param onBackClick Callback triggered on back arrow click.
 * @param onToggleThemeBottomSheet Callback triggered to open theme selection sheet.
 * @param onDynamicColorToggle Callback triggered when Material You toggle is switched.
 * @param onToggleAccentColorBottomSheet Callback triggered to open accent color sheet.
 * @param onScrobblingToggle Callback triggered when the Subsonic scrobbling switch is toggled.
 * @param onToggleAudioCacheBottomSheet Callback triggered to open audio cache selection sheet.
 * @param onClearCacheClick Callback triggered on clearing cover art cache.
 * @param onClearAudioCacheClick Callback triggered on clearing audio cache.
 * @param onDownloadLibraryClick Callback triggered on tapping download entire library.
 * @param onDownloadsClick Callback triggered on tapping downloads overview.
 * @param onManageDownloadsClick Callback triggered on tapping manage downloads.
 * @param onServerScanClick Callback triggered on tapping server library scan.
 * @param onTurnOffOfflineMode Callback triggered when the user disables offline mode from the top bar.
 * @param onSignOutClick Callback triggered on tapping sign out button.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun SettingsContent(
    uiState: SettingsUiState,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onToggleThemeBottomSheet: () -> Unit,
    onDynamicColorToggle: (Boolean) -> Unit,
    onToggleAccentColorBottomSheet: () -> Unit,
    onScrobblingToggle: (Boolean) -> Unit,
    onToggleAudioCacheBottomSheet: () -> Unit,
    onClearCacheClick: () -> Unit,
    onClearAudioCacheClick: () -> Unit,
    onDownloadLibraryClick: () -> Unit,
    onDownloadsClick: () -> Unit,
    onManageDownloadsClick: () -> Unit,
    onServerScanClick: () -> Unit,
    onTurnOffOfflineMode: () -> Unit,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val horizontalSystemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val horizontalInsetsPadding = horizontalSystemInsets.asPaddingValues()
    val leftInset = horizontalInsetsPadding.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = horizontalInsetsPadding.calculateRightPadding(LayoutDirection.Ltr)
    val isAccentActive = !uiState.isDynamicColorEnabled || !uiState.isDynamicColorSupported
    val isInteractive = !uiState.isSigningOut
    val isDarkTheme = isAppDarkTheme(uiState.themeMode)
    val activeAccentScheme = if (isDarkTheme) {
        uiState.accentColor.darkColorScheme
    } else {
        uiState.accentColor.lightColorScheme
    }

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.isOfflineMode, uiState.isSigningOut) {
        if (!uiState.isOfflineMode || uiState.isSigningOut) {
            showTurnOffOfflineDialog = false
        }
    }

    val accountPlaceholder = stringResource(R.string.settings_account_placeholder)
    val displayUsername = remember(uiState.username, accountPlaceholder) {
        uiState.username.sanitizeForUi(accountPlaceholder)
    }
    val displayServerUrl = remember(uiState.serverUrl, accountPlaceholder) {
        uiState.serverUrl.sanitizeSensitiveData().sanitizeForUi(accountPlaceholder)
    }
    val formattedAudioCacheSize = remember(uiState.audioCacheSizeBytes) {
        FileUtils.formatFileSize(uiState.audioCacheSizeBytes)
    }.asString()
    val formattedImageCacheSize = remember(uiState.cacheSizeBytes) {
        FileUtils.formatFileSize(uiState.cacheSizeBytes)
    }.asString()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBackClick,
                        enabled = isInteractive
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    if (uiState.isOfflineMode) {
                        IconButton(
                            onClick = { showTurnOffOfflineDialog = true },
                            enabled = isInteractive
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = stringResource(R.string.cd_offline_indicator),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                windowInsets = horizontalSystemInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    top = contentPadding.calculateTopPadding() + Dimens.paddingSmall,
                    bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge,
                    start = leftInset,
                    end = rightInset
                )
        ) {
            ListItem(
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_account_server_prefix, displayServerUrl),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = ACCOUNT_SERVER_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconLarge),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_account_user_prefix, displayUsername),
                    fontWeight = FontWeight.Bold,
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))

            SectionHeader(title = stringResource(R.string.settings_section_appearance))

            ListItem(
                onClick = onToggleThemeBottomSheet,
                enabled = isInteractive,
                supportingContent = {
                    Text(
                        text = stringResource(uiState.themeMode.titleResId),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.Palette,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_theme_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val isDynamicChecked = uiState.isDynamicColorEnabled && uiState.isDynamicColorSupported
            val isDynamicEnabled = uiState.isDynamicColorSupported && isInteractive

            ListItem(
                modifier = Modifier.toggleable(
                    value = isDynamicChecked,
                    enabled = isDynamicEnabled,
                    role = Role.Switch,
                    onValueChange = onDynamicColorToggle
                ),
                supportingContent = {
                    Text(
                        text = stringResource(
                            if (uiState.isDynamicColorSupported) {
                                R.string.settings_dynamic_color_desc
                            } else {
                                R.string.settings_dynamic_color_unsupported_desc
                            }
                        ),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.ColorLens,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    Switch(
                        checked = isDynamicChecked,
                        onCheckedChange = null,
                        enabled = isDynamicEnabled
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_dynamic_color_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isAccentActive) {
                ListItem(
                    onClick = onToggleAccentColorBottomSheet,
                    enabled = isInteractive,
                    supportingContent = {
                        Text(
                            text = stringResource(uiState.accentColor.titleResId),
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Box(
                            modifier = Modifier
                                .size(Dimens.iconMedium)
                                .clip(CircleShape)
                                .background(activeAccentScheme.primary)
                                .border(
                                    width = SWATCH_BORDER_WIDTH,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.settings_accent_color_title),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                ListItem(
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.settings_accent_color_disabled_desc),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DISABLED_CONTENT_ALPHA),
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Box(
                            modifier = Modifier
                                .size(Dimens.iconMedium)
                                .clip(CircleShape)
                                .background(activeAccentScheme.primary.copy(alpha = DISABLED_CONTENT_ALPHA))
                                .border(
                                    width = SWATCH_BORDER_WIDTH,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(
                                        alpha = DISABLED_CONTENT_ALPHA
                                    ),
                                    shape = CircleShape
                                )
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.settings_accent_color_title),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_CONTENT_ALPHA),
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))

            SectionHeader(title = stringResource(R.string.settings_section_server))

            ListItem(
                modifier = Modifier.toggleable(
                    value = uiState.isScrobblingEnabled,
                    enabled = isInteractive,
                    role = Role.Switch,
                    onValueChange = onScrobblingToggle
                ),
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_scrobbling_desc),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    Switch(
                        checked = uiState.isScrobblingEnabled,
                        onCheckedChange = null,
                        enabled = isInteractive
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_scrobbling_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (uiState.isAdmin && !uiState.isOfflineMode) {
                ListItem(
                    onClick = onServerScanClick,
                    enabled = isInteractive,
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.settings_server_scan_desc),
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = null
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.settings_server_scan_title),
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))

            SectionHeader(title = stringResource(R.string.settings_section_storage))

            ListItem(
                onClick = onToggleAudioCacheBottomSheet,
                enabled = isInteractive,
                supportingContent = {
                    Text(
                        text = stringResource(uiState.audioCacheSize.titleResId),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_audio_cache_limit_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            ListItem(
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_cache_desc, formattedAudioCacheSize),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.CleaningServices,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    OutlinedButton(
                        onClick = onClearAudioCacheClick,
                        enabled = isInteractive
                    ) {
                        Text(
                            text = stringResource(R.string.settings_btn_clear),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_audio_cache_clear_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            ListItem(
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_cache_desc, formattedImageCacheSize),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.CleaningServices,
                        contentDescription = null
                    )
                },
                trailingContent = {
                    OutlinedButton(
                        onClick = onClearCacheClick,
                        enabled = isInteractive
                    ) {
                        Text(
                            text = stringResource(R.string.settings_btn_clear),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_cache_title),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val isDownloadingActive = (uiState.hasActiveDownloads || uiState.isBuildingQueue) && !uiState.isOfflineMode

            if (isDownloadingActive) {
                val supportingText = when {
                    uiState.isBuildingQueue -> stringResource(R.string.downloads_active_title_building_queue)
                    uiState.isDownloadQueuePaused -> stringResource(R.string.downloads_active_title_paused)
                    else -> stringResource(R.string.downloads_active_title_downloading)
                }

                ListItem(
                    onClick = onDownloadsClick,
                    enabled = isInteractive,
                    supportingContent = {
                        Text(
                            text = supportingText,
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.library_category_downloads_title),
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (uiState.hasDownloadedSongs) {
                ListItem(
                    onClick = onManageDownloadsClick,
                    enabled = isInteractive,
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.manage_downloads_nav_card_desc),
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.manage_downloads_nav_card_title),
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (!uiState.isOfflineMode) {
                ListItem(
                    supportingContent = {
                        Text(
                            text = stringResource(R.string.downloads_hero_desc),
                            maxLines = SUPPORTING_TEXT_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null
                        )
                    },
                    trailingContent = {
                        OutlinedButton(
                            onClick = onDownloadLibraryClick,
                            enabled = isInteractive
                        ) {
                            Text(
                                text = stringResource(R.string.download_option_download),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false
                            )
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.downloads_hero_title),
                        maxLines = TITLE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))

            SectionHeader(title = stringResource(R.string.settings_section_about))

            ListItem(
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_app_version_format, uiState.appVersion),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_app_name),
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))

            ListItem(
                onClick = onSignOutClick,
                enabled = isInteractive,
                supportingContent = {
                    Text(
                        text = stringResource(R.string.settings_sign_out_desc),
                        color = MaterialTheme.colorScheme.error.copy(alpha = ERROR_SUPPORTING_ALPHA),
                        maxLines = SUPPORTING_TEXT_MAX_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            ) {
                Text(
                    text = stringResource(R.string.settings_sign_out_title),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showTurnOffOfflineDialog && uiState.isOfflineMode && isInteractive) {
        TurnOffOfflineDialog(
            onConfirm = onTurnOffOfflineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }
}

/**
 * Resolves whether the active application appearance corresponds to dark theme.
 *
 * @param themeMode Active [AppThemeMode] preference.
 * @return True if dark theme colors should be used for theme-aware UI previews.
 */
@Composable
private fun isAppDarkTheme(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

/**
 * Section header text label for grouped settings categories.
 *
 * @param title Section header title text.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(
            horizontal = Dimens.paddingLarge,
            vertical = Dimens.paddingSmall
        )
    )
}

/**
 * Modal bottom sheet for choosing the application display theme mode.
 *
 * @param selectedThemeMode Currently selected theme mode option.
 * @param onThemeModeSelect Callback triggered when a theme mode option is chosen.
 * @param onDismissRequest Callback triggered to dismiss the bottom sheet.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ThemeBottomSheet(
    selectedThemeMode: AppThemeMode,
    onThemeModeSelect: (AppThemeMode) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    SingleChoiceBottomSheet(
        title = stringResource(R.string.settings_theme_title),
        options = AppThemeMode.entries,
        selectedOption = selectedThemeMode,
        optionLabelResId = { it.titleResId },
        onOptionSelect = onThemeModeSelect,
        onDismissRequest = onDismissRequest,
        modifier = modifier
    )
}

/**
 * Modal bottom sheet for choosing the ExoPlayer LRU audio cache size limit.
 *
 * @param selectedSize Currently selected cache size option.
 * @param onSizeSelect Callback triggered when a cache size option is chosen.
 * @param onDismissRequest Callback triggered to dismiss the bottom sheet.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun AudioCacheBottomSheet(
    selectedSize: AudioCacheSize,
    onSizeSelect: (AudioCacheSize) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    SingleChoiceBottomSheet(
        title = stringResource(R.string.settings_audio_cache_limit_title),
        options = AudioCacheSize.entries,
        selectedOption = selectedSize,
        optionLabelResId = { it.titleResId },
        onOptionSelect = onSizeSelect,
        onDismissRequest = onDismissRequest,
        modifier = modifier
    )
}

/**
 * Reusable Material 3 single-choice radio selection modal bottom sheet for settings preferences.
 *
 * @param title Resolved localized sheet title.
 * @param options Ordered list of selectable options.
 * @param selectedOption Currently active option.
 * @param optionLabelResId Provider returning the localized string resource ID for an option.
 * @param onOptionSelect Callback triggered when an option is selected.
 * @param onDismissRequest Callback triggered when the sheet is dismissed.
 * @param modifier The modifier to be applied to the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SingleChoiceBottomSheet(
    title: String,
    options: List<T>,
    selectedOption: T,
    optionLabelResId: (T) -> Int,
    onOptionSelect: (T) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isDismissed by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isDismissed) {
                isDismissed = true
                onDismissRequest()
            }
        },
        sheetState = sheetState,
        modifier = modifier
    ) {
        ConfigureBottomSheetSystemBars()

        val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
        val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = leftInset,
                    end = rightInset,
                    bottom = Dimens.paddingSmall
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = SHEET_HEADER_MIN_HEIGHT)
                    .padding(horizontal = Dimens.paddingMedium),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))
            HorizontalDivider(modifier = Modifier.padding(horizontal = Dimens.paddingMedium))
            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            Column(modifier = Modifier.selectableGroup()) {
                options.forEach { option ->
                    val isSelected = selectedOption == option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = SHEET_OPTION_MIN_HEIGHT)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!isDismissed) {
                                        isDismissed = true
                                        onOptionSelect(option)
                                    }
                                }
                            )
                            .padding(
                                horizontal = Dimens.paddingMedium,
                                vertical = Dimens.paddingSmall
                            ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(Dimens.paddingMedium))
                        Text(
                            text = stringResource(optionLabelResId(option)),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = SHEET_OPTION_MAX_LINES,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Modal bottom sheet for choosing the custom application accent color theme.
 *
 * @param selectedAccentColor Currently selected accent color option.
 * @param isDarkTheme Whether dark theme swatches and foreground tints should be rendered.
 * @param onAccentColorSelect Callback triggered when an accent color option is chosen.
 * @param onDismissRequest Callback triggered to dismiss the bottom sheet.
 * @param modifier The modifier to be applied to the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccentColorBottomSheet(
    selectedAccentColor: AppAccentColor,
    isDarkTheme: Boolean,
    onAccentColorSelect: (AppAccentColor) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var isDismissed by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isDismissed) {
                isDismissed = true
                onDismissRequest()
            }
        },
        sheetState = sheetState,
        modifier = modifier
    ) {
        ConfigureBottomSheetSystemBars()

        val systemBarInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val leftInset = systemBarInsets.calculateLeftPadding(LayoutDirection.Ltr)
        val rightInset = systemBarInsets.calculateRightPadding(LayoutDirection.Ltr)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = leftInset,
                    end = rightInset,
                    bottom = Dimens.paddingMedium
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = SHEET_HEADER_MIN_HEIGHT)
                    .padding(horizontal = Dimens.paddingMedium),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_accent_color_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))
            HorizontalDivider(modifier = Modifier.padding(horizontal = Dimens.paddingMedium))
            Spacer(modifier = Modifier.height(Dimens.paddingMedium))

            val density = LocalDensity.current

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val columns = if (
                    (maxWidth < ACCENT_TWO_COLUMN_MIN_WIDTH) ||
                    (density.fontScale >= ACCENT_SINGLE_COLUMN_FONT_SCALE)
                ) {
                    1
                } else {
                    ACCENT_GRID_COLUMNS
                }
                val rows = remember(columns) { AppAccentColor.entries.chunked(columns) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                ) {
                    rows.forEach { rowColors ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = Dimens.paddingMedium,
                                    vertical = Dimens.paddingExtraSmall
                                )
                        ) {
                            rowColors.forEach { color ->
                                val isSelected = selectedAccentColor == color
                                val colorScheme = if (isDarkTheme) {
                                    color.darkColorScheme
                                } else {
                                    color.lightColorScheme
                                }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = SHEET_OPTION_MIN_HEIGHT)
                                        .clip(RoundedCornerShape(Dimens.cornerRadiusMedium))
                                        .selectable(
                                            selected = isSelected,
                                            role = Role.RadioButton,
                                            onClick = {
                                                if (!isDismissed) {
                                                    isDismissed = true
                                                    onAccentColorSelect(color)
                                                }
                                            }
                                        )
                                        .padding(
                                            horizontal = Dimens.paddingSmall,
                                            vertical = Dimens.paddingSmall
                                        ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(SWATCH_SIZE)
                                            .clip(CircleShape)
                                            .background(colorScheme.primary)
                                            .border(
                                                width = SWATCH_BORDER_WIDTH,
                                                color = MaterialTheme.colorScheme.outlineVariant,
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = colorScheme.onPrimary,
                                                modifier = Modifier.size(Dimens.iconSmall)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                                    Text(
                                        text = stringResource(color.titleResId),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = SHEET_OPTION_MAX_LINES,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (rowColors.size < columns) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Confirmation dialog shown before queueing the entire Subsonic library for offline download.
 *
 * @param isConfirmEnabled Whether starting a library download is currently permitted.
 * @param onConfirm Callback triggered when the user confirms starting the download.
 * @param onDismiss Callback triggered when the dialog is dismissed or cancelled.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun DownloadLibraryConfirmDialog(
    isConfirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var hasConfirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        modifier = modifier,
        title = { Text(stringResource(R.string.dialog_download_library_title)) },
        text = {
            Text(
                text = stringResource(R.string.dialog_download_library_message),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                    }
                },
                enabled = isConfirmEnabled && !hasConfirmed
            ) {
                Text(stringResource(R.string.dialog_download_library_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(stringResource(R.string.dialog_download_library_cancel))
            }
        }
    )
}

/**
 * Confirmation dialog shown before logging out the current user.
 *
 * @param onConfirm Callback triggered when the user confirms sign out action.
 * @param onDismiss Callback triggered when the dialog is dismissed or cancelled.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun SignOutConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    var hasConfirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!hasConfirmed) onDismiss() },
        modifier = modifier,
        title = { Text(stringResource(R.string.settings_sign_out_dialog_title)) },
        text = {
            Text(
                text = stringResource(R.string.settings_sign_out_dialog_desc),
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!hasConfirmed) {
                        hasConfirmed = true
                        onConfirm()
                    }
                },
                enabled = !hasConfirmed,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.settings_sign_out_title))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !hasConfirmed
            ) {
                Text(stringResource(R.string.settings_btn_cancel))
            }
        }
    )
}
