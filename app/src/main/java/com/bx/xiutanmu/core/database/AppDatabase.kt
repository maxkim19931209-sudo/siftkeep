package com.bx.xiutanmu.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 网站书签（首页宫格） */
@Entity(tableName = "bookmarks", indices = [Index("url")])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    /** 组内排序位置，越小越靠前 */
    val position: Int,
    /** 置顶：置顶组始终排在普通组之前 */
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 下载记录 */
@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val kind: String,
    val status: String,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val threads: Int = 1,
    /** 完成后在 MediaStore 中的 content:// Uri */
    val contentUri: String? = null,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY pinned DESC, position ASC, id ASC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks ORDER BY pinned DESC, position ASC, id ASC")
    suspend fun getAll(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    suspend fun getById(id: Long): BookmarkEntity?

    @Query("SELECT COALESCE(MAX(position), -1) FROM bookmarks")
    suspend fun maxPosition(): Int

    @Query("SELECT COALESCE(MIN(position), 0) FROM bookmarks")
    suspend fun minPosition(): Int

    @Insert
    suspend fun insert(entity: BookmarkEntity): Long

    @Insert
    suspend fun insertAll(entities: List<BookmarkEntity>)

    @Update
    suspend fun update(entity: BookmarkEntity)

    @Update
    suspend fun updateAll(entities: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    /** 按给定顺序整体重排（事务内一次写入） */
    @Transaction
    suspend fun applyOrder(ordered: List<BookmarkEntity>) {
        updateAll(ordered.mapIndexed { index, e -> e.copy(position = index) })
    }
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: Long): DownloadEntity?

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    /** 进程被杀后遗留的进行中任务标记为失败 */
    @Query("UPDATE downloads SET status = 'FAILED', error = '应用退出，任务中断' WHERE status IN ('QUEUED','RUNNING')")
    suspend fun markInterrupted()
}

@Database(
    entities = [BookmarkEntity::class, DownloadEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun downloadDao(): DownloadDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "xiutanmu.db").build()
    }
}
