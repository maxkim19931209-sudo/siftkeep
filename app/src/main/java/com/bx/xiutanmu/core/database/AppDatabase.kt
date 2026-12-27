package com.bx.xiutanmu.core.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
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
    /** v9 智能文件夹：确定性来源标识（如 wechat / bilibili / recorder / other_local；旧数据为空串） */
    val sourceKey: String = "",
    /** v9 智能文件夹：实际落盘的相对子目录路径（如 来源/微信、主题/音频、收件箱；旧数据为空串） */
    val folderPath: String = "",
    /** v10 浏览器重访微提示：上次阅读进度百分比（0..100） */
    val readProgressPercent: Int = 0,
    /** v10 离线可读标记：是否已将干净正文/离线副本落盘 */
    val isOfflineAvailable: Boolean = false,
    /** v11 30 天回收站：0 表示正常在库，> 0 表示移入回收站的时间戳（毫秒） */
    val deletedAtMs: Long = 0L,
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

    @Query("SELECT * FROM downloads WHERE deletedAtMs = 0 AND status IN ('QUEUED','RUNNING','DONE') AND (url = :url OR (fileName = :fileName AND referer = :referer)) ORDER BY createdAt DESC LIMIT 1")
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

    /** v10 浏览器重访微提示：按 sourceKey 查询该来源已存入条目 */
    @Query("SELECT * FROM downloads WHERE status = 'DONE' AND deletedAtMs = 0 AND sourceKey = :sourceKey ORDER BY createdAt DESC")
    suspend fun listDoneBySourceKey(sourceKey: String): List<DownloadEntity>

    /** v10 浏览器重访微提示：按规范 URL 查询最近一次已存记录 */
    @Query("SELECT * FROM downloads WHERE status = 'DONE' AND deletedAtMs = 0 AND url = :url ORDER BY createdAt DESC LIMIT 1")
    suspend fun findLatestDoneByUrl(url: String): DownloadEntity?

    /** v10 更新网页/文档上次阅读进度 */
    @Query("UPDATE downloads SET readProgressPercent = :percent, lastPlayedAt = :readAt WHERE id = :id")
    suspend fun updateReadProgress(id: Long, percent: Int, readAt: Long)

    /** 获取库内已有非空标签词表（供伴生 .meta.md 归一化复用，防标签爆炸） */
    @Query("SELECT DISTINCT tag FROM downloads WHERE tag != '' AND deletedAtMs = 0")
    suspend fun listExistingTags(): List<String>

    /** v11 回收站：观察已移入回收站的条目（按删除时间倒序） */
    @Query("SELECT * FROM downloads WHERE deletedAtMs > 0 ORDER BY deletedAtMs DESC")
    fun observeTrashed(): Flow<List<DownloadEntity>>

    /** v11 回收站：一次性查询全部回收站条目 */
    @Query("SELECT * FROM downloads WHERE deletedAtMs > 0 ORDER BY deletedAtMs DESC")
    suspend fun listTrashed(): List<DownloadEntity>

    /** v11 回收站：软删除（仅标记 deletedAtMs，保留原件与 .meta.md） */
    @Query("UPDATE downloads SET deletedAtMs = :deletedAtMs WHERE id IN (:ids)")
    suspend fun moveToTrash(ids: List<Long>, deletedAtMs: Long)

    /** v11 回收站：从回收站恢复 */
    @Query("UPDATE downloads SET deletedAtMs = 0 WHERE id IN (:ids)")
    suspend fun restoreFromTrash(ids: List<Long>)

    /** v11 回收站：查询超过保留期的过期条目 */
    @Query("SELECT * FROM downloads WHERE deletedAtMs > 0 AND deletedAtMs <= :cutoffMs")
    suspend fun listExpiredTrash(cutoffMs: Long): List<DownloadEntity>

    /** v11 回收站：统计除指定 ID 外仍有引用同一 contentUri 的记录数（防止误删共享文件） */
    @Query("SELECT COUNT(*) FROM downloads WHERE contentUri = :contentUri AND id NOT IN (:excludeIds)")
    suspend fun countOtherReferences(contentUri: String, excludeIds: List<Long>): Int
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

