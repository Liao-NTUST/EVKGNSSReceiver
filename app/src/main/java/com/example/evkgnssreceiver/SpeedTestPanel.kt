package com.example.evkgnssreceiver

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.view.View
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal class SpeedTestPanel(private val activity: AppCompatActivity) {
    private val toggle = activity.findViewById<MaterialButton>(R.id.speedTestToggle)
    private val content = activity.findViewById<View>(R.id.speedTestContent)
    private val startStop = activity.findViewById<MaterialButton>(R.id.speedStartStop)
    private val status = activity.findViewById<TextView>(R.id.speedResult)
    private val hostField = activity.findViewById<TextInputEditText>(R.id.speedHost)
    private val portField = activity.findViewById<TextInputEditText>(R.id.speedPort)
    private val keyField = activity.findViewById<TextInputEditText>(R.id.speedKey)
    private val rateField = activity.findViewById<TextInputEditText>(R.id.speedRate)
    private val secondsField = activity.findViewById<TextInputEditText>(R.id.speedSeconds)
    private val upload = activity.findViewById<RadioButton>(R.id.speedUpload)
    private val cellular = activity.findViewById<RadioButton>(R.id.speedCellular)
    private val inputs = listOf(hostField, portField, keyField, rateField, secondsField, upload, cellular,
        activity.findViewById<View>(R.id.speedDownload), activity.findViewById<View>(R.id.speedDefaultNetwork))
    private val connectivity = activity.getSystemService(ConnectivityManager::class.java)
    private val localPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    private val requestLocalPermission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) start() else status.text = "請允許區域網路存取，或改用行動網路。"
    }

    private var test: UdpSpeedTest? = null
    private var worker: Thread? = null

    init {
        toggle.setOnClickListener {
            val opening = content.visibility != View.VISIBLE
            content.visibility = if (opening) View.VISIBLE else View.GONE
            toggle.text = if (opening) "▾ 網路測速（UDP）" else "▸ 網路測速（UDP）"
        }
        startStop.setOnClickListener { if (test == null) start() else stop() }
    }

    fun stop() {
        val run = test ?: return
        test = null
        worker?.interrupt()
        runCatching { run.close() }
        worker = null
        setRunning(false)
        status.text = "測試已停止"
    }

    private fun start() {
        if (test != null) return
        val host = hostField.text.toString().trim().removeSurrounding("[", "]")
        val port = portField.text.toString().trim().toIntOrNull()
        val key = keyField.text.toString().trim().lowercase(Locale.ROOT)
        val rate = rateField.text.toString().trim().replace(',', '.').toDoubleOrNull()
        val seconds = secondsField.text.toString().trim().toIntOrNull()
        val message = when {
            host.isEmpty() || host.any { it.isWhitespace() || it == '/' } -> "請填測試伺服器的 IP 或主機名稱"
            port == null || port !in 1..65535 -> "連接埠必須介於 1 到 65535"
            !key.matches(Regex("[0-9a-f]{32}")) -> "請填 PC 顯示的 32 碼配對碼"
            rate == null || rate !in 0.1..50.0 -> "目標速率必須介於 0.1 到 50 Mbps"
            seconds == null || seconds !in 1..60 -> "測試時間必須介於 1 到 60 秒"
            else -> null
        }
        if (message != null) {
            status.text = message
            return
        }
        val manager = connectivity ?: run {
            status.text = "這台裝置無法使用網路服務"
            return
        }
        val useCellular = cellular.isChecked
        if (!useCellular && Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(activity, localPermission) != PackageManager.PERMISSION_GRANTED
        ) {
            requestLocalPermission.launch(localPermission)
            return
        }
        val isUpload = upload.isChecked
        val kbps = (requireNotNull(rate) * 1000).roundToInt()
        val duration = requireNotNull(seconds)
        val endpointPort = requireNotNull(port)
        val run = try {
            UdpSpeedTest()
        } catch (error: IOException) {
            status.text = "無法建立測試連線：${error.message}"
            return
        }
        test = run
        setRunning(true)
        val direction = if (isUpload) "上傳" else "下載"
        status.text = "準備$direction 測試…"
        worker = Thread({
            val result = runCatching {
                run.use {
                    withNetwork(manager, useCellular) { network ->
                        val address = network.getAllByName(host).first()
                        network.bindSocket(run.tcp)
                        network.bindSocket(run.udp)
                        run.run(InetSocketAddress(address, endpointPort), key, isUpload, kbps, duration)
                    }
                }
            }
            activity.runOnUiThread {
                if (test !== run) return@runOnUiThread
                test = null
                worker = null
                setRunning(false)
                status.text = result.fold({ formatResult(direction, it) }, {
                    "測試失敗：${it.localizedMessage ?: "請檢查網路與 PC 端點"}"
                })
            }
        }, "udp-speed-test").apply { start() }
    }

    private fun setRunning(running: Boolean) {
        startStop.text = if (running) "停止測試" else "開始測試"
        inputs.forEach { it.isEnabled = !running }
        // Keep the screen awake even if EVK is disconnected or the test panel is collapsed.
        toggle.keepScreenOn = running
    }

    private fun formatResult(direction: String, result: UdpTestResult): String {
        val jitter = result.jitterMs?.let { String.format(Locale.getDefault(), "%.2f ms", it) } ?: "資料不足"
        return String.format(
            Locale.getDefault(),
            "%s結果\n實際接收速率 %.2f Mbps\n丟包率 %.2f%%（收到 %d／送出 %d）\n抖動 %s",
            direction, result.mbps, result.lossPercent, result.received, result.sent, jitter
        )
    }

    private fun <T> withNetwork(manager: ConnectivityManager, cellular: Boolean, run: (Network) -> T): T {
        if (!cellular) return run(manager.activeNetwork ?: throw IOException("目前沒有可用網路"))
        val available = ArrayBlockingQueue<Network>(1)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                available.offer(network)
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        manager.requestNetwork(request, callback)
        try {
            val network = available.poll(8, TimeUnit.SECONDS)
                ?: throw IOException("找不到行動網路，請確認 SIM 與行動數據已啟用")
            return run(network)
        } finally {
            manager.unregisterNetworkCallback(callback)
        }
    }
}
