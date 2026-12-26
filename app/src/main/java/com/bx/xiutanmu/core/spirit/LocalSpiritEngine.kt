package com.bx.xiutanmu.core.spirit

import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.AiMemoryEntity
import com.bx.xiutanmu.core.database.DailyActivityEntity
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.LibraryFtsIndex
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.echo.DailyEchoRepository
import com.bx.xiutanmu.core.echo.EchoRange
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.ui.common.ProactiveBubble
import com.bx.xiutanmu.ui.common.ProactiveBubbleTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 纯本地解析出的确定性快捷意图（0 网络、0 Token） */
sealed interface LocalQuickIntent {
    data class SearchLibrary(val keyword: String) : LocalQuickIntent
    data object ResumePlay : LocalQuickIntent
    data object PausePlay : LocalQuickIntent
    data class SeekBy(val deltaSeconds: Int) : LocalQuickIntent
    data class SleepTimer(val minutes: Int) : LocalQuickIntent
    data class SaveNote(val content: String) : LocalQuickIntent
    data class OpenSharedUrl(val url: String) : LocalQuickIntent
    data object CleanOrphanCache : LocalQuickIntent
    data class SetSilentShield(val enabled: Boolean) : LocalQuickIntent
    data object ShowYesterdayEcho : LocalQuickIntent
    data object OpenBackupGuide : LocalQuickIntent
    data class CleanPunctuation(val text: String) : LocalQuickIntent
    data class ConvertTradSimp(val text: String) : LocalQuickIntent
    data object InspectFailedTasks : LocalQuickIntent
}

/** 零 AI 快捷指令执行结果 */
data class LocalQuickActionResult(
    val handled: Boolean,
    val replyText: String = "",
    val openUrlInBrowser: String? = null,
)

/**
 * 澄镜 · 纯本地「零 AI」小灵引擎（LocalSpiritEngine）：
 * - 100% 本地 Kotlin + SQLite 执行，零网络请求、零 Token 消耗、无需 API Key；
 * - 严格隔离加密保险箱（`inVault == true` 时一切主动扫描与气泡提醒全部静默跳过）；
 * - 两大能力：
 *   1) [evaluateProactiveBubble]：续播接力 / 本地记忆关键词呼应 / 7 天习惯时段 / 数据健康提醒（24h 冷却 + 单屏最多 1 条）；
 *   2) [tryHandleQuickAction]：零 AI 确定性快捷意图路由（搜库、播控、睡眠定时、存笔记、提纯链接、清理残留、昨日回响、标点/繁简轻处理）。
 */
object LocalSpiritEngine {

    private const val SIX_HOURS_MS = 6L * 60L * 60L * 1000L
    private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private val STOP_WORDS = setOf(
        "的", "了", "和", "是", "在", "我", "你", "他", "她", "它", "们", "这", "那",
        "一个", "一些", "如何", "什么", "不要", "可以", "需要", "喜欢", "默认", "规则",
        "偏好", "纠错", "使用", "记录", "视频", "音频", "笔记", "文档", "文件", "内容",
    )

