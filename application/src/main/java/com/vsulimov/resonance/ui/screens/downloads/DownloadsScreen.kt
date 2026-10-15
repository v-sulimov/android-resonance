package com.vsulimov.resonance.ui.screens.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.core.utils.FileUtils
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.components.DownloadStateIndicator
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens

/** Alpha applied to secondary description text inside the Manage Downloads navigation card. */
private const val CARD_DESCRIPTION_ALPHA = 0.8f

/** Maximum line count for failed download row subtitles so error reasons stay readable. */
private const val FAILED_SUBTITLE_MAX_LINES = 2

/**
 * Stateful entry composable for the Downloads & Storage Management Overview Screen.
 *
 * @param innerPadding Padding values provided by outer scaffold.
 * @param onBackClick Callback triggered when back navigation is tapped.
 * @param onManageDownloadsClick Callback triggered when user taps Manage Downloads navigation card.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding screen state.
 */
@Composable
fun DownloadsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onManageDownloadsClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DownloadsViewModel = viewModel(factory = DownloadsViewModel.Factory)
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshStorageInfo(force = true)
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activeDownloadProgressState = viewModel.activeDownloadProgress.collectAsStateWithLifecycle()

    DownloadsContent(
        uiState = uiState,
        activeDownloadProgressProvider = { activeDownloadProgressState.value },
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onManageDownloadsClick = onManageDownloadsClick,
        onDownloadLibraryClick = { viewModel.setDownloadLibraryDialogOpen(true) },
        onRemoveAllClick = { viewModel.setRemoveAllDialogOpen(true) },
        onPauseDownloads = viewModel::pauseDownloads,
        onResumeDownloads = viewModel::resumeDownloads,
        onCancelDownload = viewModel::cancelDownload,
        onCancelAllDownloads = viewModel::cancelAllDownloads,
        onRetryFailed = viewModel::retryFailedDownloads,
        onClearFailed = viewModel::clearFailedDownloads,
        onTurnOffOfflineMode = { viewModel.toggleOfflineMode(false) },
        modifier = modifier
    )

    if (uiState.isDownloadLibraryDialogOpen) {
        AlertDialog(
            onDismissRequest = { viewModel.setDownloadLibraryDialogOpen(false) },
            title = { Text(stringResource(R.string.dialog_download_library_title)) },
            text = {
                Text(
                    text = stringResource(R.string.dialog_download_library_message),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(onClick = viewModel::downloadEntireLibrary) {
                    Text(stringResource(R.string.dialog_download_library_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.setDownloadLibraryDialogOpen(false) }) {
                    Text(stringResource(R.string.dialog_download_library_cancel))
                }
            }
        )
    }

    if (uiState.isRemoveAllDialogOpen) {
        RemoveAllDownloadsDialog(
            totalSongCount = uiState.downloadedSongs.size,
            totalStorageBytes = uiState.totalOfflineStorageBytes,
            onConfirm = viewModel::removeAllDownloads,
            onDismiss = { viewModel.setRemoveAllDialogOpen(false) }
        )
    }
}

/**
 * Stateless content composable displaying storage statistics, active download queue, and manage downloads entry card.
 *
 * @param uiState Current UI state containing downloads and storage data.
 * @param activeDownloadProgressProvider Lambda provider supplying active download progress updates.
 * @param innerPadding Padding values provided by outer scaffold.
 * @param onBackClick Callback triggered when back navigation is tapped.
 * @param onManageDownloadsClick Callback triggered when user taps Manage Downloads navigation card.
 * @param onDownloadLibraryClick Callback triggered when user taps Download Entire Library.
 * @param onRemoveAllClick Callback triggered when user taps Remove All in overflow menu.
 * @param onPauseDownloads Callback triggered to pause active downloads.
 * @param onResumeDownloads Callback triggered to resume paused downloads.
 * @param onCancelDownload Callback triggered to cancel a specific download task.
 * @param onCancelAllDownloads Callback triggered to cancel all active downloads.
 * @param onRetryFailed Callback triggered to retry failed download tasks.
 * @param onClearFailed Callback triggered to clear all failed download tasks.
 * @param onTurnOffOfflineMode Callback triggered when user confirms disabling Offline Mode.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun DownloadsContent(
    uiState: DownloadsUiState,
    activeDownloadProgressProvider: () -> ActiveDownloadProgress,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onManageDownloadsClick: () -> Unit,
    onDownloadLibraryClick: () -> Unit,
    onRemoveAllClick: () -> Unit,
    onPauseDownloads: () -> Unit,
    onResumeDownloads: () -> Unit,
    onCancelDownload: (String) -> Unit,
    onCancelAllDownloads: () -> Unit,
    onRetryFailed: () -> Unit,
    onClearFailed: () -> Unit,
    onTurnOffOfflineMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val horizontalSystemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val horizontalInsetsPadding = horizontalSystemInsets.asPaddingValues()
    var isMenuOpen by remember { mutableStateOf(false) }
    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (!uiState.isOfflineMode) {
            showTurnOffOfflineDialog = false
        }
    }

    val isBuildingQueue by remember(activeDownloadProgressProvider) {
        derivedStateOf { activeDownloadProgressProvider().isBuildingQueue }
    }
    val showActiveCard by remember(activeDownloadProgressProvider) {
        derivedStateOf {
            val progress = activeDownloadProgressProvider()
            progress.isBuildingQueue || progress.currentTask != null
        }
    }
    val upcomingTasks by remember(activeDownloadProgressProvider) {
        derivedStateOf {
            val progress = activeDownloadProgressProvider()
            if (progress.isBuildingQueue) emptyList() else progress.upcomingTasks
        }
    }
    val remainingQueuedCount by remember(activeDownloadProgressProvider) {
        derivedStateOf {
            val progress = activeDownloadProgressProvider()
            if (progress.isBuildingQueue) {
                0
            } else {
                val queuedShownAsCurrent = if (progress.currentTask?.task?.status == DownloadStatus.QUEUED) 1 else 0
                (progress.queuedTaskCount - queuedShownAsCurrent - progress.upcomingTasks.size).coerceAtLeast(0)
            }
        }
    }
    val failedTasks by remember(activeDownloadProgressProvider) {
        derivedStateOf {
            val progress = activeDownloadProgressProvider()
            if (progress.isBuildingQueue) emptyList() else progress.failedTasks
        }
    }
    val failedTaskCount by remember(activeDownloadProgressProvider) {
        derivedStateOf {
            val progress = activeDownloadProgressProvider()
            if (progress.isBuildingQueue) 0 else progress.failedTaskCount
        }
    }

    val isHeroVisible = !uiState.isOfflineMode &&
        uiState.downloadedSongs.isEmpty() &&
        !uiState.isLibraryFullyDownloaded &&
        !uiState.hasActiveDownloads

    val showDownloadLibraryOption = !uiState.isOfflineMode &&
        !uiState.isLibraryFullyDownloaded &&
        !isHeroVisible &&
        !isBuildingQueue
    val showRemoveAllOption = uiState.downloadedSongs.isNotEmpty()
    val showOverflowMenu = showDownloadLibraryOption || showRemoveAllOption

    LaunchedEffect(showOverflowMenu) {
        if (!showOverflowMenu) {
            isMenuOpen = false
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.downloads_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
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
                    }
                    if (showOverflowMenu) {
                        Box {
                            IconButton(onClick = { isMenuOpen = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.cd_more_options)
                                )
                            }
                            DropdownMenu(
                                expanded = isMenuOpen,
                                onDismissRequest = { isMenuOpen = false }
                            ) {
                                if (showDownloadLibraryOption) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.downloads_menu_download_library)) },
                                        onClick = {
                                            isMenuOpen = false
                                            onDownloadLibraryClick()
                                        }
                                    )
                                }
                                if (showRemoveAllOption) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = stringResource(R.string.downloads_menu_remove_all),
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            isMenuOpen = false
                                            onRemoveAllClick()
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
                windowInsets = horizontalSystemInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { scaffoldPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = horizontalInsetsPadding.calculateLeftPadding(LayoutDirection.Ltr) + Dimens.paddingMedium,
                top = scaffoldPadding.calculateTopPadding() + Dimens.paddingSmall,
                end = horizontalInsetsPadding.calculateRightPadding(LayoutDirection.Ltr) + Dimens.paddingMedium,
                bottom = innerPadding.calculateBottomPadding() + Dimens.paddingLarge
            ),
            verticalArrangement = Arrangement.spacedBy(Dimens.paddingMedium)
        ) {
            if (isHeroVisible) {
                item(
                    key = "download_hero_card",
                    contentType = "download_hero_card"
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Dimens.paddingLarge)
                        ) {
                            Text(
                                text = stringResource(R.string.downloads_hero_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(Dimens.paddingSmall))
                            Text(
                                text = stringResource(R.string.downloads_hero_desc),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(modifier = Modifier.height(Dimens.paddingMedium))
                            Button(
                                onClick = onDownloadLibraryClick,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.downloads_btn_start_library))
                            }
                        }
                    }
                }
            }

            item(
                key = "storage_card",
                contentType = "storage_card"
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Dimens.paddingMedium)
                    ) {
                        Text(
                            text = stringResource(R.string.downloads_section_storage),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(Dimens.paddingSmall))

                        StorageRow(
                            label = stringResource(R.string.downloads_storage_audio),
                            value = FileUtils.formatFileSize(uiState.audioStorageBytes).asString()
                        )
                        StorageRow(
                            label = stringResource(R.string.downloads_storage_covers),
                            value = FileUtils.formatFileSize(uiState.coversStorageBytes).asString()
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingSmall))
                        StorageRow(
                            label = stringResource(R.string.downloads_storage_total),
                            value = FileUtils.formatFileSize(uiState.totalOfflineStorageBytes).asString(),
                            isBold = true
                        )
                        StorageRow(
                            label = stringResource(R.string.downloads_storage_free),
                            value = FileUtils.formatFileSize(uiState.freeDiskBytes).asString()
                        )
                    }
                }
            }

            item(
                key = "manage_downloads_card",
                contentType = "manage_downloads_card"
            ) {
                Card(
                    onClick = onManageDownloadsClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Dimens.paddingMedium),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            modifier = Modifier
                                .size(Dimens.iconExtraLarge)
                                .background(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    shape = MaterialTheme.shapes.medium
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Storage,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(Dimens.iconMedium)
                            )
                        }

                        Spacer(modifier = Modifier.width(Dimens.paddingMedium))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.manage_downloads_nav_card_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(Dimens.paddingExtraSmall))
                            Text(
                                text = stringResource(R.string.manage_downloads_nav_card_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(
                                    alpha = CARD_DESCRIPTION_ALPHA
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            if (showActiveCard) {
                item(
                    key = "active_download_summary_card",
                    contentType = "active_download_summary_card"
                ) {
                    ActiveDownloadCard(
                        progressProvider = activeDownloadProgressProvider,
                        isOfflineMode = uiState.isOfflineMode,
                        isQueuePaused = uiState.isQueuePaused,
                        onPauseDownloads = onPauseDownloads,
                        onResumeDownloads = onResumeDownloads,
                        onCancelAllDownloads = onCancelAllDownloads,
                        onCancelTask = onCancelDownload
                    )
                }
            }

            if (upcomingTasks.isNotEmpty()) {
                item(
                    key = "up_next_header",
                    contentType = "section_header"
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Dimens.paddingSmall),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.downloads_queue_up_next),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (remainingQueuedCount > 0) {
                            Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                            Text(
                                text = pluralStringResource(
                                    R.plurals.downloads_queue_more_count,
                                    remainingQueuedCount,
                                    remainingQueuedCount
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false
                            )
                        }
                    }
                }

                items(
                    items = upcomingTasks,
                    key = { item -> "upcoming_${item.task.songId}" },
                    contentType = { "download_task_row" }
                ) { item ->
                    DownloadTaskRow(
                        taskWithSong = item,
                        isQueuePaused = uiState.isQueuePaused,
                        onCancelClick = { onCancelDownload(item.task.songId) },
                        showProgressIndicator = false
                    )
                }
            }

            if (failedTasks.isNotEmpty()) {
                item(
                    key = "failed_downloads_header",
                    contentType = "section_header"
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Dimens.paddingSmall),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(Dimens.paddingExtraSmall),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                R.string.downloads_failed_section,
                                failedTaskCount
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall),
                            verticalArrangement = Arrangement.spacedBy(Dimens.paddingExtraSmall)
                        ) {
                            if (!uiState.isOfflineMode) {
                                TextButton(onClick = onRetryFailed) {
                                    Text(
                                        text = stringResource(R.string.downloads_action_retry_failed),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false
                                    )
                                }
                            }
                            TextButton(onClick = onClearFailed) {
                                Text(
                                    text = stringResource(R.string.downloads_action_clear_failed),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                items(
                    items = failedTasks,
                    key = { item -> "failed_${item.task.songId}" },
                    contentType = { "download_task_row" }
                ) { item ->
                    DownloadTaskRow(
                        taskWithSong = item,
                        isQueuePaused = uiState.isQueuePaused,
                        onCancelClick = { onCancelDownload(item.task.songId) }
                    )
                }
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
 * Internal composable to display a key-value row for storage statistics.
 *
 * @param label The textual label for the row.
 * @param value The value string to display.
 * @param modifier The modifier to be applied to the row.
 * @param isBold True to emphasize the value text.
 */
@Composable
private fun StorageRow(label: String, value: String, modifier: Modifier = Modifier, isBold: Boolean = false) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.paddingExtraSmall),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(Dimens.paddingSmall))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
    }
}

