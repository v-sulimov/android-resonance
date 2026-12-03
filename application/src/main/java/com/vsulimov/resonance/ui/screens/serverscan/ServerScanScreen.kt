package com.vsulimov.resonance.ui.screens.serverscan

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.ui.components.CircularWavyProgressIndicator
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.LocalSnackbarHostState
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Diameter of the central hero status badge or active scan progress indicator. */
private val SCAN_HERO_SIZE = 72.dp

/** Size of the vector icon displayed inside idle or completed scan hero badges. */
private val SCAN_HERO_ICON_SIZE = 40.dp

/** Stroke thickness for the active wavy circular scan progress indicator. */
private val SCAN_PROGRESS_STROKE_WIDTH = 4.dp

/** Stroke thickness for the inline spinner shown while starting a library scan. */
private val BUTTON_PROGRESS_STROKE_WIDTH = 2.dp

/** Maximum lines for the scan status card title. */
private const val STATUS_TITLE_MAX_LINES = 2

/** Maximum lines for the scanned/indexed media file counter badge. */
private const val COUNT_BADGE_MAX_LINES = 2

/** Maximum lines for the primary action button label. */
private const val ACTION_BUTTON_MAX_LINES = 2

/** Candidate title strings used to reserve a stable vertical height across scan states. */
private val STATUS_TITLE_RES_IDS = listOf(
    R.string.server_scan_status_idle_title,
    R.string.server_scan_status_scanning_title,
    R.string.server_scan_status_complete_title
)

/** Candidate description strings used to reserve a stable vertical height across scan states. */
private val STATUS_DESC_RES_IDS = listOf(
    R.string.server_scan_status_idle_desc,
    R.string.server_scan_status_scanning_desc,
    R.string.server_scan_status_complete_desc
)

/**
 * Stateful entry composable for the Server Library Scan screen.
 *
 * @param innerPadding Padding values provided by the root shell scaffold for bottom clearance.
 * @param onBackClick Callback triggered when the back navigation icon is tapped.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel managing scan status polling and scan initiation.
 */
@Composable
fun ServerScanScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerScanViewModel = viewModel(factory = ServerScanViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.onForegroundChanged(isForeground = true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onForegroundChanged(isForeground = false)
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.uiEvents.collect { message ->
            snackbarHostState.showSnackbar(message.asString(context))
        }
    }

    ServerScanContent(
        uiState = uiState,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onRefreshClick = viewModel::refreshStatus,
        onRetryClick = viewModel::retry,
        onStartScanClick = viewModel::startScan,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onTurnOffOfflineMode = viewModel::turnOffOfflineMode,
        modifier = modifier
    )
}

