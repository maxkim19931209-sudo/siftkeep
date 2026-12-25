package com.bx.xiutanmu.core.ai

import android.content.Context
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 顶部建议胶囊条目（纯本地零 API 成本）：
 * - [actionId] 为稳定动作标识，仅用于本地数值统计，严禁包含任何标题、正文或路径。
 * - [label] 展示给用户的简短胶囊文案。
 * - [prompt] 点击后发送的指令（零 Key 模式下同样对齐本地确定性动作）。
 */
data class ContextSuggestion(
    val actionId: String,
    val label: String,
    val prompt: String,
)

/**
 * 单个建议动作的本机纯数值统计（严禁存标题、正文或任何保险箱条目）。
 */
data class SuggestionActionStats(
    val actionId: String,
    val clickCount: Int = 0,
    val impressionCount: Int = 0,
    val consecutiveSkips: Int = 0,
    val lastUsedAtMs: Long = 0L,
)

/**
 * 轻量本地使用统计存储（SharedPreferences 异步落盘，零打开延迟）：
 * 仅按 actionId 记录点击次数、展示次数、连续未点击次数与最近使用时间。
 */
class SuggestionUsageStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** 读取全部动作的本机统计快照 */
    fun loadAll(): Map<String, SuggestionActionStats> {
        val raw = prefs.getString(KEY_STATS_JSON, null) ?: return emptyMap()
        return parseStatsJson(raw)
    }

    /** 记录本次展示的一组动作：展示次数 +1，连续未点击次数 +1（保险箱态调用方须跳过） */
    fun recordImpressions(actionIds: List<String>) {
        if (actionIds.isEmpty()) return
        val map = loadAll().toMutableMap()
        actionIds.distinct().forEach { id ->
            if (id.isBlank()) return@forEach
            val prev = map[id] ?: SuggestionActionStats(id)
            map[id] = prev.copy(
                impressionCount = prev.impressionCount + 1,
                consecutiveSkips = prev.consecutiveSkips + 1,
            )
        }
        saveMap(map, notify = false)
    }

    /** 记录用户真实点击某个动作：点击次数 +1，连续未点击清零，更新最近使用时间 */
    fun recordClick(actionId: String, nowMs: Long = System.currentTimeMillis()) {
        if (actionId.isBlank()) return
        val map = loadAll().toMutableMap()
        val prev = map[actionId] ?: SuggestionActionStats(actionId)
        map[actionId] = prev.copy(
            clickCount = prev.clickCount + 1,
            consecutiveSkips = 0,
            lastUsedAtMs = nowMs,
        )
        saveMap(map, notify = true)
    }

    private fun saveMap(map: Map<String, SuggestionActionStats>, notify: Boolean) {
        prefs.edit().putString(KEY_STATS_JSON, serializeStatsJson(map)).apply()
        if (notify) _version.value = _version.value + 1
    }

    companion object {
        private const val PREFS_NAME = "siftkeep_suggestion_usage"
        private const val KEY_STATS_JSON = "action_stats_v1"

        internal fun serializeStatsJson(map: Map<String, SuggestionActionStats>): String {
            val root = JSONObject()
            map.forEach { (id, s) ->
                if (id.isNotBlank()) {
                    root.put(
                        id,
                        JSONObject()
                            .put("c", s.clickCount)
                            .put("i", s.impressionCount)
                            .put("s", s.consecutiveSkips)
                            .put("t", s.lastUsedAtMs),
                    )
                }
            }
            return root.toString()
        }

        internal fun parseStatsJson(raw: String): Map<String, SuggestionActionStats> = runCatching {
            val root = JSONObject(raw)
            val out = LinkedHashMap<String, SuggestionActionStats>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val obj = root.optJSONObject(id) ?: continue
                out[id] = SuggestionActionStats(
                    actionId = id,
                    clickCount = obj.optInt("c", 0).coerceAtLeast(0),
                    impressionCount = obj.optInt("i", 0).coerceAtLeast(0),
                    consecutiveSkips = obj.optInt("s", 0).coerceAtLeast(0),
                    lastUsedAtMs = obj.optLong("t", 0L).coerceAtLeast(0L),
                )
            }
            out
        }.getOrDefault(emptyMap())
    }
}

