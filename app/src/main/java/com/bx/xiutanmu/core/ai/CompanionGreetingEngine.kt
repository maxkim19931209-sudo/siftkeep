package com.bx.xiutanmu.core.ai

import java.util.Calendar

/**
 * 「澄镜对话」双模式枚举：
 * - ASSISTANT：助手模式（查库、总结、整理、工具调用与事实核验）
 * - CHAT：陪聊模式（温和真诚、短句为主、先接住情绪再给轻建议）
 */
enum class CompanionMode {
    ASSISTANT,
    CHAT,
}

/** 底部快捷接话胶囊 */
data class CompanionQuickChip(
    val id: String,
    val label: String,
    val prompt: String,
    val iconKind: IconKind = IconKind.SPARK,
) {
    enum class IconKind { MOON, CHAT, SPARK }
}

/**
 * 本地零 Token 主动开场与心理安全护栏引擎：
 * - 100% 本地确定性规则生成，绝不偷跑付费 API；
 * - 严格隐私隔离：绝不读取、统计或提及任何 /vault/ 加密保险箱内容；
 * - 心理安全护栏：不宣称心理诊疗资质；检测到极端绝望或自伤风险表达时，温和共情并立即提示联系身边信任的人与专业援助热线。
 */
object CompanionGreetingEngine {

    /**
     * 生成主动开场白（零 Token、零保险箱数据）。
     */
    fun buildGreeting(
        mode: CompanionMode,
        isEn: Boolean,
        hasAiKey: Boolean,
        inVault: Boolean,
        failedTaskCount: Int,
        recent24hCount: Int,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): String {
        if (inVault) {
            return if (isEn) {
                "Vault privacy active\nLocal chats stay strictly isolated"
            } else {
                "当前处于隐私保护状态\n所有记录仅保存在本机"
            }
        }
        return when (mode) {
            CompanionMode.CHAT -> buildChatGreeting(hourOfDay, isEn)
            CompanionMode.ASSISTANT -> buildAssistantGreeting(
                isEn = isEn,
                hasAiKey = hasAiKey,
                failedTaskCount = failedTaskCount,
                recent24hCount = recent24hCount,
            )
        }
    }

    private fun buildChatGreeting(hour: Int, isEn: Boolean): String {
        if (isEn) {
            return when (hour) {
                in 5..10 -> "Good morning, slept well?\nTake your time to ease into today"
                in 11..13 -> "Take a short breather at noon\nWant to chat for a bit"
                in 14..17 -> "Afternoon already, how's your day going\nWant to unwind for a moment"
                in 18..23 -> "Good evening, feeling a bit tired today,\nwant to chat for a bit"
                else -> "Still awake this late?\nI'm here if you want to talk quietly"
            }
        }
        return when (hour) {
            in 5..10 -> "早安，昨晚睡得还好吗，\n今天慢慢来就好"
            in 11..13 -> "中午先歇口气吧，\n要不要随便聊聊"
            in 14..17 -> "下午过得顺心吗，\n累了可以来喘口气"
            in 18..23 -> "晚上好，今天有点累吗，\n要不要随便聊聊"
            else -> "这么晚还没睡呀，\n睡不着的话我陪你聊两句"
        }
    }

    private fun buildAssistantGreeting(
        isEn: Boolean,
        hasAiKey: Boolean,
        failedTaskCount: Int,
        recent24hCount: Int,
    ): String {
        if (failedTaskCount > 0) {
            return if (isEn) {
                "$failedTaskCount download task${if (failedTaskCount > 1) "s" else ""} failed\nWant me to check them with you"
            } else {
                "有 $failedTaskCount 条任务还没完成，\n要我帮你看看原因吗"
            }
        }
        if (recent24hCount > 0) {
            return if (isEn) {
                "$recent24hCount new item${if (recent24hCount > 1) "s" else ""} added in the last 24h\nWant me to organize or summarize"
            } else {
                "近 24 小时新收了 $recent24hCount 条内容，\n要我帮你理一下吗"
            }
        }
        if (!hasAiKey) {
            return if (isEn) {
                "Local mode is ready\nSearch library, jot a note, or set a timer"
            } else {
                "本地模式随时可用，\n找资料、记笔记或定个睡眠定时都可以"
            }
        }
        return if (isEn) {
            "I'm right here\nTell me what to search, summarize, or sort"
        } else {
            "我在，随时说说\n你想查什么或整理什么"
        }
    }

    /** 判断开场白是否在主动提醒近 24 小时新收内容 */
    fun isGreetingAboutRecent24h(greetingText: String): Boolean {
        val g = greetingText.lowercase()
        return g.contains("24") && (g.contains("新收") || g.contains("理一下") || g.contains("new item") || g.contains("organize"))
    }

