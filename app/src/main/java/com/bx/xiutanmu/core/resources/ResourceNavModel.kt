package com.bx.xiutanmu.core.resources

import com.bx.xiutanmu.core.download.DownloadCategory
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 资源导航类别标识：5 个预设类别 + 用户自建类别（`c:` 前缀） */
object ResourceCategories {
    const val VIDEO = "video"
    const val EBOOK = "ebook"
    const val IMAGE = "image"
    const val AUDIO = "audio"
    const val SOFTWARE = "software"
    const val CUSTOM_PREFIX = "c:"
    const val MAX_CUSTOM_LABEL = 16

    /** 预设类别展示顺序：影视 / 电子书 / 图片 / 音频 / 软件 */
    val PRESET_ORDER: List<String> = listOf(VIDEO, EBOOK, IMAGE, AUDIO, SOFTWARE)

    fun isPreset(id: String): Boolean = id in PRESET_ORDER

    fun isCustom(id: String): Boolean = id.startsWith(CUSTOM_PREFIX)

    fun customId(label: String): String = CUSTOM_PREFIX + label.trim().lowercase(Locale.ROOT)

    fun cleanCustomLabel(raw: String?): String? =
        raw?.trim()?.replace(Regex("\\s+"), " ")?.take(MAX_CUSTOM_LABEL)?.takeIf { it.isNotBlank() }
}

/** 预设站点规格：全部为免登录、合法开放授权的公开来源 */
data class PresetSpec(
    val key: String,
    val name: String,
    val url: String,
    val categoryId: String,
    val archiveKey: String,
)

object ResourcePresets {
    /** 默认 11 个开放来源（影视 3 · 电子书 2 · 图片 2 · 音频 2 · 软件 2） */
    val all: List<PresetSpec> = listOf(
        PresetSpec("archive_movies", "Archive.org Movies", "https://archive.org/details/movies", ResourceCategories.VIDEO, "video/movies"),
        PresetSpec("blender_movies", "Blender Open Movies", "https://studio.blender.org/films/", ResourceCategories.VIDEO, "video/movies"),
        PresetSpec("commons_video", "Wikimedia Commons Video", "https://commons.wikimedia.org/wiki/Category:Videos", ResourceCategories.VIDEO, "video/footage"),
        PresetSpec("standard_ebooks", "Standard Ebooks", "https://standardebooks.org/ebooks", ResourceCategories.EBOOK, "book/ebook"),
        PresetSpec("gutenberg", "Project Gutenberg", "https://www.gutenberg.org/", ResourceCategories.EBOOK, "book/ebook"),
        PresetSpec("pexels", "Pexels", "https://www.pexels.com/", ResourceCategories.IMAGE, "image/stock"),
        PresetSpec("openverse", "Openverse", "https://openverse.org/", ResourceCategories.IMAGE, "image/stock"),
        PresetSpec("fma", "Free Music Archive", "https://freemusicarchive.org/", ResourceCategories.AUDIO, "audio/music"),
        PresetSpec("archive_audio", "Archive.org Audio", "https://archive.org/details/audio", ResourceCategories.AUDIO, "audio/collection"),
        PresetSpec("fdroid", "F-Droid", "https://f-droid.org/", ResourceCategories.SOFTWARE, "software/installer"),
        PresetSpec("github_releases", "GitHub Releases", "https://github.com/explore", ResourceCategories.SOFTWARE, "software/installer"),
    )
}

/** 预设站点的「下载归类」子目录（站点级提示，仅当文件类型与站点归类一致时采用） */
object ResourceArchive {
    private val FOLDERS: Map<String, Pair<String, String>> = mapOf(
        "video/movies" to ("视频/电影" to "Video/Movies"),
        "video/footage" to ("视频/素材" to "Video/Footage"),
        "book/ebook" to ("书籍/电子书" to "Books/Ebooks"),
        "image/stock" to ("图片/素材" to "Images/Stock"),
        "audio/music" to ("音频/音乐" to "Audio/Music"),
        "audio/collection" to ("音频/收藏" to "Audio/Collections"),
        "software/installer" to ("软件/安装包" to "Software/Installers"),
    )

