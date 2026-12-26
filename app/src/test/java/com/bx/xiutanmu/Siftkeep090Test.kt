package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiMemoryRepository
import com.bx.xiutanmu.core.ai.AiSkillRepository
import com.bx.xiutanmu.core.ai.AiUsageTracker
import com.bx.xiutanmu.core.ai.MemoryCategory
import com.bx.xiutanmu.core.database.AiMemoryEntity
import com.bx.xiutanmu.core.database.AiUsageLogEntity
import com.bx.xiutanmu.core.vault.ChunkedAesGcm
import com.bx.xiutanmu.core.vault.VaultPinAuth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

/** v0.9 核心模块纯 Kotlin 单元测试：流式 AES-GCM 保险箱、PIN 加盐哈希、AI 记忆层、个人模板、本地用量看板 */
class Siftkeep090Test {

    @Test
    fun chunkedAesGcmEncryptDecryptMultiChunkAndDetectTamper() {
        val kg = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = kg.generateKey()
        // 构造跨 3 个分块的随机明文（100 KB，分块 32 KB）
        val plain = ByteArray(100 * 1024).also { SecureRandom().nextBytes(it) }
        val encOut = ByteArrayOutputStream()
        val written = ChunkedAesGcm.encryptStream(ByteArrayInputStream(plain), encOut, key, chunkSize = 32 * 1024)
        assertEquals(plain.size.toLong(), written)

        val cipherBytes = encOut.toByteArray()
        val decOut = ByteArrayOutputStream()
        val read = ChunkedAesGcm.decryptStream(ByteArrayInputStream(cipherBytes), decOut, key)
        assertEquals(plain.size.toLong(), read)
        assertArrayEquals(plain, decOut.toByteArray())

        // 篡改密文任意 1 字节必须触发 GCM 认证失败
        val tampered = cipherBytes.copyOf()
        tampered[tampered.size - 10] = (tampered[tampered.size - 10].toInt() xor 0xFF).toByte()
        var caught = false
        try {
            ChunkedAesGcm.decryptStream(ByteArrayInputStream(tampered), ByteArrayOutputStream(), key)
        } catch (_: AEADBadTagException) {
            caught = true
        }
        assertTrue("tampered ciphertext must fail GCM auth", caught)
    }

    @Test
    fun vaultPinAuthSaltedHashAndVerification() {
        assertTrue(VaultPinAuth.isValidPinFormat("123456"))
        assertFalse(VaultPinAuth.isValidPinFormat("12345"))
        assertFalse(VaultPinAuth.isValidPinFormat("12ab56"))

        val h1 = VaultPinAuth.hashPin("246810")
        val h2 = VaultPinAuth.hashPin("246810")
        // 同 PIN 两次加盐哈希结果不同，但都能验证通过
        assertTrue(h1 != h2)
        assertTrue(VaultPinAuth.verifyPin("246810", h1))
        assertTrue(VaultPinAuth.verifyPin("246810", h2))
        assertFalse(VaultPinAuth.verifyPin("000000", h1))
    }

    @Test
    fun aiMemoryEnforcesTokenBudgetAndBlocksSecrets() {
        assertTrue(AiMemoryRepository.containsForbiddenSecret("我的 Key 是 sk-1234567890abcdef"))
        assertTrue(AiMemoryRepository.containsForbiddenSecret("webdav_password=abc"))
        assertTrue(AiMemoryRepository.containsForbiddenSecret("加密保险箱 PIN 是 123456"))
        assertFalse(AiMemoryRepository.containsForbiddenSecret("回答保持简洁分点，优先用中文"))

        val memories = (1..30).map { i ->
            AiMemoryEntity(
                id = i.toLong(),
                category = MemoryCategory.PREFERENCE.code,
                title = "偏好规则 $i",
                content = "请用非常清晰、结构化、适合手机阅读的中文短句进行总结和提炼，不要堆砌废话与表格。".repeat(2),
                enabled = true,
            )
        } + AiMemoryEntity(
            id = 99L,
            category = MemoryCategory.RULE.code,
            title = "敏感泄露测试",
            content = "sk-secret9876543210",
            enabled = true,
        )

        val block = AiMemoryRepository.buildPromptMemoryBlock(memories)
        assertNotNull(block)
        assertTrue(AiMemoryRepository.estimateTokens(block!!) <= AiMemoryRepository.MAX_MEMORY_TOKENS)
        assertFalse(block.contains("sk-secret"))

        // JSON & Markdown 导出自动排除敏感条目，且 JSON 可完整解析回对象
        val json = AiMemoryRepository.exportToJson(memories.take(3) + memories.last())
        assertFalse(json.contains("sk-secret"))
        val parsed = AiMemoryRepository.parseExportJson(json)
        assertEquals(3, parsed.size)
        val md = AiMemoryRepository.exportToMarkdown(memories.take(2) + memories.last())
        assertFalse(md.contains("sk-secret"))
        assertTrue(md.contains("偏好规则 1"))
    }

    @Test
    fun defaultPersonalSkillsContainFourPresets() {
        assertEquals(4, AiSkillRepository.DEFAULT_SKILLS.size)
        val titles = AiSkillRepository.DEFAULT_SKILLS.map { it.first }
        assertTrue("整理成行动清单" in titles)
        assertTrue("提炼核心观点与金句" in titles)
        assertTrue("整理为结构化笔记" in titles)
        assertTrue("对比两条库内素材异同" in titles)
    }

    @Test
    fun aiUsageTrackerAggregatesTodayMonthAndByModel() {
        // 显式指定 UTC 时区与固定时间点（2025-12-24 18:13:20 UTC），保证在任意 CI/本地时区下结果完全确定
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val now = 1_766_600_000_000L
        val logs = listOf(
            AiUsageLogEntity(id = 1, timestamp = now - 1_000L, model = "deepseek-chat", callType = AiUsageTracker.TYPE_CHAT, inputTokens = 400, outputTokens = 200, estimated = false),
            AiUsageLogEntity(id = 2, timestamp = now - 5_000L, model = "mimo-v2.5-asr", callType = AiUsageTracker.TYPE_ASR, inputTokens = 800, outputTokens = 100, estimated = true),
            AiUsageLogEntity(id = 3, timestamp = now - 2 * 86_400_000L, model = "deepseek-chat", callType = AiUsageTracker.TYPE_SUMMARY, inputTokens = 500, outputTokens = 300, estimated = false),
        )
        val summary = AiUsageTracker.aggregate(logs, nowMs = now, timeZone = utc)
        assertEquals(2, summary.todayCalls)
        assertEquals(1500L, summary.todayTokens)
        assertTrue(summary.todayEstimated)
        assertEquals(3, summary.monthCalls)
        assertEquals(2300L, summary.monthTokens)
        assertEquals("deepseek-chat", summary.byModel.first().model)
        assertEquals(1400L, summary.byModel.first().totalTokens)
        assertEquals("约 1.5K", AiUsageTracker.formatTokenCount(1500L, estimated = true, isEnglish = false))
        assertEquals("~1.5K", AiUsageTracker.formatTokenCount(1500L, estimated = true, isEnglish = true))
        assertEquals("1.4K", AiUsageTracker.formatTokenCount(1400L, estimated = false, isEnglish = false))
        assertEquals("1.4K", AiUsageTracker.formatTokenCount(1400L, estimated = false, isEnglish = true))
    }
}
