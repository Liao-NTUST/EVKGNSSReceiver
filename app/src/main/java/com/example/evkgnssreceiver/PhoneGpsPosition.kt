package com.example.evkgnssreceiver

import java.time.Instant

internal data class PhoneGpsSample(
    val elapsedMs: Long,
    val position: Map<String, Any?>
) {
    fun fieldsAt(evkArrivalMs: Long): Map<String, Any?>? {
        val ageMs = evkArrivalMs - elapsedMs
        if (ageMs !in 0L..5_000L) return null
        return mapOf(
            "latitude_deg" to position["latitude_deg"],
            "longitude_deg" to position["longitude_deg"],
            "horizontal_accuracy_m" to position["horizontal_accuracy_m"],
            "gnss_time_utc" to position["gnss_time_utc"],
            "age_ms" to ageMs
        )
    }
}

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