    fun folderFor(archiveKey: String?, isEnglish: Boolean): String? {
        val pair = FOLDERS[archiveKey ?: return null] ?: return null
        return if (isEnglish) pair.second else pair.first
    }

    fun categoryOf(archiveKey: String?): DownloadCategory? = when (archiveKey?.substringBefore('/')) {
        "video" -> DownloadCategory.VIDEO
        "audio" -> DownloadCategory.AUDIO
        "book" -> DownloadCategory.BOOK
        "image" -> DownloadCategory.IMAGE
        "software" -> DownloadCategory.INSTALLER
        else -> null
    }
}

/** 站点网址校验与规范化：仅允许公开 HTTP/HTTPS，拒绝私网/本机地址与内嵌凭据 */
object SiteUrlPolicy {
    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val BLOCKED_SUFFIXES = listOf(".localhost", ".local", ".internal", ".lan", ".home", ".corp", ".intranet", ".localdomain")

    /** 规范化为带协议的完整网址；非法或私网地址返回 null */
    fun normalize(raw: String?): String? {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.length > 2048 || s.any { it.isWhitespace() }) return null
        if (!s.contains("://")) s = "https://$s"
        val schemeEnd = s.indexOf("://")
        val scheme = s.substring(0, schemeEnd).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        val rest = s.substring(schemeEnd + 3)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || authority.contains('@')) return null
        val host = parseHost(authority) ?: return null
        if (isPrivateHost(host)) return null
        val tail = rest.substring(authority.length)
        return "$scheme://${authority.lowercase(Locale.ROOT)}$tail"
    }

    /** 从 authority 中取出主机名（处理 `[ipv6]:port` 与 `host:port`），端口非法返回 null */
    private fun parseHost(authority: String): String? {
        if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end < 0) return null
            val portPart = authority.substring(end + 1)
            if (portPart.isNotEmpty() && !isValidPort(portPart.removePrefix(":"), portPart.startsWith(":"))) return null
            return authority.substring(1, end).lowercase(Locale.ROOT)
        }
        val colon = authority.lastIndexOf(':')
        if (colon < 0) return authority.lowercase(Locale.ROOT)
        if (!isValidPort(authority.substring(colon + 1), true)) return null
        return authority.substring(0, colon).lowercase(Locale.ROOT)
    }

    private fun isValidPort(text: String, hasColon: Boolean): Boolean {
        if (!hasColon) return false
        val p = text.toIntOrNull() ?: return false
        return p in 1..65535
    }

    /** 本机、私有网段、链路本地、CGNAT 与常见内网域名后缀均视为私网 */
    fun isPrivateHost(hostRaw: String): Boolean {
        val host = hostRaw.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty()) return true
        if (host.contains(':')) {
            return host == "::" || host == "::1" || host.startsWith("fc") || host.startsWith("fd") ||
                host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") ||
                host.startsWith("feb") || host.startsWith("::ffff:")
        }
        val m = IPV4.matchEntire(host)
        if (m != null) {
            val o = m.groupValues.drop(1).map { it.toInt() }
            if (o.any { it > 255 }) return true
            return o[0] == 0 || o[0] == 10 || o[0] == 127 ||
                (o[0] == 169 && o[1] == 254) ||
                (o[0] == 172 && o[1] in 16..31) ||
                (o[0] == 192 && o[1] == 168) ||
                (o[0] == 100 && o[1] in 64..127)
        }
        if (host == "localhost" || BLOCKED_SUFFIXES.any { host.endsWith(it) }) return true
        if (!host.contains('.')) return true
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith("-") || it.endsWith("-") }) return true
        if (labels.any { l -> l.any { c -> !(c.isLetterOrDigit() || c == '-') } }) return true
        if (labels.last().all { it.isDigit() }) return true
        return false
    }

    /** 主机名（去 www.），用于站点去重与最近访问展示 */
    fun hostOf(url: String): String {
        val rest = url.substringAfter("://", url)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = parseHost(authority) ?: authority
        return host.lowercase(Locale.ROOT).removePrefix("www.")
    }

    /** 站点唯一键：主机 + 路径（忽略尾部斜杠与大小写主机） */
    fun siteKey(url: String): String {
        val rest = url.substringAfter("://", url)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val tail = rest.substring(authority.length).substringBefore('#').trimEnd('/')
        return hostOf(url) + tail
    }
}

