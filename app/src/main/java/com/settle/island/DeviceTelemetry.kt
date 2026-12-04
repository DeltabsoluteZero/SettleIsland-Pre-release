package com.settle.island

import android.Manifest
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

/** Reads active audio output device, Bluetooth codec, L/R earbud battery, volume, and phone battery. */
object DeviceTelemetry {
    data class AudioRoute(
        val name: String,
        val kind: String,        // "bt", "wired", "usb", "speaker"
        val volumePct: Int,
        val codec: String = "",  // e.g. "LDAC", "aptX HD", "AAC", "SBC"
        val btBatteryPct: Int = -1,
        val leftBatPct: Int = -1,
        val rightBatPct: Int = -1,
        val caseBatPct: Int = -1
    )

    fun currentRoute(c: Context): AudioRoute {
        val am = c.getSystemService(AudioManager::class.java)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val pct = ((cur * 100f) / max).toInt().coerceIn(0, 100)

        val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = devs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_HEARING_AID
        }
        val wired = devs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }
        val usb = devs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }

        val canReadBt = Build.VERSION.SDK_INT < 31 ||
            c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        return when {
            bt != null -> {
                val (codec, bat, lBat, rBat, cBat) = if (canReadBt) readBtExtras(c) else BtExtras("", -1, -1, -1, -1)
                AudioRoute(
                    name = bt.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth",
                    kind = "bt",
                    volumePct = pct,
                    codec = codec,
                    btBatteryPct = bat,
                    leftBatPct = lBat,
                    rightBatPct = rBat,
                    caseBatPct = cBat
                )
            }
            wired != null -> AudioRoute(
                name = wired.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Headphones",
                kind = "wired",
                volumePct = pct
            )
            usb != null -> AudioRoute(
                name = usb.productName?.toString()?.takeIf { it.isNotBlank() } ?: "USB Audio",
                kind = "usb",
                volumePct = pct
            )
            else -> AudioRoute(name = "Phone Speaker", kind = "speaker", volumePct = pct)
        }
    }

    private data class BtExtras(
        val codec: String,
        val mainBat: Int,
        val leftBat: Int,
        val rightBat: Int,
        val caseBat: Int
    )

    @Suppress("MissingPermission")
    private fun readBtExtras(c: Context): BtExtras {
        return try {
            val bm = c.getSystemService(BluetoothManager::class.java)
            val adapter: BluetoothAdapter = bm?.adapter ?: return BtExtras("", -1, -1, -1, -1)
            val connectedDevices: List<BluetoothDevice> = try {
                bm.getConnectedDevices(BluetoothProfile.A2DP)
                    .ifEmpty { bm.getConnectedDevices(BluetoothProfile.HEADSET) }
                    .ifEmpty { adapter.bondedDevices?.filter { isDeviceConnected(it) } ?: emptyList() }
            } catch (_: Throwable) {
                adapter.bondedDevices?.filter { isDeviceConnected(it) } ?: emptyList()
            }

            val dev = connectedDevices.firstOrNull() ?: return BtExtras("", -1, -1, -1, -1)

            // Standard single battery level
            val mainBat = try {
                val raw = dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as? Int ?: -1
                if (raw in 0..100) raw else -1
            } catch (_: Throwable) { -1 }

            // Untethered TWS Left / Right / Case battery via BluetoothDevice.getMetadata(int)
            var leftBat = -1
            var rightBat = -1
            var caseBat = -1
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    val getMeta = dev.javaClass.getMethod("getMetadata", Int::class.javaPrimitiveType)
                    fun readMetaInt(key: Int): Int {
                        val bytes = getMeta.invoke(dev, key) as? ByteArray ?: return -1
                        val str = String(bytes, Charsets.UTF_8).trim().removeSuffix("%")
                        return str.toIntOrNull()?.takeIf { it in 0..100 } ?: -1
                    }
                    // Android BluetoothDevice constants: 10 = LEFT, 11 = RIGHT, 12 = CASE
                    leftBat = readMetaInt(10)
                    rightBat = readMetaInt(11)
                    caseBat = readMetaInt(12)
                } catch (_: Throwable) {}
            }

            val codecName = readA2dpCodec(c, adapter, dev)
            BtExtras(codecName, mainBat, leftBat, rightBat, caseBat)
        } catch (_: Throwable) {
            BtExtras("", -1, -1, -1, -1)
        }
    }

    private fun isDeviceConnected(dev: BluetoothDevice): Boolean {
        return try {
            dev.javaClass.getMethod("isConnected").invoke(dev) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
    }

    @Volatile private var a2dpProxy: BluetoothProfile? = null
    @Volatile private var a2dpProxyRequested = false
    @Volatile private var cachedCodec: String = ""
    @Volatile private var cachedCodecDev: String = ""

    @Suppress("MissingPermission")
    private fun readA2dpCodec(c: Context, adapter: BluetoothAdapter, dev: BluetoothDevice): String {
        try {
            val existing = a2dpProxy
            if (existing != null) {
                val status = existing.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(existing, dev)
                val cfg = status?.javaClass?.getMethod("getCodecConfig")?.invoke(status)
                val type = cfg?.javaClass?.getMethod("getCodecType")?.invoke(cfg) as? Int ?: -1
                cachedCodec = mapCodecType(type)
                cachedCodecDev = dev.address
            } else if (!a2dpProxyRequested) {
                a2dpProxyRequested = true
                adapter.getProfileProxy(c.applicationContext, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                        a2dpProxy = proxy
                    }
                    override fun onServiceDisconnected(profile: Int) {
                        a2dpProxy = null
                        a2dpProxyRequested = false
                    }
                }, BluetoothProfile.A2DP)
            }
            if (cachedCodecDev == dev.address) return cachedCodec
        } catch (_: Throwable) {}
        return ""
    }

    private fun mapCodecType(type: Int): String = when (type) {
        0 -> "SBC"
        1 -> "AAC"
        2 -> "aptX"
        3 -> "aptX HD"
        4 -> "LDAC"
        5 -> "LC3"
        6 -> "Opus"
        else -> ""
    }

    fun batteryInfo(c: Context): Pair<Int, Boolean> {
        val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val st = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (lvl >= 0 && sc > 0) ((lvl * 100f) / sc).toInt().coerceIn(0, 100) else 100
        val chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        return pct to chg
    }

    fun chargingWatts(c: Context): Int {
        return try {
            val bm = c.getSystemService(BatteryManager::class.java)
            val rawCur = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            val absCur = kotlin.math.abs(rawCur.toLong())
            if (absCur == 0L) return 0
            val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val mv = (i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0).coerceAtLeast(3700)
            val microAmps = if (absCur < 25_000L) absCur * 1000L else absCur
            val watts = ((microAmps * mv.toLong()) / 1_000_000_000.0).toInt()
            if (watts in 1..240) watts else 0
        } catch (_: Throwable) {
            0
        }
    }
}
