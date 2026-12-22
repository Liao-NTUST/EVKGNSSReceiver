package com.example.evkgnssreceiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneGpsPositionTest {
    @Test
    fun phoneFixUsesExistingPcLoggerFields() {
        val record = phoneGpsPositionFields(25.013, 121.541, 4.75, 1_700_000_000_000)

        assertEquals("ANDROID_GNSS", record?.get("source"))
        assertEquals(true, record?.get("fix_ok"))
        assertEquals(25.013, record?.get("latitude_deg"))
        assertEquals(121.541, record?.get("longitude_deg"))
        assertEquals(4.75, record?.get("horizontal_accuracy_m"))
        assertEquals("2023-11-14T22:13:20Z", record?.get("gnss_time_utc"))
    }

    @Test
    fun invalidCoordinatesAreSkipped() {
        assertNull(phoneGpsPositionFields(Double.NaN, 121.541, 4.75, 1_700_000_000_000))
        assertNull(phoneGpsPositionFields(25.013, 181.0, 4.75, 1_700_000_000_000))
    }

    @Test
    fun phoneFixKeepsItsOwnCoordinatesTimeAndAgeWhenPairedWithEvk() {
        val fieldValues = requireNotNull(phoneGpsPositionFields(25.013, 121.541, 4.75, 1_700_000_000_000))
        val phone = PhoneGpsSample(10_000, fieldValues)

        assertEquals(
            mapOf(
                "latitude_deg" to 25.013,
                "longitude_deg" to 121.541,
                "horizontal_accuracy_m" to 4.75,
                "gnss_time_utc" to "2023-11-14T22:13:20Z",
                "age_ms" to 1_500L
            ),
            phone.fieldsAt(11_500)
        )
        assertNull(phone.fieldsAt(9_999))
        assertNull(phone.fieldsAt(15_001))
    }
}
