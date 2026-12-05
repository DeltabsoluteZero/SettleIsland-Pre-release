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
        "album" to "Album Poster",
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
        val compactOnlyApps: Set<String> = emptySet(),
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
        val lockDimMode: Boolean = true,
        val clipboardPocket: Boolean = true,
        val screenRecCast: Boolean = true,
        val vipRulesRaw: String = "",
        val readAllApps: Boolean = true,
        val watchedAppsRaw: String = "amd, scene, devcheck, cpu, monitor, download",
        val quickDockEnabled: Boolean = true,
        val swipeVolume: Boolean = true,
        val dockPackagesRaw: String = "|||com.android.settings",
        val dockLabelsRaw: String = "CAM|MUSIC|WEB|GEAR",
        val glassBlurRadius: Int = 50,
        val glassOpacity: Int = 18,
        val customNotifSfxEnabled: Boolean = false,
        val customNotifSfxName: String = "",
        val customNotifSfxVol: Int = 85,
        val animExpandBounce: Int = 38,
        val animExpandSnap: Int = 360,
        val animAppearBounce: Int = 42,
        val animAppearSnap: Int = 390,
        val animSplitBounce: Int = 34,
        val animSplitSnap: Int = 340,
        val animCurveTemplate: String = "silk_cubic",
        val cubicX1: Float = 0.22f,
        val cubicY1: Float = 1.00f,
        val cubicX2: Float = 0.36f,
        val cubicY2: Float = 1.00f,
        val pillLongPressAction: String = "open",
        val pillDoubleTapAction: String = "none",
        val nightDimPct: Int = 75,
        val persistentChargingPill: Boolean = false,
        val wobbleStrengthPct: Int = 120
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


    private fun readInt(s: SharedPreferences, k: String, def: Int): Int {
        val v = s.all[k] ?: return def
        return when (v) {
            is Int -> v
            is Number -> v.toInt()
            is String -> v.toFloatOrNull()?.toInt() ?: def
            else -> def
        }
    }

    private fun readFloat(s: SharedPreferences, k: String, def: Float): Float {
        val v = s.all[k] ?: return def
        return when (v) {
            is Float -> v
            is Number -> v.toFloat()
            is String -> v.toFloatOrNull() ?: def
            else -> def
        }
    }

    private fun readLong(s: SharedPreferences, k: String, def: Long): Long {
        val v = s.all[k] ?: return def
        return when (v) {
            is Long -> v
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: def
            else -> def
        }
    }

    private fun readBool(s: SharedPreferences, k: String, def: Boolean): Boolean {
        val v = s.all[k] ?: return def
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            is Number -> v.toInt() != 0
            else -> def
        }
    }

    private fun readStr(s: SharedPreferences, k: String, def: String): String {
        val v = s.all[k] ?: return def
        return v.toString()
    }

    fun read(c: Context): Cfg {
        val s = sp(c)
        val shape = Shape.of(readStr(s, "shape", "float"))
        return Cfg(
            shape = shape,
            x = readFloat(s, "x", 0f),
            y = readFloat(s, "y", 8f),
            scale = readFloat(s, "size", 100f) / 100f,
            gap = readFloat(s, "gap", shape.gap),
            accent = readStr(s, "accent", "art"),
            bg = readStr(s, "bg", "transparent"),
            viz = readStr(s, "viz", "bars"),
            vizGain = readFloat(s, "vizGain", 100f) / 100f,
            font = readStr(s, "font", "default"),
            customFontName = readStr(s, "customFontName", ""),
            customFontRev = readLong(s, "customFontRev", 0L),
            glow = readFloat(s, "glow", 100f) / 100f,
            movingGradient = readBool(s, "movingGradient", true),
            borderBeam = readBool(s, "borderBeam", false),
            notifParticles = readStr(s, "notifParticles", "sparks"),
            showAlbumArt = readBool(s, "showAlbumArt", true),
            spinArt = readBool(s, "spinArt", false),
            showVizCompact = readBool(s, "showVizCompact", true),
            showDeviceBadge = readBool(s, "showDeviceBadge", true),
            showFpsPill = readBool(s, "showFpsPill", false),
            showNetSpeed = readBool(s, "showNetSpeed", false),
            showBattery = readBool(s, "showBattery", true),
            privacyDots = readBool(s, "privacyDots", true),
            flashlightPill = readBool(s, "flashlightPill", true),
            perAppProfiles = readBool(s, "perAppProfiles", true),
            builtInTimer = readBool(s, "builtInTimer", true),
            systemPills = readBool(s, "systemPills", true),
            chronometerPill = readBool(s, "chronometerPill", true),
            navAndCallPills = readBool(s, "navAndCallPills", true),
            burnInShift = readBool(s, "burnInShift", true),
            autoDimNight = readBool(s, "autoDimNight", true),
            notifEnabled = readBool(s, "notifEnabled", true),
            notifDuration = readFloat(s, "notifDuration", 4f).toInt(),
            blockedApps = s.getStringSet("blockedApps", emptySet()) ?: emptySet(),
            compactOnlyApps = s.getStringSet("compactOnlyApps", emptySet()) ?: emptySet(),
            contactRules = readContactRules(s),
            peek = readBool(s, "peek", true),
            collapse = readFloat(s, "collapse", 4f).toInt(),
            haptics = readBool(s, "haptics", true),
            showPaused = readBool(s, "paused", true),
            hideAfter = readFloat(s, "hideAfter", 0f).toInt(),
            hideLandscape = readBool(s, "hideLandscape", true),
            hideLockscreen = readBool(s, "hideLockscreen", false),
            outsideCollapse = readBool(s, "outsideCollapse", true),
            remainingTime = readBool(s, "remainingTime", false),
            autoScanUpdates = readBool(s, "autoScanUpdates", true),
            enabled = readBool(s, "enabled", true),
            preview = readBool(s, "preview", false),
            dragMode = readBool(s, "dragMode", false),
            sparkColor = readStr(s, "sparkColor", "accent"),
            waveProgress = readBool(s, "waveProgress", true),
            particleTriggers = readStr(s, "particleTriggers", "all"),
            smartOtp = readBool(s, "smartOtp", true),
            liveDeliveries = readBool(s, "liveDeliveries", true),
            lockDimMode = readBool(s, "lockDimMode", true),
            clipboardPocket = readBool(s, "clipboardPocket", true),
            screenRecCast = readBool(s, "screenRecCast", true),
            vipRulesRaw = readStr(s, "vipRulesRaw", ""),
            readAllApps = readBool(s, "readAllApps", true),
            watchedAppsRaw = readStr(s, "watchedAppsRaw", "amd, scene, devcheck, cpu, monitor, download") ?: "",
            quickDockEnabled = readBool(s, "quickDockEnabled", true),
            swipeVolume = readBool(s, "swipeVolume", true),
            dockPackagesRaw = readStr(s, "dockPackagesRaw", "|||com.android.settings"),
            dockLabelsRaw = readStr(s, "dockLabelsRaw", "CAM|MUSIC|WEB|GEAR"),
            glassBlurRadius = readInt(s, "glassBlurRadius", 50),
            glassOpacity = readInt(s, "glassOpacity", 18),
            customNotifSfxEnabled = readBool(s, "customNotifSfxEnabled", false),
            customNotifSfxName = readStr(s, "customNotifSfxName", ""),
            customNotifSfxVol = readInt(s, "customNotifSfxVol", 85),
            animExpandBounce = readInt(s, "animExpandBounce", 38),
            animExpandSnap = readInt(s, "animExpandSnap", 360),
            animAppearBounce = readInt(s, "animAppearBounce", 42),
            animAppearSnap = readInt(s, "animAppearSnap", 390),
            animSplitBounce = readInt(s, "animSplitBounce", 34),
            animSplitSnap = readInt(s, "animSplitSnap", 340),
            animCurveTemplate = readStr(s, "animCurveTemplate", "silk_cubic"),
            cubicX1 = readFloat(s, "cubicX1", 0.22f).coerceIn(0.01f, 0.99f),
            cubicY1 = readFloat(s, "cubicY1", 1.00f).coerceIn(0f, 1.5f),
            cubicX2 = readFloat(s, "cubicX2", 0.36f).coerceIn(0.01f, 0.99f),
            cubicY2 = readFloat(s, "cubicY2", 1.00f).coerceIn(0f, 1.5f),
            pillLongPressAction = readStr(s, "pillLongPressAction", "open"),
            pillDoubleTapAction = readStr(s, "pillDoubleTapAction", "none"),
            nightDimPct = readInt(s, "nightDimPct", 75).coerceIn(40, 95),
            persistentChargingPill = readBool(s, "persistentChargingPill", false),
            wobbleStrengthPct = readInt(s, "wobbleStrengthPct", 120).coerceIn(0, 220)
        )
    }

    fun applyPreset(c: Context, preset: String) {
        val e = sp(c).edit()
        when (preset) {
            "apple", "album" -> e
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
            "cyber", "neon" -> e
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
            "rgb" -> e
                .putString("bg", "black")
                .putString("accent", "art")
                .putString("viz", "bars")
                .putString("notifParticles", "sparks")
                .putFloat("glow", 120f)
                .putBoolean("movingGradient", true)
                .putBoolean("borderBeam", true)
                .putBoolean("showAlbumArt", true)
                .putBoolean("spinArt", false)
                .putBoolean("showVizCompact", true)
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

    fun exportBackupJson(c: android.content.Context): String {
        val all = sp(c).all
        val obj = org.json.JSONObject()
        for ((k, v) in all) {
            if (v != null) obj.put(k, v)
        }
        return obj.toString(2)
    }

    fun importBackupJson(c: android.content.Context, raw: String): Boolean {
        return try {
            val obj = org.json.JSONObject(raw)
            val e = sp(c).edit()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                when (val v = obj.get(k)) {
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Double -> e.putFloat(k, v.toFloat())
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
}
