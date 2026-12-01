package com.settle.island

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build

/** Detects current listening/audio output device, volume, and battery status. */
object DeviceTelemetry {
    data class AudioRoute(
        val name: String,
        val kind: String, // "bt", "wired", "usb", "speaker"
        val volumePct: Int
    )

    fun currentRoute(ctx: Context): AudioRoute {
        val am = ctx.getSystemService(AudioManager::class.java)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volPct = ((curVol * 100f) / maxVol).toInt().coerceIn(0, 100)

        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        // Priority: Bluetooth -> USB -> Wired -> Speaker
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        if (bt != null) {
            val raw = try { bt.productName?.toString()?.trim() } catch (_: Exception) { null }
            val label = if (!raw.isNullOrEmpty() && !raw.equals(Build.MODEL, ignoreCase = true)) raw else "Bluetooth Audio"
            return AudioRoute(label, "bt", volPct)
        }

        val usb = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }
        if (usb != null) {
            val raw = try { usb.productName?.toString()?.trim() } catch (_: Exception) { null }
            val label = if (!raw.isNullOrEmpty()) raw else "USB Audio"
            return AudioRoute(label, "usb", volPct)
        }

        val wired = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_LINE_ANALOG
        }
        if (wired != null) {
            return AudioRoute("Headphones", "wired", volPct)
        }

        return AudioRoute("Speaker", "speaker", volPct)
    }

    fun batteryInfo(ctx: Context): Pair<Int, Boolean> {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else 100
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }
}
