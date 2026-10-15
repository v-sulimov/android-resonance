package com.vsulimov.resonance.ui.screens.library.categories.artists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.utils.sanitizeForUi
import com.vsulimov.resonance.data.db.DownloadStatus
import com.vsulimov.resonance.ui.components.CategoryHeaderActions
import com.vsulimov.resonance.ui.components.CategoryTopBar
import com.vsulimov.resonance.ui.components.EmptyState
import com.vsulimov.resonance.ui.components.ErrorState
import com.vsulimov.resonance.ui.components.LoadingState
import com.vsulimov.resonance.ui.components.MediaListItem
import com.vsulimov.resonance.ui.components.ScrollToTopFab
import com.vsulimov.resonance.ui.components.SortBottomSheet
import com.vsulimov.resonance.ui.components.TurnOffOfflineDialog
import com.vsulimov.resonance.ui.theme.Dimens
import kotlinx.coroutines.launch

/** Number of visible items required before showing the scroll-to-top FAB. */
private const val SCROLL_TO_TOP_THRESHOLD = 3

/** Extra bottom clearance so [ScrollToTopFab] does not obscure the final artist item. */
private val LIST_BOTTOM_FAB_CLEARANCE = 72.dp

/** Key used for the top header item displaying total artist count. */
private const val KEY_HEADER_ACTIONS = "header_actions"

/** Key prefix for sticky alphabetical index headers to prevent collisions with artist IDs. */
private const val KEY_PREFIX_INDEX_HEADER = "header_"

/** Key prefix for artist items to prevent collisions with header keys. */
private const val KEY_PREFIX_ARTIST = "artist_"

/** Content type identifier for the top header actions item. */
private const val CONTENT_TYPE_HEADER_ACTIONS = "artist_header_actions"

/** Content type identifier for sticky alphabetical index headers. */
private const val CONTENT_TYPE_INDEX_HEADER = "artist_index_header"

/** Content type identifier for artist row items. */
private const val CONTENT_TYPE_ARTIST = "artist_item"

/**
 * Stateful screen composable for the Artists Category view.
 *
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when navigating back.
 * @param onArtistClick Callback triggered when an artist is selected.
 * @param modifier The modifier to be applied to the layout.
 * @param viewModel ViewModel holding and managing the screen state.
 */
@Composable
fun ArtistsScreen(
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ArtistsViewModel = viewModel(factory = ArtistsViewModel.Factory)
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val artistStatuses by viewModel.artistStatuses.collectAsStateWithLifecycle()

    var showTurnOffOfflineDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.isOfflineMode) {
        if (!uiState.isOfflineMode) {
            showTurnOffOfflineDialog = false
        }
    }

    val onOfflineClick = remember { { showTurnOffOfflineDialog = true } }

    ArtistsContent(
        uiState = uiState,
        artistStatuses = artistStatuses,
        innerPadding = innerPadding,
        onBackClick = onBackClick,
        onRetryClick = viewModel::loadArtists,
        onSwitchToOfflineClick = viewModel::switchToOfflineMode,
        onOfflineClick = onOfflineClick,
        onSearchQueryChange = viewModel::setSearchQuery,
        onSearchToggle = viewModel::toggleSearch,
        onSortClick = viewModel::openSortSheet,
        onArtistClick = onArtistClick,
        modifier = modifier
    )

    if (showTurnOffOfflineDialog) {
        TurnOffOfflineDialog(
            onConfirm = viewModel::switchToOnlineMode,
            onDismiss = { showTurnOffOfflineDialog = false }
        )
    }

    if (uiState.isSortSheetOpen) {
        SortBottomSheet(
            options = ARTIST_SORT_OPTIONS,
            selectedOption = uiState.selectedSort,
            isAscending = uiState.isSortAscending,
            onOptionSelect = viewModel::setSortOption,
            onAscendingToggle = viewModel::toggleSortDirection,
            onDismissRequest = viewModel::dismissSortSheet
        )
    }
}

/**
 * Stateless content composable displaying the list of artists with search and alphabetical index headers.
 *
 * @param uiState Current UI state containing artist index list and status flags.
 * @param artistStatuses Map of artist ID to its current [DownloadStatus].
 * @param innerPadding Padding values provided by the root Scaffold.
 * @param onBackClick Callback triggered when back navigation is requested.
 * @param onRetryClick Callback triggered when retrying data load after error.
 * @param onSwitchToOfflineClick Callback triggered to switch to offline mode on error.
 * @param onOfflineClick Callback triggered when the offline indicator icon is tapped.
 * @param onSearchQueryChange Callback triggered on search text input.
 * @param onSearchToggle Callback triggered to toggle search mode.
 * @param onSortClick Callback triggered to open sort sheet.
 * @param onArtistClick Callback triggered when an artist item is tapped.
 * @param modifier The modifier to be applied to the layout.
 */
