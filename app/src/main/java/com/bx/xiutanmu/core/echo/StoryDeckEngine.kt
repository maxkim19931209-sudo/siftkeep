package com.bx.xiutanmu.core.echo

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 杂志级氛围色盘预设（告别死板淡米白，全部通过 WCAG 对比度校验）。
 */
enum class StoryAtmospherePreset(val id: String) {
    /** 曜石黑 */
    OBSIDIAN("obsidian"),
    /** 深海墨蓝 */
    DEEP_SEA("deep_sea"),
    /** 青苔深绿 */
    MOSS_DARK("moss_dark"),
    /** 陶土暖红 */
    TERRACOTTA("terracotta"),
    /** 暖纸衬线白 */
    WARM_EDITORIAL("warm_editorial"),
}

/**
 * 单张 Story 海报的完整视觉色盘（屏幕 Compose 与 1080×1920 导出 Canvas 严格共用同一份色值）。
 * 所有颜色均使用 ARGB `Int` 表示，零 Android 依赖以便纯 JVM 单测校验对比度。
 */
data class StoryAtmospherePalette(
    val id: String,
    val bgTop: Int,
    val bgBottom: Int,
    val orbTint: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accent: Int,
    val hairline: Int,
    val chipBg: Int,
    val isDark: Boolean,
)

/** 从非保险箱 `.meta.md` 提取的高亮书摘素材 */
data class StoryQuoteSource(
    val quote: String,
    val sourceTitle: String,
    val chapterTitle: String = "",
    val note: String = "",
    val downloadId: Long = 0L,
)

/** 终页专属个人签（2–4 字中文短签 / 简洁英文短语，严禁复读具体数字） */
data class StoryPersonaSign(
    val keyword: String,
    val subtitle: String,
    val tone: EchoTone,
)

/**
 * 全屏 Story Deck 故事页模型（最多 5 张高光页；空周期仅展示唯一一屏「待拆封」封面页）。
 */
sealed interface StorySlide {
    val pageKey: String
    val defaultPreset: StoryAtmospherePreset

    /** 空周期唯一「待拆封」封面页（隐藏分享/保存按钮） */
    data class UnsealedEmpty(
        val heroGlyph: String,
        val periodLabel: String,
        val dateSpan: String,
        val companionDays: Long,
        val headline: String,
        val body: String,
        override val defaultPreset: StoryAtmospherePreset = StoryAtmospherePreset.WARM_EDITORIAL,
    ) : StorySlide {
        override val pageKey: String = "unsealed"
    }

    /** P1：封面拆封页（超大年份/周期排印 + 极细装饰线 + 守护天数 + 一句短副标） */
    data class Cover(
        val heroGlyph: String,
        val subGlyph: String,
        val periodLabel: String,
        val dateSpan: String,
        val companionDays: Long,
        val activeDaysCount: Int,
        val durationLabel: String,
        val tagline: String,
        override val defaultPreset: StoryAtmospherePreset,
    ) : StorySlide {
        override val pageKey: String = "cover"
    }

    /** P2：陪伴之最主角页（居中封面 + 动态提取封面主色浸染全屏 + 可点击打开/续播） */
    data class TopCompanion(
        val itemId: Long,
        val itemType: String?,
        val title: String,
        val replayCount: Int,
        val tone: EchoTone,
        val durationLabel: String,
        override val defaultPreset: StoryAtmospherePreset,
    ) : StorySlide {
        override val pageKey: String = "top_companion"
    }

    /** P3：深夜切片时间印记页（仅存在 22:00–04:59 夜间记录时生成） */
    data class LateNightSlice(
        val timeText: String,
        val hour24: Int,
        val minute: Int,
        val companionTitle: String?,
        val itemId: Long,
        val caption: String,
        override val defaultPreset: StoryAtmospherePreset = StoryAtmospherePreset.DEEP_SEA,
    ) : StorySlide {
        override val pageKey: String = "late_night"
    }

