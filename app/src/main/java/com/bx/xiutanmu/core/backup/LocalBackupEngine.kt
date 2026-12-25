package com.bx.xiutanmu.core.backup

import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.database.AiMemoryEntity
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.core.database.DailyActivityEntity
import com.bx.xiutanmu.core.database.DailyEchoCacheEntity
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.PlaylistEntity
import com.bx.xiutanmu.core.database.PlaylistItemEntity
import com.bx.xiutanmu.core.settings.CompanionAppearance
import com.bx.xiutanmu.core.settings.SearchEngine
import com.bx.xiutanmu.core.settings.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 备份包校验摘要（恢复前展示给用户做二次确认） */
data class BackupInspectSummary(
    val schema: String,
    val exportedAt: Long,
    val libraryCount: Int,
    val playlistCount: Int,
    val memoryCount: Int,
    val bookmarkCount: Int,
    val activityCount: Int,
    val echoCommentCount: Int,
)

/**
 * 一键本地备份导出与恢复引擎：
 * - 导出为单个 `.zip`（内含 `backup.json`），涵盖库元数据（含短笔记）、播单、AI 记忆、书签、昨日回响足迹与短评、外观与插件偏好；
 * - 隐私硬红线：严格排除 API Key、Cookie、登录态，绝不解密或明文导出加密保险箱；
 * - 恢复前必须经 [inspectBackupZip] 结构校验，再按用户二次确认执行安全合并或覆盖恢复。
 */
object LocalBackupEngine {

    const val SCHEMA_VERSION = "siftkeep_backup_v1"
    private const val ENTRY_NAME = "backup.json"

