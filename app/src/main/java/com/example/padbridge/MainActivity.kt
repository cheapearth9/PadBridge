package com.example.padbridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

@SuppressLint("MissingPermission")
class MainActivity : Activity(), HidBridge.Listener {

    private var bridge: HidBridge? = null
    private val pad = GamepadState()
    private var devices: List<BluetoothDevice> = emptyList()

    private lateinit var status: TextView
    private lateinit var profileText: TextView
    private lateinit var controllers: TextView
    private lateinit var live: TextView
    private lateinit var spinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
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
        if (bridge != null) {
            refreshDevices()
            refreshControllers()
            applySettings()
        }
    }

    private fun applySettings() {
        pad.deadzone = Settings.deadzone(this) / 100f
        val wanted = Settings.profile(this)
        profileText.text = "Profile: ${wanted.label}"
        if (bridge?.profile != wanted) bridge?.setProfile(wanted)
    }

    override fun onDestroy() {
        bridge?.stop()
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun buildUi(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
        }
        fun text(s: String) = TextView(this).apply { text = s; textSize = 15f; setPadding(0, 12, 0, 12) }
        fun button(s: String, f: () -> Unit) = Button(this).apply { text = s; setOnClickListener { f() } }

        col.addView(TextView(this).apply { text = "Pad Bridge"; textSize = 26f })
        status = text("Starting...")
        profileText = text("")
        controllers = text("")
        live = text("")
        spinner = Spinner(this)

        col.addView(status)
        col.addView(profileText)
        col.addView(button("Settings (controller profile)") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.addView(text("1. Make this phone visible, then pair it from the iPhone/iPad Bluetooth settings:"))
        col.addView(button("Make discoverable") {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(
                BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        })
        col.addView(text("2. Pick the iDevice here and connect:"))
        col.addView(spinner)
        col.addView(button("Refresh paired devices") { refreshDevices() })
        col.addView(button("Connect") {
            devices.getOrNull(spinner.selectedItemPosition)?.let { bridge?.connect(it) }
        })
        col.addView(button("Disconnect") { bridge?.disconnect() })
        col.addView(text("Controllers seen by Android:"))
        col.addView(controllers)
        col.addView(live)
        return ScrollView(this).apply { addView(col) }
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
            "None. Plug in (USB/OTG) or pair a controller, then press a button."
        else names.joinToString("\n")
    }

    // ---------- Bridge callbacks (may arrive on a worker thread) ----------

    override fun onStatus(msg: String) { runOnUiThread { status.text = msg } }

    override fun onHostChanged(host: BluetoothDevice?) {
        runOnUiThread {
            status.text = if (host != null) "Connected to ${host.name}" else "Not connected"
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
        live.text = pad.summary()
    }
}
