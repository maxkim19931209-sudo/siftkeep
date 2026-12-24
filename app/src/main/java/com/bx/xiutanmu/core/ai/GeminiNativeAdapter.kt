package com.bx.xiutanmu.core.ai

/**
 * Gemini 原生全模态适配器扩展位（BYOK 热插拔架构，v1.0 预留标准接口，零额外 SDK 依赖）：
 * 计划原生接入能力：
 * 1. 整段音视频直吞（Files API / inlineData）；
 * 2. 百万上下文整库对账；
 * 3. Structured Output（JSON Schema 强约束输出）；
 * 4. Search Grounding（公开网页检索校验）；
 * 5. Context Caching（高频长素材复用降本）。
 */
enum class GeminiCapability(val title: String, val description: String) {
    DIRECT_MEDIA_INGEST("整段音视频直吞", "直接上传本地音视频片段理解画面与语音"),
    MILLION_CONTEXT_LEDGER("百万上下文整库对账", "一次性关联库内海量笔记与逐字稿交叉检索"),
    STRUCTURED_OUTPUT("Structured Output", "按 JSON Schema 强约束输出步骤卡与台账"),
    SEARCH_GROUNDING("Search Grounding", "对公开事实进行实时检索核验"),
    CONTEXT_CACHING("Context Caching", "缓存长素材上下文以降低重复提问成本"),
}

data class GeminiAdapterConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL,
    val enableSearchGrounding: Boolean = false,
    val enableContextCaching: Boolean = false,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        const val DEFAULT_MODEL = "gemini-2.5-flash"

        /** 构造 Gemini 原生 generateContent 端点（不拼接 API Key 至日志） */
        fun buildGenerateContentUrl(baseUrl: String = DEFAULT_BASE_URL, model: String = DEFAULT_MODEL): String {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val cleanModel = model.trim().ifEmpty { DEFAULT_MODEL }
            return "$cleanBase/models/$cleanModel:generateContent"
        }
    }
}
