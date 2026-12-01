package com.settle.island

import android.content.Context
import android.content.SharedPreferences

/** Shared settings: written by the Material 3 app, read live by the overlay service. */
object Prefs {
    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    /** cw/ch = compact size (dp). gap = empty space left for the camera. cr = compact corner radius (dp). */
    enum class Shape(val key: String, val label: String, val cw: Float, val ch: Float, val gap: Float, val cr: Float, val attached: Boolean, val text: Boolean) {
        FLOAT("float", "Floating pill", 200f, 36f, 0f, 18f, false, true),
        PUNCH("punch", "Punch-hole", 140f, 34f, 30f, 17f, false, false),
        NOTCH("notch", "Notch", 200f, 30f, 96f, 12f, true, false),
        DROP("drop", "Waterdrop", 150f, 30f, 40f, 15f, true, false);

        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: FLOAT }
    }

    data class Cfg(
        val shape: Shape, val x: Float, val y: Float, val scale: Float, val gap: Float,
        val accent: String, val bg: String, val viz: String,
        val glow: Float, val spinArt: Boolean, val showVizCompact: Boolean,
        val peek: Boolean, val collapse: Int, val haptics: Boolean,
        val showPaused: Boolean, val hideAfter: Int, val hideLandscape: Boolean,
        val outsideCollapse: Boolean, val remainingTime: Boolean,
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
            bg = s.getString("bg", "glass") ?: "glass",
            viz = s.getString("viz", "bars") ?: "bars",
            glow = s.getFloat("glow", 100f) / 100f,
            spinArt = s.getBoolean("spinArt", false),
            showVizCompact = s.getBoolean("showVizCompact", true),
            peek = s.getBoolean("peek", true),
            collapse = s.getFloat("collapse", 4f).toInt(),
            haptics = s.getBoolean("haptics", true),
            showPaused = s.getBoolean("paused", true),
            hideAfter = s.getFloat("hideAfter", 0f).toInt(),
            hideLandscape = s.getBoolean("hideLandscape", true),
            outsideCollapse = s.getBoolean("outsideCollapse", true),
            remainingTime = s.getBoolean("remainingTime", false),
            enabled = s.getBoolean("enabled", true),
            preview = s.getBoolean("preview", false)
        )
    }

    fun reset(c: Context) {
        val keepPreview = sp(c).getBoolean("preview", false)
        sp(c).edit().clear().putBoolean("preview", keepPreview).apply()
    }
}
