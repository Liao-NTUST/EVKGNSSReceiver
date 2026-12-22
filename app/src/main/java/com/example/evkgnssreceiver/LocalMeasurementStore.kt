package com.example.evkgnssreceiver

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class PendingMeasurement(val id: Long, val payload: String)

internal enum class MeasurementClearScope { ACKNOWLEDGED, ALL }

internal fun replayMeasurements(
    next: () -> PendingMeasurement?,
    publish: (String) -> Boolean,
    acknowledge: (Long) -> Unit
): Boolean {
    while (true) {
        val row = next() ?: return true
        if (!publish(row.payload)) return false
        acknowledge(row.id)
    }
}

internal class LocalMeasurementStore(
    context: Context,
    databaseName: String = "local_measurements.db"
) : SQLiteOpenHelper(
    context.applicationContext, databaseName, null, 1
) {
    data class Counts(val pending: Long, val sent: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE measurements (
                id INTEGER PRIMARY KEY,
                payload TEXT NOT NULL,
                sent INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX measurements_pending ON measurements(sent, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported local measurement database upgrade from $oldVersion to $newVersion")
    }

    fun append(payload: String) {
        writableDatabase.insertOrThrow(
            "measurements",
            null,
            ContentValues().apply { put("payload", payload) }
        )
    }

    fun nextPending(): PendingMeasurement? = readableDatabase.rawQuery(
        "SELECT id, payload FROM measurements WHERE sent = 0 ORDER BY id LIMIT 1", null
    ).use { cursor ->
        if (cursor.moveToFirst()) PendingMeasurement(cursor.getLong(0), cursor.getString(1))
        else null
    }

    fun acknowledge(id: Long) {
        writableDatabase.update(
            "measurements",
            ContentValues().apply { put("sent", 1) },
            "id = ? AND sent = 0",
            arrayOf(id.toString())
        )
    }

    fun clear(scope: MeasurementClearScope): Int {
        val selection = when (scope) {
            MeasurementClearScope.ACKNOWLEDGED -> "sent = 1"
            MeasurementClearScope.ALL -> null
        }
        return writableDatabase.delete("measurements", selection, null)
    }

    fun compact() {
        writableDatabase.execSQL("VACUUM")
    }

    fun counts(): Counts = readableDatabase.rawQuery(
        "SELECT COUNT(*) - COALESCE(SUM(sent), 0), COALESCE(SUM(sent), 0) FROM measurements", null
    ).use { cursor ->
        cursor.moveToFirst()
        Counts(cursor.getLong(0), cursor.getLong(1))
    }
}
