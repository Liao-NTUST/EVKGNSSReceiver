package com.example.evkgnssreceiver

import java.time.Instant

internal fun phoneGpsPositionFields(
    latitudeDeg: Double,
    longitudeDeg: Double,
    horizontalAccuracyM: Double?,
    fixTimeEpochMs: Long
): Map<String, Any?>? {
    if (latitudeDeg !in -90.0..90.0 || longitudeDeg !in -180.0..180.0) return null

    return mapOf(
        "schema_version" to "1.0",
        "device_id" to "PHONE_01",
        "source" to "ANDROID_GNSS",
        "gnss_time_utc" to Instant.ofEpochMilli(fixTimeEpochMs).toString(),
        "latitude_deg" to latitudeDeg,
        "longitude_deg" to longitudeDeg,
        "horizontal_accuracy_m" to horizontalAccuracyM?.takeIf { it.isFinite() && it >= 0 },
        "fix_ok" to true
    )
}
