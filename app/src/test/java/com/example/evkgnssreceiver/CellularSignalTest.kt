package com.example.evkgnssreceiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CellularSignalTest {
    @Test
    fun matchesOnlyRecentModemSamplesToGnss() {
        assertEquals(250L, cellularSampleAgeMs(1_000, 1_250))
        assertEquals(5_000L, cellularSampleAgeMs(1_000, 6_000))
        assertNull(cellularSampleAgeMs(1_000, 6_001))
        assertNull(cellularSampleAgeMs(1_001, 1_000))
        assertNull(cellularSampleAgeMs(0, 1_000))
    }

    @Test
    fun normalizesLegacyLteRssnrAndPreservesMissingValues() {
        assertEquals(-3.5, lteRssnrDb(-35, 26)!!, 0.0)
        assertEquals(12.5, lteRssnrDb(125, 29)!!, 0.0)
        assertEquals(12.0, lteRssnrDb(12, 30)!!, 0.0)
        assertEquals(0.0, lteRssnrDb(0, 37)!!, 0.0)
        assertNull(lteRssnrDb(Int.MAX_VALUE, 26))
        assertNull(lteRssnrDb(Int.MAX_VALUE, 37))
    }
}