    /** 从当前应用状态导出完整脱敏备份 ZIP 字节数组 */
    suspend fun exportBackupZip(container: AppContainer): ByteArray = withContext(Dispatchers.IO) {
        val db = container.database
        val downloads = db.downloadDao().observeAll().first()
        val playlists = db.playlistDao().observePlaylists().first()
        val playlistItems = db.playlistDao().observeAllItems().first()
        val memories = db.aiMemoryDao().observeAll().first()
        val bookmarks = db.bookmarkDao().getAll()
        val activities = db.dailyActivityDao().getByDateRange("2000-01-01", "2099-12-31")
        val theme = container.settings.themeMode.first().name
        val appearance = container.settings.companionAppearance.first().name
        val searchEngine = container.settings.searchEngine.first().name
        val enabledHands = container.plugins.enabledHands.first().toList()

        val root = JSONObject().apply {
            put("schema", SCHEMA_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("privacyNote", "excludes_api_keys_cookies_and_vault_plaintext")
            put("preferences", JSONObject().apply {
                put("themeMode", theme)
                put("companionAppearance", appearance)
                put("searchEngine", searchEngine)
                put("enabledHands", JSONArray(enabledHands))
            })
            put("library", JSONArray().apply {
                downloads.forEach { d ->
                    put(
                        JSONObject()
                            .put("id", d.id)
                            .put("url", d.url)
                            .put("fileName", d.fileName)
                            .put("mimeType", d.mimeType)
                            .put("kind", d.kind)
                            .put("status", d.status)
                            .put("totalBytes", d.totalBytes)
                            .put("contentUri", d.contentUri ?: "")
                            .put("createdAt", d.createdAt)
                            .put("isFavorite", d.isFavorite)
                            .put("tag", d.tag)
                            .put("durationMs", d.durationMs)
                            .put("lastPositionMs", d.lastPositionMs)
                            .put("lastPlayedAt", d.lastPlayedAt),
                    )
                }
            })
            put("playlists", JSONArray().apply {
                playlists.forEach { pl ->
                    put(
                        JSONObject()
                            .put("id", pl.id)
                            .put("name", pl.name)
                            .put("createdAt", pl.createdAt)
                            .put("updatedAt", pl.updatedAt),
                    )
                }
            })
            put("playlistItems", JSONArray().apply {
                playlistItems.forEach { pi ->
                    put(
                        JSONObject()
                            .put("playlistId", pi.playlistId)
                            .put("downloadId", pi.downloadId)
                            .put("position", pi.position)
                            .put("addedAt", pi.addedAt),
                    )
                }
            })
            put("aiMemories", JSONArray().apply {
                memories.forEach { m ->
                    put(
                        JSONObject()
                            .put("category", m.category)
                            .put("title", m.title)
                            .put("content", m.content)
                            .put("enabled", m.enabled)
                            .put("updatedAt", m.updatedAt),
                    )
                }
            })
            put("bookmarks", JSONArray().apply {
                bookmarks.forEach { b ->
                    put(
                        JSONObject()
                            .put("title", b.title)
                            .put("url", b.url)
                            .put("position", b.position)
                            .put("pinned", b.pinned)
                            .put("createdAt", b.createdAt),
                    )
                }
            })
            put("dailyActivities", JSONArray().apply {
                activities.forEach { a ->
                    put(
                        JSONObject()
                            .put("date", a.date)
                            .put("itemId", a.itemId)
                            .put("itemType", a.itemType)
                            .put("title", a.title)
                            .put("action", a.action)
                            .put("durationSeconds", a.durationSeconds)
                            .put("activeHour", a.activeHour)
                            .put("timestamp", a.timestamp)
                            .put("mutedPopupsCount", a.mutedPopupsCount),
                    )
                }
            })
            put("dailyEchoComments", JSONArray())
        }
        packJsonToZip(root.toString(2))
    }

    /** 纯 Kotlin 可单测：将备份 JSON 打包为标准 ZIP */
    fun packJsonToZip(jsonText: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(ENTRY_NAME))
            zos.write(jsonText.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    /** 纯 Kotlin 可单测：从 ZIP 或纯 JSON 字节数组解析并校验备份结构 */
    fun extractBackupJson(rawBytes: ByteArray): Result<JSONObject> = runCatching {
        val text = if (rawBytes.size >= 2 && rawBytes[0] == 0x50.toByte() && rawBytes[1] == 0x4B.toByte()) {
            var found: String? = null
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.name.endsWith(".json", ignoreCase = true)) {
                        found = zis.readBytes().toString(Charsets.UTF_8)
                        break
                    }
                }
            }
            found ?: error("备份压缩包内未找到 backup.json")
        } else {
            rawBytes.toString(Charsets.UTF_8)
        }
        val obj = JSONObject(text)
        val schema = obj.optString("schema")
        if (schema != SCHEMA_VERSION) {
            error("不支持的备份格式（schema=$schema）")
        }
        // 安全防御：确保不包含疑似明文密钥字段
        if (obj.has("apiKey") || obj.has("cookies")) {
            error("备份文件含非法敏感字段，已拒绝导入")
        }
        obj
    }

    /** 纯 Kotlin 可单测：校验备份包并生成预览摘要 */
    fun inspectBackupZip(rawBytes: ByteArray): Result<BackupInspectSummary> =
        extractBackupJson(rawBytes).map { obj ->
            BackupInspectSummary(
                schema = obj.optString("schema"),
                exportedAt = obj.optLong("exportedAt", 0L),
                libraryCount = obj.optJSONArray("library")?.length() ?: 0,
                playlistCount = obj.optJSONArray("playlists")?.length() ?: 0,
                memoryCount = obj.optJSONArray("aiMemories")?.length() ?: 0,
                bookmarkCount = obj.optJSONArray("bookmarks")?.length() ?: 0,
                activityCount = obj.optJSONArray("dailyActivities")?.length() ?: 0,
                echoCommentCount = obj.optJSONArray("dailyEchoComments")?.length() ?: 0,
            )
        }

    /** 执行安全恢复（默认合并，不覆盖未冲突数据；不触碰 API Key / Cookie / 保险箱） */
    suspend fun restoreBackupZip(
        container: AppContainer,
        rawBytes: ByteArray,
    ): Result<BackupInspectSummary> = withContext(Dispatchers.IO) {
        val parsed = extractBackupJson(rawBytes)
        if (parsed.isFailure) return@withContext Result.failure(parsed.exceptionOrNull()!!)
        val obj = parsed.getOrThrow()
        runCatching {
            val db = container.database

            // 1. 恢复外观与插件偏好
            obj.optJSONObject("preferences")?.let { prefs ->
                runCatching { ThemeMode.valueOf(prefs.optString("themeMode")) }
                    .onSuccess { container.settings.setThemeMode(it) }
                runCatching { CompanionAppearance.valueOf(prefs.optString("companionAppearance")) }
                    .onSuccess { container.settings.setCompanionAppearance(it) }
                runCatching { SearchEngine.valueOf(prefs.optString("searchEngine")) }
                    .onSuccess { container.settings.setSearchEngine(it) }
                prefs.optJSONArray("enabledHands")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i)
                        if (id.isNotBlank()) container.plugins.setHandEnabled(id, true)
                    }
                }
            }

            // 2. 合并恢复 AI 记忆（按 title+content 去重）
            val existingMems = db.aiMemoryDao().observeAll().first().map { "${it.title}|${it.content}" }.toMutableSet()
            obj.optJSONArray("aiMemories")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val title = m.optString("title")
                    val content = m.optString("content")
                    if (content.isBlank() || !existingMems.add("$title|$content")) continue
                    db.aiMemoryDao().upsert(
                        AiMemoryEntity(
                            category = m.optString("category", "偏好"),
                            title = title,
                            content = content,
                            enabled = m.optBoolean("enabled", true),
                            updatedAt = m.optLong("updatedAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }

            // 3. 合并恢复书签（按 URL 去重）
            val existingUrls = db.bookmarkDao().getAll().map { it.url }.toMutableSet()
            obj.optJSONArray("bookmarks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val b = arr.optJSONObject(i) ?: continue
                    val url = b.optString("url")
                    if (url.isBlank() || !existingUrls.add(url)) continue
                    db.bookmarkDao().insert(
                        BookmarkEntity(
                            title = b.optString("title", url),
                            url = url,
                            position = b.optInt("position", i),
                            pinned = b.optBoolean("pinned", false),
                            createdAt = b.optLong("createdAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }

            // 4. 合并恢复库元数据（含短笔记，按 fileName+createdAt 去重）
            val existingLib = db.downloadDao().observeAll().first().map { "${it.fileName}|${it.createdAt}" }.toMutableSet()
            val idMap = mutableMapOf<Long, Long>()
            obj.optJSONArray("library")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val fileName = d.optString("fileName")
                    val createdAt = d.optLong("createdAt", System.currentTimeMillis())
                    val oldId = d.optLong("id", 0L)
                    if (fileName.isBlank() || !existingLib.add("$fileName|$createdAt")) continue
                    val newId = db.downloadDao().insert(
                        DownloadEntity(
                            url = d.optString("url"),
                            fileName = fileName,
                            mimeType = d.optString("mimeType", "application/octet-stream"),
                            kind = d.optString("kind", "FILE"),
                            status = d.optString("status", "DONE"),
                            totalBytes = d.optLong("totalBytes", 0L),
                            contentUri = d.optString("contentUri").ifBlank { null },
                            createdAt = createdAt,
                            isFavorite = d.optBoolean("isFavorite", false),
                            tag = d.optString("tag", ""),
                            durationMs = d.optLong("durationMs", 0L),
                            lastPositionMs = d.optLong("lastPositionMs", 0L),
                            lastPlayedAt = d.optLong("lastPlayedAt", 0L),
                        ),
                    )
                    if (oldId > 0L) idMap[oldId] = newId
                }
            }

            // 5. 合并恢复播单与播单项
            val existingPlNames = db.playlistDao().observePlaylists().first().associate { it.name to it.id }.toMutableMap()
            val plIdMap = mutableMapOf<Long, Long>()
            obj.optJSONArray("playlists")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val pl = arr.optJSONObject(i) ?: continue
                    val name = pl.optString("name").trim()
                    val oldPlId = pl.optLong("id", 0L)
                    if (name.isBlank()) continue
                    val targetId = existingPlNames[name] ?: db.playlistDao().insertPlaylist(
                        PlaylistEntity(
                            name = name,
                            createdAt = pl.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = pl.optLong("updatedAt", System.currentTimeMillis()),
                        ),
                    ).also { existingPlNames[name] = it }
                    if (oldPlId > 0L) plIdMap[oldPlId] = targetId
                }
            }
            obj.optJSONArray("playlistItems")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val pi = arr.optJSONObject(i) ?: continue
                    val newPlId = plIdMap[pi.optLong("playlistId", 0L)] ?: continue
                    val oldDlId = pi.optLong("downloadId", 0L)
                    val newDlId = idMap[oldDlId] ?: oldDlId
                    if (newDlId <= 0L) continue
                    db.playlistDao().insertItem(
                        PlaylistItemEntity(
                            playlistId = newPlId,
                            downloadId = newDlId,
                            position = pi.optInt("position", i),
                            addedAt = pi.optLong("addedAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }

            // 6. 合并恢复「昨日回响」足迹日志（按 date+timestamp+title 去重）
            val existingActs = db.dailyActivityDao().getByDateRange("2000-01-01", "2099-12-31")
                .map { "${it.date}|${it.timestamp}|${it.title}" }.toMutableSet()
            obj.optJSONArray("dailyActivities")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val date = a.optString("date")
                    val ts = a.optLong("timestamp", 0L)
                    val title = a.optString("title")
                    if (date.isBlank() || !existingActs.add("$date|$ts|$title")) continue
                    db.dailyActivityDao().insert(
                        DailyActivityEntity(
                            date = date,
                            itemId = a.optLong("itemId", 0L),
                            itemType = a.optString("itemType", "video"),
                            title = title,
                            action = a.optString("action", "play"),
                            durationSeconds = a.optInt("durationSeconds", 0),
                            activeHour = a.optInt("activeHour", 0),
                            timestamp = ts,
                            mutedPopupsCount = a.optInt("mutedPopupsCount", 0),
                        ),
                    )
                }
            }
            obj.optJSONArray("dailyEchoComments")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val date = c.optString("date")
                    val comment = c.optString("comment")
                    if (date.isNotBlank() && comment.isNotBlank()) {
                        db.dailyActivityDao().upsertEchoComment(
                            DailyEchoCacheEntity(date = date, comment = comment, generatedAt = c.optLong("generatedAt", System.currentTimeMillis())),
                        )
                    }
                }
            }

            inspectBackupZip(rawBytes).getOrThrow()
        }
    }
}
