package com.settle.island

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Shared settings: written by the Material 3 app, read live by the overlay service. */
object Prefs {
    val PRESETS = listOf(
        "oled" to "Minimal OLED",
        "neon" to "Cyber Neon",
        "album" to "Album Ambient",
        "glass" to "Liquid Frosted",
        "rgb" to "Pixel RGB"
    )

    data class VipRule(val match: String, val tag: String, val colorKey: String)

    fun parseVipRules(raw: String): List<VipRule> {
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size >= 3 && parts[0].isNotBlank()) {
                VipRule(parts[0].trim(), parts[1].trim().ifEmpty { "VIP" }, parts[2].trim().ifEmpty { "gold" })
            } else null
        }
    }

    fun applyPreset(c: android.content.Context, presetKey: String) {
        val e = sp(c).edit()
        when (presetKey) {
            "oled" -> {
                e.putString("bg", "black")
                    .putString("accent", "white")
                    .putFloat("glow", 0.35f)
                    .putBoolean("movingGradient", false)
                    .putBoolean("borderBeam", false)
                    .putString("notifParticles", "off")
                    .putBoolean("waveProgress", false)
            }
            "neon" -> {
                e.putString("bg", "neon")
                    .putString("accent", "violet")
                    .putFloat("glow", 1.0f)
                    .putBoolean("movingGradient", true)
                    .putBoolean("borderBeam", true)
                    .putString("notifParticles", "sparks")
                    .putString("sparkColor", "violet")
                    .putBoolean("waveProgress", true)
            }
            "album" -> {
                e.putString("bg", "art")
                    .putString("accent", "art")
                    .putFloat("glow", 0.85f)
                    .putBoolean("movingGradient", false)
                    .putBoolean("borderBeam", false)
                    .putString("notifParticles", "sparks")
                    .putString("sparkColor", "accent")
                    .putBoolean("waveProgress", true)
            }
            "glass" -> {
                e.putString("bg", "glass")
                    .putString("accent", "sky")
                    .putFloat("glow", 0.70f)
                    .putBoolean("movingGradient", false)
                    .putBoolean("borderBeam", true)
                    .putString("notifParticles", "stars")
                    .putBoolean("waveProgress", true)
            }
            "rgb" -> {
                e.putString("bg", "black")
                    .putString("accent", "crimson")
                    .putFloat("glow", 1.0f)
                    .putBoolean("movingGradient", true)
                    .putBoolean("borderBeam", true)
                    .putString("notifParticles", "pixel_boom")
                    .putBoolean("waveProgress", true)
            }
        }
        e.apply()
    }

    val SPARK_COLORS = listOf(
        "accent" to "Theme Accent",
        "gold" to "Gold",
        "mint" to "Mint",
        "sky" to "Sky Blue",
        "crimson" to "Crimson",
        "violet" to "Violet",
        "white" to "Pure White"
    )
    val PARTICLE_TRIGGERS = listOf(
        "all" to "All Events",
        "notif" to "Notifications Only",
        "hardware" to "Charge & BT Only",
        "track" to "Track Skip Only"
    )

    fun sp(c: Context): SharedPreferences = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    /** cw/ch = compact size (dp). gap = empty space left for the camera. cr = compact corner radius (dp). */
    enum class Shape(val key: String, val label: String, val cw: Float, val ch: Float, val gap: Float, val cr: Float, val attached: Boolean, val text: Boolean) {
        FLOAT("float", "Floating pill", 208f, 36f, 0f, 18f, false, true),
        PUNCH("punch", "Punch-hole", 144f, 34f, 30f, 17f, false, false),
        NOTCH("notch", "Notch", 204f, 30f, 96f, 12f, true, false),
        DROP("drop", "Waterdrop", 154f, 30f, 40f, 15f, true, false);

        companion object { fun of(k: String) = values().firstOrNull { it.key == k } ?: FLOAT }
    }

    data class ContactRule(
        val senderMatch: String,
        val customTag: String,
        val colorKey: String
    )

    data class Cfg(
        val shape: Shape, val x: Float, val y: Float, val scale: Float, val gap: Float,
        val accent: String, val bg: String, val viz: String, val vizGain: Float,
        val font: String, val customFontName: String, val customFontRev: Long,
        val glow: Float, val movingGradient: Boolean, val borderBeam: Boolean,
        val notifParticles: String,
        val showAlbumArt: Boolean, val spinArt: Boolean, val showVizCompact: Boolean,
        val showDeviceBadge: Boolean, val showFpsPill: Boolean, val showNetSpeed: Boolean,
        val showBattery: Boolean, val privacyDots: Boolean, val flashlightPill: Boolean,
        val perAppProfiles: Boolean, val builtInTimer: Boolean,
        val systemPills: Boolean, val chronometerPill: Boolean,
        val navAndCallPills: Boolean, val burnInShift: Boolean, val autoDimNight: Boolean,
        val notifEnabled: Boolean, val notifDuration: Int, val blockedApps: Set<String>,
        val contactRules: List<ContactRule>,
        val peek: Boolean, val collapse: Int, val haptics: Boolean,
        val showPaused: Boolean, val hideAfter: Int, val hideLandscape: Boolean,
        val hideLockscreen: Boolean,
        val outsideCollapse: Boolean, val remainingTime: Boolean,
        val autoScanUpdates: Boolean,
        val enabled: Boolean, val preview: Boolean, val dragMode: Boolean,
        val sparkColor: String = "accent",
        val waveProgress: Boolean = true,
        val particleTriggers: String = "all",
        val smartOtp: Boolean = true,
        val liveDeliveries: Boolean = true,
        val hideLandscape: Boolean = true,
        val lockDimMode: Boolean = true,
        val clipboardPocket: Boolean = true,
        val screenRecCast: Boolean = true,
        val vipRulesRaw: String = ""
    )

    fun readContactRules(s: SharedPreferences): List<ContactRule> {
        val raw = s.getString("contactRulesJson", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<ContactRule>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sender = o.optString("sender", "").trim()
                if (sender.isNotEmpty()) {
                    list.add(
                        ContactRule(
                            senderMatch = sender,
                            customTag = o.optString("tag", "").trim(),
                            colorKey = o.optString("color", "gold")
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveContactRules(c: Context, rules: List<ContactRule>) {
        val arr = JSONArray()
        for (r in rules) {
            if (r.senderMatch.isBlank()) continue
            val o = JSONObject()
            o.put("sender", r.senderMatch.trim())
            o.put("tag", r.customTag.trim())
            o.put("color", r.colorKey)
            arr.put(o)
        }
        sp(c).edit().putString("contactRulesJson", arr.toString()).apply()
    }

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
            borderBeam = s.getBoolean("borderBeam", false),
            notifParticles = s.getString("notifParticles", "sparks") ?: "sparks",
            showAlbumArt = s.getBoolean("showAlbumArt", true),
            spinArt = s.getBoolean("spinArt", false),
            showVizCompact = s.getBoolean("showVizCompact", true),
            showDeviceBadge = s.getBoolean("showDeviceBadge", true),
            showFpsPill = s.getBoolean("showFpsPill", false),
            showNetSpeed = s.getBoolean("showNetSpeed", false),
            showBattery = s.getBoolean("showBattery", true),
            privacyDots = s.getBoolean("privacyDots", true),
            flashlightPill = s.getBoolean("flashlightPill", true),
            perAppProfiles = s.getBoolean("perAppProfiles", true),
            builtInTimer = s.getBoolean("builtInTimer", true),
            systemPills = s.getBoolean("systemPills", true),
            chronometerPill = s.getBoolean("chronometerPill", true),
            navAndCallPills = s.getBoolean("navAndCallPills", true),
            burnInShift = s.getBoolean("burnInShift", true),
            autoDimNight = s.getBoolean("autoDimNight", true),
            notifEnabled = s.getBoolean("notifEnabled", true),
            notifDuration = s.getFloat("notifDuration", 4f).toInt(),
            blockedApps = s.getStringSet("blockedApps", emptySet()) ?: emptySet(),
            contactRules = readContactRules(s),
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
            preview = s.getBoolean("preview", false),
            dragMode = s.getBoolean("dragMode", false),
            sparkColor = sp.getString("sparkColor", "accent") ?: "accent",
            waveProgress = sp.getBoolean("waveProgress", true),
            particleTriggers = sp.getString("particleTriggers", "all") ?: "all",
            smartOtp = sp.getBoolean("smartOtp", true),
            liveDeliveries = sp.getBoolean("liveDeliveries", true),
            hideLandscape = sp.getBoolean("hideLandscape", true),
            lockDimMode = sp.getBoolean("lockDimMode", true),
            clipboardPocket = sp.getBoolean("clipboardPocket", true),
            screenRecCast = sp.getBoolean("screenRecCast", true),
            vipRulesRaw = sp.getString("vipRulesRaw", "") ?: ""
        )
    }

    fun applyPreset(c: Context, preset: String) {
        val e = sp(c).edit()
        when (preset) {
            "apple" -> e
                .putString("bg", "black")
                .putString("accent", "art")
                .putString("viz", "bars")
                .putString("notifParticles", "off")
                .putFloat("glow", 35f)
                .putBoolean("movingGradient", false)
                .putBoolean("borderBeam", false)
                .putBoolean("showAlbumArt", true)
                .putBoolean("spinArt", false)
                .putBoolean("showVizCompact", true)
            "glass" -> e
                .putString("bg", "glass")
                .putString("accent", "art")
                .putString("viz", "wave")
                .putString("notifParticles", "sparks")
                .putFloat("glow", 95f)
                .putBoolean("movingGradient", true)
                .putBoolean("borderBeam", false)
                .putBoolean("showAlbumArt", true)
                .putBoolean("spinArt", false)
                .putBoolean("showVizCompact", true)
            "cyber" -> e
                .putString("bg", "neon")
                .putString("accent", "violet")
                .putString("viz", "ring")
                .putString("notifParticles", "stars")
                .putFloat("glow", 145f)
                .putBoolean("movingGradient", true)
                .putBoolean("borderBeam", true)
                .putBoolean("showAlbumArt", true)
                .putBoolean("spinArt", true)
                .putBoolean("showVizCompact", true)
            "oled" -> e
                .putString("bg", "black")
                .putString("accent", "white")
                .putString("viz", "dots")
                .putString("notifParticles", "off")
                .putFloat("glow", 0f)
                .putBoolean("movingGradient", false)
                .putBoolean("borderBeam", false)
                .putBoolean("showAlbumArt", false)
                .putBoolean("spinArt", false)
                .putBoolean("showVizCompact", false)
        }
        e.apply()
    }

    fun exportJson(c: Context): String {
        val s = sp(c)
        val obj = JSONObject()
        for ((k, v) in s.all) {
            if (k == "preview" || k == "dragMode" || k == "installed_sha") continue
            when (v) {
                is Boolean -> obj.put(k, v)
                is Float -> obj.put(k, v.toDouble())
                is Int -> obj.put(k, v)
                is Long -> obj.put(k, v)
                is String -> obj.put(k, v)
                is Set<*> -> obj.put(k, JSONArray(v.toList()))
            }
        }
        return obj.toString(2)
    }

    fun importJson(c: Context, raw: String): Boolean {
        return try {
            val obj = JSONObject(raw)
            val e = sp(c).edit()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == "preview" || k == "dragMode" || k == "installed_sha") continue
                when (val v = obj.get(k)) {
                    is Boolean -> e.putBoolean(k, v)
                    is Number -> {
                        if (k == "customFontRev") e.putLong(k, v.toLong())
                        else e.putFloat(k, v.toFloat())
                    }
                    is String -> e.putString(k, v)
                    is JSONArray -> {
                        val set = LinkedHashSet<String>()
                        for (i in 0 until v.length()) set.add(v.getString(i))
                        e.putStringSet(k, set)
                    }
                }
            }
            e.apply()
            true
        } catch (_: Throwable) {
            false
        }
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
