package com.settle.island

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import kotlin.math.abs
import kotlin.math.max

/** Detects audio output device, volume, battery, ringer mode, and dual-color cover art palette. */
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

    fun ringerInfo(ctx: Context): Pair<String, String> {
        val am = ctx.getSystemService(AudioManager::class.java)
        return when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent Mode" to "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate Mode" to "vibrate"
            else -> "Ring Mode" to "ring"
        }
    }

    /** Extracts a vibrant primary and secondary color pair from 5 regions of album art. */
    fun extractDualColors(bmp: Bitmap): Pair<Int, Int> {
        val small = Bitmap.createScaledBitmap(bmp, 8, 8, true)
        val pts = arrayOf(1 to 1, 6 to 1, 1 to 6, 6 to 6, 4 to 4)
        val hsv = FloatArray(3)
        val candidates = pts.map { (x, y) ->
            val px = small.getPixel(x, y)
            Color.colorToHSV(px, hsv)
            hsv[1] = max(hsv[1], 0.52f)
            hsv[2] = max(hsv[2], 0.82f)
            Color.HSVToColor(hsv) to hsv[0]
        }
        val c1 = candidates.first().first
        val h1 = candidates.first().second
        val c2 = candidates.maxByOrNull { (_, h) ->
            val diff = abs(h - h1)
            if (diff > 180f) 360f - diff else diff
        }?.first ?: c1
        return c1 to c2
    }
}