    // 常用繁简对照轻量表（零外部字典依赖，离线可用）
    private val TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '書' to '书', '學' to '学', '習' to '习', '語' to '语', '錄' to '录', '音' to '音',
        '視' to '视', '頻' to '频', '體' to '体', '驗' to '验', '開' to '开', '關' to '关',
        '設' to '设', '置' to '置', '備' to '备', '份' to '份', '還' to '还', '復' to '复',
        '記' to '记', '憶' to '忆', '檢' to '检', '索' to '索', '網' to '网', '頁' to '页',
        '瀏' to '浏', '覽' to '览', '隱' to '隐', '私' to '私', '鎖' to '锁', '離' to '离',
        '線' to '线', '轉' to '转', '寫' to '写', '時' to '时', '間' to '间', '長' to '长',
        '圖' to '图', '標' to '标', '題' to '题', '點' to '点', '擊' to '击', '選' to '选',
        '擇' to '择', '刪' to '删', '除' to '除', '清' to '清', '理' to '理', '殘' to '残',
        '留' to '留', '緩' to '缓', '存' to '存', '鏡' to '镜', '靈' to '灵', '靜' to '静',
        '響' to '响', '聲' to '声', '腦' to '脑', '機' to '机', '電' to '电', '話' to '话',
        '會' to '会', '議' to '议', '總' to '总', '結' to '结', '對' to '对', '應' to '应',
        '與' to '与', '為' to '为', '這' to '这', '個' to '个', '們' to '们', '來' to '来',
        '說' to '说', '請' to '请', '謝' to '谢', '發' to '发', '現' to '现', '實' to '实',
        '際' to '际', '問' to '问', '無' to '无', '法' to '法', '進' to '进', '行' to '行',
    )

    // ==================== 一、4 大本地主动提醒规则（纯本地零 Token） ====================

    /** 评估当前是否有符合 24h 冷却且非保险箱的本地主动气泡（最多返回 1 条） */
    suspend fun evaluateProactiveBubble(
        container: AppContainer,
        tracker: ProactiveBubbleTracker,
        nowMs: Long = System.currentTimeMillis(),
    ): ProactiveBubble? = withContext(Dispatchers.IO) {
        if (container.inVaultSession.value) return@withContext null

        val records = runCatching { container.downloads.records.first() }.getOrDefault(emptyList())
            .filter { it.status == DownloadStatus.DONE }
        val memories = runCatching { container.database.aiMemoryDao().getEnabled() }.getOrDefault(emptyList())
        val today = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate()
        val weekStart = today.minusDays(6).format(DATE_FMT)
        val todayStr = today.format(DATE_FMT)
        val recentLogs = runCatching { container.database.dailyActivityDao().getByDateRange(weekStart, todayStr) }
            .getOrDefault(emptyList())
        val orphanBytes = container.plugins.orphanCacheBytes.value
        val firstLaunchAt = runCatching { container.settings.firstLaunchAt.first() }.getOrDefault(0L)
        val lastBackupAt = runCatching { container.settings.lastLocalBackupAt.first() }.getOrDefault(0L)

        selectBestProactiveBubble(
            records = records,
            memories = memories,
            recentActivities = recentLogs,
            orphanCacheBytes = orphanBytes,
            firstLaunchAtMs = firstLaunchAt,
            lastBackupAtMs = lastBackupAt,
            inVault = container.inVaultSession.value,
            tracker = tracker,
            nowMs = nowMs,
        )
    }

    /** 纯 Kotlin 规则引擎（可直接单元测试，严格按优先级选出最多 1 条符合 24h 冷却的气泡） */
    fun selectBestProactiveBubble(
        records: List<DownloadEntity>,
        memories: List<AiMemoryEntity>,
        recentActivities: List<DailyActivityEntity>,
        orphanCacheBytes: Long,
        firstLaunchAtMs: Long,
        lastBackupAtMs: Long,
        inVault: Boolean,
        tracker: ProactiveBubbleTracker,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ProactiveBubble? {
        if (inVault) return null

        // 规则 1：续看 / 续听接力（进度 10%–90% 且距今 >= 6 小时）
        val resumeCandidate = records
            .filter { rec ->
                val playable = rec.kind == "VIDEO" || rec.kind == "AUDIO" ||
                    rec.mimeType.startsWith("video/") || rec.mimeType.startsWith("audio/")
                if (!playable || rec.durationMs <= 0L || rec.lastPlayedAt <= 0L) return@filter false
                val ratio = rec.lastPositionMs.toDouble() / rec.durationMs.toDouble()
                ratio in 0.10..0.90 && (nowMs - rec.lastPlayedAt) >= SIX_HOURS_MS
            }
            .maxByOrNull { it.lastPlayedAt }
        if (resumeCandidate != null && tracker.canShow("resume_relay", resumeCandidate.id, inVault = false, nowMs = nowMs)) {
            val posSec = (resumeCandidate.lastPositionMs / 1000L).coerceAtLeast(0L)
            val mmss = "%02d:%02d".format(posSec / 60L, posSec % 60L)
            return ProactiveBubble(
                triggerType = "resume_relay",
                itemId = resumeCandidate.id,
                message = "上次那条听到 $mmss，要接着看完吗？",
                quickPrompt = "续播",
            )
        }

        // 规则 2：本地记忆关键词呼应（最新入库条目命中本地启用记忆关键词，零 LLM）
        val latestRecord = records.maxByOrNull { it.createdAt }
        if (latestRecord != null && memories.isNotEmpty() &&
            tracker.canShow("memory_echo", latestRecord.id, inVault = false, nowMs = nowMs)
        ) {
            val matchedKw = findMatchingMemoryKeyword(latestRecord.fileName + " " + latestRecord.tag, memories)
            if (matchedKw != null && !latestRecord.tag.contains(matchedKw, ignoreCase = true)) {
                return ProactiveBubble(
                    triggerType = "memory_echo",
                    itemId = latestRecord.id,
                    message = "这条提到你之前记下的「$matchedKw」，要归到一起吗？",
                    quickPrompt = matchedKw,
                )
            }
        }

        // 规则 3：习惯时段轻提醒（近 7 天当前小时高频 >= 3 次且今日尚未打开）
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val curHour = zdt.hour
        val todayStr = zdt.toLocalDate().format(DATE_FMT)
        val playedTodayIds = recentActivities
            .filter { it.date == todayStr && it.action == "play" && it.itemId > 0L }
            .map { it.itemId }
            .toSet()
        val habitEntry = recentActivities
            .filter { it.action == "play" && it.itemId > 0L && it.activeHour == curHour && it.itemId !in playedTodayIds }
            .groupBy { it.itemId }
            .entries
            .filter { it.value.size >= 3 }
            .maxByOrNull { it.value.size }
        if (habitEntry != null && tracker.canShow("habit_hour", habitEntry.key, inVault = false, nowMs = nowMs)) {
            val title = habitEntry.value.lastOrNull()?.title?.take(12).orEmpty().ifBlank { "常听条目" }
            return ProactiveBubble(
                triggerType = "habit_hour",
                itemId = habitEntry.key,
                message = "平时这个点你常听「$title」，要现在播吗？",
                quickPrompt = "播放 #${habitEntry.key}",
            )
        }

        // 规则 4a：插件目录存在残留缓存
        if (orphanCacheBytes > 0L && tracker.canShow("orphan_cache", 1L, inVault = false, nowMs = nowMs)) {
            val mb = ((orphanCacheBytes + 524_288L) / (1024L * 1024L)).coerceAtLeast(1L)
            return ProactiveBubble(
                triggerType = "orphan_cache",
                itemId = 1L,
                message = "检测到插件残留缓存约 $mb MB，要一键清理吗？",
                quickPrompt = "清理残留",
            )
        }

        // 规则 4b：疑似重复导入文件（同 fileName 或同 >0 大小出现 >= 2 次）
        val dupGroup = records
            .filter { it.totalBytes > 0L }
            .groupBy { "${it.totalBytes}:${it.mimeType}" }
            .values
            .firstOrNull { it.size >= 2 }
        if (dupGroup != null && tracker.canShow("dup_files", dupGroup.first().id, inVault = false, nowMs = nowMs)) {
            return ProactiveBubble(
                triggerType = "dup_files",
                itemId = dupGroup.first().id,
                message = "库内发现疑似重复导入的文件，要整理一下吗？",
                quickPrompt = "搜 ${dupGroup.first().fileName.substringBeforeLast('.').take(8)}",
            )
        }

        // 规则 4c：超过 7 天未做本地备份（安装满 7 天后轻提醒）
        val backupAnchor = maxOf(lastBackupAtMs, firstLaunchAtMs)
        if (backupAnchor > 0L && (nowMs - backupAnchor) >= SEVEN_DAYS_MS &&
            tracker.canShow("backup_due", 1L, inVault = false, nowMs = nowMs)
        ) {
            return ProactiveBubble(
                triggerType = "backup_due",
                itemId = 1L,
                message = "已超过 7 天未做本地备份，要导出一次备份包吗？",
                quickPrompt = "备份",
            )
        }

        return null
    }

    /** 纯 Kotlin 记忆关键词匹配（过滤停用词与 < 2 字短词） */
    fun findMatchingMemoryKeyword(text: String, memories: List<AiMemoryEntity>): String? {
        if (text.isBlank()) return null
        val lowerText = text.lowercase()
        for (mem in memories) {
            if (!mem.enabled) continue
            val candidates = (mem.title + " " + mem.content)
                .split(Regex("""[\s,，。；;：:、|/()（）【】\[\]「」『』《》"'!?！？]+"""))
                .map { it.trim() }
                .filter { it.length >= 2 && it !in STOP_WORDS }
            for (kw in candidates) {
                if (lowerText.contains(kw.lowercase())) return kw
            }
        }
        return null
    }

    // ==================== 二、零 AI 快捷意图路由（LocalQuickActions） ====================

    /** 纯 Kotlin 确定性本地指令解析（0 网络、0 Token） */
    fun parseQuickIntent(rawInput: String): LocalQuickIntent? {
        val text = rawInput.trim()
        if (text.isEmpty()) return null

        // 1. 存笔记：<内容>
        val noteMatch = Regex("""^(?:存笔记|记笔记|保存笔记)\s*[:：]\s*(.+)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(text)
        if (noteMatch != null) {
            val body = noteMatch.groupValues[1].trim()
            if (body.isNotEmpty()) return LocalQuickIntent.SaveNote(body)
        }

        // 2. 清理标点 / 繁简转换
        val cleanPunc = Regex("""^(?:清理标点|整理标点|清洗标点)\s*[:：]\s*(.+)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(text)
        if (cleanPunc != null) return LocalQuickIntent.CleanPunctuation(cleanPunc.groupValues[1].trim())

        val tradSimp = Regex("""^(?:繁简转换|转简体|简繁转换)\s*[:：]\s*(.+)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(text)
        if (tradSimp != null) return LocalQuickIntent.ConvertTradSimp(tradSimp.groupValues[1].trim())

        // 3. 播控遥控：续播 / 暂停 / 快进 N 秒 / 快退 N 秒 / 睡眠定时 N 分钟
        if (text in setOf("续播", "继续播放", "继续听", "继续看", "恢复播放")) {
            return LocalQuickIntent.ResumePlay
        }
        if (text in setOf("暂停", "暂停播放", "停止播放", "别播了")) {
            return LocalQuickIntent.PausePlay
        }
        val seekForward = Regex("""^快进\s*(\d+)\s*(?:秒|s|S)?$""").matchEntire(text)
        if (seekForward != null) {
            val sec = seekForward.groupValues[1].toIntOrNull()?.coerceIn(1, 600) ?: 15
            return LocalQuickIntent.SeekBy(sec)
        }
        val seekBack = Regex("""^快退\s*(\d+)\s*(?:秒|s|S)?$""").matchEntire(text)
        if (seekBack != null) {
            val sec = seekBack.groupValues[1].toIntOrNull()?.coerceIn(1, 600) ?: 15
            return LocalQuickIntent.SeekBy(-sec)
        }
        val sleepMatch = Regex("""^(?:睡眠定时|定时停止|定时关闭)\s*(\d+)\s*(?:分钟|分|min)?$""").matchEntire(text)
            ?: Regex("""^(\d+)\s*(?:分钟|分)后(?:停止|暂停|关闭)$""").matchEntire(text)
        if (sleepMatch != null) {
            val mins = sleepMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 240) ?: 30
            return LocalQuickIntent.SleepTimer(mins)
        }

        // 4. 备份 / 清理残留 / 静音护盾 / 昨日回响
        if (text in setOf("清理残留", "清理插件残留", "清残留")) return LocalQuickIntent.CleanOrphanCache
        if (text in setOf("开启静音护盾", "打开静音护盾", "静音护盾")) return LocalQuickIntent.SetSilentShield(true)
        if (text in setOf("关闭静音护盾", "关掉静音护盾")) return LocalQuickIntent.SetSilentShield(false)
        if (text in setOf("昨日回响", "看看昨日回响", "今日足迹", "澄镜足迹")) return LocalQuickIntent.ShowYesterdayEcho
        if (text in setOf("备份", "本地备份", "导出备份", "导出本地备份")) return LocalQuickIntent.OpenBackupGuide
        if (text in setOf("查看失败任务", "失败任务", "查看下载失败", "失败的下载")) return LocalQuickIntent.InspectFailedTasks

        // 5. 搜库定位：搜 XX / 找 XX / 搜索 XX
        val searchMatch = Regex("""^(?:搜|找|搜索|查一下|搜库)\s+(.+)$""").matchEntire(text)
            ?: Regex("""^(?:搜|找)(.{2,20})$""").matchEntire(text)
        if (searchMatch != null) {
            val kw = searchMatch.groupValues[1].trim()
            if (kw.isNotEmpty() && !kw.startsWith("http")) return LocalQuickIntent.SearchLibrary(kw)
        }

        // 6. 直接粘贴含 URL 的分享口令（提取干净链接；明确要求保存/下载/总结/预检的 AI 指令绝不截胡）
        val isAiUrlAction = Regex("""确定保存|确认保存|保存到库|加入队列|下载|总结|提炼|预检|分析|提取""").containsMatchIn(text)
        if (!isAiUrlAction && (text.contains("http://", ignoreCase = true) || text.contains("https://", ignoreCase = true))) {
            val cleanUrl = AuthorFeedFetcher.cleanSharedUrl(text)
            if (!cleanUrl.isNullOrBlank()) {
                return LocalQuickIntent.OpenSharedUrl(cleanUrl)
            }
        }

        return null
    }

    /** 尝试用纯本地逻辑执行用户指令；未命中时返回 `handled = false`，交由后续云端 AI 或零 Key 温和引导 */
    suspend fun tryHandleQuickAction(
        container: AppContainer,
        controller: BrowserController,
        rawInput: String,
    ): LocalQuickActionResult = withContext(Dispatchers.IO) {
        val intent = parseQuickIntent(rawInput) ?: return@withContext LocalQuickActionResult(handled = false)
        when (intent) {
            is LocalQuickIntent.SearchLibrary -> {
                val allDone = container.downloads.records.first().filter { it.status == DownloadStatus.DONE }
                val knowledgeMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }
                val hits = LibraryFtsIndex.search(container.database, allDone, knowledgeMap, intent.keyword, limit = 6)
                val byId = allDone.associateBy { it.id }
                val lines = buildList {
                    hits.forEach { h ->
                        val item = byId[h.downloadId] ?: return@forEach
                        val loc = h.location?.let { "（$it）" }.orEmpty()
                        add("· ${item.fileName}$loc")
                    }
                    if (isEmpty()) {
                        allDone.filter { it.fileName.contains(intent.keyword, ignoreCase = true) || it.tag.contains(intent.keyword, ignoreCase = true) }
                            .take(6)
                            .forEach { add("· ${it.fileName}") }
                    }
                }
                val reply = if (lines.isEmpty()) {
                    "本地库里没找到包含「${intent.keyword}」的条目（加密保险箱已自动跳过）。"
                } else {
                    "在本地库为你找到 ${lines.size} 条相关记录：\n" + lines.joinToString("\n")
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            LocalQuickIntent.ResumePlay -> {
                val active = container.player.state.value.activeItem
                if (active != null) {
                    withContext(Dispatchers.Main) { container.player.play() }
                    LocalQuickActionResult(handled = true, replyText = "已继续播放「${active.fileName}」。")
                } else {
                    val last = container.downloads.records.first()
                        .filter { it.status == DownloadStatus.DONE && it.lastPlayedAt > 0L }
                        .maxByOrNull { it.lastPlayedAt }
                    if (last != null) {
                        val speed = container.settings.defaultPlaybackSpeed.first()
                        withContext(Dispatchers.Main) { container.player.open(last, speed) }
                        LocalQuickActionResult(handled = true, replyText = "已为你续播「${last.fileName}」。")
                    } else {
                        LocalQuickActionResult(handled = true, replyText = "暂无最近播放记录，可在「库」里选一条音视频开始播放。")
                    }
                }
            }

            LocalQuickIntent.PausePlay -> {
                withContext(Dispatchers.Main) { container.player.pause() }
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                LocalQuickActionResult(handled = true, replyText = if (isEn) "Playback paused." else "已暂停播放。")
            }

            is LocalQuickIntent.SeekBy -> {
                withContext(Dispatchers.Main) { container.player.seekBy(intent.deltaSeconds * 1000L) }
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val reply = if (isEn) {
                    if (intent.deltaSeconds >= 0) "Forwarded ${intent.deltaSeconds}s." else "Rewound ${-intent.deltaSeconds}s."
                } else {
                    val dir = if (intent.deltaSeconds >= 0) "快进 ${intent.deltaSeconds} 秒" else "快退 ${-intent.deltaSeconds} 秒"
                    "已为你$dir。"
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            is LocalQuickIntent.SleepTimer -> {
                withContext(Dispatchers.Main) { container.player.setSleepTimer(intent.minutes) }
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val reply = if (isEn) {
                    "Sleep timer set: playback will stop in ${intent.minutes} min."
                } else {
                    "已设好睡眠定时：${intent.minutes} 分钟后自动停止播放。"
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            is LocalQuickIntent.SaveNote -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val defaultTitle = if (isEn) "Quick Note" else "随手短笔记"
                val tag = if (isEn) "Note" else "笔记"
                val title = intent.content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(22) ?: defaultTitle
                val saved = container.downloads.saveQuickNote(title = title, body = intent.content, tag = tag)
                runCatching {
                    LibraryFtsIndex.upsert(container.database, saved.id, title, tag, intent.content)
                }
                container.dailyEcho.recordActivity(itemId = saved.id, itemType = "note", title = title, action = "note_created")
                val reply = if (isEn) {
                    "Saved note \"$title\" to Library for offline search."
                } else {
                    "已存入本地库短笔记「$title」，随时可离线搜索查看。"
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            is LocalQuickIntent.OpenSharedUrl -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                withContext(Dispatchers.Main) { controller.load(intent.url) }
                LocalQuickActionResult(
                    handled = true,
                    replyText = if (isEn) "Opened link in the built-in browser:\n${intent.url}" else "已为你提取干净链接并在内置浏览器打开：\n${intent.url}",
                    openUrlInBrowser = intent.url,
                )
            }

            LocalQuickIntent.CleanOrphanCache -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val freed = container.plugins.clearOrphanPluginCache()
                val reply = if (freed <= 0L) {
                    if (isEn) "Plugin storage is clean with no leftover cache." else "插件目录很干净，当前没有可清理的残留缓存。"
                } else {
                    val mb = ((freed + 524_288L) / (1024L * 1024L)).coerceAtLeast(1L)
                    if (isEn) "Cleaned plugin leftovers and freed ~$mb MB." else "已清理插件残留缓存，释放约 $mb MB 空间。"
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            LocalQuickIntent.InspectFailedTasks -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val failed = container.downloads.records.first()
                    .filter { it.status == DownloadStatus.FAILED }
                    .take(5)
                val reply = if (failed.isEmpty()) {
                    if (isEn) "Download queue is clean with no failed tasks." else "当前下载队列很干净，没有失败的任务。"
                } else {
                    val lines = failed.map { item ->
                        val fallback = if (isEn) "Network or site limit" else "网络或站点限制"
                        val reason = item.error?.take(48)?.ifBlank { fallback } ?: fallback
                        "· ${item.fileName} ($reason)"
                    }
                    val head = if (isEn) "Found ${failed.size} failed tasks. Retry from Download Tasks:\n" else "当前有 ${failed.size} 条失败任务，可在右上角任务列表中一键重试：\n"
                    head + lines.joinToString("\n")
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            is LocalQuickIntent.SetSilentShield -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                container.settings.setSilentInterceptNotice(intent.enabled)
                val msg = if (isEn) {
                    if (intent.enabled) "Quiet Shield enabled. Popups and app redirects will be muted." else "Quiet Shield notice turned off."
                } else {
                    if (intent.enabled) "已开启静音护盾，网页弹窗与唤起提示将静默拦截。" else "已关闭静默拦截提示。"
                }
                LocalQuickActionResult(handled = true, replyText = msg)
            }

            LocalQuickIntent.ShowYesterdayEcho -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                val stats = container.dailyEcho.loadStats(EchoRange.YESTERDAY)
                val reply = if (stats.isQuiet) {
                    if (isEn) "Yesterday's Echo (local): quiet day with no logged activity." else "昨日回响（本地零 Token 统计）：昨天很安静，暂无听看读记录。"
                } else {
                    val dur = DailyEchoRepository.formatDurationCompact(stats.totalDurationSeconds)
                    if (isEn) {
                        buildString {
                            append("Yesterday's Echo (${stats.startDate} · Local):\n")
                            append("· Focus time: $dur\n")
                            append("· ${stats.videoCount} videos / ${stats.audioCount} audio / ${stats.documentCount} docs / ${stats.noteCount} notes\n")
                            if (stats.mutedPopupsCount > 0) append("· Muted popups & redirects: ${stats.mutedPopupsCount}\n")
                            if (!stats.topReplayedTitle.isNullOrBlank()) append("· Most replayed: \"${stats.topReplayedTitle}\" (${stats.topReplayedCount})")
                        }.trim()
                    } else {
                        buildString {
                            append("昨日回响（${stats.startDate} · 纯本地统计）：\n")
                            append("· 沉浸时长：$dur\n")
                            append("· 视频 ${stats.videoCount} 条 / 音频 ${stats.audioCount} 条 / 文档 ${stats.documentCount} 份 / 笔记 ${stats.noteCount} 篇\n")
                            if (stats.mutedPopupsCount > 0) append("· 静音弹窗与跳转：${stats.mutedPopupsCount} 次\n")
                            if (!stats.topReplayedTitle.isNullOrBlank()) append("· 最常回放：《${stats.topReplayedTitle}》（${stats.topReplayedCount} 次）")
                        }.trim()
                    }
                }
                LocalQuickActionResult(handled = true, replyText = reply)
            }

            LocalQuickIntent.OpenBackupGuide -> {
                val isEn = java.util.Locale.getDefault().language.startsWith("en")
                LocalQuickActionResult(
                    handled = true,
                    replyText = if (isEn) {
                        "Go to Siftkeep → Records & Data → Export / Restore Local Backup to save a .zip backup (keys and logins excluded by default)."
                    } else {
                        "你可以前往「澄镜 → 记录与数据 → 导出 / 恢复本地备份」一键导出 .zip 备份包（默认不含 AI 密钥与登录信息，安全无忧）。"
                    },
                )
            }

            is LocalQuickIntent.CleanPunctuation -> {
                LocalQuickActionResult(handled = true, replyText = cleanPunctuationLocal(intent.text))
            }

            is LocalQuickIntent.ConvertTradSimp -> {
                LocalQuickActionResult(handled = true, replyText = convertTraditionalToSimplified(intent.text))
            }
        }
    }

    /** 纯本地标点与空白规整（先统一中英文标点，再去标点前后冗余空白并折叠重复标点） */
    fun cleanPunctuationLocal(raw: String): String = raw
        .replace(",", "，")
        .replace("!", "！")
        .replace("?", "？")
        .replace(Regex("""[ \t]+"""), " ")
        .replace(Regex("""\s*([，。！？；：、])\s*"""), "$1")
        .replace(Regex("""([，。！？]){2,}"""), "$1")
        .trim()

    /** 纯本地常用繁转简 */
    fun convertTraditionalToSimplified(raw: String): String =
        buildString(raw.length) {
            raw.forEach { ch -> append(TRAD_TO_SIMP[ch] ?: ch) }
        }
}
