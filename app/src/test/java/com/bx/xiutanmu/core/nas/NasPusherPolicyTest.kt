package com.bx.xiutanmu.core.nas

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NasPusherPolicyTest {

    @Test
    fun `SSRF 拆分与协议策略：仅私网允许 HTTP，公网强制 HTTPS`() {
        assertNull(NasPusher.validateEndpointPolicy("http://192.168.1.20:6800/jsonrpc"))
        assertNull(NasPusher.validateEndpointPolicy("http://10.0.0.5:8080/hook"))
        assertNull(NasPusher.validateEndpointPolicy("https://nas.example.com/hook"))
        // 公网 HTTP 必须拒绝
        assertNotNull(NasPusher.validateEndpointPolicy("http://nas.example.com/hook"))
        // 非 http(s) 协议必须拒绝
        assertNotNull(NasPusher.validateEndpointPolicy("ftp://192.168.1.20/a"))
    }
}