/** 独立播单（支持混排库内视频与音频） */
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/** 播单条目映射（支持增删与手动排序） */
@Entity(
    tableName = "playlist_items",
    indices = [Index("playlistId"), Index("downloadId")],
)
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val playlistId: Long,
    val downloadId: Long,
    val position: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
)

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC, id DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC, id ASC")
    fun observeItems(playlistId: Long): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC, id ASC")
    suspend fun getItems(playlistId: Long): List<PlaylistItemEntity>

    @Query("SELECT * FROM playlist_items")
    fun observeAllItems(): Flow<List<PlaylistItemEntity>>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: Long): Int

    @Insert
    suspend fun insertPlaylist(entity: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id")
    suspend fun touchPlaylist(id: Long, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun deleteItemsByPlaylist(playlistId: Long)

    @Insert
    suspend fun insertItem(item: PlaylistItemEntity): Long

    @Query("DELETE FROM playlist_items WHERE id = :id")
    suspend fun deleteItem(id: Long)

    @Update
    suspend fun updateItems(items: List<PlaylistItemEntity>)
}

/** 跨媒体本地全文索引（SQLite FTS4：索引标题、标签、AI 摘要、语音转写稿、短笔记与文档正文） */
@Fts4
@Entity(tableName = "media_fts")
data class MediaFtsEntity(
    val downloadId: Long,
    val title: String,
    val tag: String,
    val body: String,
)

@Dao
interface MediaFtsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MediaFtsEntity)

    @Query("DELETE FROM media_fts WHERE downloadId = :downloadId")
    suspend fun deleteByDownloadId(downloadId: Long)

    @Query("SELECT DISTINCT downloadId FROM media_fts WHERE media_fts MATCH :ftsQuery")
    suspend fun searchMatch(ftsQuery: String): List<Long>

    @Query("SELECT DISTINCT downloadId FROM media_fts WHERE title LIKE :like OR tag LIKE :like OR body LIKE :like")
    suspend fun searchLike(like: String): List<Long>
}

/** 本地 AI 记忆条目（「模型是租的，记忆是你的」，严格排除任何 API Key / 密码 / 保险箱内容） */
@Entity(tableName = "ai_memories")
data class AiMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** PREFERENCE（偏好）| RULE（规则）| CORRECTION（纠错） */
    val category: String,
    val title: String,
    val content: String,
    val enabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface AiMemoryDao {
    @Query("SELECT * FROM ai_memories ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<AiMemoryEntity>>

    @Query("SELECT * FROM ai_memories WHERE enabled = 1 ORDER BY updatedAt DESC, id DESC")
    suspend fun getEnabled(): List<AiMemoryEntity>

    @Query("SELECT * FROM ai_memories ORDER BY updatedAt DESC, id DESC")
    suspend fun getAll(): List<AiMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AiMemoryEntity): Long

    @Query("UPDATE ai_memories SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM ai_memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM ai_memories")
    suspend fun deleteAll()
}

/** 个人技能 / 常用指令模板 */
@Entity(tableName = "ai_skills")
data class AiSkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val prompt: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface AiSkillDao {
    @Query("SELECT * FROM ai_skills ORDER BY updatedAt DESC, id ASC")
    fun observeAll(): Flow<List<AiSkillEntity>>

    @Query("SELECT COUNT(*) FROM ai_skills")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AiSkillEntity): Long

    @Query("DELETE FROM ai_skills WHERE id = :id")
    suspend fun delete(id: Long)
}

/** 轻量本地 AI 用量日志（零上报，仅本地聚合统计） */
@Entity(tableName = "ai_usage_logs", indices = [Index("timestamp"), Index("model")])
data class AiUsageLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val model: String,
    /** CHAT | SUMMARY | ASR | TTS */
    val callType: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val estimated: Boolean = false,
    val success: Boolean = true,
    val latencyMs: Long = 0L,
)

