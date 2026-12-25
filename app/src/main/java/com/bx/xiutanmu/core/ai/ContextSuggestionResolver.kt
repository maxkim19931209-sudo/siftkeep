package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.database.DownloadEntity

/**
 * 零 API 成本的主动情境感知建议胶囊（纯 Kotlin 可单测）：
 * 依据当前浏览器页面或最近/在播的非保险箱库内条目，动态置顶 2–3 条最顺手的操作建议。
 * 硬红线：处于加密保险箱态或路径含 `/vault/` 时一律跳过，绝不泄露任何保险箱内容。
 */
data class ContextSuggestion(
    val label: String,
    val prompt: String,
)

object ContextSuggestionResolver {

    enum class SceneKind {
        WEB_PAGE,
        VIDEO_ITEM,
        AUDIO_ITEM,
        DOCUMENT_OR_NOTE,
        DEFAULT,
    }

    /** 识别当前情境并产出 3 条零成本置顶建议（纯 Kotlin 可单测） */
    fun resolve(
        browserActive: Boolean,
        browserUrl: String,
        browserTitle: String,
        recentItem: DownloadEntity?,
        inVault: Boolean = false,
    ): Pair<SceneKind, List<ContextSuggestion>> {
        if (inVault) {
            return SceneKind.DEFAULT to defaultSuggestions()
        }
        // 1. 当前浏览器正打开公开网页（长网页 / 视频站 / 搜索页）
        val cleanUrl = browserUrl.trim()
        if (browserActive && (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://"))) {
            val lower = cleanUrl.lowercase()
            val isVideoSite = lower.contains("douyin.com") || lower.contains("bilibili.com") || lower.contains("youtube.com")
            if (isVideoSite) {
                return SceneKind.WEB_PAGE to listOf(
                    ContextSuggestion("找最新一条", "帮我查看当前页作者或列表里的最新一条公开视频并准备保存"),
                    ContextSuggestion("识别本页作品", "提取当前公开网页上可见的作品列表与作者主页"),
                    ContextSuggestion("总结本页内容", "帮我读取并总结当前公开网页的主要信息"),
                )
            }
            val shortTitle = browserTitle.trim().take(12).ifBlank { "当前网页" }
            return SceneKind.WEB_PAGE to listOf(
                ContextSuggestion("总结本页要点", "帮我提取当前网页「$shortTitle」的正文并总结核心要点"),
                ContextSuggestion("存为库内笔记", "把当前网页「$shortTitle」提炼为简洁笔记存入库"),
                ContextSuggestion("识别本页媒体", "看看当前公开网页有哪些可保存的常规媒体"),
            )
        }

        // 2. 非保险箱的最近/在播库内条目（双重过滤 /vault/）
        val safeItem = recentItem?.takeIf { item ->
            val uri = item.contentUri.orEmpty()
            !uri.contains("/vault/", ignoreCase = true) && !item.fileName.contains("/vault/", ignoreCase = true)
        }
        if (safeItem != null) {
            val shortName = safeItem.fileName.substringBeforeLast('.').take(12)
            val mime = safeItem.mimeType.lowercase()
            val kind = safeItem.kind.uppercase()
            val isPdfOrDoc = kind == "DOCUMENT" || kind == "NOTE" ||
                mime == "application/pdf" || mime.startsWith("text/") ||
                safeItem.fileName.endsWith(".pdf", true) ||
                safeItem.fileName.endsWith(".docx", true) ||
                safeItem.fileName.endsWith(".md", true) ||
                safeItem.fileName.endsWith(".txt", true) ||
                safeItem.fileName.endsWith(".xlsx", true) ||
                safeItem.fileName.endsWith(".csv", true)
            val isAudio = !isPdfOrDoc && (kind == "AUDIO" || mime.startsWith("audio/") ||
                safeItem.fileName.endsWith(".m4a", true) || safeItem.fileName.endsWith(".mp3", true) ||
                safeItem.fileName.endsWith(".wav", true))
            val isVideo = !isPdfOrDoc && !isAudio && (kind == "VIDEO" || mime.startsWith("video/") ||
                safeItem.fileName.endsWith(".mp4", true) || safeItem.fileName.endsWith(".mkv", true))

            return when {
                isVideo -> SceneKind.VIDEO_ITEM to listOf(
                    ContextSuggestion("提炼视频要点", "帮我提炼视频「$shortName」（item_id=${safeItem.id}）的核心要点与章节"),
                    ContextSuggestion("对比库内资料", "帮我把「$shortName」和库里相关资料做一次横向对比汇总"),
                    ContextSuggestion("抽取纯音频", "帮我把视频「$shortName」（item_id=${safeItem.id}）提取为纯音频"),
                )
                isAudio -> SceneKind.AUDIO_ITEM to listOf(
                    ContextSuggestion("转写整理纪要", "帮我把录音「$shortName」（item_id=${safeItem.id}）转写并整理成结构化纪要"),
                    ContextSuggestion("提取行动项", "读取录音「$shortName」（item_id=${safeItem.id}）的逐字稿并提取待办行动项"),
                    ContextSuggestion("对比库内资料", "帮我把「$shortName」和库里相关笔记对比一下重点"),
                )
                isPdfOrDoc -> SceneKind.DOCUMENT_OR_NOTE to listOf(
                    ContextSuggestion("总结文档核心", "读取并帮我总结文档「$shortName」（item_id=${safeItem.id}）的核心内容"),
                    ContextSuggestion("跨条目对比", "帮我把「$shortName」和库里其他相关资料做跨条目联合对比"),
                    ContextSuggestion("提炼行动清单", "基于文档「$shortName」（item_id=${safeItem.id}）整理一份可执行清单"),
                )
                else -> SceneKind.DEFAULT to defaultSuggestions()
            }
        }

        return SceneKind.DEFAULT to defaultSuggestions()
    }

    private fun defaultSuggestions(): List<ContextSuggestion> = listOf(
        ContextSuggestion("查库内资料", "看看我库里有哪些视频、音频、文档和笔记"),
        ContextSuggestion("跨条目对比", "对比分析我库里最近几条资料的共同点与差异"),
        ContextSuggestion("总结最新笔记", "读取并帮我总结库里最新的一条笔记或文档"),
    )
}
