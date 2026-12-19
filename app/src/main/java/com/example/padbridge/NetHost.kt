package com.example.padbridge

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Streams controller state to the Pad Bridge iOS client over UDP. See PROTOCOL.md. */
class NetHost(private val ctx: Context, private val pin: Int, private val cb: (String) -> Unit) {

    companion object {
        const val PORT = 47800
        const val T_HELLO = 1
        const val T_STATE = 2
        const val T_BYE = 3
        private val MAGIC = byteArrayOf(0x50, 0x42, 0x43, 0x31) // "PBC1"
    }

    private var socket: DatagramSocket? = null
    private var exec: ScheduledExecutorService? = null
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    @Volatile private var running = false
    @Volatile private var client: InetSocketAddress? = null
    @Volatile private var lastSeen = 0L
    private var seq = 0
    private var last: ByteArray? = null

    /** Returns an error message, or null when the host is running. */
    fun start(): String? {
        return try {
            val s = DatagramSocket(PORT)
            socket = s
            running = true
            val ex = Executors.newSingleThreadScheduledExecutor()
            exec = ex
            Thread { receiveLoop(s) }.apply { isDaemon = true }.start()
            ex.scheduleWithFixedDelay({ tick() }, 500, 500, TimeUnit.MILLISECONDS)
            registerNsd()
            cb(statusText())
            null
        } catch (e: Exception) {
            running = false
            "Could not start host: ${e.message}"
        }
    }

    fun stop() {
        running = false
        client = null
        runCatching { socket?.close() }
        runCatching { nsdListener?.let { nsd?.unregisterService(it) } }
        exec?.shutdownNow()
        socket = null
    }

    fun statusText(): String {
        val ip = localIp() ?: "no Wi-Fi address"
        val c = client
        return "Host: $ip:$PORT\nPIN: $pin\n" +
            (if (c != null) "iOS client connected: ${c.address.hostAddress}" else "Waiting for the iOS client...")
    }

    private fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }

    private fun magicOk(b: ByteArray) = b[0] == MAGIC[0] && b[1] == MAGIC[1] && b[2] == MAGIC[2] && b[3] == MAGIC[3]

    private fun receiveLoop(s: DatagramSocket) {
        val buf = ByteArray(64)
        while (running && !s.isClosed) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                if (p.length < 5 || !magicOk(buf)) continue
                val from = InetSocketAddress(p.address, p.port)
                when (buf[4].toInt()) {
                    T_HELLO -> if (p.length >= 7) {
                        val got = (buf[5].toInt() and 0xFF) or ((buf[6].toInt() and 0xFF) shl 8)
                        if (got == pin) {
                            val isNew = client != from
                            client = from
                            lastSeen = System.currentTimeMillis()
                            if (isNew) {
                                cb(statusText())
                                exec?.execute { sendState(build(GamepadState())) }
                            }
                        }
                    }
                    T_BYE -> if (from == client) {
                        client = null
                        cb(statusText())
                    }
                }
            } catch (e: Exception) {
                if (!running || s.isClosed) break
            }
        }
    }

    private fun put16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun build(s: GamepadState): ByteArray {
        val b = ByteArray(20)
        MAGIC.copyInto(b)
        b[4] = T_STATE.toByte()
        put16(b, 7, s.buttons)
        b[9] = s.hat.toByte()
        put16(b, 10, (s.lx * 32767f).roundToInt())
        put16(b, 12, (s.ly * 32767f).roundToInt())
        put16(b, 14, (s.rx * 32767f).roundToInt())
        put16(b, 16, (s.ry * 32767f).roundToInt())
        b[18] = (s.ltValue * 255f).roundToInt().coerceIn(0, 255).toByte()
        b[19] = (s.rtValue * 255f).roundToInt().coerceIn(0, 255).toByte()
        return b
    }

    /** Call from the UI thread on every controller change. */
    fun publish(s: GamepadState) {
        if (!running || client == null) return
        val b = build(s)
        exec?.execute { sendState(b) }
    }

    private fun sendState(b: ByteArray) {
        seq = (seq + 1) and 0xFFFF
        put16(b, 5, seq)
        last = b
        send(b)
    }

    private fun send(b: ByteArray) {
        val c = client ?: return
        try {
            socket?.send(DatagramPacket(b, b.size, c))
        } catch (_: Exception) {
        }
    }

    /** Keepalive and client timeout. */
    private fun tick() {
        if (client != null && System.currentTimeMillis() - lastSeen > 4000) {
            client = null
            cb(statusText())
            return
        }
        val l = last?.copyOf() ?: return
        seq = (seq + 1) and 0xFFFF
        put16(l, 5, seq)
        send(l)
    }

    private fun registerNsd() {
        try {
            val m = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            val info = NsdServiceInfo().apply {
                serviceName = "PadBridge " + Build.MODEL
                serviceType = "_padbridge._udp."
                port = PORT
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) {}
                override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) {}
                override fun onServiceRegistered(s: NsdServiceInfo) {}
                override fun onServiceUnregistered(s: NsdServiceInfo) {}
            }
            m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = m
            nsdListener = l
        } catch (_: Exception) {
        }
    }
}
