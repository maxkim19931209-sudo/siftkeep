package com.bx.xiutanmu.core.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

class RangeStateTest {

    @Test
    fun `分段断点元数据可持久化并在重启后准确恢复`() {
        val tmp = File.createTempFile("xiu_range_", ".ranges")
        try {
            val state = RangeState.create(total = 40_000_000L, threads = 4)
            state.segments[0].current.addAndGet(2_500_000L)
            state.segments[2].current.addAndGet(1_000_000L)
            state.writeTo(tmp)

            val restored = RangeState.read(tmp)
            assertNotNull(restored)
            assertEquals(40_000_000L, restored!!.total)
            assertEquals(4, restored.segments.size)
            assertEquals(3_500_000L, restored.downloadedBytes())
            assertEquals(state.segments[0].current.get(), restored.segments[0].current.get())
            assertEquals(state.segments[3].end, restored.segments[3].end)
        } finally {
            tmp.delete()
        }
    }
}
