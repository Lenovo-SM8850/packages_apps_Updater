/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.updater

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.evolution.updater.data.ChangelogState
import org.evolution.updater.data.SupportInfo
import org.evolution.updater.data.Update
import org.evolution.updater.deviceinfo.DeviceInfoUtils
import org.evolution.updater.updatescheck.UpdatesCheckModel
import org.evolution.updater.updatescheck.UpdatesCheckState

private const val TAG = "UpdatesViewModel"

class UpdatesViewModel(
    application: Application,
) : AndroidViewModel(application) {
    data class UiState(
        val updates: List<Update> = emptyList(),
        val isCheckingForUpdates: Boolean = false,
        val isOnline: Boolean = true,
        val lastCheckedTimestamp: Long = 0L,
        val hasUpdateCheckFailed: Boolean = false,
        val changelogState: ChangelogState = ChangelogState.Idle,
        val loadedChangelogBuild: Long? = null,
        val publishedBuildTimestamp: Long = 0L,
        val supportInfo: SupportInfo = SupportInfo(),
    ) {
        val offeredUpdateId: String? = updates.firstOrNull {
            it.downloadId != Update.LOCAL_ID && it.timestamp == publishedBuildTimestamp
        }?.downloadId

        /**
         * Timestamp of the build the server has a changelog for, or null when that build is
         * neither offered nor installed.
         */
        val changelogBuild: Long? = publishedBuildTimestamp.takeIf {
            it > 0L && (offeredUpdateId != null || it == DeviceInfoUtils.buildDateTimestamp)
        }

        val updatesCheckModel = UpdatesCheckModel(
            state = when {
                isCheckingForUpdates -> UpdatesCheckState.Checking
                !isOnline -> UpdatesCheckState.NoInternet
                hasUpdateCheckFailed -> UpdatesCheckState.Error
                else -> UpdatesCheckState.Idle
            },
            lastCheckedTimestamp = lastCheckedTimestamp,
            canCheckForUpdates = isOnline && !isCheckingForUpdates,
        )
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    val uiStateLive: LiveData<UiState> = _uiState.asLiveData()

    private val updaterApplication = getApplication<UpdaterApplication>()
    private val repository = updaterApplication.updatesRepository
    private val appStateRepository = updaterApplication.appStateRepository
    private val changelogRepository = updaterApplication.changelogRepository
    private val networkMonitor = updaterApplication.networkMonitor
    private var changelogJob: Job? = null

    init {
        viewModelScope.launch {
            appStateRepository.lastCheckedTimestampFlow.collect { ts ->
                _uiState.update { it.copy(lastCheckedTimestamp = ts) }
            }
        }

        viewModelScope.launch {
            appStateRepository.supportInfoFlow.collect { supportInfo ->
                _uiState.update { it.copy(supportInfo = supportInfo) }
            }
        }

        viewModelScope.launch {
            appStateRepository.publishedBuildTimestampFlow.collect { timestamp ->
                _uiState.update { it.copy(publishedBuildTimestamp = timestamp) }
                loadOfferedChangelog()
            }
        }

        viewModelScope.launch {
            repository.observeLocalUpdates().collect { updates ->
                _uiState.update { it.copy(updates = updates) }
                loadOfferedChangelog()
            }
        }

        viewModelScope.launch {
            networkMonitor.networkState
                .distinctUntilChangedBy { it.isOnline }
                .collect { networkState ->
                    _uiState.update { it.copy(isOnline = networkState.isOnline) }
                }
        }
    }

    fun fetchUpdates() {
        if (_uiState.value.isCheckingForUpdates) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingForUpdates = true,
                    hasUpdateCheckFailed = false,
                )
            }
            try {
                val fetchedAt = repository.fetchUpdates()
                fetchedAt?.let { fetchedAt ->
                    appStateRepository.setLastCheckedTimestamp(fetchedAt)
                }
                _uiState.update { it.copy(isCheckingForUpdates = false) }
                if (_uiState.value.offeredUpdateId != null) {
                    loadChangelog(refresh = fetchedAt == null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to fetch updates", e)
                _uiState.update {
                    it.copy(
                        isCheckingForUpdates = false,
                        hasUpdateCheckFailed = true,
                    )
                }
                loadOfferedChangelog()
            }
        }
    }

    // Runs on every change of the stored updates, so a failed load waits for a retry instead.
    private fun loadOfferedChangelog() {
        val state = _uiState.value
        // A running check loads it at its end.
        if (state.isCheckingForUpdates) return
        if (state.offeredUpdateId != null && state.loadedChangelogBuild != state.changelogBuild) {
            loadChangelog()
        }
    }

    /**
     * Loads the changelog of [UiState.changelogBuild]. With [refresh], first checks that the
     * server still has that build, as the changelog of a newer one replaces it.
     */
    fun loadChangelog(refresh: Boolean = true) {
        val state = _uiState.value
        val build = state.changelogBuild ?: return
        if (state.loadedChangelogBuild == build &&
            (changelogJob?.isActive == true || state.changelogState is ChangelogState.Loaded)
        ) {
            return
        }
        changelogJob?.cancel()
        changelogJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    changelogState = ChangelogState.Loading,
                    loadedChangelogBuild = build,
                )
            }
            val changelogState = try {
                if (refresh) {
                    repository.fetchUpdates() ?: throw IOException("No network")
                    // The new timestamp reaches the state on its own and starts over.
                    if (appStateRepository.publishedBuildTimestampFlow.first() != build) {
                        return@launch
                    }
                }
                changelogRepository.fetchChangelog(build)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to fetch changelog", e)
                ChangelogState.Error
            }
            // A cancelled request can still end with an exception of its own.
            ensureActive()
            _uiState.update { it.copy(changelogState = changelogState) }
        }
    }
}
