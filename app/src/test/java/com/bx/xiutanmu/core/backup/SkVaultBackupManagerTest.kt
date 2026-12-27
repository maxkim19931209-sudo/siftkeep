package com.bx.xiutanmu.core.backup

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.FolderRuleEntity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class SkVaultBackupManagerTest {

    @Test
    fun packAndInspectRoundTripVerifiesSha256() {
        val snapshot = JSONObject().apply {
            put("records", JSONArray().put(JSONObject().put("id", 1).put("fileName", "book.md").put("readProgressPercent", 42)))
            put("folderRules", JSONArray().put(JSONObject().put("sourceKey", "wechat").put("targetSubfolder", "来源/微信")))
            put("knowledge", JSONArray().put(JSONObject().put("downloadId", 1).put("summaryJson", "{}")))
            put("bookMergePrefs", JSONObject().put("auto_append_qimao_123", true))
        }
        val bytes = SkVaultBackupManager.packSkVault(snapshot, exportedAtMs = 1_750_000_000_000L)
        val summary = SkVaultBackupManager.inspectSkVault(bytes).getOrThrow()

        assertEquals(SkVaultBackupManager.CURRENT_SCHEMA_VERSION, summary.schemaVersion)
        assertEquals(64, summary.payloadSha256.length)
        assertEquals(1, summary.recordCount)
        assertEquals(1, summary.ruleCount)
        assertEquals(1, summary.knowledgeCount)
        assertEquals(1, summary.prefCount)
    }

    @Test
    fun tamperedSnapshotFailsSha256Verification() {
        val snapshot = JSONObject().put("records", JSONArray())
        val validZip = SkVaultBackupManager.packSkVault(snapshot)

        // 读取原始 manifest.json，但故意篡改 snapshot.json 内容
        var manifestRaw = ByteArray(0)
        ZipInputStream(ByteArrayInputStream(validZip)).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (e.name == SkVaultBackupManager.MANIFEST_ENTRY) manifestRaw = zis.readBytes()
            }
        }
        val tampered = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry(SkVaultBackupManager.MANIFEST_ENTRY))
                zos.write(manifestRaw)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(SkVaultBackupManager.SNAPSHOT_ENTRY))
                zos.write("""{"records":[{"fileName":"tampered.md"}]}""".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        val result = SkVaultBackupManager.parseAndVerifySkVault(tampered)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("SHA-256"))
    }

    @Test
    fun unsupportedSchemaVersionAndSensitiveFieldsAreRejected() {
        val futureZip = SkVaultBackupManager.packSkVault(JSONObject(), schemaVersion = 99)
        assertTrue(SkVaultBackupManager.parseAndVerifySkVault(futureZip).isFailure)

        val leakZip = SkVaultBackupManager.packSkVault(JSONObject().put("apiKey", "sk-secret"))
        assertTrue(SkVaultBackupManager.parseAndVerifySkVault(leakZip).isFailure)
    }

    @Test
    fun idempotentMergeNeverOverwritesNewerLocalRecords() {
        val localNewer = DownloadEntity(
            id = 10L,
            url = "https://example.com/book",
            fileName = "Novel.md",
            mimeType = "text/markdown",
            kind = "DOCUMENT",
            status = "DONE",
            tag = "连载",
            readProgressPercent = 80,
            lastPlayedAt = 2_000L,
            createdAt = 1_000L,
        )
        val localOlder = DownloadEntity(
            id = 11L,
            url = "https://example.com/article",
            fileName = "Article.md",
            mimeType = "text/markdown",
            kind = "DOCUMENT",
            status = "DONE",
            tag = "",
            readProgressPercent = 10,
            lastPlayedAt = 1_000L,
            createdAt = 1_000L,
        )

        val incoming = listOf(
            // 同书但备份更旧：绝不能把 80% 覆盖回 30%
            SkVaultRecordSnapshot(
                oldId = 1L,
                url = "https://example.com/book",
                fileName = "Novel.md",
                mimeType = "text/markdown",
                kind = "DOCUMENT",
                status = "DONE",
                totalBytes = 1024,
                createdAt = 1_000L,
                isFavorite = false,
                tag = "旧标签",
                durationMs = 0L,
                lastPositionMs = 0L,
                lastPlayedAt = 1_500L,
                sourceKey = "example",
                folderPath = "来源/example",
                readProgressPercent = 30,
                isOfflineAvailable = true,
                deletedAtMs = 0L,
            ),
            // 文章备份更新：应当合并进度 65%
            SkVaultRecordSnapshot(
                oldId = 2L,
                url = "https://example.com/article",
                fileName = "Article.md",
                mimeType = "text/markdown",
                kind = "DOCUMENT",
                status = "DONE",
                totalBytes = 2048,
                createdAt = 1_000L,
                isFavorite = true,
                tag = "精读",
                durationMs = 0L,
                lastPositionMs = 0L,
                lastPlayedAt = 3_000L,
                sourceKey = "example",
                folderPath = "来源/example",
                readProgressPercent = 65,
                isOfflineAvailable = true,
                deletedAtMs = 0L,
            ),
            // 全新记录：应当插入
            SkVaultRecordSnapshot(
                oldId = 3L,
                url = "https://example.com/new",
                fileName = "NewNote.md",
                mimeType = "text/markdown",
                kind = "NOTE",
                status = "DONE",
                totalBytes = 512,
                createdAt = 2_500L,
                isFavorite = false,
                tag = "笔记",
                durationMs = 0L,
                lastPositionMs = 0L,
                lastPlayedAt = 2_500L,
                sourceKey = "",
                folderPath = "",
                readProgressPercent = 50,
                isOfflineAvailable = true,
                deletedAtMs = 0L,
            ),
        )

        val plan = SkVaultBackupManager.planRecordMerge(listOf(localNewer, localOlder), incoming)
        assertEquals(1, plan.toInsert.size)
        assertEquals("NewNote.md", plan.toInsert.first().fileName)
        assertEquals(1, plan.toUpdate.size)
        assertEquals(11L, plan.toUpdate.first().first.id)
        assertEquals(65, plan.toUpdate.first().second.readProgressPercent)
        assertEquals(1, plan.skippedNewerCount)
        assertEquals(2, plan.restoredProgressCount)
    }

    @Test
    fun ruleMergeOnlyWritesNewOrNewerRules() {
        val local = listOf(
            FolderRuleEntity("wechat", "微信", "SOURCE_FOLDER", "来源/微信", updatedAt = 5_000L),
            FolderRuleEntity("bilibili", "B站", "INBOX", "收件箱", updatedAt = 1_000L),
        )
        val incoming = listOf(
            SkVaultRuleSnapshot("wechat", "微信", "INBOX", "收件箱", updatedAt = 2_000L), // 更旧，忽略
            SkVaultRuleSnapshot("bilibili", "B站", "SOURCE_FOLDER", "来源/B站", updatedAt = 6_000L), // 更新，采纳
            SkVaultRuleSnapshot("qimao", "七猫", "SOURCE_FOLDER", "来源/七猫", updatedAt = 3_000L), // 新增，采纳
        )
        val merged = SkVaultBackupManager.planRuleMerge(local, incoming)
        assertEquals(2, merged.size)
        assertEquals(setOf("bilibili", "qimao"), merged.map { it.sourceKey }.toSet())
    }
}
