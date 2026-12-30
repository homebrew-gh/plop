package com.plop.app.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_tags")
data class CachedTagEntity(
    @PrimaryKey val id: String,
    val sortOrder: Int,
    val pinned: Boolean,
    val json: String,
)

@Entity(tableName = "cached_jobs")
data class CachedJobEntity(
    @PrimaryKey val id: String,
    val createdUtc: String,
    val status: String,
    val json: String,
)

@Entity(tableName = "cached_drops")
data class CachedDropEntity(
    @PrimaryKey val id: String,
    val createdUtc: String,
    val state: String,
    val json: String,
)

@Entity(tableName = "pending_plops")
data class PendingPlopEntity(
    @PrimaryKey val externalId: String,
    val householdSlug: String,
    val tagId: String?,
    val tagSlugLabel: String?,
    val note: String,
    val visibility: String,
    val filesJson: String,
    val status: String, // queued | uploading | failed
    val errorMessage: String? = null,
    val createdAtMs: Long,
)

@Dao
interface PlopDao {
    @Query("SELECT * FROM cached_tags ORDER BY pinned DESC, sortOrder ASC, id ASC")
    fun observeTags(): Flow<List<CachedTagEntity>>

    @Query("DELETE FROM cached_tags")
    suspend fun clearTags()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTags(items: List<CachedTagEntity>)

    @Query("SELECT * FROM cached_jobs ORDER BY createdUtc DESC, id DESC")
    fun observeJobs(): Flow<List<CachedJobEntity>>

    @Query("DELETE FROM cached_jobs")
    suspend fun clearJobs()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJobs(items: List<CachedJobEntity>)

    @Query("SELECT * FROM cached_drops ORDER BY createdUtc DESC, id DESC")
    fun observeDrops(): Flow<List<CachedDropEntity>>

    @Query("DELETE FROM cached_drops")
    suspend fun clearDrops()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDrops(items: List<CachedDropEntity>)

    @Query("SELECT * FROM pending_plops ORDER BY createdAtMs ASC")
    fun observePending(): Flow<List<PendingPlopEntity>>

    @Query("SELECT * FROM pending_plops WHERE status IN ('queued', 'uploading') ORDER BY createdAtMs ASC")
    suspend fun listActionablePending(): List<PendingPlopEntity>

    @Query("SELECT * FROM pending_plops WHERE externalId = :externalId LIMIT 1")
    suspend fun getPending(externalId: String): PendingPlopEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPending(item: PendingPlopEntity)

    @Query("UPDATE pending_plops SET status = :status, errorMessage = :error WHERE externalId = :externalId")
    suspend fun updatePendingStatus(externalId: String, status: String, error: String?)

    @Query("DELETE FROM pending_plops WHERE externalId = :externalId")
    suspend fun deletePending(externalId: String)

    @Query("SELECT COUNT(*) FROM pending_plops")
    suspend fun countPending(): Int

    @Query("DELETE FROM pending_plops")
    suspend fun clearPending()
}

@Database(
    entities = [
        CachedTagEntity::class,
        CachedJobEntity::class,
        CachedDropEntity::class,
        PendingPlopEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class PlopDatabase : RoomDatabase() {
    abstract fun dao(): PlopDao

    companion object {
        fun build(context: Context): PlopDatabase =
            Room.databaseBuilder(context, PlopDatabase::class.java, "plop_cache.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
