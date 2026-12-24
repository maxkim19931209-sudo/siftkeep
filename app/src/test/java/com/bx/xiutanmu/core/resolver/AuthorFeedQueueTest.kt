package com.bx.xiutanmu.core.resolver

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AuthorFeedQueueTest {

    @Test
    fun `作者列表限速队列：仅执行已勾选条目并支持单条失败重试`() = runBlocking {
        val queue = AuthorFeedQueue(scope = this, minIntervalMs = 20L, maxConcurrency = 2)
        queue.setItems(
            listOf(
                AuthorWorkItem("1", "作品一", "https://example.com/1", selected = true),
                AuthorWorkItem("2", "作品二", "https://example.com/2", selected = true),
                AuthorWorkItem("3", "未勾选", "https://example.com/3", selected = false),
            ),
        )
        var failOnce = true
        val dispatched = mutableListOf<String>()
        queue.startSelected { item ->
            dispatched += item.id
            if (item.id == "2" && failOnce) {
                failOnce = false
                throw RuntimeException("模拟限流失败")
            }
        }
        delay(120L)
        assertEquals(listOf("1", "2"), dispatched)
        assertEquals(WorkStatus.DONE, queue.items.value[0].status)
        assertEquals(WorkStatus.FAILED, queue.items.value[1].status)
        assertEquals(WorkStatus.IDLE, queue.items.value[2].status)

        // 单条失败重试
        queue.retryOne("2") { dispatched += "retry:${it.id}" }
        delay(60L)
        assertEquals(WorkStatus.DONE, queue.items.value[1].status)
    }

    @Test
    fun `清洗抖音与B站带中文口令尾巴的分享文本`() {
        assertEquals(
            "https://v.douyin.com/iRNB2abc/",
            AuthorFeedFetcher.cleanSharedUrl("长按复制此条消息，打开抖音搜索 https://v.douyin.com/iRNB2abc/ 0@1.com :9pm"),
        )
        assertEquals(
            "https://b23.tv/ynfrNNf",
            AuthorFeedFetcher.cleanSharedUrl("【测试视频】https://b23.tv/ynfrNNf，快来看！"),
        )
    }
}
