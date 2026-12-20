package com.paper.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Metadata only. The index never owns file content: deleting a row never touches the real file,
 * and every row is re-validated against the file system when shown.
 */
@Entity(tableName = "recent_files")
data class RecentFileEntity(
    @PrimaryKey val key: String,          // absolute path, or content URI for external files
    val name: String,
    val path: String?,                    // null for content:// sources
    val uri: String?,
    val format: String,                   // DocFormat name
    val parent: String?,
    val size: Long,
    val lastOpened: Long,
)

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val path: String,
    val name: String,
    val isDirectory: Boolean,
    val addedAt: Long,
)

@Entity(tableName = "trash", indices = [Index("deletedAt")])
data class TrashEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val originalPath: String,
    val trashPath: String,
    val isDirectory: Boolean,
    val size: Long,
    val deletedAt: Long,
)

@Entity(tableName = "recent_folders")
data class RecentFolderEntity(
    @PrimaryKey val path: String,
    val name: String,
    val lastVisited: Long,
)

/**
 * A document opened from another app (content:// URI). Persisted so that edits survive process
 * death: the working copy lives in app storage and the origin is remembered for "save back".
 */
@Entity(tableName = "external_sessions")
data class ExternalSessionEntity(
    @PrimaryKey val id: String,
    val sourceUri: String,
    val displayName: String,
    val workingPath: String,
    val mime: String?,
    val origin: String,          // SourceOrigin name
    val openedAt: Long,
    val modifiedAt: Long,        // last time the working copy was changed in Paper
    val savedAt: Long,           // last time it was written back / saved as
)

@Dao
interface RecentDao {
    @Query("SELECT * FROM recent_files ORDER BY lastOpened DESC LIMIT :limit")
    fun observe(limit: Int = 60): Flow<List<RecentFileEntity>>

    @Upsert
    suspend fun upsert(e: RecentFileEntity)

    @Query("DELETE FROM recent_files WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("UPDATE recent_files SET `key` = :newPath, path = :newPath, name = :newName, parent = :parent WHERE `key` = :oldPath")
    suspend fun rename(oldPath: String, newPath: String, newName: String, parent: String?)

    @Query("DELETE FROM recent_files")
    suspend fun clear()
}

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun observe(): Flow<List<FavoriteEntity>>

    @Query("SELECT path FROM favorites")
    fun observePaths(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(e: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE path = :path")
    suspend fun remove(path: String)

    @Query("UPDATE favorites SET path = :newPath, name = :newName WHERE path = :oldPath")
    suspend fun rename(oldPath: String, newPath: String, newName: String)
}

@Dao
interface TrashDao {
    @Query("SELECT * FROM trash ORDER BY deletedAt DESC")
    fun observe(): Flow<List<TrashEntity>>

    @Query("SELECT * FROM trash ORDER BY deletedAt DESC")
    suspend fun all(): List<TrashEntity>

    @Query("SELECT * FROM trash WHERE id = :id")
    suspend fun get(id: Long): TrashEntity?

    @Insert
    suspend fun insert(e: TrashEntity): Long

    @Query("DELETE FROM trash WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM trash WHERE deletedAt < :before")
    suspend fun olderThan(before: Long): List<TrashEntity>
}

@Dao
interface RecentFolderDao {
    @Query("SELECT * FROM recent_folders ORDER BY lastVisited DESC LIMIT :limit")
    fun observe(limit: Int = 8): Flow<List<RecentFolderEntity>>

    @Upsert
    suspend fun upsert(e: RecentFolderEntity)

    @Query("DELETE FROM recent_folders WHERE path = :path")
    suspend fun delete(path: String)
}

@Dao
interface ExternalSessionDao {
    @Query("SELECT * FROM external_sessions WHERE id = :id")
    suspend fun get(id: String): ExternalSessionEntity?

    @Query("SELECT * FROM external_sessions WHERE sourceUri = :uri ORDER BY openedAt DESC LIMIT 1")
    suspend fun findByUri(uri: String): ExternalSessionEntity?

    @Query("SELECT * FROM external_sessions WHERE modifiedAt > savedAt ORDER BY modifiedAt DESC")
    suspend fun unsaved(): List<ExternalSessionEntity>

    @Query("SELECT * FROM external_sessions")
    suspend fun all(): List<ExternalSessionEntity>

    @Upsert
    suspend fun upsert(e: ExternalSessionEntity)

    @Query("UPDATE external_sessions SET modifiedAt = :t WHERE id = :id")
    suspend fun markModified(id: String, t: Long)

    @Query("UPDATE external_sessions SET savedAt = :t WHERE id = :id")
    suspend fun markSaved(id: String, t: Long)

    @Query("DELETE FROM external_sessions WHERE id = :id")
    suspend fun delete(id: String)
}

@Database(
    entities = [RecentFileEntity::class, FavoriteEntity::class, TrashEntity::class, RecentFolderEntity::class, ExternalSessionEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class PaperDatabase : RoomDatabase() {
    abstract fun recents(): RecentDao
    abstract fun favorites(): FavoriteDao
    abstract fun trash(): TrashDao
    abstract fun recentFolders(): RecentFolderDao
    abstract fun externalSessions(): ExternalSessionDao

    companion object {
        fun create(context: Context): PaperDatabase =
            Room.databaseBuilder(context, PaperDatabase::class.java, "paper.db")
                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
    }
}
