package com.bx.xiutanmu.core.database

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
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

/** 下载与资产记录（v3 起支持收藏、自建标签、时长、播放进度与观看历史） */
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
    /** 来源页面 URL（进程被杀后恢复续传时重建 Referer） */
    val referer: String? = null,
    /** 是否为 HLS `.m3u8` 分片下载任务 */
    val isHls: Boolean = false,
    /** 服务器是否支持 Range 断点续传 */
    val supportsRange: Boolean = false,
    /** HLS 总分片数 */
    val totalSegments: Int = 0,
    /** HLS 已完成分片数 */
    val completedSegments: Int = 0,
    /** 是否收藏 */
    val isFavorite: Boolean = false,
    /** 用户自建分类标签 */
    val tag: String = "",
    /** 媒体总时长（毫秒） */
    val durationMs: Long = 0L,
    /** 上次播放位置（毫秒） */
    val lastPositionMs: Long = 0L,
    /** 上次观看时间戳（>0 表示已进入观看历史） */
    val lastPlayedAt: Long = 0L,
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

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAll()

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

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED','RUNNING','DONE') AND (url = :url OR (fileName = :fileName AND referer = :referer)) ORDER BY createdAt DESC LIMIT 1")
    suspend fun findDuplicateActiveOrDone(url: String, fileName: String, referer: String?): DownloadEntity?

    @Query("SELECT id FROM downloads WHERE status IN ('QUEUED','RUNNING','PAUSED','FAILED')")
    suspend fun getRetainableTempIds(): List<Long>

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM downloads WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE downloads SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE downloads SET tag = :tag WHERE id IN (:ids)")
    suspend fun setTag(ids: List<Long>, tag: String)

    /** 仅更新库索引显示标题，绝不修改相册或磁盘原文件 */
    @Query("UPDATE downloads SET fileName = :title WHERE id = :id")
    suspend fun updateDisplayTitle(id: Long, title: String)

    @Query("UPDATE downloads SET durationMs = :durationMs WHERE id = :id AND durationMs <= 0")
    suspend fun updateDurationIfMissing(id: Long, durationMs: Long)

    @Query("UPDATE downloads SET lastPositionMs = :positionMs, lastPlayedAt = :playedAt WHERE id = :id")
    suspend fun updatePlayback(id: Long, positionMs: Long, playedAt: Long)

    /** 进程被杀后遗留的进行中任务标记为 PAUSED，保留临时文件以支持恢复续传 */
    @Query("UPDATE downloads SET status = 'PAUSED', error = '进程中断，可继续下载' WHERE status IN ('QUEUED','RUNNING')")
    suspend fun markInterruptedAsPaused()
}

/** 本地视频知识库缓存（绑定库内条目 ID：逐字稿/字幕原文 + 结构化 AI 提炼摘要） */
@Entity(tableName = "media_knowledge")
data class MediaKnowledgeEntity(
    @PrimaryKey val downloadId: Long,
    val transcript: String = "",
    val summaryJson: String = "",
    val sourceType: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface MediaKnowledgeDao {
    @Query("SELECT * FROM media_knowledge")
    fun observeAll(): Flow<List<MediaKnowledgeEntity>>

    @Query("SELECT * FROM media_knowledge WHERE downloadId = :downloadId")
    suspend fun getByDownloadId(downloadId: Long): MediaKnowledgeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MediaKnowledgeEntity)

    @Query("DELETE FROM media_knowledge WHERE downloadId = :downloadId")
    suspend fun deleteByDownloadId(downloadId: Long)
}

@Database(
    entities = [BookmarkEntity::class, DownloadEntity::class, MediaKnowledgeEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun downloadDao(): DownloadDao
    abstract fun mediaKnowledgeDao(): MediaKnowledgeDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN referer TEXT")
                db.execSQL("ALTER TABLE downloads ADD COLUMN isHls INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN supportsRange INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN totalSegments INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN completedSegments INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN tag TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE downloads ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN lastPositionMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN lastPlayedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_knowledge` (
                        `downloadId` INTEGER NOT NULL,
                        `transcript` TEXT NOT NULL DEFAULT '',
                        `summaryJson` TEXT NOT NULL DEFAULT '',
                        `sourceType` TEXT NOT NULL DEFAULT '',
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`downloadId`)
                    )
                    """.trimIndent(),
                )
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "xiutanmu.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
