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
        val peek: Boolean, val collapse: Int, val haptics: Boolean,
        val showPaused: Boolean, val hideAfter: Int, val enabled: Boolean, val preview: Boolean
    )

    fun read(c: Context): Cfg {
        val s = sp(c)
        val shape = Shape.of(s.getString("shape", "float") ?: "float")
        return Cfg(
            shape, s.getFloat("x", 0f), s.getFloat("y", 8f), s.getFloat("size", 100f) / 100f, s.getFloat("gap", shape.gap),
            s.getString("accent", "art") ?: "art", s.getString("bg", "black") ?: "black", s.getString("viz", "bars") ?: "bars",
            s.getBoolean("peek", true), s.getFloat("collapse", 4f).toInt(), s.getBoolean("haptics", true),
            s.getBoolean("paused", true), s.getFloat("hideAfter", 0f).toInt(), s.getBoolean("enabled", true), s.getBoolean("preview", false)
        )
    }
}
