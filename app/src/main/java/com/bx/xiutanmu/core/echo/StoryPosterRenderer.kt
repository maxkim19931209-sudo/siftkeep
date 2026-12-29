package com.bx.xiutanmu.core.echo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 1080×1920（9:16）所见即所得高分海报渲染器：
 * - 与全屏 Story Deck 共用同一套 [StorySlide] 与 [StoryAtmospherePalette]；
 * - 彻底告别双白框报表，每页均为高完成度独立视觉海报（封面排印 / 主角封面浸染 / 深夜光弧 / 金句书摘 / 个人签终页）。
 */
object StoryPosterRenderer {

    const val POSTER_WIDTH = 1080
    const val POSTER_HEIGHT = 1920

    /** 从 Bitmap 轻量缩采样 36×36 像素，用于封面动态主色浸染 */
    fun extractDynamicPaletteFromBitmap(
        cover: Bitmap?,
        fallback: StoryAtmospherePalette,
    ): StoryAtmospherePalette {
        if (cover == null || cover.width <= 0 || cover.height <= 0) return fallback
        val sampleSize = 36
        val scaled = runCatching {
            Bitmap.createScaledBitmap(cover, sampleSize, sampleSize, true)
        }.getOrNull() ?: return fallback
        val pixels = IntArray(sampleSize * sampleSize)
        return try {
            scaled.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
            StoryDeckEngine.extractDynamicAtmosphere(pixels, fallback)
        } finally {
            if (scaled !== cover) scaled.recycle()
        }
    }

    /** 渲染单张 1080×1920 9:16 视觉海报（所见即所得，严禁双白框报表） */
    fun renderSlide(
        slide: StorySlide,
        palette: StoryAtmospherePalette,
        companionDays: Long,
        coverBitmap: Bitmap? = null,
        isEn: Boolean = false,
    ): Bitmap {
        val w = POSTER_WIDTH
        val h = POSTER_HEIGHT
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        drawAtmosphereBackdrop(canvas, w.toFloat(), h.toFloat(), palette)
        drawHeaderAndFooterChrome(canvas, w.toFloat(), h.toFloat(), palette, companionDays, isEn)

        when (slide) {
            is StorySlide.Cover -> drawCoverSlide(canvas, w.toFloat(), h.toFloat(), slide, palette, isEn)
            is StorySlide.TopCompanion -> drawTopCompanionSlide(canvas, w.toFloat(), h.toFloat(), slide, palette, coverBitmap, isEn)
            is StorySlide.LateNightSlice -> drawLateNightSlide(canvas, w.toFloat(), h.toFloat(), slide, palette, isEn)
            is StorySlide.MarkedLight -> drawMarkedLightSlide(canvas, w.toFloat(), h.toFloat(), slide, palette, isEn)
            is StorySlide.PersonalSign -> drawPersonalSignSlide(canvas, w.toFloat(), h.toFloat(), slide, palette, isEn)
            is StorySlide.UnsealedEmpty -> drawCoverSlide(
                canvas,
                w.toFloat(),
                h.toFloat(),
                StorySlide.Cover(
                    heroGlyph = slide.heroGlyph,
                    subGlyph = slide.periodLabel,
                    periodLabel = slide.periodLabel,
                    dateSpan = slide.dateSpan,
                    companionDays = slide.companionDays,
                    activeDaysCount = 0,
                    durationLabel = "",
                    tagline = slide.body,
                    defaultPreset = slide.defaultPreset,
                ),
                palette,
                isEn,
            )
        }
        return bmp
    }

    private fun drawAtmosphereBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: StoryAtmospherePalette,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w * 0.35f, h, palette.bgTop, palette.bgBottom, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 柔和顶部右侧氛围光晕
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.82f,
                h * 0.22f,
                w * 0.72f,
                intArrayOf(palette.orbTint, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(w * 0.82f, h * 0.22f, w * 0.72f, orbPaint)

        // 极细外画框线（轻杂志版式感，绝非大白框）
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.hairline
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        canvas.drawRoundRect(RectF(48f, 48f, w - 48f, h - 48f), 28f, 28f, framePaint)
    }

