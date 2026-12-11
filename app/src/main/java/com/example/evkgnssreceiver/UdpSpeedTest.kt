package com.example.evkgnssreceiver

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.BitSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs

private const val PACKET_BYTES = 1200
private const val COOKIE_BYTES = 16
private const val NS_PER_SECOND = 1_000_000_000L

internal data class UdpTestResult(val received: Int, val sent: Int, val seconds: Int, val jitterMs: Double?) {
    val mbps: Double get() = received * PACKET_BYTES * 8.0 / (seconds * 1_000_000.0)
    val lossPercent: Double get() = (sent - received) * 100.0 / sent
}

internal class UdpTestStats {
    private val seen = BitSet()
    private var lastTransitNs: Long? = null
    private var jitterNs = 0.0

    fun receive(sequence: Int, sentAtNs: Long, arrivalNs: Long) {
        if (seen[sequence]) return
        seen.set(sequence)
        val transitNs = arrivalNs - sentAtNs
        lastTransitNs?.let { jitterNs += (abs(transitNs - it) - jitterNs) / 16.0 }
        lastTransitNs = transitNs
    }

    fun result(sent: Int, seconds: Int): UdpTestResult {
        require(sent > 0 && seen.length() <= sent)
        val received = seen.cardinality()
        return UdpTestResult(received, sent, seconds, (jitterNs / 1_000_000).takeIf { received > 1 })
    }
}

internal class UdpSpeedTest : Closeable {
    val tcp = Socket()
    val udp = DatagramSocket(null)

    override fun close() {
        udp.close()
        tcp.close()
    }

    fun run(peer: InetSocketAddress, key: String, upload: Boolean, kbps: Int, seconds: Int): UdpTestResult {
        require(kbps in 100..50_000 && seconds in 1..60 && key.matches(Regex("[0-9a-f]{32}")))
        val packetLimit = kbps * 1000L * seconds / (PACKET_BYTES * 8)
        tcp.connect(peer, 5_000)
        tcp.soTimeout = 6_000
        udp.connect(peer)
        udp.receiveBufferSize = 512 * 1024
        val input = BufferedInputStream(tcp.getInputStream())
        val direction = if (upload) "U" else "D"
        sendLine("EVK1 $key $direction $kbps $seconds")
        val response = readLine(input)
        if (response == "ERROR AUTH") throw IOException("配對失敗，請確認 PC 顯示的配對碼")
        val cookie = parseCookie(response.removePrefix("COOKIE "))
        val challenge = register(cookie)
        sendLine("READY ${challenge.joinToString("") { "%02x".format(it.toInt() and 0xff) }}")
        if (readLine(input) != "GO") throw IOException("測試伺服器無法啟動 UDP 測試")

        return if (upload) {
            val sent = sendPackets(cookie, kbps, seconds, packetLimit.toInt())
            if (sent == 0) throw IOException("沒有送出測試封包")
            sendLine("SENT $sent")
            val result = readLine(input).split(' ')
            val received = result.getOrNull(1)?.toIntOrNull()
            val jitter = result.getOrNull(2)?.toLongOrNull()
            if (result.size != 3 || result[0] != "RESULT" || received == null ||
                received !in 0..sent || jitter == null || (if (received < 2) jitter != -1L else jitter < 0)
            ) throw IOException("伺服器回傳的測試結果無效")
            UdpTestResult(received, sent, seconds, jitter.takeIf { it >= 0 }?.div(1_000_000.0))
        } else {
            val stats = receivePackets(cookie, seconds, packetLimit.toInt())
            val result = readLine(input)
            val sent = result.removePrefix("SENT ").toIntOrNull()
            if (!result.startsWith("SENT ") || sent == null || sent !in 1..packetLimit.toInt()) {
                throw IOException("伺服器回傳的封包數無效")
            }
            stats.result(sent, seconds)
        }
    }

    private fun register(cookie: ByteArray): ByteArray {
        val request = DatagramPacket(cookie, cookie.size)
        val response = DatagramPacket(ByteArray(COOKIE_BYTES + 1), COOKIE_BYTES + 1)
        udp.soTimeout = 500
        repeat(8) {
            udp.send(request)
            try {
                response.length = response.data.size
                udp.receive(response)
                if (response.length == COOKIE_BYTES) return response.data.copyOf(COOKIE_BYTES)
            } catch (_: SocketTimeoutException) {
                // Retry if the registration datagram or its reply was lost.
            }
        }
        throw IOException("UDP 連線逾時，請檢查伺服器與防火牆的 UDP 連接埠")
    }

    private fun sendPackets(cookie: ByteArray, kbps: Int, seconds: Int, limit: Int): Int {
        val data = ByteArray(PACKET_BYTES)
        val header = ByteBuffer.wrap(data)
        header.put(cookie)
        val packet = DatagramPacket(data, data.size)
        val bitsPerSecond = kbps * 1000L
        val spacing = (PACKET_BYTES * 8 * NS_PER_SECOND + bitsPerSecond - 1) / bitsPerSecond
        val maxCatchUpNs = TimeUnit.MILLISECONDS.toNanos(20)
        val start = System.nanoTime()
        val end = start + seconds * NS_PER_SECOND
        var nextSend = start
        var sent = 0
        while (!udp.isClosed && !Thread.currentThread().isInterrupted && sent < limit && nextSend < end) {
            val now = System.nanoTime()
            if (now >= end) break
            if (now < nextSend) {
                LockSupport.parkNanos(nextSend - now)
                continue
            }
            header.putInt(COOKIE_BYTES, sent).putLong(COOKIE_BYTES + Int.SIZE_BYTES, now - start)
            udp.send(packet)
            sent++
            // Preserve the requested average through timer delays without repaying long stalls.
            nextSend = maxOf(nextSend + spacing, now - maxCatchUpNs)
        }
        return sent
    }

    private fun receivePackets(cookie: ByteArray, seconds: Int, limit: Int): UdpTestStats {
        val data = ByteArray(PACKET_BYTES + 1)
        val header = ByteBuffer.wrap(data)
        val packet = DatagramPacket(data, data.size)
        val stats = UdpTestStats()
        val deadline = System.nanoTime() + seconds * NS_PER_SECOND + TimeUnit.MILLISECONDS.toNanos(1_000)
        udp.soTimeout = 100
        while (System.nanoTime() < deadline) {
            packet.length = data.size
            try {
                udp.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            }
            val arrival = System.nanoTime()
            if (packet.length != PACKET_BYTES || !cookie.indices.all { data[it] == cookie[it] }) continue
            val sequence = header.getInt(COOKIE_BYTES)
            val sentAt = header.getLong(COOKIE_BYTES + Int.SIZE_BYTES)
            if (sequence in 0 until limit && sentAt in 0L until seconds * NS_PER_SECOND) {
                stats.receive(sequence, sentAt, arrival)
            }
        }
        return stats
    }

    private fun parseCookie(hex: String): ByteArray {
        if (!hex.matches(Regex("[0-9a-f]{32}"))) throw IOException("測試伺服器的交握回應無效")
        return hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    private fun sendLine(line: String) {
        tcp.getOutputStream().write("$line\n".toByteArray(Charsets.US_ASCII))
    }

    private fun readLine(input: BufferedInputStream): String {
        val line = StringBuilder()
        repeat(255) {
            val code = input.read()
            if (code == '\n'.code) return line.toString()
            if (code !in 32..126) throw IOException("測試伺服器中斷或回應無效")
            line.append(code.toChar())
        }
        throw IOException("測試伺服器回應過長")
    }
}
