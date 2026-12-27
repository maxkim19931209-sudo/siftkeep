package com.bx.xiutanmu.core.storage

import android.content.Context
import java.util.Locale

/**
 * 单条「边读边收」书单/站点偏好记录（从 `siftkeep_book_merge_prefs` 读取，用户随时可见、可开关、可删）。
 */
data class BookAutoAppendRule(
    val bookKey: String,
    val displayTitle: String,
    val host: String,
    val autoAppendEnabled: Boolean,
    val mergeEnabled: Boolean,
)

/**
 * 通用阅读规则内存注册表（纯 Kotlin，零 Android 依赖，便于单元测试规则增删改查与规范化）：
 * - 不内置任何官方特定网站规则包；
 * - 仅提供通用的站点/来源规则与边读边收偏好管理能力。
 */
object ReadingRuleLogic {

    /** 规范化用户输入的来源/域名标识（小写、剥离协议与常见移动端子域） */
    fun normalizeSourceOrHost(raw: String): String {
        val trimmed = raw.trim().lowercase(Locale.US)
        if (trimmed.isEmpty()) return ""
        val noScheme = trimmed
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("wap.")
            .trim()
        return noScheme.replace(Regex("""[^\w\u4e00-\u9fa5.\-]+"""), "")
    }

    /** 规范化目标保存相对子目录（移除前导斜杠与危险 `..` 路径段） */
    fun normalizeSubfolder(raw: String): String {
        val segments = raw.replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        return segments.joinToString("/")
    }

    /** 从 SharedPreferences 全量键值对解析「边读边收」规则列表（纯函数可单测） */
    fun parseAutoAppendRules(allEntries: Map<String, *>): List<BookAutoAppendRule> {
        val autoPrefix = "auto_append_"
        val activeHostPrefix = "active_auto_host_"
        val activeTitlePrefix = "active_auto_title_"

        // 反查 bookKey -> (host, title)
        val hostByKey = HashMap<String, String>()
        val titleByKey = HashMap<String, String>()
        for ((k, v) in allEntries) {
            if (k.startsWith(activeHostPrefix) && v is String && v.isNotBlank()) {
                val host = k.removePrefix(activeHostPrefix)
                hostByKey[v] = host
                val title = allEntries["$activeTitlePrefix$host"] as? String
                if (!title.isNullOrBlank()) titleByKey[v] = title
            }
        }

        val keys = LinkedHashSet<String>()
        for (k in allEntries.keys) {
            if (k.startsWith(autoPrefix)) {
                val bk = k.removePrefix(autoPrefix)
                if (bk.isNotBlank()) keys += bk
            }
        }

        return keys.map { bk ->
            val enabled = allEntries["$autoPrefix$bk"] as? Boolean ?: false
            val merge = allEntries[bk] as? Boolean ?: true
            val host = hostByKey[bk] ?: inferHostFromBookKey(bk)
            val title = titleByKey[bk]?.takeIf { it.isNotBlank() } ?: inferTitleFromBookKey(bk)
            BookAutoAppendRule(
                bookKey = bk,
                displayTitle = title,
                host = host,
                autoAppendEnabled = enabled,
                mergeEnabled = merge,
            )
        }.sortedWith(compareByDescending<BookAutoAppendRule> { it.autoAppendEnabled }.thenBy { it.displayTitle })
    }

    /** 内存中执行增/改/开关/删操作（纯函数，用于单测与状态同步） */
    fun toggleRule(rules: List<BookAutoAppendRule>, bookKey: String, enabled: Boolean): List<BookAutoAppendRule> =
        rules.map { if (it.bookKey == bookKey) it.copy(autoAppendEnabled = enabled) else it }

    fun renameRule(rules: List<BookAutoAppendRule>, bookKey: String, newTitle: String): List<BookAutoAppendRule> {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return rules
        return rules.map { if (it.bookKey == bookKey) it.copy(displayTitle = clean) else it }
    }

    fun deleteRule(rules: List<BookAutoAppendRule>, bookKey: String): List<BookAutoAppendRule> =
        rules.filterNot { it.bookKey == bookKey }