@Composable
fun ArtistsContent(
    uiState: ArtistsUiState,
    artistStatuses: Map<String, DownloadStatus>,
    innerPadding: PaddingValues,
    onBackClick: () -> Unit,
    onRetryClick: () -> Unit,
    onSwitchToOfflineClick: () -> Unit,
    onOfflineClick: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onSortClick: () -> Unit,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val leftInset = safeInsets.calculateLeftPadding(LayoutDirection.Ltr)
    val rightInset = safeInsets.calculateRightPadding(LayoutDirection.Ltr)
    val bottomInset = maxOf(innerPadding.calculateBottomPadding(), safeInsets.calculateBottomPadding())

    val totalArtistsCount = remember(uiState.filteredArtistIndexes) {
        uiState.filteredArtistIndexes.sumOf { it.artists.size }
    }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val isSearchPromptVisible = uiState.isSearchActive && uiState.searchQuery.isBlank()
    val isListVisible = !isSearchPromptVisible &&
        !uiState.isLoading &&
        uiState.error == null &&
        totalArtistsCount > 0

    val trimmedSearchQuery = uiState.searchQuery.trim()
    val scrollContextKey = "${uiState.isOfflineMode}_${uiState.isSearchActive}_${trimmedSearchQuery}_" +
        "${uiState.selectedSort.id}_${uiState.isSortAscending}"
    var previousScrollContextKey by rememberSaveable { mutableStateOf(scrollContextKey) }

    LaunchedEffect(scrollContextKey) {
        if (scrollContextKey != previousScrollContextKey) {
            previousScrollContextKey = scrollContextKey
            listState.scrollToItem(0)
        }
    }

    val isScrollToTopVisible by remember(isListVisible) {
        derivedStateOf {
            isListVisible && listState.firstVisibleItemIndex > SCROLL_TO_TOP_THRESHOLD
        }
    }

    val isScrolled by remember(isListVisible) {
        derivedStateOf {
            isListVisible && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        }
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            CategoryTopBar(
                title = stringResource(R.string.library_category_artists_title),
                onBackClick = onBackClick,
                searchQuery = uiState.searchQuery,
                isSearchActive = uiState.isSearchActive,
                onSearchQueryChange = onSearchQueryChange,
                onSearchToggle = onSearchToggle,
                onSortClick = onSortClick,
                isOfflineMode = uiState.isOfflineMode,
                onOfflineClick = onOfflineClick,
                isScrolled = isScrolled
            )

            when {
                isSearchPromptVisible -> {
                    EmptyState(
                        icon = Icons.Default.Search,
                        title = stringResource(R.string.search_prompt_artists_title),
                        description = stringResource(R.string.search_prompt_artists_desc),
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                uiState.isLoading -> {
                    LoadingState(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(bottom = bottomInset)
                    )
                }

                uiState.error != null -> {
                    ErrorState(
                        message = uiState.error.asString(),
                        onRetryClick = onRetryClick,
                        onSwitchToOfflineClick = onSwitchToOfflineClick,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                totalArtistsCount == 0 -> {
                    val emptyDescription = when {
                        uiState.isSearchActive && uiState.searchQuery.isNotBlank() ->
                            stringResource(R.string.empty_artists_search_desc)

                        uiState.isOfflineMode ->
                            stringResource(R.string.empty_artists_offline_desc)

                        else ->
                            stringResource(R.string.empty_artists_desc)
                    }

                    EmptyState(
                        icon = Icons.Default.Person,
                        title = stringResource(R.string.empty_artists_title),
                        description = emptyDescription,
                        contentPadding = PaddingValues(bottom = bottomInset),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                else -> {
                    val unknownArtist = stringResource(R.string.unknown_artist)
                    val showSectionHeaders = uiState.selectedSort.id == ArtistSortCriteria.NAME

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            bottom = LIST_BOTTOM_FAB_CLEARANCE + bottomInset,
                            start = leftInset,
                            end = rightInset
                        )
                    ) {
                        item(
                            key = KEY_HEADER_ACTIONS,
                            contentType = CONTENT_TYPE_HEADER_ACTIONS
                        ) {
                            CategoryHeaderActions(
                                itemCount = totalArtistsCount
                            )
                        }

                        uiState.filteredArtistIndexes.forEach { indexGroup ->
                            if (indexGroup.artists.isNotEmpty()) {
                                if (showSectionHeaders) {
                                    stickyHeader(
                                        key = "$KEY_PREFIX_INDEX_HEADER${indexGroup.name}",
                                        contentType = CONTENT_TYPE_INDEX_HEADER
                                    ) {
                                        Text(
                                            text = indexGroup.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(
                                                    horizontal = Dimens.paddingMedium,
                                                    vertical = Dimens.paddingSmall
                                                )
                                        )
                                    }
                                }

                                items(
                                    items = indexGroup.artists,
                                    key = { artist -> "$KEY_PREFIX_ARTIST${artist.id}" },
                                    contentType = { CONTENT_TYPE_ARTIST }
                                ) { artist ->
                                    val subtitle = if (artist.albumCount > 0) {
                                        pluralStringResource(
                                            R.plurals.album_count_format,
                                            artist.albumCount,
                                            artist.albumCount
                                        )
                                    } else {
                                        null
                                    }

                                    val artistStatus =
                                        artistStatuses[artist.id] ?: DownloadStatus.NOT_DOWNLOADED
                                    val displayTitle = remember(artist.name, unknownArtist) {
                                        artist.name.sanitizeForUi(unknownArtist)
                                    }

                                    MediaListItem(
                                        title = displayTitle,
                                        subtitle = subtitle,
                                        coverArtId = artist.coverArt,
                                        placeholderIcon = Icons.Default.Person,
                                        isCircularArtwork = true,
                                        isDownloaded = artistStatus == DownloadStatus.DOWNLOADED,
                                        isQueuePaused = uiState.isDownloadQueuePaused,
                                        downloadStatus = artistStatus,
                                        onClick = { onArtistClick(artist.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ScrollToTopFab(
            visible = isScrollToTopVisible,
            onClick = {
                coroutineScope.launch {
                    listState.animateScrollToItem(0)
                }
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.paddingMedium + rightInset,
                    bottom = Dimens.paddingMedium + bottomInset
                )
        )
    }
}
