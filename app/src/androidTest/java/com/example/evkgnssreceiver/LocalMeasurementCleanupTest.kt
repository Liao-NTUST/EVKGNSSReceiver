package com.example.evkgnssreceiver

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalMeasurementCleanupTest {
    @Test
    fun clearAcknowledgedKeepsPendingMeasurementsInOrder() = withTestStore { store ->
        store.append("acknowledged")
        store.append("first pending")
        store.append("second pending")
        store.acknowledge(requireNotNull(store.nextPending()).id)

        assertEquals(1, store.clear(MeasurementClearScope.ACKNOWLEDGED))
        store.compact()
        assertEquals(LocalMeasurementStore.Counts(2, 0), store.counts())
        val firstPending = requireNotNull(store.nextPending())
        assertEquals("first pending", firstPending.payload)
        store.acknowledge(firstPending.id)
        assertEquals("second pending", store.nextPending()?.payload)
    }

    @Test
    fun clearAllRemovesBothAcknowledgedAndPendingMeasurements() = withTestStore { store ->
        store.append("acknowledged")
        store.append("pending")
        store.acknowledge(requireNotNull(store.nextPending()).id)

        assertEquals(2, store.clear(MeasurementClearScope.ALL))
        assertEquals(LocalMeasurementStore.Counts(0, 0), store.counts())
        assertNull(store.nextPending())
    }

    private fun withTestStore(test: (LocalMeasurementStore) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "cleanup-test-${UUID.randomUUID()}.db"
        try {
            LocalMeasurementStore(context, databaseName).use(test)
        } finally {
            context.deleteDatabase(databaseName)
        }
    }
}
