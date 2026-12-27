package com.bx.xiutanmu.core.backup

import android.content.Context
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.database.AiMemoryEntity
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.FolderRuleEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.storage.BrowserSaveBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** `.skvault` 备份包元数据快照（纯数据模型，便于序列化与单元测试） */
data class SkVaultRecordSnapshot(
    val oldId: Long,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val kind: String,
    val status: String,
    val totalBytes: Long,
    val createdAt: Long,
    val isFavorite: Boolean,
    val tag: String,
    val durationMs: Long,
    val lastPositionMs: Long,
    val lastPlayedAt: Long,
    val sourceKey: String,
    val folderPath: String,
    val readProgressPercent: Int,
    val isOfflineAvailable: Boolean,
    val deletedAtMs: Long,
) {
    /** 用于幂等合并的稳定匹配键：优先 URL + 文件名，其次来源 + 文件名 */
    fun matchKey(): String {
        val normUrl = url.trim().lowercase(Locale.US)
        val normName = fileName.trim().lowercase(Locale.US)
        val normSource = sourceKey.trim().lowercase(Locale.US)
        return if (normUrl.isNotEmpty()) "u:$normUrl|n:$normName" else "s:$normSource|n:$normName"
    }

    /** 记录的新鲜度时间戳，用于防止旧备份覆盖用户本机更新的记录 */
    fun freshnessMs(): Long = maxOf(lastPlayedAt, createdAt)
}

data class SkVaultKnowledgeSnapshot(
    val oldDownloadId: Long,
    val transcript: String,
    val summaryJson: String,
    val sourceType: String,
    val updatedAt: Long,
)

data class SkVaultRuleSnapshot(
    val sourceKey: String,
    val sourceLabel: String,
    val strategy: String,
    val targetSubfolder: String,
    val updatedAt: Long,
)

/** `.skvault` 校验预览摘要（恢复前展示） */
data class SkVaultInspectSummary(
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val payloadSha256: String,
    val recordCount: Int,
    val ruleCount: Int,
    val knowledgeCount: Int,
    val prefCount: Int,
    val bookmarkCount: Int,
    val memoryCount: Int,
)

/** `.skvault` 幂等恢复结果明细 */
data class SkVaultRestoreResult(
    val restoredRecords: Int,
    val updatedRecords: Int,
    val skippedNewerRecords: Int,
    val restoredRules: Int,
    val restoredProgressCount: Int,
    val restoredPrefs: Int,
    val restoredKnowledge: Int,
)

/** 纯 Kotlin 幂等合并计划（零 Android 依赖，可完整单测） */
data class SkVaultRecordMergePlan(
    val toInsert: List<SkVaultRecordSnapshot>,
    val toUpdate: List<Pair<DownloadEntity, SkVaultRecordSnapshot>>,
    val skippedNewerCount: Int,
    val restoredProgressCount: Int,
)

/**
 * `.skvault` 一键备份与换机恢复引擎（v1.1）：
 * - 仅导出轻量元数据快照（Room 记录索引、标签、阅读进度 `readProgressPercent`、划线批注与知识缓存、
 *   按站记忆规则 `folder_rules`、同书合并与边读边收偏好 `siftkeep_book_merge_prefs`、书签与 AI 记忆），
 *   绝不打包大体积视频/音频文件，绝不包含 API Key / Cookie / 保险箱明文；
 * - 封装格式为带 `manifest.json`（含版本号与 `snapshot.json` 的 64 位小写 SHA-256 校验值）的标准 ZIP（`.skvault`）；
 * - 恢复时先做版本号兼容检查与 SHA-256 完整性校验，再按时间戳幂等合并，绝不覆盖用户本机更新的记录。
 */
object SkVaultBackupManager {

    const val FORMAT_NAME = "skvault"
    const val CURRENT_SCHEMA_VERSION = 1
    const val MANIFEST_ENTRY = "manifest.json"
    const val SNAPSHOT_ENTRY = "snapshot.json"
    private const val BOOK_MERGE_PREFS_NAME = "siftkeep_book_merge_prefs"
    private const val MAX_TRANSCRIPT_CHARS = 32_000

