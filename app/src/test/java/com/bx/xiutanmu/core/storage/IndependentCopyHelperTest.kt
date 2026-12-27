package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class IndependentCopyHelperTest {

    @Test
    fun deletingExternalOriginalDoesNotAffectLibraryIndependentCopy() {
        val root = Files.createTempDirectory("siftkeep_copy_test").toFile()
        try {
            val externalDir = File(root, "external_album").apply { mkdirs() }
            val libraryDir = File(root, "siftkeep_library").apply { mkdirs() }

            val externalOriginal = File(externalDir, "读书笔记.md")
            val expectedContent = "# 读书笔记\n\n即使外部原文件被删除，库内副本依然完整可读。\n"
            externalOriginal.writeText(expectedContent, Charsets.UTF_8)

            // 1. 导入时完整复制字节到库内独立副本目录
            val libraryCopy = externalOriginal.inputStream().use { inp ->
                IndependentCopyHelper.copyStreamToIndependentFile(inp, libraryDir, externalOriginal.name)
            }
            assertTrue(libraryCopy.isFile)
            assertEquals(expectedContent, libraryCopy.readText(Charsets.UTF_8))

            // 2. 删除外部原文件
            assertTrue(externalOriginal.delete())
            assertFalse(externalOriginal.exists())

            // 3. 库内副本依然存在且内容完好无损
            assertTrue(libraryCopy.exists())
            assertEquals(expectedContent, libraryCopy.readText(Charsets.UTF_8))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun trashedItemIsReportedAsInTrashNeverAsMissingFile() {
        val trashed = DownloadEntity(
            id = 1L,
            url = "",
            fileName = "旧文章.md",
            mimeType = "text/markdown",
            kind = "DOCUMENT",
            status = "DONE",
            deletedAtMs = 1_750_000_000_000L,
        )
        assertEquals(
            LibraryFileAvailability.IN_TRASH,
            IndependentCopyHelper.resolveAvailability(trashed, fileExists = false),
        )
        assertEquals(
            LibraryFileAvailability.IN_TRASH,
            IndependentCopyHelper.resolveAvailability(trashed, fileExists = true),
        )

        val active = trashed.copy(deletedAtMs = 0L)
        assertEquals(
            LibraryFileAvailability.AVAILABLE,
            IndependentCopyHelper.resolveAvailability(active, fileExists = true),
        )
        assertEquals(
            LibraryFileAvailability.MISSING_COPY,
            IndependentCopyHelper.resolveAvailability(active, fileExists = false),
        )
    }
}