/**
 * Stateless content composable displaying server library scan status, live progress, and controls.
 *
 * @param uiState Current immutable scan screen UI state.
 * @param innerPadding Padding values provided by the root shell scaffold.
 * @param onBackClick Callback triggered on back navigation icon tap.
 * @param onRefreshClick Callback triggered when tapping the manual refresh action.
 * @param onRetryClick Callback triggered when retrying after a connection error.
 * @param onStartScanClick Callback triggered when tapping the start library scan button.
 * @param onSwitchToOfflineClick Callback triggered to enter strict offline mode from error state.
 * @param onTurnOffOfflineMode Callback triggered when confirming exit from offline mode.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun ServerScanContent(
    uiState: ServerScanUiState,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onRetryClick: () -> Unit,
    onStartScanClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onTurnOffOfflineMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val horizontalSystemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val horizontalInsetsPadding = horizontalSystemInsets.asPaddingValues()
    val leftInset = horizontalInsetsPadding.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = horizontalInsetsPadding.calculateRightPadding(LayoutDirection.Ltr)

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (!uiState.isOfflineMode) {
            showTurnOffOfflineDialog = false
        }
    }

    val isRefreshEnabled = !uiState.isOfflineMode &&
        !uiState.isLoading &&
        !uiState.isRefreshing &&
        !uiState.isStartingScan

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.server_scan_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    if (uiState.isOfflineMode) {
                        IconButton(onClick = { showTurnOffOfflineDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = stringResource(R.string.cd_offline_indicator),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onRefreshClick,
                            enabled = isRefreshEnabled
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.cd_server_scan_refresh)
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
        val stateContentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = innerPadding.calculateBottomPadding()
        )

        Box(modifier = Modifier.fillMaxSize()) {
            when {
                uiState.isOfflineMode -> {
                    EmptyState(
                        icon = Icons.Default.CloudOff,
                        title = stringResource(R.string.server_scan_offline_title),
                        description = stringResource(R.string.server_scan_offline_desc),
                        contentPadding = stateContentPadding
                    )
                }

                uiState.isLoading -> {
                    LoadingState(
                        modifier = Modifier.padding(
                            top = contentPadding.calculateTopPadding(),
                            bottom = innerPadding.calculateBottomPadding(),
                            start = leftInset,
                            end = rightInset
                        )
                    )
                }

                uiState.error != null -> {
                    ErrorState(
                        message = uiState.error.asString(),
                        onRetryClick = onRetryClick,
                        onSwitchToOfflineClick = onSwitchToOfflineClick,
                        contentPadding = stateContentPadding
                    )
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                top = contentPadding.calculateTopPadding() + Dimens.paddingLarge,
                                bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge,
                                start = leftInset + Dimens.paddingLarge,
                                end = rightInset + Dimens.paddingLarge
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ServerScanStatusCard(
                            isScanning = uiState.isScanning,
                            isStartingScan = uiState.isStartingScan,
                            isRefreshing = uiState.isRefreshing,
                            hasCompletedScanInSession = uiState.hasCompletedScanInSession,
                            scannedCount = uiState.scannedCount,
                            onStartScanClick = onStartScanClick
                        )
                    }
                }
            }

            if (uiState.isRefreshing && !uiState.isOfflineMode) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = contentPadding.calculateTopPadding())
                        .align(Alignment.TopCenter)
                )
            }
        }
    }

    if (showTurnOffOfflineDialog && uiState.isOfflineMode) {
        TurnOffOfflineDialog(
            onConfirm = onTurnOffOfflineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }
}

/**
 * Material 3 card presenting the current library scan status, scanned file counter, and start action.
 *
 * @param isScanning Whether a scan is currently active on the server.
 * @param isStartingScan Whether a `startScan` call is currently in progress.
 * @param isRefreshing Whether a manual status refresh is currently running.
 * @param hasCompletedScanInSession Whether a scan completed during the current screen visit.
 * @param scannedCount Media file count reported by the server, or null if unavailable.
 * @param onStartScanClick Callback triggered when tapping the start scan button.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ServerScanStatusCard(
    isScanning: Boolean,
    isStartingScan: Boolean,
    isRefreshing: Boolean,
    hasCompletedScanInSession: Boolean,
    scannedCount: Long?,
    onStartScanClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusTitleResId = when {
        isScanning -> R.string.server_scan_status_scanning_title
        hasCompletedScanInSession -> R.string.server_scan_status_complete_title
        else -> R.string.server_scan_status_idle_title
    }
    val statusDescResId = when {
        isScanning -> R.string.server_scan_status_scanning_desc
        hasCompletedScanInSession -> R.string.server_scan_status_complete_desc
        else -> R.string.server_scan_status_idle_desc
    }
    val actionLabelResId = when {
        isStartingScan -> R.string.server_scan_btn_starting
        isScanning -> R.string.server_scan_btn_scanning
        else -> R.string.server_scan_btn_start
    }
    val isStartActionEnabled = !isScanning && !isStartingScan && !isRefreshing
    val showCountBadge = (scannedCount != null) && (isScanning || (scannedCount > 0L))
    var hasShownCountBadge by rememberSaveable { mutableStateOf(showCountBadge) }

    LaunchedEffect(showCountBadge) {
        if (showCountBadge) {
            hasShownCountBadge = true
        }
    }

    Card(
        shape = RoundedCornerShape(Dimens.cornerRadiusLarge),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(maxWidth = Dimens.cardMaxWidth)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.paddingLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ScanStatusHeroVisual(
                isScanning = isScanning,
                hasCompletedScanInSession = hasCompletedScanInSession
            )

            Spacer(modifier = Modifier.height(Dimens.paddingLarge))

            StableHeightText(
                activeTextResId = statusTitleResId,
                reservedTextResIds = STATUS_TITLE_RES_IDS,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = STATUS_TITLE_MAX_LINES,
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            StableHeightText(
                activeTextResId = statusDescResId,
                reservedTextResIds = STATUS_DESC_RES_IDS,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = Int.MAX_VALUE,
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (showCountBadge || hasShownCountBadge) {
                Spacer(modifier = Modifier.height(Dimens.paddingMedium))

                ScanCountBadge(
                    count = scannedCount ?: 0L,
                    isScanning = isScanning,
                    modifier = if (showCountBadge) {
                        Modifier
                    } else {
                        Modifier
                            .alpha(0f)
                            .clearAndSetSemantics {}
                    }
                )
            }

            Spacer(modifier = Modifier.height(Dimens.paddingLarge))

            Button(
                onClick = onStartScanClick,
                enabled = isStartActionEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Dimens.buttonHeight)
            ) {
                if (isStartingScan) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(Dimens.iconSmall),
                        color = LocalContentColor.current,
                        strokeWidth = BUTTON_PROGRESS_STROKE_WIDTH
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconSmall)
                    )
                }
                Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                Text(
                    text = stringResource(actionLabelResId),
                    textAlign = TextAlign.Center,
                    maxLines = ACTION_BUTTON_MAX_LINES,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Renders [activeTextResId] while reserving the vertical height of the tallest string in
 * [reservedTextResIds] for the current width and font scale, preventing card height jumps
 * without relying on hardcoded heights or blank-line hacks.
 *
 * @param activeTextResId String resource ID currently displayed to the user.
 * @param reservedTextResIds All candidate string resource IDs whose tallest height is reserved.
 * @param style Typography style applied to both visible and height-reserving text.
 * @param maxLines Maximum line count allowed for text rendering and measurement.
 * @param modifier The modifier to be applied to the container.
 * @param color Text color applied to the visible string.
 * @param fontWeight Optional font weight applied to both visible and height-reserving text.
 * @param textAlign Horizontal alignment of text lines.
 */