/**
 * Internal composable displaying a single active, queued, or failed download task.
 *
 * @param taskWithSong Target task to display.
 * @param isQueuePaused Whether the global download queue is paused.
 * @param onCancelClick Callback when cancel/remove button is clicked.
 * @param modifier The modifier to be applied to the row.
 * @param showProgressIndicator Whether to show the graphical status/progress indicator alongside the cancel button.
 */
@Composable
private fun DownloadTaskRow(
    taskWithSong: DownloadTaskWithSong,
    isQueuePaused: Boolean,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
    showProgressIndicator: Boolean = true
) {
    val task = taskWithSong.task
    val song = taskWithSong.song

    val titleText = song?.title.sanitizeForUi(stringResource(R.string.unknown_title))
    val artistName = song?.let { it.artist.sanitizeForUi(stringResource(R.string.unknown_artist)) }

    val statusName = task.status.toUiString()
    val statusSubtitle = if (task.status == DownloadStatus.DOWNLOADING && task.totalBytes > 0) {
        val downloadedText = FileUtils.formatFileSize(task.bytesDownloaded).asString()
        val totalText = FileUtils.formatFileSize(task.totalBytes).asString()
        if (artistName != null) {
            stringResource(R.string.downloads_progress_with_artist_format, artistName, downloadedText, totalText)
        } else {
            stringResource(R.string.downloads_progress_format, downloadedText, totalText)
        }
    } else if (!showProgressIndicator) {
        artistName ?: statusName
    } else {
        val message = ErrorMapper.decodeUiText(task.errorMessage)?.asString() ?: statusName
        if (artistName != null) {
            stringResource(R.string.downloads_album_subtitle_format, artistName, message)
        } else {
            message
        }
    }

    val subtitleMaxLines = if (task.status == DownloadStatus.FAILED) FAILED_SUBTITLE_MAX_LINES else 1

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = statusSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(Dimens.paddingSmall))

        if (showProgressIndicator) {
            DownloadStateIndicator(
                status = task.status,
                isQueuePaused = isQueuePaused
            )
            Spacer(modifier = Modifier.width(Dimens.paddingExtraSmall))
        }

        IconButton(onClick = onCancelClick) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.downloads_action_cancel),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Internal composable displaying an overview card of currently active download queue.
 *
 * @param progressProvider Lambda provider supplying current active progress state.
 * @param isOfflineMode Whether strict offline mode is currently enabled.
 * @param isQueuePaused Whether the active queue is paused.
 * @param onPauseDownloads Callback when pause is clicked.
 * @param onResumeDownloads Callback when resume is clicked.
 * @param onCancelAllDownloads Callback when cancel all is clicked.
 * @param onCancelTask Callback when a specific task is cancelled.
 * @param modifier The modifier to be applied to the card.
 */