    /** 计算字节数组 64 位小写 SHA-256 */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(String.format(Locale.US, "%02x", b))
            }
        }
    }

    /** 纯 Kotlin 可单测：打包 `manifest.json` + `snapshot.json` 为 `.skvault` 字节流 */
    fun packSkVault(
        snapshotJson: JSONObject,
        exportedAtMs: Long = System.currentTimeMillis(),
        schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    ): ByteArray {
        val snapshotBytes = snapshotJson.toString(2).toByteArray(Charsets.UTF_8)
        val sha256 = sha256Hex(snapshotBytes)
        val manifest = JSONObject().apply {
            put("format", FORMAT_NAME)
            put("schemaVersion", schemaVersion)
            put("exportedAtMs", exportedAtMs)
            put("payloadFile", SNAPSHOT_ENTRY)
            put("payloadSha256", sha256)
            put("privacyNote", "metadata_only_excludes_media_api_keys_cookies_and_vault")
        }
        val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zos.write(manifestBytes)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry(SNAPSHOT_ENTRY))
            zos.write(snapshotBytes)
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    /** 纯 Kotlin 可单测：解析并校验 `.skvault` 的版本号、SHA-256 与隐私红线 */
    fun parseAndVerifySkVault(rawBytes: ByteArray): Result<Pair<JSONObject, JSONObject>> = runCatching {
        if (rawBytes.size < 4 || rawBytes[0] != 0x50.toByte() || rawBytes[1] != 0x4B.toByte()) {
            error("文件不是有效的 .skvault 备份包")
        }
        var manifestBytes: ByteArray? = null
        var snapshotBytes: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                when (entry.name) {
                    MANIFEST_ENTRY -> manifestBytes = zis.readBytes()
                    SNAPSHOT_ENTRY -> snapshotBytes = zis.readBytes()
                }
            }
        }
        val mBytes = manifestBytes ?: error("备份包缺少 manifest.json")
        val sBytes = snapshotBytes ?: error("备份包缺少 snapshot.json")

        val manifest = JSONObject(mBytes.toString(Charsets.UTF_8))
        val format = manifest.optString("format")
        if (format != FORMAT_NAME) {
            error("不支持的备份格式（format=$format）")
        }
        val schemaVersion = manifest.optInt("schemaVersion", -1)
        if (schemaVersion !in 1..CURRENT_SCHEMA_VERSION) {
            error("不支持的备份版本（v$schemaVersion），请升级应用后再试")
        }
        val expectedSha = manifest.optString("payloadSha256").trim().lowercase(Locale.US)
        if (expectedSha.length != 64) {
            error("备份包校验信息不完整")
        }
        val actualSha = sha256Hex(sBytes)
        if (actualSha != expectedSha) {
            error("备份文件校验未通过（SHA-256 不匹配），文件可能已损坏")
        }

        val snapshot = JSONObject(sBytes.toString(Charsets.UTF_8))
        if (snapshot.has("apiKey") || snapshot.has("cookies") || snapshot.has("vaultKey")) {
            error("备份文件含非法敏感字段，已拒绝导入")
        }
        manifest to snapshot
    }

    /** 纯 Kotlin 可单测：校验 `.skvault` 并返回预览摘要 */
    fun inspectSkVault(rawBytes: ByteArray): Result<SkVaultInspectSummary> =
        parseAndVerifySkVault(rawBytes).map { (manifest, snapshot) ->
            SkVaultInspectSummary(
                schemaVersion = manifest.optInt("schemaVersion", CURRENT_SCHEMA_VERSION),
                exportedAtMs = manifest.optLong("exportedAtMs", 0L),
                payloadSha256 = manifest.optString("payloadSha256"),
                recordCount = snapshot.optJSONArray("records")?.length() ?: 0,
                ruleCount = snapshot.optJSONArray("folderRules")?.length() ?: 0,
                knowledgeCount = snapshot.optJSONArray("knowledge")?.length() ?: 0,
                prefCount = snapshot.optJSONObject("bookMergePrefs")?.length() ?: 0,
                bookmarkCount = snapshot.optJSONArray("bookmarks")?.length() ?: 0,
                memoryCount = snapshot.optJSONArray("aiMemories")?.length() ?: 0,
            )
        }

    /**
     * 纯 Kotlin 可单测：计算库记录的幂等合并计划。
     * 核心原则：绝不覆盖用户本机更新的记录；若本机已有记录较旧，则仅合并元数据与阅读进度，保留本机已有 `contentUri`。
     */
    fun planRecordMerge(
        existing: List<DownloadEntity>,
        incoming: List<SkVaultRecordSnapshot>,
    ): SkVaultRecordMergePlan {
        val existingByKey = LinkedHashMap<String, DownloadEntity>(existing.size)
        for (e in existing) {
            val key = toSnapshotKey(e)
            val prev = existingByKey[key]
            if (prev == null || maxOf(e.lastPlayedAt, e.createdAt) > maxOf(prev.lastPlayedAt, prev.createdAt)) {
                existingByKey[key] = e
            }
        }
        val toInsert = ArrayList<SkVaultRecordSnapshot>()
        val toUpdate = ArrayList<Pair<DownloadEntity, SkVaultRecordSnapshot>>()
        val seenIncoming = HashSet<String>()
        var skippedNewer = 0
        var restoredProgress = 0

        for (snap in incoming) {
            if (snap.fileName.isBlank()) continue
            val key = snap.matchKey()
            if (!seenIncoming.add(key)) continue
            val local = existingByKey[key]
            if (local == null) {
                toInsert += snap
                if (snap.readProgressPercent > 0 || snap.lastPositionMs > 0L) {
                    restoredProgress++
                }
            } else {
                val localFresh = maxOf(local.lastPlayedAt, local.createdAt)
                val backupFresh = snap.freshnessMs()
                if (localFresh >= backupFresh) {
                    // 本机记录更新或同新：严禁覆盖，仅在完全缺失标签或进度为 0 时温和补齐
                    val needTagBackfill = local.tag.isBlank() && snap.tag.isNotBlank()
                    val needProgressBackfill = local.readProgressPercent == 0 && snap.readProgressPercent > 0
                    if (needTagBackfill || needProgressBackfill) {
                        toUpdate += local to snap.copy(
                            tag = if (needTagBackfill) snap.tag else local.tag,
                            isFavorite = local.isFavorite,
                            readProgressPercent = if (needProgressBackfill) snap.readProgressPercent else local.readProgressPercent,
                            lastPositionMs = local.lastPositionMs,
                            lastPlayedAt = local.lastPlayedAt,
                            sourceKey = local.sourceKey.ifBlank { snap.sourceKey },
                            folderPath = local.folderPath.ifBlank { snap.folderPath },
                            deletedAtMs = local.deletedAtMs,
                        )
                        if (needProgressBackfill) restoredProgress++
                    } else {
                        skippedNewer++
                    }
                } else {
                    toUpdate += local to snap
                    if (snap.readProgressPercent > local.readProgressPercent || snap.lastPositionMs > local.lastPositionMs) {
                        restoredProgress++
                    }
                }
            }
        }
        return SkVaultRecordMergePlan(
            toInsert = toInsert,
            toUpdate = toUpdate,
            skippedNewerCount = skippedNewer,
            restoredProgressCount = restoredProgress,
        )
    }

    /** 纯 Kotlin 可单测：筛选需要合并写入的按站规则（仅新增或更新时间戳更晚的规则） */
    fun planRuleMerge(
        existing: List<FolderRuleEntity>,
        incoming: List<SkVaultRuleSnapshot>,
    ): List<FolderRuleEntity> {
        val localMap = existing.associateBy { it.sourceKey }
        val result = ArrayList<FolderRuleEntity>()
        for (rule in incoming) {
            if (rule.sourceKey.isBlank() || rule.targetSubfolder.isBlank()) continue
            val local = localMap[rule.sourceKey]
            if (local == null || rule.updatedAt > local.updatedAt) {
                result += FolderRuleEntity(
                    sourceKey = rule.sourceKey,
                    sourceLabel = rule.sourceLabel.ifBlank { rule.sourceKey },
                    strategy = rule.strategy,
                    targetSubfolder = rule.targetSubfolder,
                    updatedAt = rule.updatedAt,
                )
            }
        }
        return result
    }

    /** 从当前应用状态导出 `.skvault` 元数据备份字节流（不包含媒体二进制，不包含密钥） */
    suspend fun exportSkVault(
        context: Context,
        container: AppContainer,
    ): ByteArray = withContext(Dispatchers.IO) {
        val db = container.database
        val records = db.downloadDao().observeAll().first()
        val knowledge = db.mediaKnowledgeDao().observeAll().first()
        val rules = db.folderRuleDao().getAll()
        val bookmarks = db.bookmarkDao().getAll()
        val memories = db.aiMemoryDao().observeAll().first()
        val bookPrefs = context.getSharedPreferences(BOOK_MERGE_PREFS_NAME, Context.MODE_PRIVATE).all

        val snapshot = JSONObject().apply {
            put("records", JSONArray().apply {
                records.forEach { d ->
                    put(
                        JSONObject()
                            .put("id", d.id)
                            .put("url", d.url)
                            .put("fileName", d.fileName)
                            .put("mimeType", d.mimeType)
                            .put("kind", d.kind)
                            .put("status", d.status)
                            .put("totalBytes", d.totalBytes)
                            .put("createdAt", d.createdAt)
                            .put("isFavorite", d.isFavorite)
                            .put("tag", d.tag)
                            .put("durationMs", d.durationMs)
                            .put("lastPositionMs", d.lastPositionMs)
                            .put("lastPlayedAt", d.lastPlayedAt)
                            .put("sourceKey", d.sourceKey)
                            .put("folderPath", d.folderPath)
                            .put("readProgressPercent", d.readProgressPercent)
                            .put("isOfflineAvailable", d.isOfflineAvailable)
                            .put("deletedAtMs", d.deletedAtMs),
                    )
                }
            })
            put("knowledge", JSONArray().apply {
                knowledge.forEach { k ->
                    put(
                        JSONObject()
                            .put("downloadId", k.downloadId)
                            .put("transcript", k.transcript.take(MAX_TRANSCRIPT_CHARS))
                            .put("summaryJson", k.summaryJson)
                            .put("sourceType", k.sourceType)
                            .put("updatedAt", k.updatedAt),
                    )
                }
            })
            put("folderRules", JSONArray().apply {
                rules.forEach { r ->
                    put(
                        JSONObject()
                            .put("sourceKey", r.sourceKey)
                            .put("sourceLabel", r.sourceLabel)
                            .put("strategy", r.strategy)
                            .put("targetSubfolder", r.targetSubfolder)
                            .put("updatedAt", r.updatedAt),
                    )
                }
            })
            put("bookMergePrefs", JSONObject().apply {
                bookPrefs.forEach { (k, v) ->
                    when (v) {
                        is Boolean -> put(k, v)
                        is String -> put(k, v)
                        is Int -> put(k, v)
                        is Long -> put(k, v)
                    }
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
        }
        packSkVault(snapshot)
    }

    /** 从 `.skvault` 执行兼容校验与幂等合并恢复 */
    suspend fun restoreSkVault(
        context: Context,
        container: AppContainer,
        rawBytes: ByteArray,
    ): Result<SkVaultRestoreResult> = withContext(Dispatchers.IO) {
        val verified = parseAndVerifySkVault(rawBytes)
        if (verified.isFailure) return@withContext Result.failure(verified.exceptionOrNull()!!)
        val (_, snapshot) = verified.getOrThrow()

        runCatching {
            val db = container.database

            // 1. 解析并幂等合并库记录（索引、标签、阅读进度）
            val incomingRecords = parseRecords(snapshot.optJSONArray("records"))
            val existingRecords = db.downloadDao().observeAll().first()
            val plan = planRecordMerge(existingRecords, incomingRecords)
            val idMap = HashMap<Long, Long>()

            // 已存在记录也建立 oldId -> localId 映射，供知识/划线批注回填
            val existingByKey = existingRecords.associateBy { toSnapshotKey(it) }
            for (snap in incomingRecords) {
                existingByKey[snap.matchKey()]?.let { local ->
                    if (snap.oldId > 0L) idMap[snap.oldId] = local.id
                }
            }

            var insertedCount = 0
            for (snap in plan.toInsert) {
                val newId = db.downloadDao().insert(
                    DownloadEntity(
                        url = snap.url,
                        fileName = snap.fileName,
                        mimeType = snap.mimeType.ifBlank { "application/octet-stream" },
                        kind = snap.kind.ifBlank { "FILE" },
                        status = snap.status.ifBlank { "DONE" },
                        totalBytes = snap.totalBytes,
                        contentUri = null,
                        createdAt = snap.createdAt,
                        isFavorite = snap.isFavorite,
                        tag = snap.tag,
                        durationMs = snap.durationMs,
                        lastPositionMs = snap.lastPositionMs,
                        lastPlayedAt = snap.lastPlayedAt,
                        sourceKey = snap.sourceKey,
                        folderPath = snap.folderPath,
                        readProgressPercent = snap.readProgressPercent,
                        isOfflineAvailable = snap.isOfflineAvailable,
                        deletedAtMs = snap.deletedAtMs,
                    ),
                )
                if (snap.oldId > 0L) idMap[snap.oldId] = newId
                insertedCount++
            }

            var updatedCount = 0
            for ((local, snap) in plan.toUpdate) {
                db.downloadDao().update(
                    local.copy(
                        tag = snap.tag.ifBlank { local.tag },
                        isFavorite = snap.isFavorite || local.isFavorite,
                        durationMs = maxOf(local.durationMs, snap.durationMs),
                        lastPositionMs = snap.lastPositionMs,
                        lastPlayedAt = maxOf(local.lastPlayedAt, snap.lastPlayedAt),
                        sourceKey = snap.sourceKey.ifBlank { local.sourceKey },
                        folderPath = snap.folderPath.ifBlank { local.folderPath },
                        readProgressPercent = snap.readProgressPercent,
                        isOfflineAvailable = local.isOfflineAvailable || snap.isOfflineAvailable,
                    ),
                )
                if (snap.oldId > 0L) idMap[snap.oldId] = local.id
                updatedCount++
            }

            // 2. 幂等合并划线批注与知识缓存
            var restoredKnowledge = 0
            val incomingKnowledge = parseKnowledge(snapshot.optJSONArray("knowledge"))
            for (k in incomingKnowledge) {
                val targetId = idMap[k.oldDownloadId] ?: continue
                val localK = db.mediaKnowledgeDao().getByDownloadId(targetId)
                if (localK == null || k.updatedAt > localK.updatedAt) {
                    db.mediaKnowledgeDao().upsert(
                        MediaKnowledgeEntity(
                            downloadId = targetId,
                            transcript = k.transcript,
                            summaryJson = k.summaryJson,
                            sourceType = k.sourceType,
                            updatedAt = k.updatedAt,
                        ),
                    )
                    restoredKnowledge++
                }
            }

            // 3. 幂等合并按站记忆规则（folder_rules）
            val incomingRules = parseRules(snapshot.optJSONArray("folderRules"))
            val rulesToWrite = planRuleMerge(db.folderRuleDao().getAll(), incomingRules)
            for (rule in rulesToWrite) {
                db.folderRuleDao().upsert(rule)
            }

            // 4. 幂等合并同书合并与「边读边收」偏好（不覆盖用户本机已有显式设置）
            var restoredPrefs = 0
            snapshot.optJSONObject("bookMergePrefs")?.let { prefsObj ->
                val sp = context.getSharedPreferences(BOOK_MERGE_PREFS_NAME, Context.MODE_PRIVATE)
                val editor = sp.edit()
                val keys = prefsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (sp.contains(key)) continue
                    val value = prefsObj.opt(key) ?: continue
                    when (value) {
                        is Boolean -> {
                            editor.putBoolean(key, value)
                            restoredPrefs++
                        }
                        is String -> {
                            editor.putString(key, value)
                            restoredPrefs++
                        }
                        is Int -> {
                            editor.putInt(key, value)
                            restoredPrefs++
                        }
                        is Long -> {
                            editor.putLong(key, value)
                            restoredPrefs++
                        }
                    }
                }
                editor.apply()
            }

            // 5. 顺带合并书签与 AI 记忆（幂等去重）
            val existingUrls = db.bookmarkDao().getAll().map { it.url }.toMutableSet()
            snapshot.optJSONArray("bookmarks")?.let { arr ->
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
            val existingMems = db.aiMemoryDao().observeAll().first().map { "${it.title}|${it.content}" }.toMutableSet()
            snapshot.optJSONArray("aiMemories")?.let { arr ->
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

            SkVaultRestoreResult(
                restoredRecords = insertedCount,
                updatedRecords = updatedCount,
                skippedNewerRecords = plan.skippedNewerCount,
                restoredRules = rulesToWrite.size,
                restoredProgressCount = plan.restoredProgressCount,
                restoredPrefs = restoredPrefs,
                restoredKnowledge = restoredKnowledge,
            )
        }
    }

    private fun toSnapshotKey(e: DownloadEntity): String {
        val normUrl = e.url.trim().lowercase(Locale.US)
        val normName = e.fileName.trim().lowercase(Locale.US)
        val normSource = e.sourceKey.trim().lowercase(Locale.US)
        return if (normUrl.isNotEmpty()) "u:$normUrl|n:$normName" else "s:$normSource|n:$normName"
    }

    private fun parseRecords(arr: JSONArray?): List<SkVaultRecordSnapshot> {
        if (arr == null) return emptyList()
        val out = ArrayList<SkVaultRecordSnapshot>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            out += SkVaultRecordSnapshot(
                oldId = d.optLong("id", 0L),
                url = d.optString("url"),
                fileName = d.optString("fileName"),
                mimeType = d.optString("mimeType", "application/octet-stream"),
                kind = d.optString("kind", "FILE"),
                status = d.optString("status", "DONE"),
                totalBytes = d.optLong("totalBytes", 0L),
                createdAt = d.optLong("createdAt", System.currentTimeMillis()),
                isFavorite = d.optBoolean("isFavorite", false),
                tag = d.optString("tag", ""),
                durationMs = d.optLong("durationMs", 0L),
                lastPositionMs = d.optLong("lastPositionMs", 0L),
                lastPlayedAt = d.optLong("lastPlayedAt", 0L),
                sourceKey = d.optString("sourceKey", ""),
                folderPath = d.optString("folderPath", ""),
                readProgressPercent = d.optInt("readProgressPercent", 0).coerceIn(0, 100),
                isOfflineAvailable = d.optBoolean("isOfflineAvailable", false),
                deletedAtMs = d.optLong("deletedAtMs", 0L),
            )
        }
        return out
    }

    private fun parseKnowledge(arr: JSONArray?): List<SkVaultKnowledgeSnapshot> {
        if (arr == null) return emptyList()
        val out = ArrayList<SkVaultKnowledgeSnapshot>(arr.length())
        for (i in 0 until arr.length()) {
            val k = arr.optJSONObject(i) ?: continue
            val oldId = k.optLong("downloadId", 0L)
            if (oldId <= 0L) continue
            out += SkVaultKnowledgeSnapshot(
                oldDownloadId = oldId,
                transcript = k.optString("transcript", ""),
                summaryJson = k.optString("summaryJson", ""),
                sourceType = k.optString("sourceType", ""),
                updatedAt = k.optLong("updatedAt", 0L),
            )
        }
        return out
    }

    private fun parseRules(arr: JSONArray?): List<SkVaultRuleSnapshot> {
        if (arr == null) return emptyList()
        val out = ArrayList<SkVaultRuleSnapshot>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            out += SkVaultRuleSnapshot(
                sourceKey = r.optString("sourceKey"),
                sourceLabel = r.optString("sourceLabel"),
                strategy = r.optString("strategy", "INBOX"),
                targetSubfolder = r.optString("targetSubfolder", ""),
                updatedAt = r.optLong("updatedAt", 0L),
            )
        }
        return out
    }
}
