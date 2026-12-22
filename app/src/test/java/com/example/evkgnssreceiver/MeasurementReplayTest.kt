package com.example.evkgnssreceiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementReplayTest {
    @Test
    fun missingAcknowledgementLeavesCurrentAndLaterRowsForNextReplay() {
        val pending = mutableListOf(
            PendingMeasurement(1, "first"),
            PendingMeasurement(2, "second"),
            PendingMeasurement(3, "third")
        )
        val attempts = mutableListOf<String>()
        val acknowledge: (Long) -> Unit = { id ->
            assertEquals(pending.first().id, id)
            pending.removeAt(0)
        }

        val firstRun = replayMeasurements({ pending.firstOrNull() }, {
            attempts.add(it)
            it == "first"
        }, acknowledge)

        assertFalse(firstRun)
        assertEquals(listOf("first", "second"), attempts)
        assertEquals(listOf(2L, 3L), pending.map { it.id })

        val resumed = replayMeasurements({ pending.firstOrNull() }, {
            attempts.add(it)
            true
        }, acknowledge)

        assertTrue(resumed)
        assertEquals(listOf("first", "second", "second", "third"), attempts)
        assertTrue(pending.isEmpty())
    }
}
