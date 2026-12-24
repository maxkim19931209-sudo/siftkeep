package com.bx.xiutanmu.core.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkGuardTest {

    @Test
    fun `私有、回环与链路本地字面地址判定为内网`() {
        listOf("127.0.0.1", "10.0.0.8", "172.16.3.4", "192.168.1.1", "169.254.1.1", "localhost", "nas.local", "[::1]", "fd00::1")
            .forEach { assertTrue("应判定为内网：$it", NetworkGuard.isPrivateLiteralHost(it)) }
    }

    @Test
    fun `公网地址与普通域名不判定为内网，且不触发 DNS`() {
        listOf("8.8.8.8", "172.32.0.1", "example.com", "cdn.example.com", "", null)
            .forEach { assertFalse("不应判定为内网：$it", NetworkGuard.isPrivateLiteralHost(it)) }
    }
}
