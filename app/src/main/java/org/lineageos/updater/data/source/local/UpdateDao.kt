/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.updater.data.source.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * DAO for the updates table.
 */
@Dao
interface UpdateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrReplace(update: UpdateEntity)

    @Query("SELECT * FROM updates WHERE download_id = :downloadId")
    fun getById(downloadId: String): UpdateEntity?

    @Transaction
    fun mergeOffer(offer: UpdateEntity) {
        // The download may have started while the network request was in flight.
        val current = getById(offer.downloadId)
        insertOrReplace(
            if (current != null && current.status > 0) {
                offer.copy(status = current.status, path = current.path)
            } else {
                offer
            }
        )
    }

    @Query("DELETE FROM updates WHERE download_id = :downloadId")
    fun delete(downloadId: String)

    @Query("DELETE FROM updates WHERE download_id = :downloadId AND status = 0")
    fun deleteOffer(downloadId: String)

    @Query("UPDATE updates SET status = :status WHERE download_id = :downloadId")
    fun changeStatus(downloadId: String, status: Int)

    @Query("SELECT * FROM updates ORDER BY timestamp DESC")
    fun getUpdates(): List<UpdateEntity>

    @Query("SELECT * FROM updates ORDER BY timestamp DESC")
    fun observeUpdates(): Flow<List<UpdateEntity>>
}
