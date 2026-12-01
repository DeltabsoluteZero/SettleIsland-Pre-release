package com.settle.island

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat

object NearbyDeviceScanner {

    data class NearbyDevice(
        val name: String,
        val address: String,
        val rssi: Int,
        val battery: Int,
        val connected: Boolean,
        val kind: String
    )

    @Volatile var devices: List<NearbyDevice> = emptyList()
    @Volatile var isScanning: Boolean = false
    @Volatile var activeUntilMs: Long = 0L

    private var leCallback: ScanCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun hasScanPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasActiveBanner(): Boolean {
        return (isScanning || SystemClock.uptimeMillis() < activeUntilMs) && devices.isNotEmpty()
    }

    fun dismissBanner() {
        activeUntilMs = 0L
        stopScan()
    }

    private fun readBatteryLevel(dev: BluetoothDevice): Int {
        return try {
            val m = dev.javaClass.getMethod("getBatteryLevel")
            (m.invoke(dev) as? Int)?.takeIf { it in 0..100 } ?: -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun isDeviceConnected(dev: BluetoothDevice): Boolean {
        return try {
            val m = dev.javaClass.getMethod("isConnected")
            (m.invoke(dev) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun classifyDevice(dev: BluetoothDevice): String {
        return try {
            when (dev.bluetoothClass?.majorDeviceClass) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio"
                BluetoothClass.Device.Major.WEARABLE -> "Watch"
                BluetoothClass.Device.Major.PERIPHERAL -> "Input"
                BluetoothClass.Device.Major.PHONE -> "Phone"
                BluetoothClass.Device.Major.COMPUTER -> "PC"
                else -> "BLE"
            }
        } catch (_: Throwable) {
            "Device"
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan(ctx: Context, onUpdated: (() -> Unit)? = null) {
        if (!hasScanPermission(ctx)) return
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter: BluetoothAdapter = bm.adapter ?: return
        if (!adapter.isEnabled) return

        val foundMap = LinkedHashMap<String, NearbyDevice>()

        // 1. Immediately inspect paired & currently connected Bluetooth audio/wearable devices
        try {
            for (dev in adapter.bondedDevices.orEmpty()) {
                val name = dev.name?.takeIf { it.isNotBlank() } ?: continue
                val conn = isDeviceConnected(dev)
                val bat = readBatteryLevel(dev)
                if (conn || bat >= 0) {
                    foundMap[dev.address] = NearbyDevice(
                        name = name,
                        address = dev.address,
                        rssi = if (conn) -42 else -68,
                        battery = bat,
                        connected = conn,
                        kind = classifyDevice(dev)
                    )
                }
            }
        } catch (_: Throwable) {}

        devices = foundMap.values.sortedWith(
            compareByDescending<NearbyDevice> { it.connected }.thenByDescending { it.rssi }
        )
        isScanning = true
        activeUntilMs = SystemClock.uptimeMillis() + 14000L
        onUpdated?.invoke()
        SettleIslandService.instance?.refresh()

        // 2. Run 8-second BLE nearby scan for surrounding headphones/devices
        val scanner = adapter.bluetoothLeScanner ?: return
        stopLeOnly(scanner)

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try {
                    val dev = result.device ?: return
                    val rawName = result.scanRecord?.deviceName ?: dev.name
                    val name = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: return
                    val existing = foundMap[dev.address]
                    val bat = existing?.battery?.takeIf { it >= 0 } ?: readBatteryLevel(dev)
                    val conn = existing?.connected ?: isDeviceConnected(dev)
                    foundMap[dev.address] = NearbyDevice(
                        name = name,
                        address = dev.address,
                        rssi = result.rssi,
                        battery = bat,
                        connected = conn,
                        kind = existing?.kind ?: classifyDevice(dev)
                    )
                    devices = foundMap.values.sortedWith(
                        compareByDescending<NearbyDevice> { it.connected }.thenByDescending { it.rssi }
                    ).take(6)
                    activeUntilMs = SystemClock.uptimeMillis() + 14000L
                    onUpdated?.invoke()
                    SettleIslandService.instance?.refresh()
                } catch (_: Throwable) {}
            }
        }
        leCallback = cb
        try {
            scanner.startScan(cb)
        } catch (_: Throwable) {
            isScanning = false
        }

        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({
            stopScan()
            onUpdated?.invoke()
            SettleIslandService.instance?.refresh()
        }, 8500L)
    }

    @SuppressLint("MissingPermission")
    private fun stopLeOnly(scanner: android.bluetooth.le.BluetoothLeScanner) {
        try {
            leCallback?.let { scanner.stopScan(it) }
        } catch (_: Throwable) {}
        leCallback = null
    }

    fun stopScan() {
        isScanning = false
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            val scanner = adapter?.bluetoothLeScanner
            if (scanner != null) stopLeOnly(scanner)
        } catch (_: Throwable) {}
        leCallback = null
    }
}
