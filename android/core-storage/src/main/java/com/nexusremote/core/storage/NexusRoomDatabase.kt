package com.nexusremote.core.storage

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface NexusDao {
    @Query("SELECT * FROM paired_pcs ORDER BY lastConnectedMs DESC")
    fun observePairedPcs(): Flow<List<PairedPcEntity>>

    @Query("SELECT * FROM paired_pcs WHERE hostId = :hostId LIMIT 1")
    suspend fun getPairedPc(hostId: String): PairedPcEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPairedPc(pc: PairedPcEntity)

    @Query("DELETE FROM paired_pcs WHERE hostId = :hostId")
    suspend fun deletePairedPc(hostId: String)

    @Query("SELECT * FROM transfer_history ORDER BY id DESC LIMIT 50")
    fun observeTransfers(): Flow<List<TransferHistoryEntity>>

    @Insert
    suspend fun insertTransfer(item: TransferHistoryEntity)

    @Query("SELECT * FROM link_history ORDER BY id DESC LIMIT 40")
    fun observeLinks(): Flow<List<LinkHistoryEntity>>

    @Insert
    suspend fun insertLink(item: LinkHistoryEntity)

    @Query("SELECT * FROM gamepad_profiles ORDER BY name ASC")
    fun observeGamepadProfiles(): Flow<List<GamepadProfileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGamepadProfile(profile: GamepadProfileEntity)
}

@Database(
    entities = [
        PairedPcEntity::class,
        TransferHistoryEntity::class,
        LinkHistoryEntity::class,
        GamepadProfileEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class NexusRoomDatabase : RoomDatabase() {
    abstract fun dao(): NexusDao
}