    private fun inferHostFromBookKey(bookKey: String): String {
        val idx = bookKey.indexOf(':')
        return if (idx > 0) bookKey.substring(0, idx) else ""
    }

    private fun inferTitleFromBookKey(bookKey: String): String {
        val after = bookKey.substringAfter(':', bookKey).trim()
        return after.ifBlank { bookKey }
    }
}

/**
 * Android 侧「边读边收」规则持久化读写器（直接对接 `siftkeep_book_merge_prefs`，与 `BrowserSaveBridge` 共享同一份状态）。
 */
object ReadingRulesStore {

    private const val PREFS_NAME = "siftkeep_book_merge_prefs"
    private const val AUTO_APPEND_PREFIX = "auto_append_"
    private const val ACTIVE_AUTO_HOST_PREFIX = "active_auto_host_"
    private const val ACTIVE_AUTO_TITLE_PREFIX = "active_auto_title_"

    fun loadAutoAppendRules(context: Context): List<BookAutoAppendRule> {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ReadingRuleLogic.parseAutoAppendRules(sp.all)
    }

    fun setAutoAppend(context: Context, rule: BookAutoAppendRule, enabled: Boolean) {
        BrowserSaveBridge.setAutoAppendEnabled(
            context = context,
            bookKey = rule.bookKey,
            enabled = enabled,
            host = rule.host,
            bookTitle = rule.displayTitle,
        )
    }

    fun updateRuleTitle(context: Context, rule: BookAutoAppendRule, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        val host = ReadingRuleLogic.normalizeSourceOrHost(rule.host)
        if (host.isNotEmpty()) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("$ACTIVE_AUTO_TITLE_PREFIX$host", clean)
                .apply()
        }
    }

    fun deleteAutoAppendRule(context: Context, rule: BookAutoAppendRule) {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = sp.edit()
        editor.remove("$AUTO_APPEND_PREFIX${rule.bookKey}")
        editor.remove(rule.bookKey)
        val host = ReadingRuleLogic.normalizeSourceOrHost(rule.host)
        if (host.isNotEmpty() && sp.getString("$ACTIVE_AUTO_HOST_PREFIX$host", null) == rule.bookKey) {
            editor.remove("$ACTIVE_AUTO_HOST_PREFIX$host")
            editor.remove("$ACTIVE_AUTO_TITLE_PREFIX$host")
        }
        editor.apply()
    }
}

/** 单条纯声明式通用阅读/订阅规则模板项（严格白名单，严禁任何可执行脚本） */
data class DeclarativeRuleTemplateItem(
    val sourceKey: String,
    val sourceLabel: String,
    val targetSubfolder: String,
    val autoAppendEnabled: Boolean = false,
    val rssUrl: String = "",
)

/**
 * 沙盒化通用阅读规则模板编解码器（纯 Kotlin，零重依赖，可单测）：
 * - 仅允许声明式 JSON 字段白名单，严格拦截 `script`/`js`/`eval`/`code`/`hook`/`command` 等非法字段与脚本载荷；
 * - 校验版本号（`schemaVersion = 1`），绝不执行任何外部脚本。
 */
object ReadingRuleTemplateCodec {

    const val FORMAT = "siftkeep_reading_rules"
    const val SCHEMA_VERSION = 1

    private val ALLOWED_TOP_KEYS = setOf("format", "schemaVersion", "exportedAtMs", "rules")
    private val ALLOWED_RULE_KEYS = setOf("sourceKey", "sourceLabel", "targetSubfolder", "autoAppendEnabled", "rssUrl")
    private val FORBIDDEN_VALUE_PATTERNS = listOf(
        "<script",
        "javascript:",
        "data:text/html",
        "eval(",
        "function(",
        "new function",
    )

