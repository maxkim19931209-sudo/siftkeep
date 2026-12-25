package com.bx.xiutanmu.core.ai

/** AI 任务复杂度分档（简单问答走 Fast，多步代理/跨条目对比/导出表格走 Smart） */
enum class AiTaskComplexity {
    FAST,
    SMART,
}

/**
 * 双模型路由、工具失败自愈重试判定与紧凑上下文组装（纯 Kotlin 可单测）。
 */
object AiModelRouter {
    private val SMART_KEYWORDS = listOf(
        "对比",
        "联合",
        "导出表格",
        "excel",
        "csv",
        "主页",
        "最新视频",
        "深度总结",
        "调研",
        "compare",
        "synthesize",
        "export table",
        "latest video",
    )

    private const val MAX_SELF_HEAL_RETRIES = 2

    /** 评估任务复杂度并路由至对应模型；若某档未配置则自动回退到主模型 */
    fun pickModel(
        prompt: String,
        fastModel: String,
        smartModel: String,
    ): String {
        val complexity = classify(prompt)
        val target = if (complexity == AiTaskComplexity.SMART) smartModel else fastModel
        return target.trim().ifBlank { smartModel.ifBlank { fastModel }.trim() }
    }

    fun classify(prompt: String): AiTaskComplexity {
        val low = prompt.lowercase()
        return if (prompt.length > 120 || SMART_KEYWORDS.any { low.contains(it) }) {
            AiTaskComplexity.SMART
        } else {
            AiTaskComplexity.FAST
        }
    }

    /**
     * 判断工具失败后是否允许自动自愈重试：
     * - 最多重试 [MAX_SELF_HEAL_RETRIES] 次；
     * - 遇到验证码、登录验证、权限拦截、需用户确认或不可逆写操作时立即停止，严禁盲目重试。
     */
    fun shouldAutoRetry(toolName: String, errorText: String, attempt: Int): Boolean {
        if (attempt >= MAX_SELF_HEAL_RETRIES) return false
        val stopWords = listOf(
            "验证码",
            "captcha",
            "登录验证",
            "权限",
            "确认",
            "remove_library_item",
            "enqueue_media_url",
            "trigger_webdav_archive",
        )
        return stopWords.none {
            errorText.contains(it, ignoreCase = true) || toolName.contains(it, ignoreCase = true)
        }
    }

    /** 组装低 Token 紧凑上下文块（仅含非保险箱条目与事实约束） */
    fun packCompactContext(
        pageHint: String?,
        topItemsSummary: List<String>,
        memoryBlock: String?,
    ): String = buildString {
        if (!memoryBlock.isNullOrBlank()) appendLine(memoryBlock)
        if (!pageHint.isNullOrBlank()) {
            appendLine(AiLocale.pick("【当前页面】", "[Current Page]"))
            appendLine(pageHint)
        }
        val safeItems = topItemsSummary.filterNot { it.contains("/vault/", ignoreCase = true) }.take(5)
        if (safeItems.isNotEmpty()) {
            appendLine(AiLocale.pick("【相关非保险箱条目】", "[Related Library Items]"))
            safeItems.forEach { appendLine("- $it") }
        }
        appendLine(
            AiLocale.pick(
                "【事实约束】仅依据以上与工具真实返回值作答；未知请直说，严禁编造链接或数字。",
                "[Fact Guard] Answer strictly from the context and tool results above; never fabricate links or numbers.",
            ),
        )
    }.trim()
}