    /** P4：你划下的光金句书摘页（仅存在非保险箱高亮记录时生成） */
    data class MarkedLight(
        val quote: String,
        val sourceTitle: String,
        val chapterTitle: String,
        val note: String,
        val downloadId: Long,
        override val defaultPreset: StoryAtmospherePreset = StoryAtmospherePreset.MOSS_DARK,
    ) : StorySlide {
        override val pageKey: String = "marked_light"
    }

    /** P5：专属关键词终页（个人签 + 极细三色占比线 + 保存单页 / 保存整套海报） */
    data class PersonalSign(
        val persona: StoryPersonaSign,
        val editorialNote: String,
        val durationShare: EchoDurationShare,
        val periodLabel: String,
        val dateSpan: String,
        val companionDays: Long,
        override val defaultPreset: StoryAtmospherePreset,
    ) : StorySlide {
        override val pageKey: String = "personal_sign"
    }
}

/**
 * 纯 Kotlin Story Deck 裁页引擎、风格签映射与 WCAG 对比度安全动态配色引擎（零 Android 依赖，可单测）。
 */
object StoryDeckEngine {

    /** Story Deck 精选周期：仅保留真正值得回顾的「本周 / 本月 / 今年」 */
    val STORY_RANGES: List<EchoRange> = listOf(EchoRange.WEEK, EchoRange.MONTH, EchoRange.YEAR)

    private const val MIN_AA_LARGE_CONTRAST = 4.5
    private const val MIN_PRIMARY_CONTRAST = 7.0

    /** 5 套预设杂志感氛围色盘 */
    fun paletteOf(preset: StoryAtmospherePreset): StoryAtmospherePalette = when (preset) {
        StoryAtmospherePreset.OBSIDIAN -> StoryAtmospherePalette(
            id = preset.id,
            bgTop = 0xFF0E1015.toInt(),
            bgBottom = 0xFF1A1F2B.toInt(),
            orbTint = 0x33D6B36A.toInt(),
            textPrimary = 0xFFF6F3EC.toInt(),
            textSecondary = 0xFFB8B3A8.toInt(),
            accent = 0xFFD9B670.toInt(),
            hairline = 0x2EFFFFFF.toInt(),
            chipBg = 0x1FFFFFFF.toInt(),
            isDark = true,
        )
        StoryAtmospherePreset.DEEP_SEA -> StoryAtmospherePalette(
            id = preset.id,
            bgTop = 0xFF0A1624.toInt(),
            bgBottom = 0xFF162C46.toInt(),
            orbTint = 0x387EAAD4.toInt(),
            textPrimary = 0xFFF2F6FB.toInt(),
            textSecondary = 0xFFAABBD0.toInt(),
            accent = 0xFF8AB6DE.toInt(),
            hairline = 0x30A6C8EB.toInt(),
            chipBg = 0x20A6C8EB.toInt(),
            isDark = true,
        )
        StoryAtmospherePreset.MOSS_DARK -> StoryAtmospherePalette(
            id = preset.id,
            bgTop = 0xFF0E1C17.toInt(),
            bgBottom = 0xFF1B332A.toInt(),
            orbTint = 0x3889BD9A.toInt(),
            textPrimary = 0xFFF0F5F1.toInt(),
            textSecondary = 0xFFA8BFAF.toInt(),
            accent = 0xFF8FC4A0.toInt(),
            hairline = 0x3098CBA9.toInt(),
            chipBg = 0x2098CBA9.toInt(),
            isDark = true,
        )
        StoryAtmospherePreset.TERRACOTTA -> StoryAtmospherePalette(
            id = preset.id,
            bgTop = 0xFF231210.toInt(),
            bgBottom = 0xFF3E201C.toInt(),
            orbTint = 0x38E29D7B.toInt(),
            textPrimary = 0xFFFAF3EC.toInt(),
            textSecondary = 0xFFD1B6AA.toInt(),
            accent = 0xFFE5A180.toInt(),
            hairline = 0x30E8AE91.toInt(),
            chipBg = 0x20E8AE91.toInt(),
            isDark = true,
        )
        StoryAtmospherePreset.WARM_EDITORIAL -> StoryAtmospherePalette(
            id = preset.id,
            bgTop = 0xFFF6F1E7.toInt(),
            bgBottom = 0xFFEAE1D0.toInt(),
            orbTint = 0x28C89B58.toInt(),
            textPrimary = 0xFF191714.toInt(),
            textSecondary = 0xFF5D564C.toInt(),
            accent = 0xFF9A6B35.toInt(),
            hairline = 0x26191714.toInt(),
            chipBg = 0x12191714.toInt(),
            isDark = false,
        )
    }