    /** 导出为纯声明式 JSON 模板文本 */
    fun exportJson(
        items: List<DeclarativeRuleTemplateItem>,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val arr = org.json.JSONArray()
        for (item in items) {
            val key = ReadingRuleLogic.normalizeSourceOrHost(item.sourceKey)
            val path = ReadingRuleLogic.normalizeSubfolder(item.targetSubfolder)
            if (key.isEmpty() || path.isEmpty()) continue
            arr.put(
                org.json.JSONObject()
                    .put("sourceKey", key)
                    .put("sourceLabel", item.sourceLabel.trim().ifBlank { key }.take(40))
                    .put("targetSubfolder", path.take(80))
                    .put("autoAppendEnabled", item.autoAppendEnabled)
                    .put("rssUrl", sanitizeSafeHttpUrl(item.rssUrl)),
            )
        }
        return org.json.JSONObject()
            .put("format", FORMAT)
            .put("schemaVersion", SCHEMA_VERSION)
            .put("exportedAtMs", exportedAtMs)
            .put("rules", arr)
            .toString(2)
    }

    /** 导入并执行严格白名单 + 版本号 + 防脚本安全校验 */
    fun importAndValidateJson(rawJson: String): Result<List<DeclarativeRuleTemplateItem>> = runCatching {
        val root = org.json.JSONObject(rawJson.trim())
        val topKeys = root.keys()
        while (topKeys.hasNext()) {
            val k = topKeys.next()
            if (k !in ALLOWED_TOP_KEYS) {
                error("模板包含未授权顶层字段：$k")
            }
        }
        val fmt = root.optString("format")
        if (fmt != FORMAT) {
            error("不支持的规则模板格式（format=$fmt）")
        }
        val ver = root.optInt("schemaVersion", -1)
        if (ver !in 1..SCHEMA_VERSION) {
            error("不支持的模板版本（v$ver）")
        }
        val arr = root.optJSONArray("rules") ?: error("模板缺少 rules 列表")
        val out = ArrayList<DeclarativeRuleTemplateItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: error("第 ${i + 1} 条规则格式无效")
            val rKeys = obj.keys()
            while (rKeys.hasNext()) {
                val rk = rKeys.next()
                if (rk !in ALLOWED_RULE_KEYS) {
                    error("第 ${i + 1} 条规则包含非法字段：$rk（已拒绝导入）")
                }
                val rawVal = obj.opt(rk)?.toString().orEmpty()
                if (containsForbiddenScript(rawVal)) {
                    error("第 ${i + 1} 条规则包含疑似脚本内容，已拦截")
                }
            }
            val key = ReadingRuleLogic.normalizeSourceOrHost(obj.optString("sourceKey"))
            val path = ReadingRuleLogic.normalizeSubfolder(obj.optString("targetSubfolder"))
            if (key.isEmpty() || path.isEmpty()) continue
            val rssRaw = obj.optString("rssUrl", "").trim()
            val rssSafe = sanitizeSafeHttpUrl(rssRaw)
            if (rssRaw.isNotEmpty() && rssSafe.isEmpty()) {
                error("第 ${i + 1} 条规则的 rssUrl 仅允许 http/https 链接")
            }
            out += DeclarativeRuleTemplateItem(
                sourceKey = key,
                sourceLabel = obj.optString("sourceLabel", key).trim().ifBlank { key }.take(40),
                targetSubfolder = path.take(80),
                autoAppendEnabled = obj.optBoolean("autoAppendEnabled", false),
                rssUrl = rssSafe,
            )
        }
        out
    }

    /** 冲突合并：保留已有规则，新增缺失来源，返回待写入的规则列表 */
    fun mergeWithExisting(
        existingSourceKeys: Set<String>,
        incoming: List<DeclarativeRuleTemplateItem>,
    ): List<DeclarativeRuleTemplateItem> =
        incoming.filter { it.sourceKey.isNotBlank() && it.sourceKey !in existingSourceKeys }

    private fun containsForbiddenScript(value: String): Boolean {
        val lower = value.lowercase(Locale.US)
        return FORBIDDEN_VALUE_PATTERNS.any { lower.contains(it) }
    }

    private fun sanitizeSafeHttpUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase(Locale.US)
        return if (lower.startsWith("https://") || lower.startsWith("http://")) trimmed.take(300) else ""
    }
}
