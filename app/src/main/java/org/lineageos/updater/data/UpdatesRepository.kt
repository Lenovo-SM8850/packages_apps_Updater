/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.updater.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import org.lineageos.updater.data.source.local.UpdatesLocalDataSource
import org.lineageos.updater.data.source.network.UpdatesNetworkDataSource
import org.lineageos.updater.data.source.network.toUpdate
import org.lineageos.updater.deviceinfo.DeviceInfoUtils
import org.lineageos.updater.notifications.NotificationHelper
import org.lineageos.updater.util.NetworkMonitor
import java.io.IOException

private const val TAG = "UpdatesRepository"

class UpdatesRepository(
    private val networkMonitor: NetworkMonitor,
    private val notificationHelper: NotificationHelper,
    private val networkDataSource: UpdatesNetworkDataSource,
    private val localDataSource: UpdatesLocalDataSource,
) {
    private val mutex = Mutex()

    fun observeLocalUpdates(): Flow<List<Update>> = localDataSource.observeUpdates()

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
        if (!networkMonitor.currentNetworkState.isOnline) return@withLock null

        val localUpdates = withContext(Dispatchers.IO) {
            localDataSource.getUpdates()
        }.associateBy { it.downloadId }

        withContext(Dispatchers.IO) {
            localUpdates.values.filter {
                it.downloadId != Update.LOCAL_ID && !filterUpdates(it)
            }.forEach {
                it.file?.delete()
                localDataSource.removeUpdate(it.downloadId)
            }
        }

        val networkUpdates = withContext(Dispatchers.IO) {
            networkDataSource.fetchUpdates().map { it.toUpdate() }.filter { filterUpdates(it) }
        }

        val networkIds = networkUpdates.map { it.downloadId }.toSet()

        withContext(Dispatchers.IO) {
            networkUpdates.forEach { localDataSource.mergeOffer(it) }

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

        System.currentTimeMillis()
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

        if (!update.type.equals(DeviceInfoUtils.releaseType, ignoreCase = true)) {
            Log.d(TAG, "${update.name} has type ${update.type}")
            return false
        }
        return true
    }
}