    /** 三色极细占比线标准 ARGB 色值（视频烟蓝 / 音频青苔 / 文档与笔记琥珀） */
    fun toneLineColor(tone: EchoTone, isDark: Boolean): Int = when (tone) {
        EchoTone.SLATE -> if (isDark) 0xFF88B2DC.toInt() else 0xFF5D80A6.toInt()
        EchoTone.SAGE -> if (isDark) 0xFF87BC99.toInt() else 0xFF5C8D69.toInt()
        EchoTone.AMBER -> if (isDark) 0xFFDBAE58.toInt() else 0xFFC59436.toInt()
        EchoTone.NEUTRAL -> if (isDark) 0xFF9AA3B2.toInt() else 0xFF7B7468.toInt()
    }

    /**
     * 按规则动态构建 Story Deck（纯函数，严格裁掉无真实数据的页面）：
     * - 空周期：仅返回 1 张 `UnsealedEmpty`（「待拆封」页，隐藏分享按钮）；
     * - 非空周期：P1 封面 + (有主角则 P2) + (有 22:00–04:59 深夜记录则 P3) + (有高亮则 P4) + P5 终页，最多 5 页。
     */
    fun buildDeck(
        stats: EchoStats,
        companionDays: Long,
        quotes: List<StoryQuoteSource> = emptyList(),
        cachedAiReflection: String? = null,
        isEn: Boolean = false,
        today: LocalDate = LocalDate.now(),
    ): List<StorySlide> {
        val (heroGlyph, subGlyph) = resolveCoverGlyphs(stats.range, stats.endDate, today, isEn)
        val periodLabel = periodDisplayLabel(stats.range, isEn)
        val dateSpan = if (stats.startDate == stats.endDate) stats.startDate else "${stats.startDate} — ${stats.endDate}"

        if (stats.isQuiet) {
            return listOf(
                StorySlide.UnsealedEmpty(
                    heroGlyph = heroGlyph,
                    periodLabel = periodLabel,
                    dateSpan = dateSpan,
                    companionDays = companionDays.coerceAtLeast(1L),
                    headline = if (isEn) "Unsealed Edition" else "这一期尚待拆封",
                    body = if (isEn) {
                        "Your story deck lights up automatically once you listen, watch, or mark notes locally. Encrypted Vault stays strictly private."
                    } else {
                        "当你听音、观影、阅读文档或随手记下一笔后，这一期故事会自动点亮。加密保险箱内容始终完全隔离。"
                    },
                    defaultPreset = StoryAtmospherePreset.WARM_EDITORIAL,
                ),
            )
        }

        val slides = ArrayList<StorySlide>(5)
        val durationLabel = DailyEchoRepository.formatDurationCompact(stats.totalDurationSeconds, isEn)
        val dominantTone = DailyEchoRepository.resolveDominantTone(stats)
        val coverPreset = when (stats.range) {
            EchoRange.YEAR -> StoryAtmospherePreset.OBSIDIAN
            EchoRange.MONTH -> StoryAtmospherePreset.DEEP_SEA
            else -> when (dominantTone) {
                EchoTone.SAGE -> StoryAtmospherePreset.MOSS_DARK
                EchoTone.AMBER -> StoryAtmospherePreset.WARM_EDITORIAL
                EchoTone.SLATE -> StoryAtmospherePreset.DEEP_SEA
                EchoTone.NEUTRAL -> StoryAtmospherePreset.OBSIDIAN
            }
        }

        // P1 封面拆封页
        slides += StorySlide.Cover(
            heroGlyph = heroGlyph,
            subGlyph = subGlyph,
            periodLabel = periodLabel,
            dateSpan = dateSpan,
            companionDays = companionDays.coerceAtLeast(1L),
            activeDaysCount = stats.activeDaysCount.coerceAtLeast(1),
            durationLabel = durationLabel,
            tagline = coverTagline(stats.range, stats.activeDaysCount, isEn),
            defaultPreset = coverPreset,
        )

        // P2 陪伴之最（无最常回放标题时自动跳过）
        val topTitle = stats.topReplayedTitle?.takeIf { it.isNotBlank() }?.let { DailyEchoRepository.stripFileExtension(it) }
        if (topTitle != null && stats.topReplayedCount > 0) {
            val topTone = DailyEchoRepository.toneForItemType(stats.topReplayedItemType)
            val fallbackPreset = when (topTone) {
                EchoTone.SLATE -> StoryAtmospherePreset.DEEP_SEA
                EchoTone.SAGE -> StoryAtmospherePreset.MOSS_DARK
                EchoTone.AMBER -> StoryAtmospherePreset.TERRACOTTA
                EchoTone.NEUTRAL -> StoryAtmospherePreset.OBSIDIAN
            }
            slides += StorySlide.TopCompanion(
                itemId = stats.topReplayedItemId,
                itemType = stats.topReplayedItemType,
                title = topTitle,
                replayCount = stats.topReplayedCount,
                tone = topTone,
                durationLabel = durationLabel,
                defaultPreset = fallbackPreset,
            )
        }

        // P3 深夜切片（仅存在 22:00–04:59 夜间陪伴记录时生成，无则自动跳过）
        val nightTime = stats.latestNightTime?.takeIf { isLateNightTimeText(it) }
        if (nightTime != null) {
            val parts = nightTime.split(':')
            val hh = parts.getOrNull(0)?.toIntOrNull() ?: 23
            val mm = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val nightTitle = stats.latestNightTitle?.takeIf { it.isNotBlank() }
                ?.let { DailyEchoRepository.stripFileExtension(it) }
            slides += StorySlide.LateNightSlice(
                timeText = nightTime,
                hour24 = hh,
                minute = mm,
                companionTitle = nightTitle,
                itemId = stats.latestNightItemId,
                caption = if (isEn) {
                    "The quietest hour when you were still turning pages."
                } else {
                    "夜色最沉的时候，屏幕还为你留着一盏微光。"
                },
                defaultPreset = StoryAtmospherePreset.DEEP_SEA,
            )
        }

        // P4 你划下的光（从非保险箱高亮记录挑选 1 条最有分量的原话；无则自动跳过）
        val bestQuote = selectBestQuote(quotes)
        if (bestQuote != null) {
            slides += StorySlide.MarkedLight(
                quote = bestQuote.quote,
                sourceTitle = DailyEchoRepository.stripFileExtension(bestQuote.sourceTitle),
                chapterTitle = bestQuote.chapterTitle,
                note = bestQuote.note,
                downloadId = bestQuote.downloadId,
                defaultPreset = if (stats.range == EchoRange.YEAR) StoryAtmospherePreset.TERRACOTTA else StoryAtmospherePreset.MOSS_DARK,
            )
        }

        // P5 专属关键词终页（必有）
        val persona = resolvePersonaSignature(stats, isEn)
        val noteText = cachedAiReflection
            ?.trim()
            ?.takeIf { it.length >= 6 }
            ?: persona.subtitle
        val endPreset = when (persona.tone) {
            EchoTone.AMBER -> StoryAtmospherePreset.WARM_EDITORIAL
            EchoTone.SAGE -> StoryAtmospherePreset.MOSS_DARK
            EchoTone.SLATE -> StoryAtmospherePreset.OBSIDIAN
            EchoTone.NEUTRAL -> StoryAtmospherePreset.TERRACOTTA
        }
        slides += StorySlide.PersonalSign(
            persona = persona,
            editorialNote = noteText,
            durationShare = DailyEchoRepository.computeDurationShare(stats),
            periodLabel = periodLabel,
            dateSpan = dateSpan,
            companionDays = companionDays.coerceAtLeast(1L),
            defaultPreset = endPreset,
        )

        return slides
    }