data class ResourceSite(
    val id: String,
    val name: String,
    val url: String,
    val categoryId: String,
    val categoryLabel: String? = null,
    val pinned: Boolean = false,
    val position: Int = 0,
    val presetKey: String? = null,
    val archiveKey: String? = null,
) {
    val isPreset: Boolean get() = presetKey != null
}

data class RecentVisit(val url: String, val title: String, val atMs: Long)

data class CategoryGroup(val id: String, val label: String?, val sites: List<ResourceSite>) {
    val isPreset: Boolean get() = ResourceCategories.isPreset(id)
}

enum class NavError { INVALID_URL, DUPLICATE_URL, INVALID_CATEGORY, NOT_FOUND, INVALID_JSON }

/** 一次状态变更结果：失败时 [state] 保持原样并带 [error] */
data class NavOp(
    val state: ResourceNavState,
    val error: NavError? = null,
    val added: Int = 0,
    val skipped: Int = 0,
) {
    val ok: Boolean get() = error == null
}

/**
 * 资源导航页全部数据（不可变，纯 Kotlin，可单元测试）：
 * 站点增删改查、置顶与排序、恢复预设 / 清空、JSON 导入导出、最近访问（无痕隔离）。
 */
data class ResourceNavState(
    val sites: List<ResourceSite> = emptyList(),
    val showRecents: Boolean = true,
    val recents: List<RecentVisit> = emptyList(),
    val nextSeq: Long = 1L,
) {

    /** 按类别分组：预设类别在前（固定顺序），自建类别按首次出现顺序；组内置顶优先再按位置 */
    fun groups(): List<CategoryGroup> {
        val byCategory = sites.groupBy { it.categoryId }
        val ordered = ResourceCategories.PRESET_ORDER + byCategory.keys.filter { !ResourceCategories.isPreset(it) }
        return ordered.mapNotNull { id ->
            val list = byCategory[id]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            CategoryGroup(id, list.firstNotNullOfOrNull { it.categoryLabel }, sortGroup(list))
        }
    }

    private fun sortGroup(list: List<ResourceSite>): List<ResourceSite> =
        list.sortedWith(compareByDescending<ResourceSite> { it.pinned }.thenBy { it.position }.thenBy { it.id })

    fun customCategories(): List<Pair<String, String>> =
        sites.filter { ResourceCategories.isCustom(it.categoryId) }
            .distinctBy { it.categoryId }
            .map { it.categoryId to (it.categoryLabel ?: it.categoryId.removePrefix(ResourceCategories.CUSTOM_PREFIX)) }

    fun findSite(id: String): ResourceSite? = sites.firstOrNull { it.id == id }

    private fun resolveCategory(categoryId: String, customLabel: String?): Pair<String, String?>? {
        if (ResourceCategories.isPreset(categoryId)) return categoryId to null
        val label = ResourceCategories.cleanCustomLabel(customLabel)
            ?: ResourceCategories.cleanCustomLabel(categoryId.removePrefix(ResourceCategories.CUSTOM_PREFIX))
            ?: return null
        val id = ResourceCategories.customId(label)
        val existingLabel = sites.firstOrNull { it.categoryId == id }?.categoryLabel
        return id to (existingLabel ?: label)
    }

    private fun cleanName(name: String, url: String): String =
        name.trim().replace(Regex("\\s+"), " ").take(40).ifBlank { SiteUrlPolicy.hostOf(url) }

    private fun nextUserPosition(): Int = (sites.filter { it.position >= 0 }.maxOfOrNull { it.position } ?: -1) + 1

    /** 新增站点：不设域名白名单与数量上限；同一网址不重复添加 */
    fun addSite(name: String, url: String, categoryId: String, customLabel: String? = null): NavOp {
        val normalized = SiteUrlPolicy.normalize(url) ?: return NavOp(this, NavError.INVALID_URL)
        val key = SiteUrlPolicy.siteKey(normalized)
        if (sites.any { SiteUrlPolicy.siteKey(it.url) == key }) return NavOp(this, NavError.DUPLICATE_URL)
        val (catId, label) = resolveCategory(categoryId, customLabel) ?: return NavOp(this, NavError.INVALID_CATEGORY)
        val site = ResourceSite(
            id = "u$nextSeq",
            name = cleanName(name, normalized),
            url = normalized,
            categoryId = catId,
            categoryLabel = label,
            position = nextUserPosition(),
        )
        return NavOp(copy(sites = sites + site, nextSeq = nextSeq + 1), added = 1)
    }

    /** 修改名称 / 网址 / 类别；编辑后的预设即成为用户自己的站点（保留下载归类提示） */
    fun editSite(id: String, name: String, url: String, categoryId: String, customLabel: String? = null): NavOp {
        val old = findSite(id) ?: return NavOp(this, NavError.NOT_FOUND)
        val normalized = SiteUrlPolicy.normalize(url) ?: return NavOp(this, NavError.INVALID_URL)
        val key = SiteUrlPolicy.siteKey(normalized)
        if (sites.any { it.id != id && SiteUrlPolicy.siteKey(it.url) == key }) return NavOp(this, NavError.DUPLICATE_URL)
        val (catId, label) = resolveCategory(categoryId, customLabel) ?: return NavOp(this, NavError.INVALID_CATEGORY)
        val moved = catId != old.categoryId
        val updated = old.copy(
            name = cleanName(name, normalized),
            url = normalized,
            categoryId = catId,
            categoryLabel = label,
            presetKey = null,
            position = if (moved) nextUserPosition() else old.position,
        )
        return NavOp(copy(sites = sites.map { if (it.id == id) updated else it }))
    }

    fun deleteSite(id: String): NavOp {
        if (findSite(id) == null) return NavOp(this, NavError.NOT_FOUND)
        return NavOp(copy(sites = sites.filterNot { it.id == id }))
    }

    fun togglePin(id: String): NavOp {
        if (findSite(id) == null) return NavOp(this, NavError.NOT_FOUND)
        return NavOp(copy(sites = sites.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }))
    }

    /** 在同类别、同置顶分组内上移（delta = -1）或下移（delta = 1） */
    fun move(id: String, delta: Int): NavOp {
        val site = findSite(id) ?: return NavOp(this, NavError.NOT_FOUND)
        val group = sortGroup(sites.filter { it.categoryId == site.categoryId && it.pinned == site.pinned })
        val idx = group.indexOfFirst { it.id == id }
        if (idx + delta !in group.indices) return NavOp(this)
        val reordered = group.toMutableList()
        val moving = reordered.removeAt(idx)
        reordered.add(idx + delta, moving)
        // 沿用原位置序列并保证严格递增，避免并列项导致顺序不确定
        val slots = group.map { it.position }
        val newPos = HashMap<String, Int>()
        var prev = Int.MIN_VALUE
        reordered.forEachIndexed { i, s ->
            val p = maxOf(slots[i], if (prev == Int.MIN_VALUE) slots[i] else prev + 1)
            newPos[s.id] = p
            prev = p
        }
        return NavOp(copy(sites = sites.map { s -> newPos[s.id]?.let { s.copy(position = it) } ?: s }))
    }

    /** 恢复默认预设：移除现有预设后重新加入 11 项（已存在相同网址的用户站点不重复添加） */
    fun restoreDefaults(): NavOp {
        val kept = sites.filter { !it.isPreset }
        val keptKeys = kept.map { SiteUrlPolicy.siteKey(it.url) }.toSet()
        val presetOffset = ResourcePresets.all.size
        var added = 0
        val presets = ResourcePresets.all.mapIndexedNotNull { index, spec ->
            if (SiteUrlPolicy.siteKey(spec.url) in keptKeys) return@mapIndexedNotNull null
            added++
            ResourceSite(
                id = "preset:${spec.key}",
                name = spec.name,
                url = spec.url,
                categoryId = spec.categoryId,
                position = index - presetOffset,
                presetKey = spec.key,
                archiveKey = spec.archiveKey,
            )
        }
        return NavOp(copy(sites = presets + kept), added = added)
    }

    /** 一键清空预设：仅保留用户自建站点（全部清空时展示空白引导） */
    fun clearPresets(): NavOp {
        val kept = sites.filter { !it.isPreset }
        return NavOp(copy(sites = kept), skipped = sites.size - kept.size)
    }

    fun setShowRecents(show: Boolean): ResourceNavState =
        copy(showRecents = show, recents = if (show) recents else emptyList())

    /** 记录最近访问（最多 6 条，新者在前）；无痕会话、开关关闭或非公开网址一律不记录 */
    fun recordVisit(url: String, title: String, incognito: Boolean, nowMs: Long): ResourceNavState {
        if (incognito || !showRecents) return this
        val normalized = SiteUrlPolicy.normalize(url) ?: return this
        val key = SiteUrlPolicy.siteKey(normalized)
        val cleanTitle = title.trim().take(60)
        val existing = recents.firstOrNull { SiteUrlPolicy.siteKey(it.url) == key }
        val entry = RecentVisit(normalized, cleanTitle.ifBlank { existing?.title.orEmpty() }, nowMs)
        return copy(recents = (listOf(entry) + recents.filter { SiteUrlPolicy.siteKey(it.url) != key }).take(MAX_RECENTS))
    }

    fun clearRecents(): ResourceNavState = copy(recents = emptyList())

    /** 下载归类提示：按来源页主机匹配站点，且文件类型与站点归类一致时返回子目录（否则 null） */
    fun archiveFolderFor(referer: String?, category: DownloadCategory, isEnglish: Boolean): String? {
        val ref = referer?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val refHost = SiteUrlPolicy.hostOf(ref)
        if (refHost.isEmpty()) return null
        val hit = sites.firstOrNull { s ->
            val siteHost = SiteUrlPolicy.hostOf(s.url)
            s.archiveKey != null &&
                (refHost == siteHost || refHost.endsWith(".$siteHost")) &&
                ResourceArchive.categoryOf(s.archiveKey) == category
        } ?: return null
        return ResourceArchive.folderFor(hit.archiveKey, isEnglish)
    }

    companion object {
        const val MAX_RECENTS = 6
        const val FORMAT = "siftkeep-resource-sites"
        const val VERSION = 1

        /** 默认状态：11 个预设站点 */
        fun defaults(): ResourceNavState = ResourceNavState().restoreDefaults().state
    }
}

