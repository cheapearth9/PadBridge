package com.example.padbridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView

@SuppressLint("MissingPermission")
class MainActivity : Activity(), HidBridge.Listener {

    private var bridge: HidBridge? = null
    private val pad = GamepadState()
    private var devices: List<BluetoothDevice> = emptyList()

    private lateinit var dot: View
    private lateinit var status: TextView
    private lateinit var profileText: TextView
    private lateinit var controllers: TextView
    private lateinit var live: TextView
    private lateinit var spinner: Spinner
    private lateinit var padView: PadView
    private lateinit var netText: TextView
    private lateinit var netBtn: Button
    private var net: NetHost? = null

    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) { runOnUiThread { refreshControllers() } }
        override fun onInputDeviceRemoved(id: Int) { runOnUiThread { refreshControllers() } }
        override fun onInputDeviceChanged(id: Int) { runOnUiThread { refreshControllers() } }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON && bridge != null) {
                bridge?.stop()
                bridge = HidBridge(this@MainActivity, this@MainActivity).also { it.start() }
                setDot(Ui.MUTED)
                status.text = "Bluetooth restarted"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        styleWindow()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
        (getSystemService(Context.INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputListener, null)
        setDot(Ui.MUTED)
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        } else {
            init()
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) init()
        else status.text = "Bluetooth permission is required."
    }

    private fun init() {
        bridge = HidBridge(this, this).also { it.start() }
        refreshDevices()
        refreshControllers()
        applySettings()
    }

    override fun onResume() {
        super.onResume()
        applySettings()
        if (bridge != null) {
            refreshDevices()
            refreshControllers()
        }
    }

    private fun applySettings() {
        pad.deadzone = Settings.deadzone(this) / 100f
        pad.remap = Settings.remap(this)
        val wanted = Settings.profile(this)
        if (bridge != null && bridge?.profile != wanted) bridge?.setProfile(wanted)
        refreshProfileText()
    }

    private fun refreshProfileText() {
        val wanted = Settings.profile(this)
        val a = bridge?.active
        profileText.text = if (a == wanted) "Profile: ${wanted.label} (active)"
        else "Profile: ${wanted.label} (NOT active yet, advertising: ${a?.label ?: "nothing"})"
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(btReceiver) }
        runCatching { (getSystemService(Context.INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputListener) }
        net?.stop()
        bridge?.stop()
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun setDot(color: Int) {
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }

    private fun buildUi() = screen(page().also { col ->
        col.put(tv("Pad Bridge", 30f, bold = true))
        col.put(tv("Any controller to your iPhone or iPad", 14f, Ui.MUTED), top = 2)

        // status
        val sc = card()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dot = View(this)
        row.put(dot, width = dp(12), height = dp(12))
        status = tv("Starting...", 17f, bold = true)
        row.put(status, left = 12, weight = 1f)
        sc.put(row)
        profileText = tv("", 13f, Ui.MUTED)
        sc.put(profileText, top = 6)
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        links.put(button("Button mapping", false) {
            startActivity(Intent(this, RemapActivity::class.java))
        }, weight = 1f)
        links.put(button("Settings", false) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }, left = 8, weight = 1f)
        sc.put(links, top = 14)
        col.put(sc, top = 20)

        // connect
        val cc = card()
        cc.put(tv("Connect", 18f, bold = true))
        cc.put(tv("1. Make this phone visible, then pair it from the iPhone/iPad Bluetooth settings.", 13f, Ui.MUTED), top = 6)
        cc.put(button("Make discoverable", false) {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(
                BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        }, top = 10)
        cc.put(tv("2. Pick the iDevice and connect.", 13f, Ui.MUTED), top = 14)
        spinner = Spinner(this).apply {
            background = rounded(Ui.CARD2, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        cc.put(spinner, top = 8)
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.put(button("Connect") {
            devices.getOrNull(spinner.selectedItemPosition)?.let { bridge?.connect(it) }
        }, weight = 1f)
        btns.put(button("Disconnect", false) { bridge?.disconnect() }, left = 8, weight = 1f)
        cc.put(btns, top = 10)
        cc.put(button("Refresh paired devices", false) { refreshDevices() }, top = 8)
        cc.put(button("Test: type \"hello\" on iPhone", false) { bridge?.typeTest() }, top = 8)
        col.put(cc, top = 14)

        // wi-fi host
        val nc = card()
        nc.put(tv("Wi-Fi host (iOS client)", 18f, bold = true))
        nc.put(tv("Streams the controller to the Pad Bridge iOS app over Wi-Fi or a hotspot. No Bluetooth pairing needed.", 13f, Ui.MUTED), top = 6)
        netText = tv("Not running", 14f)
        nc.put(netText, top = 10)
        netBtn = button("Start Wi-Fi host") { toggleNet() }
        nc.put(netBtn, top = 10)
        col.put(nc, top = 14)

        // controller
        val pc = card()
        pc.put(tv("Controller", 18f, bold = true))
        padView = PadView(this).also { it.state = pad }
        pc.put(tv("Keep this screen open: controller input only goes to the iPhone while Pad Bridge is in front.", 12f, Ui.MUTED), top = 6)
        pc.put(padView, top = 8)
        controllers = tv("", 13f, Ui.MUTED)
        pc.put(controllers, top = 8)
        live = tv("", 11f, Ui.MUTED).apply { typeface = Typeface.MONOSPACE }
        pc.put(live, top = 6)
        col.put(pc, top = 14)
    })

    private fun toggleNet() {
        val running = net
        if (running != null) {
            running.stop()
            net = null
            netText.text = "Not running"
            netBtn.text = "Start Wi-Fi host"
            return
        }
        val h = NetHost(this, Settings.hostPin(this)) { msg -> runOnUiThread { netText.text = msg } }
        val err = h.start()
        if (err != null) { netText.text = err; return }
        net = h
        netBtn.text = "Stop Wi-Fi host"
    }

    private fun refreshDevices() {
        devices = bridge?.bondedDevices() ?: emptyList()
        spinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            devices.map { "${it.name ?: "?"}  (${it.address})" }
        )
    }

    private fun refreshControllers() {
        val names = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .filter { d ->
                d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                    d.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
            }.map { it.name }
        controllers.text = if (names.isEmpty())
            "No controller found. Plug one in (USB/OTG) or pair one, then press a button."
        else "Detected: " + names.joinToString(", ")
    }

    // ---------- Bridge callbacks (may arrive on a worker thread) ----------

    override fun onStatus(msg: String) { runOnUiThread { status.text = msg; refreshProfileText() } }

    override fun onHostChanged(host: BluetoothDevice?) {
        runOnUiThread {
            status.text = if (host != null) "Connected to ${host.name}" else "Not connected"
            setDot(if (host != null) Ui.GOOD else Ui.MUTED)
            refreshProfileText()
        }
    }

    // ---------- Controller input ----------

    private fun isPad(source: Int) =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (isPad(e.source) && pad.onKey(e)) { push(); return true }
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK &&
            e.action == MotionEvent.ACTION_MOVE
        ) {
            pad.onMotion(e); push(); return true
        }
        return super.dispatchGenericMotionEvent(e)
    }

    private fun push() {
        bridge?.send(pad)
        net?.publish(pad)
        padView.invalidate()
        live.text = pad.summary() + "\n" + (bridge?.stats() ?: "")
    }
}
