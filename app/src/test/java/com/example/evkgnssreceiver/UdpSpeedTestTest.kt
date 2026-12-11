package com.example.evkgnssreceiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UdpSpeedTestTest {
    @Test
    fun countsUniquePacketsAndMeasuresVariationInTransitTime() {
        val stats = UdpTestStats()
        stats.receive(2, 0, 15_000_000)
        stats.receive(0, 10_000_000, 41_000_000)
        stats.receive(2, 0, 42_000_000)
        val result = stats.result(sent = 4, seconds = 2)
        assertEquals(0.0096, result.mbps, 0.000001)
        assertEquals(50.0, result.lossPercent, 0.0)
        assertEquals(1.0, result.jitterMs!!, 0.0)
    }

    @Test
    fun reportsCompleteLossWithNoJitterWhenNothingArrives() {
        val result = UdpTestStats().result(sent = 10, seconds = 1)
        assertEquals(0.0, result.mbps, 0.0)
        assertEquals(100.0, result.lossPercent, 0.0)
        assertNull(result.jitterMs)
    }
}