/** JSON 编解码（导出不含最近访问记录；导入逐条校验网址，忽略非法项） */
object ResourceNavJson {

    fun exportSites(state: ResourceNavState): String {
        val arr = JSONArray()
        state.sites.forEach { s ->
            arr.put(
                JSONObject()
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("category", s.categoryId)
                    .put("categoryLabel", s.categoryLabel ?: JSONObject.NULL)
                    .put("pinned", s.pinned)
                    .put("position", s.position)
                    .put("presetKey", s.presetKey ?: JSONObject.NULL)
                    .put("archiveKey", s.archiveKey ?: JSONObject.NULL),
            )
        }
        return JSONObject()
            .put("format", ResourceNavState.FORMAT)
            .put("version", ResourceNavState.VERSION)
            .put("showRecents", state.showRecents)
            .put("sites", arr)
            .toString(2)
    }

    /** 导入：merge 为合并去重，replace 为整体替换站点列表（保留当前最近访问） */
    fun importSites(state: ResourceNavState, text: String, replace: Boolean = false): NavOp {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return NavOp(state, NavError.INVALID_JSON)
        if (root.optString("format") != ResourceNavState.FORMAT || root.optInt("version", 0) !in 1..ResourceNavState.VERSION) {
            return NavOp(state, NavError.INVALID_JSON)
        }
        val arr = root.optJSONArray("sites") ?: return NavOp(state, NavError.INVALID_JSON)
        var working = if (replace) state.copy(sites = emptyList()) else state
        var added = 0
        var skipped = 0
        val knownPresets = ResourcePresets.all.associateBy { it.key }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null) {
                skipped++
                continue
            }
            val url = SiteUrlPolicy.normalize(o.optString("url"))
            if (url == null) {
                skipped++
                continue
            }
            val key = SiteUrlPolicy.siteKey(url)
            if (working.sites.any { SiteUrlPolicy.siteKey(it.url) == key }) { skipped++; continue }
            val categoryId = o.optString("category")
            val label = o.optString("categoryLabel").takeIf { it.isNotBlank() && !o.isNull("categoryLabel") }
            val presetKey = o.optString("presetKey").takeIf { it.isNotBlank() && !o.isNull("presetKey") }
            val archiveKey = o.optString("archiveKey").takeIf { it.isNotBlank() && !o.isNull("archiveKey") }
            val name = o.optString("name")
            val presetOk = presetKey != null && knownPresets.containsKey(presetKey) &&
                working.sites.none { it.id == "preset:$presetKey" }
            if (presetOk) {
                val spec = knownPresets.getValue(presetKey!!)
                val site = ResourceSite(
                    id = "preset:${spec.key}",
                    name = name.trim().ifBlank { spec.name }.take(40),
                    url = url,
                    categoryId = if (ResourceCategories.isPreset(categoryId)) categoryId else spec.categoryId,
                    pinned = o.optBoolean("pinned", false),
                    position = o.optInt("position", 0).coerceIn(-1000, 0),
                    presetKey = spec.key,
                    archiveKey = archiveKey ?: spec.archiveKey,
                )
                working = working.copy(sites = working.sites + site)
                added++
                continue
            }
            val op = working.addSite(name, url, categoryId.ifBlank { ResourceCategories.SOFTWARE }, label)
            if (!op.ok) { skipped++; continue }
            var next = op.state
            val created = next.sites.last()
            val restored = created.copy(
                pinned = o.optBoolean("pinned", false),
                archiveKey = archiveKey?.takeIf { ResourceArchive.folderFor(it, false) != null },
            )
            next = next.copy(sites = next.sites.dropLast(1) + restored)
            working = next
            added++
        }
        val result = if (root.has("showRecents")) working.setShowRecents(root.optBoolean("showRecents", true)) else working
        return NavOp(result, added = added, skipped = skipped)
    }

    /** 本地持久化：与导出格式一致，并额外保存序号与最近访问 */
    fun encodeStore(state: ResourceNavState): String {
        val root = JSONObject(exportSites(state))
        root.put("nextSeq", state.nextSeq)
        val recents = JSONArray()
        state.recents.forEach {
            recents.put(JSONObject().put("url", it.url).put("title", it.title).put("at", it.atMs))
        }
        root.put("recents", recents)
        return root.toString()
    }

    fun decodeStore(text: String): ResourceNavState? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (root.optString("format") != ResourceNavState.FORMAT) return null
        val arr = root.optJSONArray("sites") ?: return null
        val sites = ArrayList<ResourceSite>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = SiteUrlPolicy.normalize(o.optString("url")) ?: continue
            val categoryId = o.optString("category")
            if (categoryId.isBlank()) continue
            val presetKey = o.optString("presetKey").takeIf { it.isNotBlank() && !o.isNull("presetKey") }
            sites += ResourceSite(
                id = if (presetKey != null) "preset:$presetKey" else "u${i + 1}_${sites.size}",
                name = o.optString("name").ifBlank { SiteUrlPolicy.hostOf(url) },
                url = url,
                categoryId = categoryId,
                categoryLabel = o.optString("categoryLabel").takeIf { it.isNotBlank() && !o.isNull("categoryLabel") },
                pinned = o.optBoolean("pinned", false),
                position = o.optInt("position", 0),
                presetKey = presetKey,
                archiveKey = o.optString("archiveKey").takeIf { it.isNotBlank() && !o.isNull("archiveKey") },
            )
        }
        val recents = ArrayList<RecentVisit>()
        val rArr = root.optJSONArray("recents")
        if (rArr != null) {
            for (i in 0 until rArr.length()) {
                val o = rArr.optJSONObject(i) ?: continue
                val u = SiteUrlPolicy.normalize(o.optString("url")) ?: continue
                recents += RecentVisit(u, o.optString("title"), o.optLong("at", 0L))
            }
        }
        return ResourceNavState(
            sites = sites.mapIndexed { idx, s -> if (s.id.startsWith("u")) s.copy(id = "u${idx + 1}") else s },
            showRecents = root.optBoolean("showRecents", true),
            recents = recents.take(ResourceNavState.MAX_RECENTS),
            nextSeq = maxOf(root.optLong("nextSeq", 1L), sites.size + 1L),
        )
    }
}
