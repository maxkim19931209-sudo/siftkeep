package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.bx.xiutanmu.core.database.FolderRuleDao
import com.bx.xiutanmu.core.database.FolderRuleEntity
import com.bx.xiutanmu.core.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 智能文件夹规则仓库与 SAF 目录协调器：
 * - 管理「来源 -> 分类」规则的增删改查；
 * - 扫描待导入文件批次，返回尚未记忆规则的新来源（同批去重，仅轻问一次）；
 * - 统一协调 SAF 根目录权限校验、真实子目录流式复制与可选删除原文件策略。
 */
class SmartFolderRepository(
    private val context: Context,
    private val dao: FolderRuleDao,
    private val settings: AppSettings,
    val writer: SafFolderWriter = SafFolderWriter(context),
) {
    val rules: Flow<List<FolderRuleEntity>> = dao.observeAll()

    suspend fun getAllRules(): List<FolderRuleEntity> = withContext(Dispatchers.IO) { dao.getAll() }

    suspend fun getRule(sourceKey: String): FolderRuleEntity? = withContext(Dispatchers.IO) {
        dao.getBySourceKey(sourceKey)
    }

    /** 保存或更新某来源的整理规则（持久化固定 targetSubfolder，切换语言绝不分裂目录） */
    suspend fun saveRule(
        source: DetectedSource,
        strategy: FolderStrategy,
        isEnglish: Boolean,
        customSubfolder: String? = null,
    ): FolderRuleEntity = withContext(Dispatchers.IO) {
        val target = customSubfolder?.let { SmartFolderEngine.sanitizeRelativePath(it) }
            ?.takeIf { it.isNotBlank() }
            ?: SmartFolderEngine.buildInitialTargetSubfolder(source, strategy, isEnglish)
        val entity = FolderRuleEntity(
            sourceKey = source.sourceKey,
            sourceLabel = source.displayLabel(isEnglish),
            strategy = strategy.code,
            targetSubfolder = target,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        entity
    }

    /** 在设置页修改已有规则策略（自动更新持久化目标子目录） */
    suspend fun updateRuleStrategy(
        existing: FolderRuleEntity,
        newStrategy: FolderStrategy,
        isEnglish: Boolean,
    ): FolderRuleEntity = withContext(Dispatchers.IO) {
        val src = DetectedSource(
            sourceKey = existing.sourceKey,
            labelZh = existing.sourceLabel,
            labelEn = existing.sourceLabel,
        )
        val nextTarget = SmartFolderEngine.buildInitialTargetSubfolder(src, newStrategy, isEnglish)
        val updated = existing.copy(
            strategy = newStrategy.code,
            targetSubfolder = nextTarget,
            updatedAt = System.currentTimeMillis(),
        )
        dao.upsert(updated)
        updated
    }

    suspend fun deleteRule(sourceKey: String) = withContext(Dispatchers.IO) {
        dao.deleteBySourceKey(sourceKey)
    }

    suspend fun clearAllRules() = withContext(Dispatchers.IO) {
        dao.deleteAll()
    }

    /** 获取当前有效且具读写权限的 SAF 根目录 Uri（未授权或权限失效返回 null） */
    suspend fun getActiveSafTreeUri(): Uri? = withContext(Dispatchers.IO) {
        val raw = runCatching { settings.customStorageTreeUri.first() }.getOrDefault("").trim()
        if (!writer.hasValidTreePermission(raw)) return@withContext null
        runCatching { Uri.parse(raw) }.getOrNull()
    }

    /** 是否开启「存入后删除原文件」（默认 false） */
    suspend fun shouldDeleteSourceAfterImport(): Boolean = withContext(Dispatchers.IO) {
        runCatching { settings.deleteSourceAfterImport.first() }.getOrDefault(false)
    }

    /** 扫描一批待导入 URI，找出尚未在 `folder_rules` 中记忆规则的新来源（按 sourceKey 去重） */
    suspend fun findUnknownSources(
        uris: List<Uri>,
        fromSystemShare: Boolean = false,
    ): List<DetectedSource> = withContext(Dispatchers.IO) {
        val existingKeys = dao.getAll().map { it.sourceKey }.toSet()
        val seen = linkedMapOf<String, DetectedSource>()
        for (uri in uris) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val name = queryDisplayName(uri)
            val detected = SmartFolderEngine.detectSource(
                uriString = uri.toString(),
                mimeType = mime,
                fileName = name,
                fromSystemShare = fromSystemShare,
            )
            if (detected.sourceKey !in existingKeys && detected.sourceKey !in seen) {
                seen[detected.sourceKey] = detected
            }
        }
        seen.values.toList()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
