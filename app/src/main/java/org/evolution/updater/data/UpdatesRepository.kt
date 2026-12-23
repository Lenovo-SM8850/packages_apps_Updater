/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.evolution.updater.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import org.evolution.updater.data.source.local.UpdatesLocalDataSource
import org.evolution.updater.data.source.network.UpdatesNetworkDataSource
import org.evolution.updater.data.source.network.toSupportInfo
import org.evolution.updater.data.source.network.toUpdate
import org.evolution.updater.deviceinfo.DeviceInfoUtils
import org.evolution.updater.notifications.NotificationHelper
import org.evolution.updater.util.NetworkMonitor
import org.evolution.updater.util.SystemUpdateInfoPublisher
import java.io.IOException

private const val TAG = "UpdatesRepository"

class UpdatesRepository(
    private val networkMonitor: NetworkMonitor,
    private val notificationHelper: NotificationHelper,
    private val networkDataSource: UpdatesNetworkDataSource,
    private val localDataSource: UpdatesLocalDataSource,
    private val systemUpdateInfoPublisher: SystemUpdateInfoPublisher,
    private val appStateRepository: AppStateRepository,
) {
    private val mutex = Mutex()

    fun observeLocalUpdates(): Flow<List<Update>> = localDataSource.observeUpdates()
        .map { updates -> updates.filter { isShown(it) } }
        .flowOn(Dispatchers.IO)

    suspend fun removeObsoleteUpdates() = mutex.withLock {
        removeObsoleteUpdatesLocked()
        systemUpdateInfoPublisher.publish()
    }

    private suspend fun removeObsoleteUpdatesLocked(): List<Update> = withContext(Dispatchers.IO) {
        val updates = localDataSource.getUpdates()
        val (available, obsolete) = updates.partition { isShown(it) }
        obsolete.forEach {
            if (it.downloadId != Update.LOCAL_ID) it.file?.delete()
            localDataSource.removeUpdate(it.downloadId)
        }
        if (available.none { it.downloadId != Update.LOCAL_ID }) {
            notificationHelper.cancelNewUpdatesNotification()
        }
        available
    }

    /**
     * Fetches available updates from the server, syncs the local database, and posts a
     * notification for new updates on background checks. Callers observe [observeLocalUpdates]
     * for results.
     *
     * @return the timestamp of the fetch, or null if skipped due to no network.
     * @throws IOException on network or HTTP errors.
     * @throws SerializationException if the response cannot be parsed.
     */
    suspend fun fetchUpdates(notifyNew: Boolean = false): Long? = mutex.withLock {
        val localUpdates = removeObsoleteUpdatesLocked().associateBy { it.downloadId }
        if (!networkMonitor.currentNetworkState.isOnline) {
            systemUpdateInfoPublisher.publish()
            return@withLock null
        }

        val networkResponse = withContext(Dispatchers.IO) {
            networkDataSource.fetchUpdates()
        }
        val newestBuild = networkResponse.maxByOrNull { it.timestamp }
        appStateRepository.setSupportInfo(newestBuild?.toSupportInfo() ?: SupportInfo())
        val networkUpdates = networkResponse.map { it.toUpdate() }.filter { filterUpdates(it) }

        val networkIds = networkUpdates.map { it.downloadId }.toSet()

        withContext(Dispatchers.IO) {
            networkUpdates.forEach { localDataSource.mergeOffer(it) }
            // Changes the shown changelog, so the build it belongs to has to be stored first.
            appStateRepository.setPublishedBuildTimestamp(newestBuild?.timestamp ?: 0L)

            // A successful response can withdraw the last offer. A download may
            // have started during the request, so check its status in the DELETE.
            localUpdates.values.filter {
                it.downloadId !in networkIds && it.downloadId != Update.LOCAL_ID &&
                    it.downloadUrl != null
            }.forEach { localDataSource.removeOffer(it.downloadId) }
        }
        if (networkIds.isEmpty()) {
            notificationHelper.cancelNewUpdatesNotification()
        } else if (notifyNew && networkIds.any { it !in localUpdates }) {
            notificationHelper.showNewUpdatesNotification()
        }
        systemUpdateInfoPublisher.publish()

        System.currentTimeMillis()
    }

    // Imported packages stay listed, with their blocked reason, whatever their timestamp.
    private fun isShown(update: Update): Boolean =
        if (update.downloadId == Update.LOCAL_ID) {
            true
        } else {
            filterUpdates(update)
        }

    private fun filterUpdates(update: Update): Boolean {
        val isCurrentBuild = update.timestamp == DeviceInfoUtils.buildDateTimestamp
        val isOlderBuild = update.timestamp < DeviceInfoUtils.buildDateTimestamp

        if (!DeviceInfoUtils.isDowngradingAllowed && (isOlderBuild || isCurrentBuild)) {
            Log.d(TAG, "${update.name} is not newer than the current build")
            return false
        }

        if (update.osSdkLevel < DeviceInfoUtils.sdkLevel) {
            Log.d(TAG, "${update.name} is older than current Android version")
            return false
        }
        return true
    }
}
