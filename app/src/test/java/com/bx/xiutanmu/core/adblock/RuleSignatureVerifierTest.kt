package com.bx.xiutanmu.core.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class RuleSignatureVerifierTest {

    @Test
    fun `静态规则包 SHA-256 与 ECDSA 签名校验通过、篡改或含 JS 均拒绝`() {
        val kpg = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        val kp = kpg.generateKeyPair()
        val pubB64 = Base64.getEncoder().encodeToString(kp.public.encoded)

        fun sign(text: String): String {
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initSign(kp.private)
            sig.update(text.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(sig.sign())
        }

        val validContent = "||ads.example.com^\n##.open-app-banner\n"
        val validHash = RuleSignatureVerifier.sha256Hex(validContent.toByteArray(Charsets.UTF_8))
        val validSig = sign(validContent)

        val ok = RuleSignatureVerifier.verifyStaticRuleBundle(validContent, validHash, validSig, pubB64)
        assertTrue(ok.valid)

        // 篡改内容后 SHA-256 失败
        val badHash = RuleSignatureVerifier.verifyStaticRuleBundle(validContent + "x", validHash, validSig, pubB64)
        assertFalse(badHash.valid)

        // 包含可执行 JS 即使签名合法也必须拒绝
        val unsafeContent = "example.com#%#alert(1)\n"
        val unsafeHash = RuleSignatureVerifier.sha256Hex(unsafeContent.toByteArray(Charsets.UTF_8))
        val unsafeSig = sign(unsafeContent)
        val unsafeRes = RuleSignatureVerifier.verifyStaticRuleBundle(unsafeContent, unsafeHash, unsafeSig, pubB64)
        assertFalse(unsafeRes.valid)
    }
}
