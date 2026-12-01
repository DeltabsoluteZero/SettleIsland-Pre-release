package com.settle.island

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import kotlin.math.roundToInt

object DeviceTelemetry {
    data class AudioRoute(
        val name: String,
        val kind: String,
        val volumePct: Int,
        val codec: String = "",
        val btBatteryPct: Int = -1
    )

    @Volatile
    private var a2dpProxy: BluetoothProfile? = null
    @Volatile
    private var proxyRequested = false

    @SuppressLint("MissingPermission")
    private fun queryA2dpCodec(c: Context): String {
        if (Build.VERSION.SDK_INT < 29) return ""
        try {
            val bm = c.getSystemService(BluetoothManager::class.java) ?: return ""
            val adapter: BluetoothAdapter = bm.adapter ?: return ""
            if (!adapter.isEnabled) return ""
            if (Build.VERSION.SDK_INT >= 31 &&
                c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                return ""
            }
            val proxy = a2dpProxy
            if (proxy == null) {
                if (!proxyRequested) {
                    proxyRequested = true
                    adapter.getProfileProxy(c.applicationContext, object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(profile: Int, p: BluetoothProfile?) {
                            if (profile == BluetoothProfile.A2DP) a2dpProxy = p
                        }
                        override fun onServiceDisconnected(profile: Int) {
                            if (profile == BluetoothProfile.A2DP) {
                                a2dpProxy = null
                                proxyRequested = false
                            }
                        }
                    }, BluetoothProfile.A2DP)
                }
                return ""
            }
            val getCodecStatus = proxy.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java)
            val status = getCodecStatus.invoke(proxy, null) ?: return ""
            val codecConfig = status.javaClass.getMethod("getCodecConfig").invoke(status) ?: return ""
            val codecType = (codecConfig.javaClass.getMethod("getCodecType").invoke(codecConfig) as? Int) ?: -1
            return when (codecType) {
                0 -> "SBC"
                1 -> "AAC"
                2 -> "aptX"
                3 -> "aptX HD"
                4 -> "LDAC"
                5 -> "LC3"
                6 -> "Opus"
                else -> ""
            }
        } catch (_: Throwable) {
            return ""
        }
    }

    private fun queryBtBatteryLevel(dev: BluetoothDevice): Int {
        return try {
            val lvl = (dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as? Int) ?: -1
            if (lvl in 0..100) lvl else -1
        } catch (_: Throwable) {
            -1
        }
    }

    @SuppressLint("MissingPermission")
    fun currentRoute(c: Context): AudioRoute {
        val am = c.getSystemService(AudioManager::class.java)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volPct = ((cur * 100f) / max).roundToInt().coerceIn(0, 100)

        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_HEARING_AID
        }
        if (btDev != null) {
            var devName = btDev.productName?.toString()?.trim().orEmpty()
            var btBat = -1
            try {
                val canBt = Build.VERSION.SDK_INT < 31 ||
                    c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                if (canBt) {
                    val bm = c.getSystemService(BluetoothManager::class.java)
                    val bonded = bm?.adapter?.bondedDevices
                    val connected = bonded?.firstOrNull { d ->
                        try {
                            (d.javaClass.getMethod("isConnected").invoke(d) as? Boolean) == true
                        } catch (_: Throwable) {
                            false
                        }
                    }
                    if (connected != null) {
                        if (devName.isEmpty() || devName.equals(Build.MODEL, ignoreCase = true)) {
                            if (!connected.name.isNullOrBlank()) devName = connected.name
                        }
                        btBat = queryBtBatteryLevel(connected)
                    }
                }
            } catch (_: Throwable) {}
            val codec = queryA2dpCodec(c)
            return AudioRoute(devName.ifEmpty { "Bluetooth" }, "bt", volPct, codec, btBat)
        }

        val usbDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (usbDev != null) {
            val n = usbDev.productName?.toString()?.trim().orEmpty()
            return AudioRoute(n.ifEmpty { "USB Audio" }, "usb", volPct)
        }

        val wiredDev = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }
        if (wiredDev != null) {
            return AudioRoute("Headphones", "wired", volPct)
        }

        return AudioRoute("Speaker", "speaker", volPct)
    }

    fun batteryInfo(c: Context): Pair<Int, Boolean> {
        val intent = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }
}