@Composable
private fun ActiveDownloadCard(
    progressProvider: () -> ActiveDownloadProgress,
    isOfflineMode: Boolean,
    isQueuePaused: Boolean,
    onPauseDownloads: () -> Unit,
    onResumeDownloads: () -> Unit,
    onCancelAllDownloads: () -> Unit,
    onCancelTask: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = progressProvider()
    val titleText = when {
        progress.isBuildingQueue -> stringResource(R.string.downloads_active_title_building_queue)
        isQueuePaused -> stringResource(R.string.downloads_active_title_paused)
        else -> stringResource(R.string.downloads_active_title_downloading)
    }

    val counterText = when {
        progress.isBuildingQueue -> ""

        progress.activeTaskIndex > 0 -> {
            stringResource(
                R.string.downloads_active_counter_format,
                progress.activeTaskIndex,
                progress.totalActiveCount
            )
        }

        else -> {
            pluralStringResource(
                R.plurals.downloads_active_counter_simple,
                progress.totalActiveCount,
                progress.totalActiveCount
            )
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.paddingMedium)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (counterText.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(Dimens.paddingSmall))
                    Text(
                        text = counterText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            if (progress.isBuildingQueue) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.paddingExtraSmall),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                LinearProgressIndicator(
                    progress = { progress.overallProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.paddingExtraSmall),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {}
                )
            }

            if (!progress.isBuildingQueue) {
                progress.currentTask?.let { currentItem ->
                    Spacer(modifier = Modifier.height(Dimens.paddingSmall))
                    DownloadTaskRow(
                        taskWithSong = currentItem,
                        isQueuePaused = isQueuePaused,
                        onCancelClick = { onCancelTask(currentItem.task.songId) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.paddingSmall))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.paddingSmall, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Dimens.paddingSmall)
            ) {
                if (!progress.isBuildingQueue) {
                    if (isQueuePaused) {
                        if (!isOfflineMode) {
                            OutlinedButton(
                                onClick = onResumeDownloads,
                                contentPadding = PaddingValues(
                                    horizontal = Dimens.paddingMedium,
                                    vertical = Dimens.paddingExtraSmall
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.downloads_action_resume),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = onPauseDownloads,
                            contentPadding = PaddingValues(
                                horizontal = Dimens.paddingMedium,
                                vertical = Dimens.paddingExtraSmall
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.downloads_action_pause),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onCancelAllDownloads,
                    contentPadding = PaddingValues(
                        horizontal = Dimens.paddingMedium,
                        vertical = Dimens.paddingExtraSmall
                    )
                ) {
                    Text(
                        text = stringResource(R.string.downloads_action_cancel),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Extension to convert [DownloadStatus] into a localized UI string.
 *
 * @return Localized string representing the current status.
 */
@Composable
private fun DownloadStatus.toUiString(): String = when (this) {
    DownloadStatus.NOT_DOWNLOADED -> stringResource(R.string.download_status_not_downloaded)
    DownloadStatus.QUEUED -> stringResource(R.string.download_status_queued)
    DownloadStatus.DOWNLOADING -> stringResource(R.string.download_status_downloading)
    DownloadStatus.DOWNLOADED -> stringResource(R.string.download_status_downloaded)
    DownloadStatus.FAILED -> stringResource(R.string.download_status_failed)
}
