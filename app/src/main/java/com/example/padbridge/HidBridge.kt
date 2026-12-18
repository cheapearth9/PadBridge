package com.example.padbridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import java.util.concurrent.Executors

/** Makes this phone show up as a Bluetooth HID gamepad/keyboard to the iPhone/iPad. */
@SuppressLint("MissingPermission")
class HidBridge(private val ctx: Context, private val cb: Listener) {

    interface Listener {
        fun onStatus(msg: String)
        fun onHostChanged(host: BluetoothDevice?)
    }

    private val adapter: BluetoothAdapter? =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val exec = Executors.newSingleThreadExecutor()
    private var hid: BluetoothHidDevice? = null
    private var last: ByteArray? = null

    @Volatile var profile: HidProfile = Settings.profile(ctx)
        private set
    @Volatile private var registered = false
    @Volatile private var registering = false
    /** The profile whose descriptor Android is advertising right now, or null while (un)registered. */
    @Volatile var active: HidProfile? = null
        private set
    @Volatile private var okCount = 0
    @Volatile private var failCount = 0
    @Volatile private var protocolMode = 1 // 0 = boot, 1 = report
    @Volatile private var pending: HidProfile? = null

    @Volatile var host: BluetoothDevice? = null
        private set

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@HidBridge.registered = registered
            registering = false
            active = if (registered) profile else null
            if (registered) {
                val next = pending
                if (next != null && next != profile) { hid?.unregisterApp(); return }
                pending = null
            }
            if (!registered) {
                val next = pending
                if (next != null) {
                    pending = null
                    profile = next
                    register()
                    return
                }
                cb.onStatus("HID unregistered.")
            } else {
                cb.onStatus("Ready as: ${profile.label}. Pair/connect from the iDevice.")
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> { host = device; last = null }
                BluetoothProfile.STATE_DISCONNECTED -> if (device == host) host = null
            }
            cb.onHostChanged(host)
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (id.toInt() == profile.reportId || id.toInt() == 0)
                hid?.replyReport(device, type, id, profile.neutralReport())
            else
                hid?.reportError(device, 2.toByte()) // 2 = HID invalid report ID
        }

        override fun onSetProtocol(device: BluetoothDevice, p: Byte) {
            protocolMode = p.toInt()
            cb.onStatus("Host selected " + (if (p.toInt() == 0) "boot" else "report") + " protocol")
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
        }
    }

    private fun register() {
        val h = hid ?: return
        if (registered || registering) return
        registering = true
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Pad Bridge", profile.label, "PadBridge",
            if (profile == HidProfile.KEYBOARD) BluetoothHidDevice.SUBCLASS1_KEYBOARD
            else BluetoothHidDevice.SUBCLASS2_GAMEPAD,
            profile.descriptor
        )
        if (!h.registerApp(sdp, null, null, exec, callback)) {
            registering = false
            cb.onStatus("registerApp failed (another app may hold the HID profile)")
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            register()
        }

        override fun onServiceDisconnected(profile: Int) { hid = null; host = null; registered = false; registering = false; active = null }
    }

    fun start() {
        val a = adapter ?: return cb.onStatus("No Bluetooth adapter")
        if (!a.isEnabled) cb.onStatus("Turn Bluetooth on first")
        if (!a.getProfileProxy(ctx, proxyListener, BluetoothProfile.HID_DEVICE))
            cb.onStatus("This phone does not expose the Bluetooth HID Device profile")
    }

    fun stop() {
        hid?.let {
            runCatching { it.unregisterApp() }
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
        }
        hid = null
        host = null
        registered = false
    }

    /** Switches the advertised descriptor: unregister, then register again with the new profile. */
    fun setProfile(p: HidProfile) {
        if (p == profile && (registered || registering)) return
        val h = hid ?: run { profile = p; return }
        host?.let { h.disconnect(it) }
        if (registered) {
            pending = p
            h.unregisterApp()
        } else if (registering) {
            pending = p
        } else {
            profile = p
            register()
        }
    }

    fun connect(device: BluetoothDevice) {
        val ok = hid?.connect(device) ?: false
        cb.onStatus(if (ok) "Connecting to ${device.name}..." else "connect() refused")
    }

    fun disconnect() {
        host?.let { hid?.disconnect(it) }
    }

    private fun sendRaw(data: ByteArray): Boolean {
        val h = hid ?: return false
        val d = host ?: return false
        val id = if (protocolMode == 0 && profile == HidProfile.KEYBOARD) 0 else profile.reportId
        val ok = h.sendReport(d, id, data)
        if (ok) okCount++ else failCount++
        return ok
    }

    /** Sends only when the report changed. */
    fun send(state: GamepadState) {
        if (hid == null || host == null) return
        val data = profile.build(state)
        if (last?.contentEquals(data) == true) return
        if (sendRaw(data)) last = data
    }

    fun stats(): String = "reports ok=$okCount failed=$failCount protocol=" +
        (if (protocolMode == 0) "boot" else "report")

    /** Types "hello" on the iDevice without needing a controller. Keyboard profile only. */
    fun typeTest() {
        if (profile != HidProfile.KEYBOARD) { cb.onStatus("Switch to the Keyboard profile first"); return }
        if (host == null) { cb.onStatus("Connect to the iPhone/iPad first"); return }
        Thread {
            for (k in intArrayOf(0x0B, 0x08, 0x0F, 0x0F, 0x12)) { // h e l l o
                sendRaw(ByteArray(8).also { it[2] = k.toByte() })
                Thread.sleep(60)
                sendRaw(ByteArray(8))
                Thread.sleep(60)
            }
            last = null
            cb.onStatus("Test typed. " + stats())
        }.start()
    }

    fun bondedDevices(): List<BluetoothDevice> =
        adapter?.bondedDevices?.sortedBy { it.name ?: it.address } ?: emptyList()
}
