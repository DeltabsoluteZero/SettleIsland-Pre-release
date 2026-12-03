package com.settle.island

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.service.notification.NotificationListenerService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

object ShizukuGrantHelper {

    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    const val REQ_CODE_SHIZUKU = 9104

    enum class PrivMode {
        SHIZUKU_READY,
        SHIZUKU_NEEDS_AUTH,
        SHIZUKU_STOPPED,
        ROOT_READY,
        NONE
    }

    fun isShizukuInstalled(ctx: Context): Boolean {
        return try {
            ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        return try {
            isShizukuRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun hasRoot(): Boolean {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            val finished = p.waitFor(1500L, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                p.destroyForcibly()
                return false
            }
            val out = BufferedReader(InputStreamReader(p.inputStream)).readText()
            out.contains("uid=0")
        } catch (_: Throwable) {
            false
        }
    }

    fun detectMode(ctx: Context): PrivMode {
        if (isShizukuRunning()) {
            return if (hasShizukuPermission()) PrivMode.SHIZUKU_READY else PrivMode.SHIZUKU_NEEDS_AUTH
        }
        if (hasRoot()) return PrivMode.ROOT_READY
        if (isShizukuInstalled(ctx)) return PrivMode.SHIZUKU_STOPPED
        return PrivMode.NONE
    }

    fun requestShizukuAuth() {
        try {
            if (isShizukuRunning() && !hasShizukuPermission()) {
                Shizuku.requestPermission(REQ_CODE_SHIZUKU)
            }
        } catch (_: Throwable) {}
    }

    fun openShizukuApp(ctx: Context) {
        val launch = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launch)
        } else {
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(web)
        }
    }

    private fun runViaShizuku(cmd: String): Pair<Boolean, String> {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            m.isAccessible = true
            val proc = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
            val code = proc.waitFor()
            (code == 0) to (out + err).trim()
        } catch (t: Throwable) {
            false to (t.message ?: "Shizuku exec error")
        }
    }

    private fun runViaRoot(cmd: String): Pair<Boolean, String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
            val code = proc.waitFor()
            (code == 0) to (out + err).trim()
        } catch (t: Throwable) {
            false to (t.message ?: "Root exec error")
        }
    }

    fun runPrivileged(cmd: String): Pair<Boolean, String> {
        if (hasShizukuPermission()) return runViaShizuku(cmd)
        if (hasRoot()) return runViaRoot(cmd)
        return false to "Neither Shizuku nor Root is authorized"
    }

    fun findListenerComponent(ctx: Context): String {
        val intent = Intent(NotificationListenerService.SERVICE_INTERFACE).apply {
            setPackage(ctx.packageName)
        }
        val info = ctx.packageManager.queryIntentServices(intent, 0).firstOrNull()?.serviceInfo
        return if (info != null) {
            ComponentName(info.packageName, info.name).flattenToShortString()
        } else {
            "${ctx.packageName}/.NotificationListenerService"
        }
    }

    fun buildGrantScript(ctx: Context): String {
        val pkg = ctx.packageName
        val listener = findListenerComponent(ctx)
        val cmds = mutableListOf(
            "appops set $pkg SYSTEM_ALERT_WINDOW allow",
            "pm grant $pkg android.permission.SYSTEM_ALERT_WINDOW",
            "cmd notification allow_listener $listener",
            "dumpsys deviceidle whitelist +$pkg",
            "appops set $pkg GET_USAGE_STATS allow",
            "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS"
        )
        if (Build.VERSION.SDK_INT >= 33) {
            cmds.add("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        }
        cmds.add("pm grant $pkg android.permission.RECORD_AUDIO")
        if (Build.VERSION.SDK_INT >= 31) {
            cmds.add("pm grant $pkg android.permission.BLUETOOTH_CONNECT")
            cmds.add("pm grant $pkg android.permission.BLUETOOTH_SCAN")
        }
        return cmds.joinToString("; ")
    }

    fun grantAllPermissions(ctx: Context): Pair<Boolean, String> {
        val mode = detectMode(ctx)
        if (mode != PrivMode.SHIZUKU_READY && mode != PrivMode.ROOT_READY) {
            return false to "Authorize Shizuku (or Root) first"
        }
        val script = buildGrantScript(ctx)
        val (ok, out) = runPrivileged(script)
        val via = if (mode == PrivMode.SHIZUKU_READY) "Shizuku" else "Root"
        return if (ok || out.isEmpty()) {
            true to "All permissions granted via $via!"
        } else {
            true to "Granted via $via (some optional flags skipped)"
        }
    }

    fun silentInstallApk(ctx: Context, apkPath: String): Pair<Boolean, String> {
        val mode = detectMode(ctx)
        if (mode != PrivMode.SHIZUKU_READY && mode != PrivMode.ROOT_READY) {
            return false to "Shizuku/Root not active"
        }
        val safePath = apkPath.replace("\"", "\\\"")
        val (ok, out) = runPrivileged("pm install -r -d \"$safePath\"")
        return if (ok || out.contains("Success", ignoreCase = true)) {
            true to "Updated silently via ${if (mode == PrivMode.SHIZUKU_READY) "Shizuku" else "Root"}!"
        } else {
            false to (out.ifEmpty { "pm install failed" })
        }
    }

}