    /** 校验时刻字符串是否属于深夜窗口（22:00–04:59） */
    fun isLateNightTimeText(hhmm: String?): Boolean {
        val raw = hhmm?.trim().orEmpty()
        val parts = raw.split(':')
        if (parts.size != 2) return false
        val h = parts[0].toIntOrNull() ?: return false
        val m = parts[1].toIntOrNull() ?: return false
        if (h !in 0..23 || m !in 0..59) return false
        return h >= 22 || h <= 4
    }

    /** 从候选高亮中挑选最具书摘分量的一条（优先 16–90 字、带批注，过滤无效占位） */
    fun selectBestQuote(candidates: List<StoryQuoteSource>): StoryQuoteSource? {
        val valid = candidates
            .mapNotNull { src ->
                val cleanQuote = src.quote
                    .replace(Regex("""（批注：[^）]*）\s*$"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (cleanQuote.length < 8 || cleanQuote.contains("暂无划线批注")) null
                else src.copy(quote = cleanQuote.take(120))
            }
        if (valid.isEmpty()) return null
        return valid.maxByOrNull { item ->
            var score = 0
            val len = item.quote.length
            score += when (len) {
                in 16..76 -> 40
                in 77..110 -> 26
                in 8..15 -> 16
                else -> 12
            }
            if (item.note.isNotBlank()) score += 18
            if (item.chapterTitle.isNotBlank()) score += 6
            if (item.quote.any { it == '，' || it == '。' || it == '、' || it == '.' }) score += 8
            score
        }
    }

    /**
     * 基于本地内容比例与时段特征提炼 1 个简洁风格签（纯 Kotlin 可单测，绝不复读具体数字）。
     */
    fun resolvePersonaSignature(stats: EchoStats, isEn: Boolean = false): StoryPersonaSign {
        val hasLateNight = isLateNightTimeText(stats.latestNightTime ?: stats.latestActiveTime)
        val share = DailyEchoRepository.computeDurationShare(stats)

        // 1. 深夜高频陪伴优先归类为「夜行思考者」
        if (hasLateNight && (stats.documentCount + stats.noteCount > 0 || stats.totalDurationSeconds >= 900L)) {
            return StoryPersonaSign(
                keyword = if (isEn) "Night Thinker" else "夜行思考者",
                subtitle = if (isEn) {
                    "Your clearest thoughts often surface after the city grows quiet."
                } else {
                    "白昼喧嚣退去之后，思绪反而格外清透。"
                },
                tone = EchoTone.SLATE,
            )
        }

        // 2. 文档与笔记主导
        if (share.docNoteRatio >= 0.5f) {
            return StoryPersonaSign(
                keyword = if (isEn) "Deep Reader" else "深读漫游",
                subtitle = if (isEn) {
                    "Patiently reading between the lines, turning passing pages into keepers."
                } else {
                    "慢下来细读字句，把翻过的页脚变成自己的藏书。"
                },
                tone = EchoTone.AMBER,
            )
        }

        // 3. 音频主导
        if (share.audioRatio >= 0.5f) {
            return StoryPersonaSign(
                keyword = if (isEn) "Sound Keeper" else "声波收藏家",
                subtitle = if (isEn) {
                    "Letting voices and soundscapes accompany the quiet hours."
                } else {
                    "用声音填满留白的缝隙，把值得回听的片段好好安放。"
                },
                tone = EchoTone.SAGE,
            )
        }

        // 4. 视频主导
        if (share.videoRatio >= 0.55f) {
            return StoryPersonaSign(
                keyword = if (isEn) "Frame Collector" else "光影拾光者",
                subtitle = if (isEn) {
                    "Collecting resonant frames and stories at your own unhurried pace."
                } else {
                    "按自己的步调收藏打动过你的画面，不必被算法催促。"
                },
                tone = EchoTone.SLATE,
            )
        }

        // 5. 多媒介均衡陪伴
        return StoryPersonaSign(
            keyword = if (isEn) "Quiet Flow" else "静水深流",
            subtitle = if (isEn) {
                "Listening, watching, and reading in a calm, unhurried rhythm."
            } else {
                "听、看、读各有节拍，不紧不慢，都在自己的秩序里。"
            },
            tone = EchoTone.NEUTRAL,
        )
    }

    /**
     * 从封面采样像素动态提取主色并合成整屏柔和渐变浸染色盘，同时严格保障 WCAG 对比度安全（纯 Kotlin 可单测）。
     * 若像素为空、纯灰或对比度不达标，自动安全回退到 [fallback]。
     */
    fun extractDynamicAtmosphere(
        sampledPixels: IntArray,
        fallback: StoryAtmospherePalette,
    ): StoryAtmospherePalette {
        if (sampledPixels.isEmpty()) return fallback

        // 12 个色相桶，按饱和度加权投票找出最具氛围的代表主色
        val bucketWeight = DoubleArray(12)
        val bucketR = DoubleArray(12)
        val bucketG = DoubleArray(12)
        val bucketB = DoubleArray(12)

        for (argb in sampledPixels) {
            val alpha = (argb ushr 24) and 0xFF
            if (alpha < 180) continue
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val (h, s, v) = rgbToHsv(r, g, b)
            // 剔除极暗黑块、刺眼纯白与无色灰块
            if (v < 0.14 || v > 0.96 || s < 0.16) continue
            val idx = ((h / 30.0).toInt()).coerceIn(0, 11)
            val w = s * (1.0 - kotlin.math.abs(v - 0.55))
            bucketWeight[idx] += w
            bucketR[idx] += r * w
            bucketG[idx] += g * w
            bucketB[idx] += b * w
        }

        val bestIdx = bucketWeight.indices.maxByOrNull { bucketWeight[it] } ?: return fallback
        if (bucketWeight[bestIdx] <= 0.01) return fallback

        val avgR = (bucketR[bestIdx] / bucketWeight[bestIdx]).toInt().coerceIn(0, 255)
        val avgG = (bucketG[bestIdx] / bucketWeight[bestIdx]).toInt().coerceIn(0, 255)
        val avgB = (bucketB[bestIdx] / bucketWeight[bestIdx]).toInt().coerceIn(0, 255)
        val (hue, sat, _) = rgbToHsv(avgR, avgG, avgB)

        // 调制为电影级深沉渐变底色（避免过亮荧光刺眼，同时保留封面色彩灵魂）
        val tunedSat = sat.coerceIn(0.24, 0.54)
        val topRgb = hsvToRgb(hue, tunedSat, 0.13)
        val bottomRgb = hsvToRgb((hue + 14.0) % 360.0, (tunedSat * 0.92).coerceAtLeast(0.18), 0.24)
        val accentRgb = hsvToRgb(hue, (tunedSat * 0.85).coerceIn(0.28, 0.58), 0.84)
        val orbRgb = (0x3D shl 24) or (accentRgb and 0x00FFFFFF)

        val candidateTextPrimary = 0xFFF7F4EE.toInt()
        val candidateTextSecondary = 0xFFC5C9D1.toInt()

        // WCAG 对比度双重校验：确保主文本 >= 7.0 且次文本 >= 4.5（深底最亮处 bottomRgb 也要过线）
        val primaryContrast = min(
            contrastRatio(candidateTextPrimary, topRgb),
            contrastRatio(candidateTextPrimary, bottomRgb),
        )
        val secondaryContrast = min(
            contrastRatio(candidateTextSecondary, topRgb),
            contrastRatio(candidateTextSecondary, bottomRgb),
        )
        if (primaryContrast < MIN_PRIMARY_CONTRAST || secondaryContrast < MIN_AA_LARGE_CONTRAST) {
            return fallback
        }

        return StoryAtmospherePalette(
            id = "dynamic_${bestIdx}",
            bgTop = topRgb,
            bgBottom = bottomRgb,
            orbTint = orbRgb,
            textPrimary = candidateTextPrimary,
            textSecondary = candidateTextSecondary,
            accent = accentRgb,
            hairline = 0x33FFFFFF.toInt(),
            chipBg = 0x22FFFFFF.toInt(),
            isDark = true,
        )
    }

    /** 计算 WCAG 2.1 相对亮度（0.0–1.0） */
    fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb ushr 16) and 0xFF)
        val g = channel((argb ushr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** 计算两色 WCAG 对比度比值（1.0–21.0） */
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val bright = max(l1, l2)
        val dark = min(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    private fun resolveCoverGlyphs(
        range: EchoRange,
        endDate: String,
        today: LocalDate,
        isEn: Boolean,
    ): Pair<String, String> {
        val refDate = runCatching { LocalDate.parse(endDate, DateTimeFormatter.ofPattern("yyyy-MM-dd")) }
            .getOrDefault(today)
        val monthShort = refDate.month.name.take(3)
        return when (range) {
            EchoRange.YEAR -> refDate.year.toString() to (if (isEn) "ANNUAL EDITION" else "年度回响")
            EchoRange.MONTH -> monthShort to "${refDate.year} · ${refDate.monthValue.toString().padStart(2, '0')}"
            EchoRange.WEEK -> {
                val week = refDate.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
                "W${week.toString().padStart(2, '0')}" to "${refDate.year} · $monthShort"
            }
            EchoRange.YESTERDAY -> refDate.dayOfMonth.toString().padStart(2, '0') to "${refDate.year} · $monthShort"
        }
    }

    private fun periodDisplayLabel(range: EchoRange, isEn: Boolean): String = when (range) {
        EchoRange.WEEK -> if (isEn) "This Week" else "本周回响"
        EchoRange.MONTH -> if (isEn) "This Month" else "本月回响"
        EchoRange.YEAR -> if (isEn) "This Year" else "年度回响"
        EchoRange.YESTERDAY -> if (isEn) "Yesterday" else "昨日回响"
    }

    private fun coverTagline(range: EchoRange, activeDays: Int, isEn: Boolean): String = when (range) {
        EchoRange.YEAR -> if (isEn) "A year of quiet company, kept only on your device." else "这一年所有翻阅过的光阴，都安静留在你的设备里。"
        EchoRange.MONTH -> if (isEn) "$activeDays days of calm focus in your personal library." else "这一个月里有 $activeDays 天，你在自己的世界里安静停留。"
        else -> if (isEn) "A brief chapter of what stayed with you this week." else "翻开这一周的几页记忆，每一段都只属于你自己。"
    }

    private fun rgbToHsv(r: Int, g: Int, b: Int): Triple<Double, Double, Double> {
        val rf = r / 255.0
        val gf = g / 255.0
        val bf = b / 255.0
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val d = mx - mn
        val h = when {
            d == 0.0 -> 0.0
            mx == rf -> 60.0 * (((gf - bf) / d) % 6.0)
            mx == gf -> 60.0 * (((bf - rf) / d) + 2.0)
            else -> 60.0 * (((rf - gf) / d) + 4.0)
        }.let { if (it < 0.0) it + 360.0 else it }
        val s = if (mx == 0.0) 0.0 else d / mx
        return Triple(h, s, mx)
    }

    private fun hsvToRgb(h: Double, s: Double, v: Double): Int {
        val c = v * s
        val x = c * (1.0 - kotlin.math.abs(((h / 60.0) % 2.0) - 1.0))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60.0 -> Triple(c, x, 0.0)
            h < 120.0 -> Triple(x, c, 0.0)
            h < 180.0 -> Triple(0.0, c, x)
            h < 240.0 -> Triple(0.0, x, c)
            h < 300.0 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val r = ((r1 + m) * 255.0).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255.0).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255.0).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
