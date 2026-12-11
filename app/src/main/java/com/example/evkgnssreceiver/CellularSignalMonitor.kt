package com.example.evkgnssreceiver

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor

internal class CellularSignalMonitor(private val context: Context) {
    @Volatile
    private var session: Session? = null

    fun isSupported(): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    fun start() {
        if (session != null || !isSupported() || !hasPermission()) return
        val telephony = context.getSystemService(TelephonyManager::class.java) ?: return
        val next = Session(telephony)
        session = next
        next.start()
    }

    fun stop() {
        val previous = session
        session = null
        previous?.stop()
    }

    fun jsonAt(gnssArrivalMs: Long): JSONArray = JSONArray().apply {
        for (sample in session?.samples.orEmpty()) {
            val ageMs = cellularSampleAgeMs(sample.elapsedMs, gnssArrivalMs) ?: continue
            put(JSONObject(sample.fields).put("elapsed_realtime_ms", sample.elapsedMs).put("age_ms", ageMs))
        }
    }

    private inner class Session(private val telephony: TelephonyManager) {
        private val thread = HandlerThread("cellular-signal").apply { start() }
        private val handler = Handler(thread.looper)
        private val executor = Executor { handler.post(it) }
        private var requestId = 0L
        private var lastResultId = 0L

        @Volatile
        var samples = emptyList<CellularSample>()
            private set

        fun start() {
            handler.post(::poll)
        }

        fun stop() {
            handler.removeCallbacksAndMessages(null)
            thread.quitSafely()
        }

        @SuppressLint("MissingPermission")
        private fun poll() {
            if (session !== this) return
            if (!hasPermission()) {
                samples = emptyList()
                return
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val id = ++requestId
                    telephony.requestCellInfoUpdate(executor, object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                            if (id < lastResultId || !hasPermission()) return
                            lastResultId = id
                            samples = cellInfo.mapNotNull(::cellularSample)
                        }
                    })
                } else {
                    samples = telephony.allCellInfo.orEmpty().mapNotNull(::cellularSample)
                }
            } catch (_: SecurityException) {
                samples = emptyList()
            } catch (_: UnsupportedOperationException) {
                samples = emptyList()
                return
            }
            handler.postDelayed(::poll, 2_000)
        }
    }
}

private data class CellularSample(val elapsedMs: Long, val fields: Map<String, Any?>)

@Suppress("DEPRECATION")
private fun cellularSample(info: CellInfo): CellularSample? {
    val connection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.cellConnectionStatus
    } else {
        null
    }
    val serving = when (connection) {
        CellInfo.CONNECTION_PRIMARY_SERVING -> "primary"
        CellInfo.CONNECTION_SECONDARY_SERVING -> "secondary"
        else -> if (info.isRegistered) "registered" else return null
    }
    val elapsedMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        info.timestampMillis
    } else {
        info.timeStamp / 1_000_000
    }
    val fields = when {
        info is CellInfoLte -> {
            val cell = info.cellIdentity
            val signal = info.cellSignalStrength
            mapOf(
                "rat" to "LTE",
                "pci" to available(cell.pci),
                "channel_number" to available(cell.earfcn),
                "cell_id" to available(cell.ci),
                "rsrp_dbm" to available(signal.rsrp),
                "rsrq_db" to available(signal.rsrq),
                "rssi_dbm" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) available(signal.rssi) else null,
                "rssnr_db" to lteRssnrDb(signal.rssnr, Build.VERSION.SDK_INT)
            )
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info is CellInfoNr -> {
            val cell = info.cellIdentity as CellIdentityNr
            val signal = info.cellSignalStrength as CellSignalStrengthNr
            mapOf(
                "rat" to "NR",
                "pci" to available(cell.pci),
                "channel_number" to available(cell.nrarfcn),
                "cell_id" to cell.nci.takeUnless { it == Long.MAX_VALUE },
                "ss_rsrp_dbm" to available(signal.ssRsrp),
                "ss_rsrq_db" to available(signal.ssRsrq),
                "ss_sinr_db" to available(signal.ssSinr)
            )
        }
        else -> return null
    }
    return CellularSample(elapsedMs, fields + ("serving" to serving))
}

private fun available(value: Int): Int? = value.takeUnless { it == Int.MAX_VALUE }

// shortcut: 每筆 GNSS 附上近期的數據機回報。需逐點同步時，以兩者的時間戳在 PC 比對。
internal fun cellularSampleAgeMs(sampleMs: Long, gnssArrivalMs: Long): Long? =
    (gnssArrivalMs - sampleMs).takeIf { sampleMs > 0 && it in 0L..5_000L }

// Android 10 及以前的 LTE RSSNR 單位是 0.1 dB。
internal fun lteRssnrDb(value: Int, sdk: Int): Double? =
    available(value)?.let { if (sdk < Build.VERSION_CODES.R) it / 10.0 else it.toDouble() }
