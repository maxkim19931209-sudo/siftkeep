package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.FolderRuleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartFolderEngineTest {

    @Test
    fun detectSourceRecognizesKnownAppsAndFallsBackToOtherLocal() {
        val wechat = SmartFolderEngine.detectSource(
            uriString = "content://com.android.externalstorage.documents/document/primary%3ADownload%2FWeiXin%2Freport.pdf",
            fileName = "report.pdf",
        )
        assertEquals("wechat", wechat.sourceKey)
        assertEquals("微信", wechat.labelZh)

        val recorder = SmartFolderEngine.detectSource(
            uriString = "content://com.android.providers.media.documents/document/audio%3A1042",
            fileName = "语音 261225_104227.m4a",
        )
        assertEquals("recorder", recorder.sourceKey)

        val screenshot = SmartFolderEngine.detectSource(
            uriString = "content://com.android.externalstorage.documents/document/primary%3APictures%2FScreenshots%2Fshot1.png",
            fileName = "shot1.png",
        )
        assertEquals("screenshots", screenshot.sourceKey)

        val bili = SmartFolderEngine.detectSource(
            referer = "https://www.bilibili.com/video/BV1xx411c7mD",
            fileName = "demo.mp4",
        )
        assertEquals("bilibili", bili.sourceKey)

        // 通用选择器无明确路径/文件名特征时，绝不硬猜，统一兜底 other_local
        val unknown = SmartFolderEngine.detectSource(
            uriString = "content://com.android.providers.media.documents/document/document%3A8821",
            fileName = "季度汇总.pdf",
        )
        assertEquals(SmartFolderEngine.SOURCE_OTHER_LOCAL, unknown.sourceKey)
    }

    @Test
    fun persistedRulePreventsDirectorySplitAcrossLanguageSwitch() {
        val wechat = DetectedSource("wechat", "微信", "WeChat")
        val zhSubfolder = SmartFolderEngine.buildInitialTargetSubfolder(wechat, FolderStrategy.SOURCE_FOLDER, isEnglish = false)
        assertEquals("来源/微信", zhSubfolder)

        val rule = FolderRuleEntity(
            sourceKey = "wechat",
            sourceLabel = "微信",
            strategy = FolderStrategy.SOURCE_FOLDER.code,
            targetSubfolder = zhSubfolder,
        )
        // 即便之后切到英文界面，仍严格落入已持久化的 "来源/微信"，绝不分裂出 "Sources/WeChat"
        assertEquals("来源/微信", SmartFolderEngine.resolveFinalSubfolder(rule, "DOCUMENT"))
        assertEquals("来源/微信", SmartFolderEngine.resolveFinalSubfolder(rule, "VIDEO"))

        // TOPIC_FOLDER 同样按持久化前缀决定子目录语言
        val topicRuleZh = FolderRuleEntity(
            sourceKey = "recorder",
            sourceLabel = "录音",
            strategy = FolderStrategy.TOPIC_FOLDER.code,
            targetSubfolder = SmartFolderEngine.buildInitialTargetSubfolder(
                DetectedSource("recorder", "录音", "Recordings"),
                FolderStrategy.TOPIC_FOLDER,
                isEnglish = false,
            ),
        )
        assertEquals("主题/音频", SmartFolderEngine.resolveFinalSubfolder(topicRuleZh, "AUDIO"))
        assertEquals("主题/文档", SmartFolderEngine.resolveFinalSubfolder(topicRuleZh, "DOCUMENT"))

        val topicRuleEn = topicRuleZh.copy(targetSubfolder = "Topics")
        assertEquals("Topics/Audio", SmartFolderEngine.resolveFinalSubfolder(topicRuleEn, "AUDIO"))
    }

    @Test
    fun uniqueFileNameAndLegacyFallbackWorkCorrectly() {
        val existing = setOf("demo.mp4", "demo (1).mp4")
        assertEquals("demo (2).mp4", SmartFolderEngine.nextUniqueFileName(existing, "demo.mp4"))
        assertEquals("fresh.pdf", SmartFolderEngine.nextUniqueFileName(existing, "fresh.pdf"))

        // MIGRATION_8_9 旧记录空字段归入「早期导入」兜底分组
        assertEquals("早期导入", SmartFolderEngine.displayFolderGroup("", "早期导入"))
        assertEquals("早期导入", SmartFolderEngine.displaySourceGroup("", null, false, "早期导入"))
        assertEquals("来源/微信", SmartFolderEngine.displayFolderGroup("来源/微信", "早期导入"))
    }

    @Test
    fun twentyMixedFilesRouteDeterministicallyByRules() {
        val rules = mapOf(
            "wechat" to FolderRuleEntity("wechat", "微信", FolderStrategy.SOURCE_FOLDER.code, "来源/微信"),
            "recorder" to FolderRuleEntity("recorder", "录音", FolderStrategy.TOPIC_FOLDER.code, "主题"),
            "screenshots" to FolderRuleEntity("screenshots", "截屏", FolderStrategy.SOURCE_FOLDER.code, "来源/截屏"),
            "other_local" to FolderRuleEntity("other_local", "本地导入", FolderStrategy.INBOX.code, "收件箱"),
        )
        val batch = buildList {
            repeat(6) { i -> add(Triple("content://doc/primary%3ADownload%2FWeiXin%2Fw$i.pdf", "w$i.pdf", "DOCUMENT")) }
            repeat(4) { i -> add(Triple("content://media/audio/$i", "录音_$i.m4a", "AUDIO")) }
            repeat(6) { i -> add(Triple("content://doc/primary%3APictures%2FScreenshots%2Fs$i.png", "s$i.png", "IMAGE")) }
            repeat(4) { i -> add(Triple("content://media/doc/$i", "misc_$i.mp4", "VIDEO")) }
        }
        assertEquals(20, batch.size)
        val routed = batch.map { (uri, name, kind) ->
            val src = SmartFolderEngine.detectSource(uriString = uri, fileName = name)
            val rule = rules.getValue(src.sourceKey)
            SmartFolderEngine.resolveFinalSubfolder(rule, kind)
        }
        assertEquals(6, routed.count { it == "来源/微信" })
        assertEquals(4, routed.count { it == "主题/音频" })
        assertEquals(6, routed.count { it == "来源/截屏" })
        assertEquals(4, routed.count { it == "收件箱" })
        assertTrue(routed.all { it.isNotBlank() })
    }

    @Test
    fun resolveMimeAndKindFallsBackByExtensionForOfficeAndOctetStream() {
        val (docxMime, docxKind) = SmartFolderEngine.resolveMimeAndKind("application/octet-stream", "项目方案.docx")
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxMime)
        assertEquals("DOCUMENT", docxKind)

        val (docxZipMime, docxZipKind) = SmartFolderEngine.resolveMimeAndKind("application/zip", "会议纪要.docx")
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxZipMime)
        assertEquals("DOCUMENT", docxZipKind)

        val (docMime, docKind) = SmartFolderEngine.resolveMimeAndKind("", "旧版合同.doc")
        assertEquals("application/msword", docMime)
        assertEquals("DOCUMENT", docKind)

        val (xlsxMime, xlsxKind) = SmartFolderEngine.resolveMimeAndKind("application/octet-stream", "预算表.xlsx")
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsxMime)
        assertEquals("DOCUMENT", xlsxKind)

        val (pptxMime, pptxKind) = SmartFolderEngine.resolveMimeAndKind("application/octet-stream", "汇报.pptx")
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation", pptxMime)
        assertEquals("DOCUMENT", pptxKind)

        val (mdMime, mdKind) = SmartFolderEngine.resolveMimeAndKind("application/octet-stream", "笔记.md")
        assertEquals("text/markdown", mdMime)
        assertEquals("DOCUMENT", mdKind)
    }

    @Test
    fun resolvePlaceholderSpecDistinguishesDocBadgesAndNeverFallsBackToVideo() {
        val docx = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "application/octet-stream", "项目方案.docx")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, docx.type)
        assertEquals("DOCX", docx.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.WORD, docx.docBadgeStyle)

        val doc = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "application/msword", "合同.doc")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, doc.type)
        assertEquals("DOC", doc.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.WORD, doc.docBadgeStyle)

        val pdf = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "application/pdf", "白皮书.pdf")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, pdf.type)
        assertEquals("PDF", pdf.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.PDF, pdf.docBadgeStyle)

        val xlsx = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "application/octet-stream", "预算.xlsx")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, xlsx.type)
        assertEquals("XLSX", xlsx.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.SHEET, xlsx.docBadgeStyle)

        val pptx = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "application/octet-stream", "路演.pptx")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, pptx.type)
        assertEquals("PPTX", pptx.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.SLIDE, pptx.docBadgeStyle)

        val md = SmartFolderEngine.resolvePlaceholderSpec("DOCUMENT", "text/markdown", "说明.md")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.DOCUMENT, md.type)
        assertEquals("MD", md.docBadgeLabel)
        assertEquals(SmartFolderEngine.DocumentBadgeStyle.TEXT, md.docBadgeStyle)

        val img = SmartFolderEngine.resolvePlaceholderSpec("IMAGE", "image/png", "photo.png")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.IMAGE, img.type)

        val audio = SmartFolderEngine.resolvePlaceholderSpec("AUDIO", "audio/mp4", "voice.m4a")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.AUDIO, audio.type)

        val video = SmartFolderEngine.resolvePlaceholderSpec("VIDEO", "video/mp4", "clip.mp4")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.VIDEO, video.type)

        // 未知类型文件严禁兜底成 VIDEO
        val unknown = SmartFolderEngine.resolvePlaceholderSpec("", "application/octet-stream", "archive.bin")
        assertEquals(SmartFolderEngine.LibraryPlaceholderType.GENERIC, unknown.type)
    }

    @Test
    fun imageFormatsAndThumbnailSamplingExifRulesWorkAcrossEdgeCases() {
        val cases = listOf(
            "IMG_001.JPG" to "image/jpeg",
            "photo.jpeg" to "image/jpeg",
            "shot.PNG" to "image/png",
            "anim.webp" to "image/webp",
            "meme.GIF" to "image/gif",
            "iphone.heic" to "image/heic",
            "iphone.HEIF" to "image/heif",
            "scan.bmp" to "image/bmp",
            "modern.avif" to "image/avif",
        )
        for ((name, expectedMime) in cases) {
            val (mime, kind) = SmartFolderEngine.resolveMimeAndKind("application/octet-stream", name)
            assertEquals("name=$name", expectedMime, mime)
            assertEquals("name=$name", "IMAGE", kind)
            assertTrue(SmartFolderEngine.isImageAsset("", "application/octet-stream", name))
        }
        assertFalse(SmartFolderEngine.isImageAsset("DOCUMENT", "application/pdf", "paper.pdf"))
        assertFalse(SmartFolderEngine.isImageAsset("VIDEO", "video/mp4", "demo.mp4"))

        // 缩略图 2 的幂次采样率与边界回退
        assertEquals(4, com.bx.xiutanmu.core.download.ThumbnailCache.computeInSampleSize(4000, 3000, 720))
        assertEquals(1, com.bx.xiutanmu.core.download.ThumbnailCache.computeInSampleSize(500, 400, 720))
        assertEquals(1, com.bx.xiutanmu.core.download.ThumbnailCache.computeInSampleSize(0, -10, 720))

        // EXIF 方向角度与镜像映射
        assertEquals(90 to false, com.bx.xiutanmu.core.download.ThumbnailCache.exifTransformForOrientation(android.media.ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(180 to false, com.bx.xiutanmu.core.download.ThumbnailCache.exifTransformForOrientation(android.media.ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270 to false, com.bx.xiutanmu.core.download.ThumbnailCache.exifTransformForOrientation(android.media.ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(0 to true, com.bx.xiutanmu.core.download.ThumbnailCache.exifTransformForOrientation(android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(0 to false, com.bx.xiutanmu.core.download.ThumbnailCache.exifTransformForOrientation(android.media.ExifInterface.ORIENTATION_NORMAL))

        // 本地文件路径解析：兼容裸绝对路径、file://、URL 编码中文/空格，以及 content:// 返回 null
        assertEquals(
            "/data/user/0/com.bx.xiutanmu.debug/files/imported/Screenshot_1.jpg",
            com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath("/data/user/0/com.bx.xiutanmu.debug/files/imported/Screenshot_1.jpg"),
        )
        assertEquals(
            "/data/user/0/com.bx.xiutanmu.debug/files/imported/微信 截图+1.jpg",
            com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath("file:///data/user/0/com.bx.xiutanmu.debug/files/imported/%E5%BE%AE%E4%BF%A1%20%E6%88%AA%E5%9B%BE+1.jpg"),
        )
        assertEquals(
            null,
            com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath("content://com.android.externalstorage.documents/document/primary%3ASiftkeep%2Fa.jpg"),
        )
        assertEquals(null, com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath(""))
    }
}
