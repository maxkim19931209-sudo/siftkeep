package com.bx.xiutanmu.core.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomRuleImporterTest {

    @Test
    fun `解析纯声明式域名与 CSS 隐藏规则并拒绝可执行 JS`() {
        val raw = """
            ! EasyList China 精简示例
            ||ads.example.com^
            ||tracker.example.org^${'$'}third-party
            ##.open-app-banner
            example.com#%#alert(1)
            example.com#+js(set, foo, bar)
            ##div[style*="url(http://evil.com)"]
            0.0.0.0 pop.example.net
        """.trimIndent()

        val parsed = CustomRuleImporter.parse(raw)
        assertEquals(setOf("ads.example.com", "tracker.example.org", "pop.example.net"), parsed.domains)
        assertEquals(listOf(".open-app-banner"), parsed.cssSelectors)
        assertEquals(3, parsed.rejectedUnsafeLines)
        assertTrue(parsed.toCosmeticCss().contains(".open-app-banner"))
    }
}
