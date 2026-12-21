package com.scaevo.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.scaevo.data.db.entity.BlockedApp
import kotlinx.coroutines.flow.Flow

@Dao
interface BlockedAppDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(app: BlockedApp)

    @Delete
    suspend fun delete(app: BlockedApp)

    @Update
    suspend fun update(app: BlockedApp)

    @Query("SELECT * FROM blocked_apps ORDER BY app_label ASC")
    fun getAllBlocked(): Flow<List<BlockedApp>>
}