@Composable
private fun StableHeightText(
    @StringRes activeTextResId: Int,
    reservedTextResIds: List<Int>,
    style: TextStyle,
    maxLines: Int,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign = TextAlign.Center
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        reservedTextResIds.forEach { resId ->
            Text(
                text = stringResource(resId),
                style = style,
                fontWeight = fontWeight,
                textAlign = textAlign,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alpha(0f)
                    .clearAndSetSemantics {}
            )
        }
        Text(
            text = stringResource(activeTextResId),
            style = style,
            fontWeight = fontWeight,
            color = color,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Isolated leaf composable rendering either the active animated wavy scan indicator
 * or a static status icon badge for idle and completed states.
 *
 * @param isScanning Whether a scan is currently in progress.
 * @param hasCompletedScanInSession Whether a scan completed during this visit.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ScanStatusHeroVisual(
    isScanning: Boolean,
    hasCompletedScanInSession: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.size(SCAN_HERO_SIZE),
        contentAlignment = Alignment.Center
    ) {
        when {
            isScanning -> {
                CircularWavyProgressIndicator(
                    modifier = Modifier.size(SCAN_HERO_SIZE),
                    strokeWidth = SCAN_PROGRESS_STROKE_WIDTH
                )
            }

            hasCompletedScanInSession -> {
                Box(
                    modifier = Modifier
                        .size(SCAN_HERO_SIZE)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(SCAN_HERO_ICON_SIZE)
                    )
                }
            }

            else -> {
                Box(
                    modifier = Modifier
                        .size(SCAN_HERO_SIZE)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(SCAN_HERO_ICON_SIZE)
                    )
                }
            }
        }
    }
}

/**
 * Compact tinted badge displaying the localized pluralized media file count reported by the server,
 * reserving consistent height across both scanning and indexed labels.
 *
 * @param count Non-negative count of scanned or indexed media files.
 * @param isScanning Whether the count represents live scan progress or indexed library size.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
private fun ScanCountBadge(count: Long, isScanning: Boolean, modifier: Modifier = Modifier) {
    val pluralQuantity = count.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val scannedText = pluralStringResource(R.plurals.server_scan_files_scanned, pluralQuantity, count)
    val indexedText = pluralStringResource(R.plurals.server_scan_files_indexed, pluralQuantity, count)
    val activeText = if (isScanning) scannedText else indexedText

    Surface(
        shape = RoundedCornerShape(Dimens.cornerRadiusSmall),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(
                horizontal = Dimens.paddingMedium,
                vertical = Dimens.paddingSmall
            )
        ) {
            Text(
                text = scannedText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = COUNT_BADGE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alpha(0f)
                    .clearAndSetSemantics {}
            )
            Text(
                text = indexedText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = COUNT_BADGE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .alpha(0f)
                    .clearAndSetSemantics {}
            )
            Text(
                text = activeText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                textAlign = TextAlign.Center,
                maxLines = COUNT_BADGE_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
