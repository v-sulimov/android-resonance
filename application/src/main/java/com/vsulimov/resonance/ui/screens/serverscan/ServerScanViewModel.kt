package com.vsulimov.resonance.ui.screens.serverscan

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vsulimov.libsubsonic.SubsonicClient
import com.vsulimov.libsubsonic.data.response.scan.ScanStatus
import com.vsulimov.libsubsonic.data.result.SubsonicResult
import com.vsulimov.libsubsonic.data.result.error.SubsonicError
import com.vsulimov.libsubsonic.data.result.error.SubsonicErrorCode
import com.vsulimov.resonance.R
import com.vsulimov.resonance.core.ui.UiText
import com.vsulimov.resonance.core.ui.appContainer
import com.vsulimov.resonance.core.utils.ErrorMapper
import com.vsulimov.resonance.data.settings.SettingsRepository
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel responsible for querying Subsonic media library scan status, polling live progress
 * while a scan is active, and triggering new scans on the server.
 *
 * @property settingsRepository Repository exposing reactive strict offline mode state.
 * @property getSubsonicClient Provider returning the currently authenticated [SubsonicClient].
 */
class ServerScanViewModel(
    private val settingsRepository: SettingsRepository,
    private val getSubsonicClient: () -> SubsonicClient?
) : ViewModel() {

    private val _uiState = MutableStateFlow(ServerScanUiState())

    /** Exposes immutable UI state for the Server Library Scan screen. */
    val uiState: StateFlow<ServerScanUiState> = _uiState.asStateFlow()

    private val _uiEvents = Channel<UiText>(Channel.BUFFERED)

    /** One-shot UI feedback events meant to be displayed via Snackbar. */
    val uiEvents: Flow<UiText> = _uiEvents.receiveAsFlow()

    private var fetchJob: Job? = null
    private var startScanJob: Job? = null
    private var pollingJob: Job? = null
    private var postStartVerifyJob: Job? = null
    private var isInForeground: Boolean = false
    private var hasStoppedOnce: Boolean = false
    private var hasLoadedOnce: Boolean = false
    private var pendingPostStartVerification: Boolean = false

    init {
        observeOfflineMode()
    }

    /**
     * Updates whether the screen is currently visible in the foreground, pausing background
     * status polling on stop and resuming live progress checks when returning to the foreground.
     *
     * @param isForeground True when the screen lifecycle is at least started, false when stopped.
     */
    fun onForegroundChanged(isForeground: Boolean) {
        if (isInForeground == isForeground) return
        isInForeground = isForeground
        if (isForeground) {
            val shouldPollImmediately = hasStoppedOnce
            hasStoppedOnce = false
            if (!_uiState.value.isOfflineMode) {
                if (_uiState.value.isScanning) {
                    startPolling(immediateFirstPoll = shouldPollImmediately)
                } else if (pendingPostStartVerification) {
                    schedulePostStartVerification(immediate = shouldPollImmediately)
                }
            }
        } else {
            hasStoppedOnce = true
            stopPolling()
            postStartVerifyJob?.cancel()
            postStartVerifyJob = null
        }
    }

    /**
     * Triggers an initial load or retry of the server scan status when online.
     */
    fun retry() {
        val state = _uiState.value
        if (state.isOfflineMode || state.isStartingScan || fetchJob?.isActive == true) return
        loadScanStatus(showFullScreenLoading = true)
    }

    /**
     * Manually refreshes the server scan status while keeping visible content on screen.
     */
    fun refreshStatus() {
        val state = _uiState.value
        if (!canRefreshStatus(state)) return
        val showFullScreenLoading = state.error != null || !hasLoadedOnce
        loadScanStatus(showFullScreenLoading = showFullScreenLoading)
    }

    /**
     * Initiates a new media library scan on the connected Subsonic server via `startScan()`.
     */
    fun startScan() {
        if (!canStartScan(_uiState.value)) return

        cancelStatusJobs()
        pendingPostStartVerification = false
        _uiState.update {
            it.copy(
                isStartingScan = true,
                isRefreshing = false,
                error = null
            )
        }

        startScanJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) {
                _uiState.update { it.copy(isStartingScan = false) }
                return@launch
            }

            val client = getSubsonicClient()
            if (client == null) {
                _uiState.update { it.copy(isStartingScan = false) }
                _uiEvents.trySend(UiText.StringResource(R.string.status_error_auth_failed))
                return@launch
            }

            val result = try {
                withContext(Dispatchers.IO) {
                    client.startScan()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to start server library scan (${e::class.java.simpleName})")
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isStartingScan = false) }
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
                return@launch
            }

            if (settingsRepository.isOfflineModeEnabledSync()) return@launch

            when (result) {
                is SubsonicResult.Success -> handleStartScanSuccess(result.data.scanStatus)

                is SubsonicResult.Failure -> {
                    Log.w(TAG, "Server rejected startScan (code=${result.error.code})")
                    _uiState.update { it.copy(isStartingScan = false) }
                    _uiEvents.trySend(ErrorMapper.formatError(result.error))
                }
            }
        }
    }

    /**
     * Enables strict offline mode from the network error state fallback action.
     */
    fun switchToOfflineMode() {
        settingsRepository.setOfflineModeEnabled(true)
    }

    /**
     * Disables strict offline mode when confirmed from the top bar offline indicator dialog.
     */
    fun turnOffOfflineMode() {
        settingsRepository.setOfflineModeEnabled(false)
    }

    /**
     * Observes strict offline mode changes, halting all network activity when offline and
     * loading live scan status upon entering online mode.
     */
    private fun observeOfflineMode() {
        viewModelScope.launch {
            settingsRepository.isOfflineModeEnabledState
                .collect { isOffline ->
                    if (isOffline) {
                        cancelAllNetworkJobs()
                        hasLoadedOnce = false
                        _uiState.update {
                            it.copy(
                                isOfflineMode = true,
                                isLoading = false,
                                isRefreshing = false,
                                isScanning = false,
                                isStartingScan = false,
                                error = null
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isOfflineMode = false,
                                error = null
                            )
                        }
                        loadScanStatus(showFullScreenLoading = !hasLoadedOnce)
                    }
                }
        }
    }

    /**
     * Fetches the current scan status from the Subsonic server via `getScanStatus()`.
     *
     * @param showFullScreenLoading True to display full-screen loading; false to show non-blocking refresh state.
     */
    private fun loadScanStatus(showFullScreenLoading: Boolean) {
        if (settingsRepository.isOfflineModeEnabledSync()) return
        fetchJob?.cancel()
        postStartVerifyJob?.cancel()
        postStartVerifyJob = null
        pendingPostStartVerification = false
        _uiState.update {
            it.copy(
                isLoading = showFullScreenLoading,
                isRefreshing = !showFullScreenLoading,
                error = if (showFullScreenLoading) null else it.error
            )
        }

        fetchJob = viewModelScope.launch {
            if (settingsRepository.isOfflineModeEnabledSync()) return@launch

            val client = getSubsonicClient()
            if (client == null) {
                handleFetchFailure(
                    errorText = UiText.StringResource(R.string.status_error_auth_failed),
                    showFullScreenError = showFullScreenLoading
                )
                return@launch
            }

            val result = try {
                withContext(Dispatchers.IO) {
                    client.getScanStatus()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to fetch server scan status (${e::class.java.simpleName})")
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    handleFetchFailure(
                        errorText = ErrorMapper.formatError(e),
                        showFullScreenError = showFullScreenLoading
                    )
                }
                return@launch
            }

            if (settingsRepository.isOfflineModeEnabledSync()) return@launch

            when (result) {
                is SubsonicResult.Success -> applyFetchedScanStatus(result.data.scanStatus)

                is SubsonicResult.Failure -> {
                    Log.w(TAG, "Server returned getScanStatus error (code=${result.error.code})")
                    handleFetchFailure(
                        errorText = ErrorMapper.formatError(result.error),
                        showFullScreenError = showFullScreenLoading
                    )
                }
            }
        }
    }

    /**
     * Applies a successful `getScanStatus` response and coordinates polling or completion feedback.
     */
    private fun applyFetchedScanStatus(status: ScanStatus) {
        val previousState = _uiState.value
        val didJustComplete = previousState.isScanning && !status.scanning
        val normalizedCount = status.count?.coerceAtLeast(0L)
        hasLoadedOnce = true

        _uiState.update {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                isScanning = status.scanning,
                scannedCount = normalizedCount ?: it.scannedCount,
                hasCompletedScanInSession = didJustComplete || (it.hasCompletedScanInSession && !status.scanning),
                error = null
            )
        }

        if (status.scanning) {
            if (isInForeground) {
                startPolling(immediateFirstPoll = false)
            }
        } else {
            stopPolling()
            if (didJustComplete) {
                _uiEvents.trySend(UiText.StringResource(R.string.server_scan_completed_message))
            }
        }
    }

    /**
     * Applies a successful `startScan` response and starts live status polling or delayed verification.
     */
    private fun handleStartScanSuccess(status: ScanStatus) {
        val normalizedCount = status.count?.coerceAtLeast(0L)
        hasLoadedOnce = true

        if (status.scanning) {
            pendingPostStartVerification = false
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isStartingScan = false,
                    isScanning = true,
                    scannedCount = normalizedCount ?: it.scannedCount,
                    hasCompletedScanInSession = false,
                    error = null
                )
            }
            _uiEvents.trySend(UiText.StringResource(R.string.server_scan_started_message))
            if (isInForeground) {
                startPolling(immediateFirstPoll = false)
            }
        } else {
            pendingPostStartVerification = true
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isStartingScan = true,
                    isScanning = false,
                    scannedCount = normalizedCount ?: it.scannedCount,
                    hasCompletedScanInSession = false,
                    error = null
                )
            }
            _uiEvents.trySend(UiText.StringResource(R.string.server_scan_started_message))
            if (isInForeground) {
                schedulePostStartVerification()
            }
        }
    }

    /**
     * Performs a single `getScanStatus()` verification check when a server returns `scanning = false`
     * immediately after `startScan()` while launching its background scanner asynchronously.
     *
     * @param immediate True to check immediately (e.g. upon returning to the foreground), false to wait [POST_START_VERIFY_DELAY].
     */
    private fun schedulePostStartVerification(immediate: Boolean = false) {
        postStartVerifyJob?.cancel()
        postStartVerifyJob = viewModelScope.launch {
            if (!immediate) {
                delay(POST_START_VERIFY_DELAY)
            }
            if (!isInForeground || settingsRepository.isOfflineModeEnabledSync()) return@launch
            val client = getSubsonicClient()
            if (client == null) {
                pendingPostStartVerification = false
                _uiState.update { it.copy(isStartingScan = false) }
                _uiEvents.trySend(UiText.StringResource(R.string.status_error_auth_failed))
                return@launch
            }
            val result = try {
                withContext(Dispatchers.IO) {
                    client.getScanStatus()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Post-start scan verification failed (${e::class.java.simpleName})")
                pendingPostStartVerification = false
                if (!settingsRepository.isOfflineModeEnabledSync()) {
                    _uiState.update { it.copy(isStartingScan = false) }
                    _uiEvents.trySend(ErrorMapper.formatError(e))
                }
                return@launch
            }
            if (!isInForeground || settingsRepository.isOfflineModeEnabledSync()) return@launch
            pendingPostStartVerification = false
            when (result) {
                is SubsonicResult.Success -> {
                    val verifiedStatus = result.data.scanStatus
                    val normalizedCount = verifiedStatus.count?.coerceAtLeast(0L)
                    _uiState.update {
                        it.copy(
                            isStartingScan = false,
                            isScanning = verifiedStatus.scanning,
                            scannedCount = normalizedCount ?: it.scannedCount,
                            hasCompletedScanInSession = !verifiedStatus.scanning
                        )
                    }
                    if (verifiedStatus.scanning) {
                        startPolling(immediateFirstPoll = false)
                    } else {
                        _uiEvents.trySend(UiText.StringResource(R.string.server_scan_completed_message))
                    }
                }

                is SubsonicResult.Failure -> {
                    Log.w(TAG, "Post-start scan verification error (code=${result.error.code})")
                    _uiState.update { it.copy(isStartingScan = false) }
                    _uiEvents.trySend(ErrorMapper.formatError(result.error))
                }
            }
        }
    }

    /**
     * Starts periodic polling of `getScanStatus()` while a scan is active and the screen is in the foreground.
     *
     * @param immediateFirstPoll True to poll immediately before waiting [POLL_INTERVAL].
     */
    private fun startPolling(immediateFirstPoll: Boolean) {
        if (pollingJob?.isActive == true || !isInForeground || settingsRepository.isOfflineModeEnabledSync()) {
            return
        }

        pollingJob = viewModelScope.launch {
            var waitBeforePoll = !immediateFirstPoll
            var consecutiveFailures = 0

            while (isActive && isInForeground && !settingsRepository.isOfflineModeEnabledSync()) {
                if (waitBeforePoll) {
                    delay(POLL_INTERVAL)
                }
                waitBeforePoll = true

                if (!isInForeground || settingsRepository.isOfflineModeEnabledSync()) break

                val client = getSubsonicClient()
                if (client == null) {
                    abortPollingWithError(UiText.StringResource(R.string.status_error_auth_failed))
                    break
                }

                val pollResult = try {
                    withContext(Dispatchers.IO) {
                        client.getScanStatus()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Scan status poll failed (${e::class.java.simpleName})")
                    consecutiveFailures++
                    if (consecutiveFailures >= MAX_CONSECUTIVE_POLL_FAILURES &&
                        !settingsRepository.isOfflineModeEnabledSync()
                    ) {
                        abortPollingWithError(ErrorMapper.formatError(e))
                        break
                    }
                    continue
                }

                if (settingsRepository.isOfflineModeEnabledSync()) break

                when (pollResult) {
                    is SubsonicResult.Success -> {
                        consecutiveFailures = 0
                        val status = pollResult.data.scanStatus
                        val normalizedCount = status.count?.coerceAtLeast(0L)
                        if (status.scanning) {
                            _uiState.update {
                                it.copy(
                                    isScanning = true,
                                    scannedCount = normalizedCount ?: it.scannedCount,
                                    error = null
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isScanning = false,
                                    scannedCount = normalizedCount ?: it.scannedCount,
                                    hasCompletedScanInSession = true,
                                    error = null
                                )
                            }
                            _uiEvents.trySend(UiText.StringResource(R.string.server_scan_completed_message))
                            break
                        }
                    }

                    is SubsonicResult.Failure -> {
                        Log.w(TAG, "Scan status poll returned error (code=${pollResult.error.code})")
                        consecutiveFailures++
                        if (pollResult.error.isAuthError() || consecutiveFailures >= MAX_CONSECUTIVE_POLL_FAILURES) {
                            abortPollingWithError(ErrorMapper.formatError(pollResult.error))
                            break
                        }
                    }
                }
            }
        }
    }

    /** Cancels any concurrent manual fetch and surfaces a terminal polling error state. */
    private fun abortPollingWithError(errorText: UiText) {
        fetchJob?.cancel()
        fetchJob = null
        _uiState.update {
            it.copy(
                isRefreshing = false,
                isScanning = false,
                error = errorText
            )
        }
    }

    /** Updates state or emits a snackbar after a failed `getScanStatus` call. */
    private fun handleFetchFailure(errorText: UiText, showFullScreenError: Boolean) {
        if (showFullScreenError) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isScanning = false,
                    error = errorText
                )
            }
        } else {
            _uiState.update { it.copy(isRefreshing = false) }
            _uiEvents.trySend(errorText)
        }
    }

    /** Stops active polling without cancelling manual fetch or start jobs. */
    private fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    /** Cancels background status polling, fetch, and post-start verification jobs. */
    private fun cancelStatusJobs() {
        fetchJob?.cancel()
        fetchJob = null
        stopPolling()
        postStartVerifyJob?.cancel()
        postStartVerifyJob = null
    }

    /** Cancels all in-flight network jobs when switching to offline mode. */
    private fun cancelAllNetworkJobs() {
        pendingPostStartVerification = false
        cancelStatusJobs()
        startScanJob?.cancel()
        startScanJob = null
    }

    /** Returns true when a manual scan status refresh is allowed for the given [state]. */
    private fun canRefreshStatus(state: ServerScanUiState): Boolean = !state.isOfflineMode &&
        !state.isLoading &&
        !state.isRefreshing &&
        !state.isStartingScan &&
        fetchJob?.isActive != true

    /** Returns true when starting a new server library scan is allowed for the given [state]. */
    private fun canStartScan(state: ServerScanUiState): Boolean = !state.isOfflineMode &&
        !state.isLoading &&
        !state.isStartingScan &&
        !state.isScanning &&
        startScanJob?.isActive != true

    /** Returns true when this [SubsonicError] indicates an authentication or authorization failure. */
    private fun SubsonicError.isAuthError(): Boolean = code == SubsonicErrorCode.WRONG_CREDENTIALS ||
        code == SubsonicErrorCode.WRONG_CREDENTIALS_LEGACY ||
        code == SubsonicErrorCode.NOT_AUTHORIZED

    override fun onCleared() {
        cancelAllNetworkJobs()
    }

    companion object {
        private const val TAG = "ServerScanViewModel"

        /** Polling interval while a server library scan is actively running. */
        private val POLL_INTERVAL = 2.seconds

        /** Follow-up delay to confirm server scan startup when initial flag is false. */
        private val POST_START_VERIFY_DELAY = 1.seconds

        /** Maximum consecutive poll errors allowed before surfacing an error state to the user. */
        private const val MAX_CONSECUTIVE_POLL_FAILURES = 3

        /**
         * Returns a [ViewModelProvider.Factory] for [ServerScanViewModel].
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContainer = this.appContainer
                ServerScanViewModel(
                    settingsRepository = appContainer.settingsRepository,
                    getSubsonicClient = appContainer::getAuthenticatedSubsonicClient
                )
            }
        }
    }
}
