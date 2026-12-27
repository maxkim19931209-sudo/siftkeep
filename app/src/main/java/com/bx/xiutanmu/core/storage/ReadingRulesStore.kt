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