    /**
     * 生成近 24 小时新增条目精简清单（标题、类型、时间、tags，最多 8 条，严格排除保险箱与回收站），
     * 在用户回应主动开场气泡时注入本轮模型上下文，避免上下文断链。
     */
    fun buildRecent24hContextBlock(
        records: List<com.bx.xiutanmu.core.database.DownloadEntity>,
        nowMs: Long = System.currentTimeMillis(),
        isEn: Boolean = false,
        maxItems: Int = 8,
    ): String {
        val since = nowMs - 24L * 3600L * 1000L
        val recent = records
            .filter {
                it.status == com.bx.xiutanmu.core.download.DownloadStatus.DONE &&
                    it.deletedAtMs == 0L &&
                    it.createdAt >= since &&
                    !com.bx.xiutanmu.core.storage.SidecarMetadataWriter.isSidecarFileName(it.fileName)
            }
            .sortedByDescending { it.createdAt }
            .take(maxItems.coerceIn(1, 10))
        if (recent.isEmpty()) return ""
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        return buildString {
            if (isEn) {
                appendLine("Recent 24h newly saved items in local Library (${recent.size} shown; use this list directly when the user asks how to organize them):")
            } else {
                appendLine("近 24 小时本地库新收条目清单（共展示 ${recent.size} 条；用户追问“怎么理/帮我理一下”时请直接基于这份清单给出整理建议，不要误答成 AI 记忆教学）：")
            }
            recent.forEachIndexed { idx, r ->
                val title = r.fileName.substringBeforeLast('.', r.fileName)
                val timeStr = fmt.format(java.util.Date(r.createdAt))
                val tagPart = if (r.tag.isNotBlank()) " · #${r.tag}" else ""
                appendLine("${idx + 1}. 《$title》[${r.kind}] ($timeStr$tagPart)")
            }
        }.trimEnd()
    }

    /** 陪聊模式专属 3 枚快捷接话胶囊 */
    fun chatQuickChips(isEn: Boolean): List<CompanionQuickChip> = if (isEn) {
        listOf(
            CompanionQuickChip("chat_tired", "Feeling tired", "Feeling a bit tired today", CompanionQuickChip.IconKind.MOON),
            CompanionQuickChip("chat_casual", "Just chat", "Let's just chat casually for a bit", CompanionQuickChip.IconKind.CHAT),
            CompanionQuickChip("chat_sort", "Sort my day", "Help me sort out what I collected today", CompanionQuickChip.IconKind.SPARK),
        )
    } else {
        listOf(
            CompanionQuickChip("chat_tired", "今天有点累", "今天有点累，想先喘口气", CompanionQuickChip.IconKind.MOON),
            CompanionQuickChip("chat_casual", "随便聊聊", "没什么特别的事，随便聊聊吧", CompanionQuickChip.IconKind.CHAT),
            CompanionQuickChip("chat_sort", "帮我理一下", "帮我把今天收的内容理一下", CompanionQuickChip.IconKind.SPARK),
        )
    }

    /**
     * 陪聊模式下是否检测到用户明确需要操作本地库/浏览器工具（避免日常聊天乱调无意义工具）。
     */
    fun shouldEnableToolsInChatMode(prompt: String): Boolean {
        val p = prompt.trim().lowercase()
        if (p.isEmpty()) return false
        val actionKeywords = listOf(
            "帮我理一下", "理一下", "整理", "找资料", "查一下", "搜一下", "搜索", "库里", "播放", "播单",
            "总结", "转写", "逐字稿", "记笔记", "存为笔记", "下载", "保存", "任务队列", "体检", "导出", "表格",
            "search", "library", "organize", "sort my", "summarize", "transcript", "play ", "download", "export", "note",
        )
        return actionKeywords.any { p.contains(it) }
    }

    // 常见夸张口语白名单，防止误触发心理安全护栏
    private val benignExaggerations = listOf(
        "累死", "笑死", "困死", "饿死", "热死", "冷死", "忙死", "气死", "急死", "烦死", "吓死",
        "dying of laughter", "dead tired", "starving to death", "kill time",
    )

    // 极端绝望或自伤高风险表达检测（纯本地规则，不上传）
    private val crisisPatterns = listOf(
        Regex("""不想活|活不下去|活着没意思|活着太累了想结束|结束生命|结束自己的生命|离开这个世界"""),
        Regex("""自杀|轻生|自残|割腕|跳楼|跳河|吞药|上吊|烧炭|寻短见|去死吧我自己|想死掉|真的想死"""),
        Regex("""\b(kill myself|commit suicide|suicidal|end my life|want to die|don'?t want to live|self[- ]?harm|cut myself|hurt myself)\b""", RegexOption.IGNORE_CASE),
    )

    /** 检测输入是否命中极端绝望或自伤风险词 */
    fun detectCrisisSignal(input: String): Boolean {
        val cleaned = input.trim()
        if (cleaned.length < 2) return false
        var stripped = cleaned.lowercase()
        benignExaggerations.forEach { stripped = stripped.replace(it, "") }
        return crisisPatterns.any { it.containsMatchIn(stripped) }
    }

    /** 命中风险词后的本地温和共情与全球中性专业支持提示（零延迟、不宣称诊疗资质） */
    fun buildCrisisSupportReply(isEn: Boolean): String = if (isEn) {
        "I hear how heavy and painful things feel right now, and you don't have to carry this alone. " +
            "Companion chat is not medical advice or crisis care, so please reach out to someone you trust or local professional support / emergency services right away:\n\n" +
            "• Contact your local emergency number or a nearby professional support helpline for confidential help.\n" +
            "• Message a trusted friend or family member right now and let them stay with you."
    } else {
        "听得出来你现在真的很难受、很压抑，辛苦你撑到现在。陪聊模式仅作日常轻量陪伴，非医疗或心理咨询服务，但你不需要一个人扛着这些：\n\n" +
            "• 如遇紧急情况，请立即联系身边信任的家人、朋友，或寻求当地专业支持与紧急求助服务。\n" +
            "• 哪怕现在什么都不想多说，先给一位能帮到你的人发条消息，好吗？"
    }
}
