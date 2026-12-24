package com.bx.xiutanmu.core.adblock

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * 静态文本规则包校验器（SHA-256 + ECDSA 签名强校验，纯 Kotlin 可单元测试）。
 *
 * 仅在用户主动点击「检查规则更新（可选）」时使用；
 * 任何哈希不匹配、签名无效或包含可执行 JS 的规则包一律拒绝并回退内置规则。
 */
object RuleSignatureVerifier {

    data class VerifyResult(
        val valid: Boolean,
        val reason: String,
        val parsed: ParsedCustomRules? = null,
    )

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 校验纯静态文本规则包：
     * 1. SHA-256 精确匹配；
     * 2. ECDSA（SHA256withECDSA）公钥签名验证；
     * 3. 经 [CustomRuleImporter] 解析且 `rejectedUnsafeLines == 0`（严禁可执行 JS）。
     */
    fun verifyStaticRuleBundle(
        content: String,
        expectedSha256Hex: String,
        signatureBase64: String,
        publicKeyX509Base64: String,
    ): VerifyResult {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val actualHash = sha256Hex(bytes)
        if (!actualHash.equals(expectedSha256Hex.trim(), ignoreCase = true)) {
            return VerifyResult(false, "SHA-256 校验失败，已回退内置规则")
        }
        val sigOk = runCatching {
            val keyBytes = Base64.getDecoder().decode(publicKeyX509Base64.trim())
            val sigBytes = Base64.getDecoder().decode(signatureBase64.trim())
            val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(pubKey)
                update(bytes)
                verify(sigBytes)
            }
        }.getOrDefault(false)
        if (!sigOk) {
            return VerifyResult(false, "数字签名校验失败，已回退内置规则")
        }
        val parsed = CustomRuleImporter.parse(content)
        if (parsed.rejectedUnsafeLines > 0) {
            return VerifyResult(false, "规则包包含 ${parsed.rejectedUnsafeLines} 条不安全/可执行脚本行，已拒绝")
        }
        return VerifyResult(true, "校验通过", parsed)
    }
}