/**
 * 纯本地、零人设预设的个性化 3 槽位建议胶囊引擎（零 API 成本、纯 Kotlin 可单测）：
 * - 槽位 1（当前情境优先）：失败下载任务 > 当前公开网页 > 当前在播/最近非保险箱媒体 > 中性通用项；
 * - 槽位 2（本机高频习惯）：仅从用户真实点击过的动作中按衰减权重择优，冷启动回退中性通用项；
 * - 槽位 3（库内轻线索或已用习惯）：仅基于本机已有行为与近 24h 非保险箱数据动态补充（如用过转写且有未转写音视频、用过睡眠定时且夜间 22:00 后、有多条同主题资料可对比），无命中回退中性通用项；
 * - 自动衰减：同一动作连续展示 >= 5 次未被点击自动降权，避免反复硬塞；
 * - 硬红线：全程过滤 isVault == true 与 /vault/ 路径，保险箱数据绝不参与统计或文案生成；零 Key 模式下同样全可点击执行。
 */
object ContextSuggestionResolver {

    const val ACTION_FAILED_TASKS = "failed_tasks"
    const val ACTION_WEB_LATEST_VIDEO = "web_latest_video"
    const val ACTION_WEB_EXTRACT_LINKS = "web_extract_links"
    const val ACTION_WEB_SUMMARIZE = "web_summarize"
    const val ACTION_WEB_SAVE_NOTE = "web_save_note"
    const val ACTION_VIDEO_DISTILL = "video_distill"
    const val ACTION_VIDEO_EXTRACT_AUDIO = "video_extract_audio"
    const val ACTION_AUDIO_TRANSCRIBE = "audio_transcribe"
    const val ACTION_DOC_SUMMARIZE = "doc_summarize"
    const val ACTION_COMPARE_RELATED = "compare_related"
    const val ACTION_SEARCH_LIBRARY = "search_library"
    const val ACTION_QUICK_NOTE = "quick_note"
    const val ACTION_YESTERDAY_ECHO = "yesterday_echo"
    const val ACTION_SLEEP_TIMER = "sleep_timer"
    const val ACTION_PLAY_RESUME = "play_resume"
    const val ACTION_CLEAN_CACHE = "clean_cache"

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val WEEK_MS = 7L * DAY_MS
    const val DECAY_SKIP_THRESHOLD = 5

    enum class SceneKind {
        FAILED_TASKS,
        WEB_PAGE,
        VIDEO_ITEM,
        AUDIO_ITEM,
        DOCUMENT_OR_NOTE,
        DEFAULT,
    }

    /** 过滤所有保险箱或路径含 /vault/ 的记录 */
    internal fun isSafeNonVault(item: DownloadEntity): Boolean {
        val uri = item.contentUri.orEmpty()
        if (uri.contains("/vault/", ignoreCase = true)) return false
        if (item.fileName.contains("/vault/", ignoreCase = true)) return false
        if (item.url.contains("/vault/", ignoreCase = true)) return false
        return true
    }

    /** 计算动作的本机习惯权重：仅点击过才计分；连续 5 次未点击自动降权 */
    internal fun computeHabitScore(stats: SuggestionActionStats, nowMs: Long): Double {
        if (stats.clickCount <= 0) return 0.0
        val base = stats.clickCount * 10.0
        val ageMs = (nowMs - stats.lastUsedAtMs).coerceAtLeast(0L)
        val recencyBonus = when {
            stats.lastUsedAtMs > 0L && ageMs <= DAY_MS -> 6.0
            stats.lastUsedAtMs > 0L && ageMs <= WEEK_MS -> 3.0
            else -> 0.0
        }
        val raw = base + recencyBonus
        if (stats.consecutiveSkips < DECAY_SKIP_THRESHOLD) return raw
        val extraSkips = (stats.consecutiveSkips - DECAY_SKIP_THRESHOLD).coerceAtMost(10)
        // 连续 5 次未点击降权至 25%，每多跳过一次继续按 0.8 衰减，避免反复硬塞
        var decayed = raw * 0.25
        repeat(extraSkips) { decayed *= 0.8 }
        return decayed
    }

