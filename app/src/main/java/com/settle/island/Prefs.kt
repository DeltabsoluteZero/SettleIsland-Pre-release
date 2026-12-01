package com.settle.island

import android.content.Context
import android.content.SharedPreferences

/** Shared settings: written by the Material 3 app, read live by the overlay service. */
object Prefs {
    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    /** cw/ch = compact size (dp). gap = empty space left for the camera. cr = compact corner radius (dp). */
    enum class Shape(val key: String, val label: String, val cw: Float, val ch: Float, val gap: Float, val cr: Float, val attached: Boolean, val text: Boolean) {
        FLOAT("float", "Floating pill", 208f, 36f, 0f, 18f, false, true),
        PUNCH("punch", "Punch-hole", 144f, 34f, 30f, 17f, false, false),
        NOTCH("notch", "Notch", 204f, 30f, 96f, 12f, true, false),
        DROP("drop", "Waterdrop", 154f, 30f, 40f, 15f, true, false);

        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: FLOAT }
    }

    data class Cfg(
        val shape: Shape, val x: Float, val y: Float, val scale: Float, val gap: Float,
        val accent: String, val bg: String, val viz: String, val vizGain: Float,
        val font: String, val customFontName: String, val customFontRev: Long,
        val glow: Float, val movingGradient: Boolean, val spinArt: Boolean, val showVizCompact: Boolean,
        val showDeviceBadge: Boolean, val showFpsPill: Boolean, val showBattery: Boolean,
        val systemPills: Boolean, val chronometerPill: Boolean,
        val notifEnabled: Boolean, val notifDuration: Int, val blockedApps: Set<String>,
        val peek: Boolean, val collapse: Int, val haptics: Boolean,
        val showPaused: Boolean, val hideAfter: Int, val hideLandscape: Boolean,
        val hideLockscreen: Boolean,
        val outsideCollapse: Boolean, val remainingTime: Boolean,
        val autoScanUpdates: Boolean,
        val enabled: Boolean, val preview: Boolean
    )

    fun read(c: Context): Cfg {
        val s = sp(c)
        val shape = Shape.of(s.getString("shape", "float") ?: "float")
        return Cfg(
            shape = shape,
            x = s.getFloat("x", 0f),
            y = s.getFloat("y", 8f),
            scale = s.getFloat("size", 100f) / 100f,
            gap = s.getFloat("gap", shape.gap),
            accent = s.getString("accent", "art") ?: "art",
            bg = s.getString("bg", "transparent") ?: "transparent",
            viz = s.getString("viz", "bars") ?: "bars",
            vizGain = s.getFloat("vizGain", 100f) / 100f,
            font = s.getString("font", "default") ?: "default",
            customFontName = s.getString("customFontName", "") ?: "",
            customFontRev = s.getLong("customFontRev", 0L),
            glow = s.getFloat("glow", 100f) / 100f,
            movingGradient = s.getBoolean("movingGradient", true),
            spinArt = s.getBoolean("spinArt", false),
            showVizCompact = s.getBoolean("showVizCompact", true),
            showDeviceBadge = s.getBoolean("showDeviceBadge", true),
            showFpsPill = s.getBoolean("showFpsPill", false),
            showBattery = s.getBoolean("showBattery", true),
            systemPills = s.getBoolean("systemPills", true),
            chronometerPill = s.getBoolean("chronometerPill", true),
            notifEnabled = s.getBoolean("notifEnabled", true),
            notifDuration = s.getFloat("notifDuration", 4f).toInt(),
            blockedApps = s.getStringSet("blockedApps", emptySet()) ?: emptySet(),
            peek = s.getBoolean("peek", true),
            collapse = s.getFloat("collapse", 4f).toInt(),
            haptics = s.getBoolean("haptics", true),
            showPaused = s.getBoolean("paused", true),
            hideAfter = s.getFloat("hideAfter", 0f).toInt(),
            hideLandscape = s.getBoolean("hideLandscape", true),
            hideLockscreen = s.getBoolean("hideLockscreen", false),
            outsideCollapse = s.getBoolean("outsideCollapse", true),
            remainingTime = s.getBoolean("remainingTime", false),
            autoScanUpdates = s.getBoolean("autoScanUpdates", true),
            enabled = s.getBoolean("enabled", true),
            preview = s.getBoolean("preview", false)
        )
    }

    fun reset(c: Context) {
        val s = sp(c)
        val keepPreview = s.getBoolean("preview", false)
        val keepSha = s.getString("installed_sha", "") ?: ""
        s.edit().clear()
            .putBoolean("preview", keepPreview)
            .putString("installed_sha", keepSha)
            .apply()
    }
}