    private fun drawHeaderAndFooterChrome(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: StoryAtmospherePalette,
        companionDays: Long,
        isEn: Boolean,
    ) {
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 28f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("SIFTKEEP  ·  ECHO", 92f, 124f, eyebrowPaint)

        val dayLabel = if (isEn) "DAY $companionDays" else "守护第 $companionDays 天"
        val rightPaint = Paint(eyebrowPaint).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText(dayLabel, w - 92f, 124f, rightPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.hairline
            strokeWidth = 1.5f
        }
        canvas.drawLine(92f, 154f, w - 92f, 154f, linePaint)

        // 底部极简隐私落款
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 24f
            letterSpacing = 0.04f
        }
        val footText = if (isEn) {
            "100% Local-First · Encrypted Vault Never Logged"
        } else {
            "100% 本地零追踪统计 · 加密保险箱始终完全隔离"
        }
        canvas.drawText(footText, 92f, h - 92f, footPaint)
    }

    private fun drawCoverSlide(
        canvas: Canvas,
        w: Float,
        h: Float,
        slide: StorySlide.Cover,
        palette: StoryAtmospherePalette,
        isEn: Boolean,
    ) {
        val subGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 34f
            letterSpacing = 0.16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(slide.subGlyph, 92f, 420f, subGlyphPaint)

        // 超大视觉锚点年份 / 周期排印
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 248f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        fitTextSize(heroPaint, slide.heroGlyph, w - 184f, 140f)
        canvas.drawText(slide.heroGlyph, 84f, 675f, heroPaint)

        // 极细装饰线
        val accentLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            strokeWidth = 4f
        }
        canvas.drawLine(92f, 748f, 240f, 748f, accentLine)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 58f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText(slide.periodLabel, 92f, 856f, titlePaint)

        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 32f
            typeface = Typeface.MONOSPACE
        }
        canvas.drawText(slide.dateSpan, 92f, 922f, datePaint)

        if (slide.durationLabel.isNotBlank()) {
            val durLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textSecondary
                textSize = 28f
            }
            val durValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textPrimary
                textSize = 72f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            canvas.drawText(if (isEn) "IMMERSED TIME" else "沉浸陪伴", 92f, 1140f, durLabelPaint)
            canvas.drawText(slide.durationLabel, 92f, 1236f, durValPaint)
        }

        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 38f
        }
        drawWrappedText(canvas, slide.tagline, 92f, h - 350f, w - 184f, 58f, tagPaint, maxLines = 3)
    }

    private fun drawTopCompanionSlide(
        canvas: Canvas,
        w: Float,
        h: Float,
        slide: StorySlide.TopCompanion,
        palette: StoryAtmospherePalette,
        coverBitmap: Bitmap?,
        isEn: Boolean,
    ) {
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 30f
            letterSpacing = 0.12f
        }
        canvas.drawText(if (isEn) "MOST REPLAYED COMPANION" else "陪伴之最", 92f, 290f, eyebrowPaint)

        // 居中高清封面或精美排版色块（绝非冷冰冰的灰框）
        val coverSize = 540f
        val left = (w - coverSize) / 2f
        val top = 390f
        val coverRect = RectF(left, top, left + coverSize, top + coverSize)
        val radius = 44f

        val clipPath = Path().apply { addRoundRect(coverRect, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            val src = centerCropRect(coverBitmap.width, coverBitmap.height, 1f)
            canvas.drawBitmap(coverBitmap, src, coverRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    coverRect.left,
                    coverRect.top,
                    coverRect.right,
                    coverRect.bottom,
                    palette.accent,
                    palette.bgBottom,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(coverRect, blockPaint)
            val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textPrimary
                textSize = 180f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                alpha = 220
            }
            val initial = slide.title.firstOrNull()?.uppercaseChar()?.toString() ?: "S"
            canvas.drawText(initial, coverRect.centerX(), coverRect.centerY() + 62f, monoPaint)
        }
        canvas.restore()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.hairline
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(coverRect, radius, radius, borderPaint)

        // 超大回放次数锚点
        val countText = if (isEn) "${slide.replayCount}×" else "回看 ${slide.replayCount} 次"
        val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 68f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(countText, w / 2f, top + coverSize + 130f, countPaint)

        // 标题居中衬线排印
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 52f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        drawCenteredWrappedText(canvas, "《${slide.title}》", w / 2f, top + coverSize + 230f, w - 190f, 70f, titlePaint, maxLines = 3)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 32f
            textAlign = Paint.Align.CENTER
        }
        val sub = if (isEn) "The piece you returned to most." else "这段时光里，陪在你身旁最久的一部作品。"
        canvas.drawText(sub, w / 2f, h - 250f, subPaint)
    }

    private fun drawLateNightSlide(
        canvas: Canvas,
        w: Float,
        h: Float,
        slide: StorySlide.LateNightSlice,
        palette: StoryAtmospherePalette,
        isEn: Boolean,
    ) {
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 30f
            letterSpacing = 0.14f
        }
        canvas.drawText(if (isEn) "LATE NIGHT SLICE" else "深夜切片", 92f, 290f, eyebrowPaint)

        // 极简时间光弧与刻度
        val cx = w / 2f
        val cy = 760f
        val r = 270f
        val arcRect = RectF(cx - r, cy - r, cx + r, cy + r)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.hairline
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawArc(arcRect, 150f, 240f, false, trackPaint)

        // 计算 22:00 → 05:00 的光弧进度
        val minutesFrom22 = ((slide.hour24 - 22 + 24) % 24) * 60 + slide.minute
        val progress = (minutesFrom22.toFloat() / (7f * 60f)).coerceIn(0.08f, 0.98f)
        val sweep = 240f * progress
        val glowArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(arcRect, 150f, sweep, false, glowArcPaint)

        // 弧端亮点
        val angleRad = Math.toRadians((150f + sweep).toDouble())
        val dotX = cx + (r * cos(angleRad)).toFloat()
        val dotY = cy + (r * sin(angleRad)).toFloat()
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.textPrimary }
        canvas.drawCircle(dotX, dotY, 12f, dotPaint)

        // 超大时刻锚点
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 186f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(slide.timeText, cx, cy + 62f, timePaint)

        if (!slide.companionTitle.isNullOrBlank()) {
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textSecondary
                textSize = 30f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(if (isEn) "KEEPING YOU COMPANY" else "那一刻陪着你的是", cx, 1200f, labelPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.textPrimary
                textSize = 48f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            drawCenteredWrappedText(canvas, "《${slide.companionTitle}》", cx, 1290f, w - 184f, 66f, titlePaint, maxLines = 2)
        }

        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        drawCenteredWrappedText(canvas, slide.caption, cx, h - 300f, w - 184f, 52f, capPaint, maxLines = 2)
    }

    private fun drawMarkedLightSlide(
        canvas: Canvas,
        w: Float,
        h: Float,
        slide: StorySlide.MarkedLight,
        palette: StoryAtmospherePalette,
        isEn: Boolean,
    ) {
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 30f
            letterSpacing = 0.14f
        }
        canvas.drawText(if (isEn) "A LINE YOU MARKED" else "你划下的光", 92f, 290f, eyebrowPaint)

        // 超大衬线装饰引号
        val quoteMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 240f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            alpha = 180
        }
        canvas.drawText("“", 76f, 560f, quoteMarkPaint)

        // 书摘正文（衬线排印，留足呼吸感）
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = if (slide.quote.length <= 45) 56f else 46f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val bodyBottom = drawWrappedText(
            canvas = canvas,
            text = slide.quote,
            x = 96f,
            startY = 660f,
            maxWidth = w - 192f,
            lineHeight = if (slide.quote.length <= 45) 86f else 72f,
            paint = bodyPaint,
            maxLines = 8,
        )

        val lineY = (bodyBottom + 70f).coerceAtMost(h - 380f)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            strokeWidth = 3f
        }
        canvas.drawLine(96f, lineY, 220f, lineY, linePaint)

        val sourceLine = buildString {
            append("—— 《${slide.sourceTitle}》")
            if (slide.chapterTitle.isNotBlank()) append(" · ${slide.chapterTitle}")
        }
        val srcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 32f
        }
        drawWrappedText(canvas, sourceLine, 96f, lineY + 64f, w - 192f, 48f, srcPaint, maxLines = 2)

        if (slide.note.isNotBlank()) {
            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.accent
                textSize = 30f
            }
            val prefix = if (isEn) "Note · " else "批注 · "
            drawWrappedText(canvas, "$prefix${slide.note}", 96f, lineY + 170f, w - 192f, 46f, notePaint, maxLines = 2)
        }
    }

    private fun drawPersonalSignSlide(
        canvas: Canvas,
        w: Float,
        h: Float,
        slide: StorySlide.PersonalSign,
        palette: StoryAtmospherePalette,
        isEn: Boolean,
    ) {
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 30f
            letterSpacing = 0.14f
        }
        canvas.drawText(if (isEn) "YOUR SIGNATURE" else "专属阶段签", 92f, 340f, eyebrowPaint)

        // 超大关键词签
        val kwPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 138f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        fitTextSize(kwPaint, slide.persona.keyword, w - 184f, 76f)
        canvas.drawText(slide.persona.keyword, 88f, 560f, kwPaint)

        val accentBar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            strokeWidth = 4f
        }
        canvas.drawLine(92f, 636f, 236f, 636f, accentBar)

        val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textSize = 44f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        drawWrappedText(canvas, slide.editorialNote, 92f, 740f, w - 184f, 68f, notePaint, maxLines = 5)

        // 底部极细三色占比线（SLATE / SAGE / AMBER）
        val barY = h - 300f
        val barLeft = 92f
        val barRight = w - 92f
        val share = slide.durationShare
        val segs = listOf(
            EchoTone.SLATE to share.videoRatio,
            EchoTone.SAGE to share.audioRatio,
            EchoTone.AMBER to share.docNoteRatio,
        ).filter { it.second > 0f }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = 26f
            letterSpacing = 0.08f
        }
        canvas.drawText("${slide.periodLabel}  ·  ${slide.dateSpan}", barLeft, barY - 28f, labelPaint)

        if (segs.isNotEmpty()) {
            val gap = 10f
            val avail = (barRight - barLeft) - gap * (segs.size - 1)
            var curX = barLeft
            segs.forEachIndexed { idx, (tone, ratio) ->
                val segW = if (idx == segs.lastIndex) (barRight - curX).coerceAtLeast(16f) else (avail * ratio).coerceAtLeast(16f)
                val pSeg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = StoryDeckEngine.toneLineColor(tone, palette.isDark) }
                canvas.drawRoundRect(RectF(curX, barY, (curX + segW).coerceAtMost(barRight), barY + 12f), 6f, 6f, pSeg)
                curX += segW + gap
            }
        }
    }

    private fun fitTextSize(paint: Paint, text: String, maxWidth: Float, minSize: Float) {
        while (paint.measureText(text) > maxWidth && paint.textSize > minSize) {
            paint.textSize -= 4f
        }
    }

    private fun centerCropRect(srcW: Int, srcH: Int, targetAspect: Float): Rect {
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        return if (srcAspect > targetAspect) {
            val cropW = (srcH * targetAspect).toInt()
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / targetAspect).toInt()
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }
    }

    private fun drawWrappedText(
        canvas: Canvas,
        text: String,
        x: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
        paint: Paint,
        maxLines: Int,
    ): Float {
        var line = StringBuilder()
        var y = startY
        var count = 0
        for (ch in text) {
            if (ch == '\n') {
                canvas.drawText(line.toString(), x, y, paint)
                line = StringBuilder()
                y += lineHeight
                count++
                if (count >= maxLines) return y
                continue
            }
            val cand = line.toString() + ch
            if (paint.measureText(cand) > maxWidth && line.isNotEmpty()) {
                val out = if (count == maxLines - 1) line.toString().dropLast(1) + "…" else line.toString()
                canvas.drawText(out, x, y, paint)
                line = StringBuilder().append(ch)
                y += lineHeight
                count++
                if (count >= maxLines) return y
            } else {
                line.append(ch)
            }
        }
        if (line.isNotEmpty() && count < maxLines) {
            canvas.drawText(line.toString(), x, y, paint)
            y += lineHeight
        }
        return y
    }

    private fun drawCenteredWrappedText(
        canvas: Canvas,
        text: String,
        centerX: Float,
        startY: Float,
        maxWidth: Float,
        lineHeight: Float,
        paint: Paint,
        maxLines: Int,
    ) {
        var line = StringBuilder()
        var y = startY
        var count = 0
        for (ch in text) {
            val cand = line.toString() + ch
            if (paint.measureText(cand) > maxWidth && line.isNotEmpty()) {
                val out = if (count == maxLines - 1) line.toString().dropLast(1) + "…" else line.toString()
                canvas.drawText(out, centerX, y, paint)
                line = StringBuilder().append(ch)
                y += lineHeight
                count++
                if (count >= maxLines) return
            } else {
                line.append(ch)
            }
        }
        if (line.isNotEmpty() && count < maxLines) {
            canvas.drawText(line.toString(), centerX, y, paint)
        }
    }
}