    /** 判断某动作是否因连续展示 5 次未被点击而处于衰减态 */
    internal fun isDecayed(actionId: String, usageStats: Map<String, SuggestionActionStats>): Boolean {
        val st = usageStats[actionId] ?: return false
        return st.consecutiveSkips >= DECAY_SKIP_THRESHOLD
    }

    /** 识别当前情境并按零人设 3 槽位去重生成最多 3 条个性化建议 */
    fun resolve(
        browserActive: Boolean,
        browserUrl: String,
        browserTitle: String,
        recentItem: DownloadEntity?,
        inVault: Boolean = false,
        libraryRecords: List<DownloadEntity> = emptyList(),
        transcribedItemIds: Set<Long> = emptySet(),
        usageStats: Map<String, SuggestionActionStats> = emptyMap(),
        hasAiKey: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = java.time.LocalTime.now().hour,
        isEn: Boolean = false,
    ): Pair<SceneKind, List<ContextSuggestion>> {
        // 保险箱硬红线：绝不读取页面/库内数据或使用统计，仅返回纯中性通用项
        if (inVault) {
            return SceneKind.DEFAULT to neutralFallbacks(hasAiKey = hasAiKey, webActive = false, isEn = isEn).take(3)
        }

        val safeRecords = libraryRecords.filter(::isSafeNonVault)
        val safeRecent = recentItem?.takeIf(::isSafeNonVault)
        val cleanUrl = browserUrl.trim()
        val isHttpWeb = browserActive && (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://"))
        val lowerUrl = cleanUrl.lowercase()
        val isVideoSite = isHttpWeb && (
            lowerUrl.contains("douyin.com") || lowerUrl.contains("bilibili.com") || lowerUrl.contains("youtube.com")
        )
        val hasFailedTask = safeRecords.any { it.status == DownloadStatus.FAILED }

        // ==================== 槽位 1：当前情境优先 ====================
        val (sceneKind, slot1) = resolveSlot1(
            hasFailedTask = hasFailedTask,
            isHttpWeb = isHttpWeb,
            isVideoSite = isVideoSite,
            browserTitle = browserTitle,
            safeRecent = safeRecent,
            hasAiKey = hasAiKey,
            isEn = isEn,
        )

        val picked = mutableListOf(slot1)
        val usedIds = mutableSetOf(slot1.actionId)

        // ==================== 槽位 2：本机高频习惯（仅来自真实点击历史） ====================
        val habitCandidates = usageStats.values
            .filter { it.clickCount > 0 && it.actionId !in usedIds }
            .sortedByDescending { computeHabitScore(it, nowMs) }
            .mapNotNull { st ->
                materializeAction(
                    actionId = st.actionId,
                    isHttpWeb = isHttpWeb,
                    isVideoSite = isVideoSite,
                    browserTitle = browserTitle,
                    safeRecent = safeRecent,
                    hasFailedTask = hasFailedTask,
                    hasAiKey = hasAiKey,
                    isEn = isEn,
                )
            }
        val slot2 = habitCandidates.firstOrNull()
            ?: neutralFallbacks(hasAiKey = hasAiKey, webActive = isHttpWeb, isEn = isEn).firstOrNull { it.actionId !in usedIds }
        if (slot2 != null && usedIds.add(slot2.actionId)) {
            picked += slot2
        }

        // ==================== 槽位 3：库内轻线索或已用习惯 ====================
        val slot3 = resolveSlot3(
            safeRecords = safeRecords,
            transcribedItemIds = transcribedItemIds,
            usageStats = usageStats,
            usedIds = usedIds,
            hasAiKey = hasAiKey,
            isHttpWeb = isHttpWeb,
            nowMs = nowMs,
            currentHour = currentHour,
            isEn = isEn,
        ) ?: habitCandidates.firstOrNull { it.actionId !in usedIds }
            ?: neutralFallbacks(hasAiKey = hasAiKey, webActive = isHttpWeb, isEn = isEn).firstOrNull { it.actionId !in usedIds }

        if (slot3 != null && usedIds.add(slot3.actionId)) {
            picked += slot3
        }

        // 兜底补齐至最多 3 条（严格去重）
        if (picked.size < 3) {
            for (fb in neutralFallbacks(hasAiKey = hasAiKey, webActive = isHttpWeb, isEn = isEn)) {
                if (picked.size >= 3) break
                if (usedIds.add(fb.actionId)) picked += fb
            }
        }
        return sceneKind to picked.take(3)
    }

    private fun resolveSlot1(
        hasFailedTask: Boolean,
        isHttpWeb: Boolean,
        isVideoSite: Boolean,
        browserTitle: String,
        safeRecent: DownloadEntity?,
        hasAiKey: Boolean,
        isEn: Boolean,
    ): Pair<SceneKind, ContextSuggestion> {
        // 存在失败下载任务时最高优提示查看失败任务
        if (hasFailedTask) {
            return SceneKind.FAILED_TASKS to buildFailedTaskSuggestion(hasAiKey, isEn)
        }
        if (isHttpWeb) {
            if (isVideoSite) {
                return if (hasAiKey) {
                    SceneKind.WEB_PAGE to ContextSuggestion(
                        actionId = ACTION_WEB_LATEST_VIDEO,
                        label = if (isEn) "Latest video" else "找最新一条",
                        prompt = if (isEn) {
                            "Find the latest public video from this creator or list and prepare to save it"
                        } else {
                            "帮我查看当前页作者或列表里的最新一条公开视频并准备保存"
                        },
                    )
                } else {
                    SceneKind.WEB_PAGE to ContextSuggestion(
                        actionId = ACTION_QUICK_NOTE,
                        label = if (isEn) "Quick note" else "记一条",
                        prompt = if (isEn) "Save note: capture idea from current page" else "存笔记：记录当前页面灵感",
                    )
                }
            }
            return if (hasAiKey) {
                val shortTitle = browserTitle.trim().take(12).ifBlank { if (isEn) "this page" else "当前网页" }
                SceneKind.WEB_PAGE to ContextSuggestion(
                    actionId = ACTION_WEB_SUMMARIZE,
                    label = if (isEn) "Summarize page" else "总结本页",
                    prompt = if (isEn) {
                        "Extract the main text of \"$shortTitle\" and summarize its key takeaways"
                    } else {
                        "帮我提取当前网页「$shortTitle」的正文并总结核心要点"
                    },
                )
            } else {
                SceneKind.WEB_PAGE to ContextSuggestion(
                    actionId = ACTION_QUICK_NOTE,
                    label = if (isEn) "Quick note" else "记一条",
                    prompt = if (isEn) "Save note: excerpt from current page" else "存笔记：记录当前网页摘录",
                )
            }
        }
        if (safeRecent != null) {
            val shortName = safeRecent.fileName.substringBeforeLast('.').take(12)
            return when (classifyItem(safeRecent)) {
                ItemKind.VIDEO -> SceneKind.VIDEO_ITEM to if (hasAiKey) {
                    ContextSuggestion(
                        actionId = ACTION_VIDEO_DISTILL,
                        label = if (isEn) "Distill video" else "提炼视频要点",
                        prompt = if (isEn) {
                            "Distill key points and chapters for video \"$shortName\" (item_id=${safeRecent.id})"
                        } else {
                            "帮我提炼视频「$shortName」（item_id=${safeRecent.id}）的核心要点与章节"
                        },
                    )
                } else {
                    ContextSuggestion(
                        ACTION_PLAY_RESUME,
                        if (isEn) "Resume playback" else "续播当前媒体",
                        if (isEn) "Resume" else "续播",
                    )
                }
                ItemKind.AUDIO -> SceneKind.AUDIO_ITEM to if (hasAiKey) {
                    ContextSuggestion(
                        actionId = ACTION_AUDIO_TRANSCRIBE,
                        label = if (isEn) "Transcribe & summarize" else "转写整理纪要",
                        prompt = if (isEn) {
                            "Transcribe recording \"$shortName\" (item_id=${safeRecent.id}) and organize it into structured notes"
                        } else {
                            "帮我把录音「$shortName」（item_id=${safeRecent.id}）转写并整理成结构化纪要"
                        },
                    )
                } else {
                    ContextSuggestion(
                        ACTION_PLAY_RESUME,
                        if (isEn) "Resume playback" else "续播当前媒体",
                        if (isEn) "Resume" else "续播",
                    )
                }
                ItemKind.DOC_OR_NOTE -> SceneKind.DOCUMENT_OR_NOTE to if (hasAiKey) {
                    ContextSuggestion(
                        actionId = ACTION_DOC_SUMMARIZE,
                        label = if (isEn) "Summarize doc" else "总结文档核心",
                        prompt = if (isEn) {
                            "Read and summarize the core content of document \"$shortName\" (item_id=${safeRecent.id})"
                        } else {
                            "读取并帮我总结文档「$shortName」（item_id=${safeRecent.id}）的核心内容"
                        },
                    )
                } else {
                    ContextSuggestion(
                        ACTION_SEARCH_LIBRARY,
                        if (isEn) "Search Library" else "找资料",
                        if (isEn) "Search $shortName" else "搜 $shortName",
                    )
                }
                ItemKind.OTHER -> SceneKind.DEFAULT to ContextSuggestion(
                    actionId = ACTION_SEARCH_LIBRARY,
                    label = if (isEn) "Search Library" else "找资料",
                    prompt = if (hasAiKey) {
                        if (isEn) "Show recent items saved in my Library" else "看看我库里最近保存了哪些资料"
                    } else {
                        if (isEn) "Search recent" else "搜 最近"
                    },
                )
            }
        }
        return SceneKind.DEFAULT to ContextSuggestion(
            actionId = ACTION_SEARCH_LIBRARY,
            label = if (isEn) "Search Library" else "找资料",
            prompt = if (hasAiKey) {
                if (isEn) "Browse videos, audio, documents, and notes in my Library" else "看看我库里有哪些视频、音频、文档和笔记"
            } else {
                if (isEn) "Yesterday's Echo" else "昨日回响"
            },
        )
    }

    private fun resolveSlot3(
        safeRecords: List<DownloadEntity>,
        transcribedItemIds: Set<Long>,
        usageStats: Map<String, SuggestionActionStats>,
        usedIds: Set<String>,
        hasAiKey: Boolean,
        isHttpWeb: Boolean,
        nowMs: Long,
        currentHour: Int,
        isEn: Boolean,
    ): ContextSuggestion? {
        val recent24hDone = safeRecords.filter {
            it.status == DownloadStatus.DONE && (nowMs - it.createdAt) in 0L..DAY_MS
        }

        // 线索 A：仅当用户用过转写/提炼，且近 24h 非保险箱确有未转写音视频，且未处于 5 次未点击衰减态
        val userUsedTranscribe = (usageStats[ACTION_AUDIO_TRANSCRIBE]?.clickCount ?: 0) > 0 ||
            (usageStats[ACTION_VIDEO_DISTILL]?.clickCount ?: 0) > 0
        if (hasAiKey && userUsedTranscribe && ACTION_AUDIO_TRANSCRIBE !in usedIds && !isDecayed(ACTION_AUDIO_TRANSCRIBE, usageStats)) {
            val untranscribed = recent24hDone.firstOrNull { item ->
                val k = classifyItem(item)
                (k == ItemKind.AUDIO || k == ItemKind.VIDEO) && item.id !in transcribedItemIds
            }
            if (untranscribed != null) {
                val shortName = untranscribed.fileName.substringBeforeLast('.').take(12)
                return ContextSuggestion(
                    actionId = ACTION_AUDIO_TRANSCRIBE,
                    label = if (isEn) "Transcribe media" else "转写未处理媒体",
                    prompt = if (isEn) {
                        "Transcribe \"$shortName\" (item_id=${untranscribed.id}) and summarize the key takeaways"
                    } else {
                        "帮我把「$shortName」（item_id=${untranscribed.id}）转写并整理核心要点"
                    },
                )
            }
        }

        // 线索 B：仅当用户真实用过「睡眠定时」后，才在夜间 22:00 后推荐睡眠定时（严禁对未用过的用户强塞）
        val userUsedSleep = (usageStats[ACTION_SLEEP_TIMER]?.clickCount ?: 0) > 0
        val isNight = currentHour >= 22 || currentHour < 4
        if (userUsedSleep && isNight && ACTION_SLEEP_TIMER !in usedIds && !isDecayed(ACTION_SLEEP_TIMER, usageStats)) {
            return ContextSuggestion(
                actionId = ACTION_SLEEP_TIMER,
                label = if (isEn) "Sleep timer 30m" else "睡眠定时 30 分",
                prompt = if (isEn) "Sleep timer 30 minutes" else "睡眠定时 30 分钟",
            )
        }

        // 线索 C：近 24h 非保险箱有多条同主题（同非空标签或 >=2 条同类型可对比资料）
        if (hasAiKey && ACTION_COMPARE_RELATED !in usedIds && !isDecayed(ACTION_COMPARE_RELATED, usageStats)) {
            val hasSameTagGroup = recent24hDone
                .filter { it.tag.isNotBlank() }
                .groupBy { it.tag.trim().lowercase() }
                .any { it.value.size >= 2 }
            val hasMultiRecentDocsOrMedia = recent24hDone.size >= 2
            if (hasSameTagGroup || hasMultiRecentDocsOrMedia) {
                return ContextSuggestion(
                    actionId = ACTION_COMPARE_RELATED,
                    label = if (isEn) "Compare items" else "对比相关资料",
                    prompt = if (isEn) {
                        "Compare related items saved to Library in the last 24 hours and highlight similarities and differences"
                    } else {
                        "帮我对比分析近 24 小时入库的几条相关资料，总结共同点与差异"
                    },
                )
            }
        }

        // 无特定线索时，如处于网页态且槽位未占满，可按需补中性通用项
        return neutralFallbacks(hasAiKey = hasAiKey, webActive = isHttpWeb, isEn = isEn).firstOrNull {
            it.actionId !in usedIds && !isDecayed(it.actionId, usageStats)
        }
    }

    /** 将本机历史点击过的 actionId 实例化为当前情境下合法、可执行的建议 */
    private fun materializeAction(
        actionId: String,
        isHttpWeb: Boolean,
        isVideoSite: Boolean,
        browserTitle: String,
        safeRecent: DownloadEntity?,
        hasFailedTask: Boolean,
        hasAiKey: Boolean,
        isEn: Boolean,
    ): ContextSuggestion? = when (actionId) {
        ACTION_FAILED_TASKS -> if (hasFailedTask) buildFailedTaskSuggestion(hasAiKey, isEn) else null
        ACTION_WEB_LATEST_VIDEO -> if (hasAiKey && isVideoSite) {
            ContextSuggestion(
                ACTION_WEB_LATEST_VIDEO,
                if (isEn) "Latest video" else "找最新一条",
                if (isEn) {
                    "Find the latest public video from this creator or list and prepare to save it"
                } else {
                    "帮我查看当前页作者或列表里的最新一条公开视频并准备保存"
                },
            )
        } else null
        ACTION_WEB_EXTRACT_LINKS -> if (hasAiKey && isHttpWeb) {
            ContextSuggestion(
                ACTION_WEB_EXTRACT_LINKS,
                if (isEn) "Scan page items" else "识别本页作品",
                if (isEn) {
                    "Extract visible media items and creator profiles from the current public web page"
                } else {
                    "提取当前公开网页上可见的作品列表与作者主页"
                },
            )
        } else null
        ACTION_WEB_SUMMARIZE -> if (hasAiKey && isHttpWeb) {
            val t = browserTitle.trim().take(12).ifBlank { if (isEn) "this page" else "当前网页" }
            ContextSuggestion(
                ACTION_WEB_SUMMARIZE,
                if (isEn) "Summarize page" else "总结本页",
                if (isEn) {
                    "Extract the main text of \"$t\" and summarize its key takeaways"
                } else {
                    "帮我提取当前网页「$t」的正文并总结核心要点"
                },
            )
        } else null
        ACTION_WEB_SAVE_NOTE -> if (hasAiKey && isHttpWeb) {
            val t = browserTitle.trim().take(12).ifBlank { if (isEn) "this page" else "当前网页" }
            ContextSuggestion(
                ACTION_WEB_SAVE_NOTE,
                if (isEn) "Save as note" else "存为库内笔记",
                if (isEn) {
                    "Distill the current web page \"$t\" into a concise note and save it to Library"
                } else {
                    "把当前网页「$t」提炼为简洁笔记存入库"
                },
            )
        } else null
        ACTION_VIDEO_DISTILL -> if (hasAiKey && safeRecent != null && classifyItem(safeRecent) == ItemKind.VIDEO) {
            val n = safeRecent.fileName.substringBeforeLast('.').take(12)
            ContextSuggestion(
                ACTION_VIDEO_DISTILL,
                if (isEn) "Distill video" else "提炼视频要点",
                if (isEn) {
                    "Distill key points and chapters for video \"$n\" (item_id=${safeRecent.id})"
                } else {
                    "帮我提炼视频「$n」（item_id=${safeRecent.id}）的核心要点与章节"
                },
            )
        } else null
        ACTION_VIDEO_EXTRACT_AUDIO -> if (hasAiKey && safeRecent != null && classifyItem(safeRecent) == ItemKind.VIDEO) {
            val n = safeRecent.fileName.substringBeforeLast('.').take(12)
            ContextSuggestion(
                ACTION_VIDEO_EXTRACT_AUDIO,
                if (isEn) "Extract audio" else "抽取纯音频",
                if (isEn) {
                    "Extract audio only from video \"$n\" (item_id=${safeRecent.id})"
                } else {
                    "帮我把视频「$n」（item_id=${safeRecent.id}）提取为纯音频"
                },
            )
        } else null
        ACTION_AUDIO_TRANSCRIBE -> if (hasAiKey && safeRecent != null && classifyItem(safeRecent) == ItemKind.AUDIO) {
            val n = safeRecent.fileName.substringBeforeLast('.').take(12)
            ContextSuggestion(
                ACTION_AUDIO_TRANSCRIBE,
                if (isEn) "Transcribe & summarize" else "转写整理纪要",
                if (isEn) {
                    "Transcribe recording \"$n\" (item_id=${safeRecent.id}) and organize it into structured notes"
                } else {
                    "帮我把录音「$n」（item_id=${safeRecent.id}）转写并整理成结构化纪要"
                },
            )
        } else null
        ACTION_DOC_SUMMARIZE -> if (hasAiKey && safeRecent != null && classifyItem(safeRecent) == ItemKind.DOC_OR_NOTE) {
            val n = safeRecent.fileName.substringBeforeLast('.').take(12)
            ContextSuggestion(
                ACTION_DOC_SUMMARIZE,
                if (isEn) "Summarize doc" else "总结文档核心",
                if (isEn) {
                    "Read and summarize the core content of document \"$n\" (item_id=${safeRecent.id})"
                } else {
                    "读取并帮我总结文档「$n」（item_id=${safeRecent.id}）的核心内容"
                },
            )
        } else null
        ACTION_COMPARE_RELATED -> if (hasAiKey) {
            ContextSuggestion(
                ACTION_COMPARE_RELATED,
                if (isEn) "Compare items" else "对比相关资料",
                if (isEn) {
                    "Compare recent related items in Library and highlight similarities and differences"
                } else {
                    "帮我对比分析库里最近几条相关资料的共同点与差异"
                },
            )
        } else null
        ACTION_SEARCH_LIBRARY -> ContextSuggestion(
            ACTION_SEARCH_LIBRARY,
            if (isEn) "Search Library" else "找资料",
            if (hasAiKey) {
                if (isEn) "Browse videos, audio, documents, and notes in my Library" else "看看我库里有哪些视频、音频、文档和笔记"
            } else {
                if (isEn) "Search recent" else "搜 最近"
            },
        )
        ACTION_QUICK_NOTE -> ContextSuggestion(
            ACTION_QUICK_NOTE,
            if (isEn) "Quick note" else "记一条",
            if (isEn) "Save note: quick memo" else "存笔记：快速记录",
        )
        ACTION_YESTERDAY_ECHO -> ContextSuggestion(
            ACTION_YESTERDAY_ECHO,
            if (isEn) "Yesterday's Echo" else "昨日回响",
            if (isEn) "Yesterday's Echo" else "昨日回响",
        )
        ACTION_SLEEP_TIMER -> ContextSuggestion(
            ACTION_SLEEP_TIMER,
            if (isEn) "Sleep timer 30m" else "睡眠定时 30 分",
            if (isEn) "Sleep timer 30 minutes" else "睡眠定时 30 分钟",
        )
        ACTION_PLAY_RESUME -> ContextSuggestion(
            ACTION_PLAY_RESUME,
            if (isEn) "Resume" else "续播",
            if (isEn) "Resume" else "续播",
        )
        ACTION_CLEAN_CACHE -> ContextSuggestion(
            ACTION_CLEAN_CACHE,
            if (isEn) "Cleanup check" else "清理检查",
            if (isEn) "Clean leftovers" else "清理残留",
        )
        else -> null
    }

    private fun buildFailedTaskSuggestion(hasAiKey: Boolean, isEn: Boolean): ContextSuggestion = ContextSuggestion(
        actionId = ACTION_FAILED_TASKS,
        label = if (isEn) "Failed tasks" else "查看失败任务",
        prompt = if (hasAiKey) {
            if (isEn) "Check failed tasks in the download queue and explain why they failed" else "查看当前下载队列里失败的任务并告诉我失败原因"
        } else {
            if (isEn) "View failed tasks" else "查看失败任务"
        },
    )

    /** 中性、零人设通用兜底项（冷启动及零 Key 本地模式均直接可用） */
    private fun neutralFallbacks(hasAiKey: Boolean, webActive: Boolean, isEn: Boolean): List<ContextSuggestion> = buildList {
        add(
            ContextSuggestion(
                actionId = ACTION_SEARCH_LIBRARY,
                label = if (isEn) "Search Library" else "找资料",
                prompt = if (hasAiKey) {
                    if (isEn) "Browse videos, audio, documents, and notes in my Library" else "看看我库里有哪些视频、音频、文档和笔记"
                } else {
                    if (isEn) "Search recent" else "搜 最近"
                },
            ),
        )
        add(
            ContextSuggestion(
                ACTION_QUICK_NOTE,
                if (isEn) "Quick note" else "记一条",
                if (isEn) "Save note: quick memo" else "存笔记：快速记录",
            ),
        )
        if (hasAiKey && webActive) {
            add(
                ContextSuggestion(
                    ACTION_WEB_SUMMARIZE,
                    if (isEn) "Summarize page" else "总结本页",
                    if (isEn) "Read and summarize the key takeaways of the current public web page" else "帮我读取并总结当前公开网页的核心要点",
                ),
            )
        } else {
            add(
                ContextSuggestion(
                    ACTION_YESTERDAY_ECHO,
                    if (isEn) "Yesterday's Echo" else "昨日回响",
                    if (isEn) "Yesterday's Echo" else "昨日回响",
                ),
            )
        }
        add(
            ContextSuggestion(
                ACTION_CLEAN_CACHE,
                if (isEn) "Cleanup check" else "清理检查",
                if (isEn) "Clean leftovers" else "清理残留",
            ),
        )
    }

    private enum class ItemKind { VIDEO, AUDIO, DOC_OR_NOTE, OTHER }

    private fun classifyItem(item: DownloadEntity): ItemKind {
        val mime = item.mimeType.lowercase()
        val kind = item.kind.uppercase()
        val isPdfOrDoc = kind == "DOCUMENT" || kind == "NOTE" ||
            mime == "application/pdf" || mime.startsWith("text/") ||
            item.fileName.endsWith(".pdf", true) ||
            item.fileName.endsWith(".docx", true) ||
            item.fileName.endsWith(".md", true) ||
            item.fileName.endsWith(".txt", true) ||
            item.fileName.endsWith(".xlsx", true) ||
            item.fileName.endsWith(".csv", true)
        if (isPdfOrDoc) return ItemKind.DOC_OR_NOTE
        val isAudio = kind == "AUDIO" || mime.startsWith("audio/") ||
            item.fileName.endsWith(".m4a", true) || item.fileName.endsWith(".mp3", true) ||
            item.fileName.endsWith(".wav", true)
        if (isAudio) return ItemKind.AUDIO
        val isVideo = kind == "VIDEO" || mime.startsWith("video/") ||
            item.fileName.endsWith(".mp4", true) || item.fileName.endsWith(".mkv", true)
        if (isVideo) return ItemKind.VIDEO
        return ItemKind.OTHER
    }
}