@Dao
interface AiUsageLogDao {
    @Query("SELECT * FROM ai_usage_logs ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<AiUsageLogEntity>>

    @Insert
    suspend fun insert(entity: AiUsageLogEntity): Long

    @Query("DELETE FROM ai_usage_logs")
    suspend fun deleteAll()
}

/**
 * 澄镜足迹 · 每日非保险箱活动记录（纯本地普通表，绝不记录加密保险箱条目）。
 */
@Entity(
    tableName = "daily_activity_log",
    indices = [Index("date"), Index("timestamp")],
)
data class DailyActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 本地日期 yyyy-MM-dd */
    val date: String,
    /** 库条目 ID（静音记录等可为 0） */
    val itemId: Long = 0L,
    /** video | audio | pdf | word | note | excel | shield */
    val itemType: String,
    /** 脱敏纯标题（无本地路径、无敏感凭据） */
    val title: String,
    /** play | read | transcribe | summary | note_created | muted */
    val action: String,
    /** 行为耗时（秒） */
    val durationSeconds: Int = 0,
    /** 活跃小时 0..23 */
    val activeHour: Int = 0,
    /** 事件时间戳（毫秒） */
    val timestamp: Long = System.currentTimeMillis(),
    /** 静音弹窗/跳转次数增量 */
    val mutedPopupsCount: Int = 0,
)

/**
 * 昨日回响 · AI 走心短评按日缓存（每日最多生成 1 次，避免重复消耗额度）。
 */
