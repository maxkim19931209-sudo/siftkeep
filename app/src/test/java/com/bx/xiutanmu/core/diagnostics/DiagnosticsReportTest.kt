package com.bx.xiutanmu.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReportTest {

    @Test
    fun `报告只含版本、系统版本、域名与状态码，不含 Cookie、Token、路径`() {
        val dl = DiagnosticsReport.fromDownloadError(
            url = "https://user:pass@cdn.example.com:8443/private/v.mp4?token=SECRET123&sig=abc",
            errorMessage = "HTTP 403 Cookie: sessionid=XYZ /storage/emulated/0/Movies/a.mp4",
            time = 1_000L,
        )!!
        val report = DiagnosticsReport.build("0.2.2 (4)", "14", 34, listOf(dl))

        assertTrue(report.contains("0.2.2 (4)"))
        assertTrue(report.contains("API 34"))
        assertTrue(report.contains("cdn.example.com"))
        assertTrue(report.contains("HTTP 403"))
        listOf("SECRET123", "token", "sig=", "sessionid", "XYZ", "/storage", "/private", "pass", "8443")
            .forEach { assertFalse("报告泄漏了 $it", report.contains(it)) }
    }

    @Test
    fun `内网地址被遮蔽，非 HTTP 错误标注无状态码`() {
        assertEquals("内网地址", DiagnosticsReport.sanitizeHost("http://192.168.1.10:5000/video"))
        assertEquals("内网地址", DiagnosticsReport.sanitizeHost("http://localhost/x"))
        val e = DiagnosticsReport.fromDownloadError("https://a.example.com/x", "timeout", 0L)!!
        assertEquals(null, e.httpStatus)
        assertTrue(DiagnosticsReport.build("v", "8.0", 26, listOf(e)).contains("无 HTTP 状态"))
    }
}
