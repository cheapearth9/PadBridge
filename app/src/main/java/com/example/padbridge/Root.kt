package com.example.padbridge

/**
 * Root helpers: change the Bluetooth Device ID (vendor/product) this phone reports, so iOS may accept it
 * as a known game controller. Uses Magisk's resetprop; the stack reads the values when Bluetooth starts.
 */
object Root {
    class Id(val label: String, val vid: Int, val pid: Int, val hint: String)

    val IDS = listOf(
        Id("Xbox One S controller", 0x045E, 0x02FD, "Pair with the Xbox profile"),
        Id("DualShock 4 (v2)", 0x054C, 0x09CC, "Pair with the DualShock 4 profile"),
        Id("Stadia controller", 0x18D1, 0x9400, "Try with the Generic gamepad profile"),
        Id("Switch Pro controller", 0x057E, 0x2009, "Experimental"),
    )

    private const val MODULE = "/data/adb/modules/padbridge_did"
    private const val P_VID = "bluetooth.device_id.vendor_id"
    private const val P_SRC = "bluetooth.device_id.vendor_id_source"
    private const val P_PID = "bluetooth.device_id.product_id"

    fun sh(cmd: String): String = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        val code = p.waitFor()
        if (code == 0) out else "exit $code: $out"
    } catch (e: Exception) {
        "su failed: ${e.message}"
    }

    fun available(): Boolean = sh("id").contains("uid=0")

    private fun set(name: String, value: Int) = "(resetprop $name $value || setprop $name $value)"
    private val restartBt = "svc bluetooth disable; sleep 3; svc bluetooth enable"

    fun apply(id: Id): String {
        val r = sh(
            "${set(P_VID, id.vid)} && ${set(P_SRC, 2)} && ${set(P_PID, id.pid)}; " +
                "echo vendor=$(getprop $P_VID) source=$(getprop $P_SRC) product=$(getprop $P_PID); $restartBt; echo bluetooth restarted"
        )
        return r
    }

    fun reset(): String = sh(
        "resetprop --delete $P_VID; resetprop --delete $P_SRC; resetprop --delete $P_PID; " +
            "$restartBt; echo reset, bluetooth restarted"
    )

    /** Writes a tiny Magisk module so the ID survives reboots. Takes effect after a reboot. */
    fun makePermanent(id: Id): String = sh(
        "mkdir -p $MODULE && rm -f $MODULE/remove && " +
            "echo 'id=padbridge_did' > $MODULE/module.prop && " +
            "echo 'name=Pad Bridge Bluetooth ID' >> $MODULE/module.prop && " +
            "echo 'version=1' >> $MODULE/module.prop && echo 'versionCode=1' >> $MODULE/module.prop && " +
            "echo 'author=padbridge' >> $MODULE/module.prop && " +
            "echo 'description=Sets the Bluetooth device ID this phone reports' >> $MODULE/module.prop && " +
            "echo '$P_VID=${id.vid}' > $MODULE/system.prop && " +
            "echo '$P_SRC=2' >> $MODULE/system.prop && echo '$P_PID=${id.pid}' >> $MODULE/system.prop && " +
            "echo 'module written, reboot to apply'"
    )

    fun removePermanent(): String = sh(
        "if [ -d $MODULE ]; then touch $MODULE/remove; echo 'will be removed on next reboot'; " +
            "else echo 'no module installed'; fi"
    )
}