@Entity(tableName = "daily_echo_cache")
data class DailyEchoCacheEntity(
    /** 日期键 yyyy-MM-dd */
    @PrimaryKey val date: String,
    /** 2–3 句 AI 走心短评 */
    val comment: String,
    /** 生成时间戳 */
    val generatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface DailyActivityDao {
    @Insert
    suspend fun insert(entity: DailyActivityEntity): Long

    @Query("SELECT * FROM daily_activity_log WHERE date = :date ORDER BY timestamp ASC")
    suspend fun getByDate(date: String): List<DailyActivityEntity>

    @Query("SELECT * FROM daily_activity_log WHERE date >= :startDate AND date <= :endDate ORDER BY timestamp ASC")
    suspend fun getByDateRange(startDate: String, endDate: String): List<DailyActivityEntity>

    @Query("SELECT * FROM daily_activity_log WHERE date >= :startDate AND date <= :endDate ORDER BY timestamp ASC")
    fun observeByDateRange(startDate: String, endDate: String): Flow<List<DailyActivityEntity>>

    @Query("SELECT * FROM daily_echo_cache WHERE date = :date LIMIT 1")
    suspend fun getEchoComment(date: String): DailyEchoCacheEntity?

    @Query("SELECT * FROM daily_echo_cache WHERE date = :date LIMIT 1")
    fun observeEchoComment(date: String): Flow<DailyEchoCacheEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEchoComment(entity: DailyEchoCacheEntity)

    @Query("DELETE FROM daily_activity_log")
    suspend fun deleteAllActivities()

    @Query("DELETE FROM daily_echo_cache")
    suspend fun deleteAllComments()
}

/** v9 智能文件夹规则表（仅记忆「来源 -> 分类」明确规则，零黑盒猜测，持久化目录防语言切换分裂） */
@Entity(tableName = "folder_rules")
data class FolderRuleEntity(
    /** 来源唯一键（如 wechat / bilibili / recorder / other_local） */
    @PrimaryKey val sourceKey: String,
    /** 用户可读来源名称（如 微信 / B 站 / 录音） */
    val sourceLabel: String,
    /** 策略：SOURCE_FOLDER | TOPIC_FOLDER | INBOX */
    val strategy: String,
    /** 持久化的目标相对子目录（如 来源/微信、主题、收件箱），切换界面语言不分裂真实目录 */
    val targetSubfolder: String,
    /** 最近更新时间戳 */
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface FolderRuleDao {
    @Query("SELECT * FROM folder_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<FolderRuleEntity>>

    @Query("SELECT * FROM folder_rules ORDER BY updatedAt DESC")
    suspend fun getAll(): List<FolderRuleEntity>

    @Query("SELECT * FROM folder_rules WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun getBySourceKey(sourceKey: String): FolderRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: FolderRuleEntity)

    @Query("DELETE FROM folder_rules WHERE sourceKey = :sourceKey")
    suspend fun deleteBySourceKey(sourceKey: String)

    @Query("DELETE FROM folder_rules")
    suspend fun deleteAll()
}

@Database(
    entities = [
        BookmarkEntity::class,
        DownloadEntity::class,
        MediaKnowledgeEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        MediaFtsEntity::class,
        AiMemoryEntity::class,
        AiSkillEntity::class,
        AiUsageLogEntity::class,
        DailyActivityEntity::class,
        DailyEchoCacheEntity::class,
        FolderRuleEntity::class,
    ],
    version = 11,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun downloadDao(): DownloadDao
    abstract fun mediaKnowledgeDao(): MediaKnowledgeDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun mediaFtsDao(): MediaFtsDao
    abstract fun aiMemoryDao(): AiMemoryDao
    abstract fun aiSkillDao(): AiSkillDao
    abstract fun aiUsageLogDao(): AiUsageLogDao
    abstract fun dailyActivityDao(): DailyActivityDao
    abstract fun folderRuleDao(): FolderRuleDao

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

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlists` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlist_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `playlistId` INTEGER NOT NULL,
                        `downloadId` INTEGER NOT NULL,
                        `position` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_playlistId` ON `playlist_items` (`playlistId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_items_downloadId` ON `playlist_items` (`downloadId`)")
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `media_fts` USING FTS4(
                        `downloadId` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `tag` TEXT NOT NULL,
                        `body` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `category` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL DEFAULT 1,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_skills` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_usage_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `model` TEXT NOT NULL,
                        `callType` TEXT NOT NULL,
                        `inputTokens` INTEGER NOT NULL DEFAULT 0,
                        `outputTokens` INTEGER NOT NULL DEFAULT 0,
                        `estimated` INTEGER NOT NULL DEFAULT 0,
                        `success` INTEGER NOT NULL DEFAULT 1,
                        `latencyMs` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_usage_logs_timestamp` ON `ai_usage_logs` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_usage_logs_model` ON `ai_usage_logs` (`model`)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 全机型兼容普通全文检索表（严格排除本地加密保险箱，不依赖系统 SQLite 可选扩展模块）
                LibraryFtsIndex.createSchema(db)
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_activity_log` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `date` TEXT NOT NULL,
                        `itemId` INTEGER NOT NULL DEFAULT 0,
                        `itemType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `action` TEXT NOT NULL,
                        `durationSeconds` INTEGER NOT NULL DEFAULT 0,
                        `activeHour` INTEGER NOT NULL DEFAULT 0,
                        `timestamp` INTEGER NOT NULL,
                        `mutedPopupsCount` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_activity_log_date` ON `daily_activity_log` (`date`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_activity_log_timestamp` ON `daily_activity_log` (`timestamp`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_echo_cache` (
                        `date` TEXT NOT NULL,
                        `comment` TEXT NOT NULL,
                        `generatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`date`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN sourceKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE downloads ADD COLUMN folderPath TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `folder_rules` (
                        `sourceKey` TEXT NOT NULL,
                        `sourceLabel` TEXT NOT NULL,
                        `strategy` TEXT NOT NULL,
                        `targetSubfolder` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sourceKey`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN readProgressPercent INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN isOfflineAvailable INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN deletedAtMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "xiutanmu.db")
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                )
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        LibraryFtsIndex.createSchema(db)
                    }
                })
                .build()
    }
}
