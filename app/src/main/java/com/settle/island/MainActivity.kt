package com.settle.island

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {

    private var activeTab = 0
    private lateinit var tabContent: LinearLayout
    private lateinit var previewPill: TextView
    private lateinit var previewSub: TextView
    private lateinit var statusBadge: TextView
    private lateinit var toggleServiceBtn: Button
    private val tabButtons = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#080A0F")
        window.navigationBarColor = Color.parseColor("#080A0F")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080A0F"))
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        // 1. Top Header Bar
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(12))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val appTitle = TextView(this).apply {
            text = "SettleIsland"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        statusBadge = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(appTitle)
        titleCol.addView(statusBadge)

        toggleServiceBtn = Button(this).apply {
            textSize = 12.5f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    return@setOnClickListener
                }
                val running = SettleIslandService.instance != null
                val intent = Intent(this@MainActivity, SettleIslandService::class.java)
                if (running) {
                    stopService(intent)
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                }
                root.postDelayed({ refreshHeaderState() }, 260L)
            }
        }
        headerRow.addView(titleCol)
        headerRow.addView(toggleServiceBtn)
        root.addView(headerRow)

        // 2. Pinned Liquid Glass Live Preview & Quick Test Stage
        val heroCard = makeGlassCard(
            fillColor = Color.argb(34, 130, 175, 255),
            strokeColor = Color.argb(75, 255, 255, 255),
            radiusDp = 24
        ).apply {
            setPadding(dp(14), dp(14), dp(14), dp(12))
        }

        val previewStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.argb(46, 90, 145, 255),
                    Color.argb(24, 255, 255, 255),
                    Color.argb(38, 175, 110, 255)
                )
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(55, 255, 255, 255))
            }
        }

        previewPill = TextView(this).apply {
            text = "SETTLE ISLAND"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(10), dp(22), dp(10))
        }
        previewSub = TextView(this).apply {
            text = "Tap a quick test chip below to trigger live on your island"
            setTextColor(Color.argb(170, 255, 255, 255))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        previewStage.addView(previewPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        previewStage.addView(previewSub)
        heroCard.addView(previewStage)

        val testStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val quickTests = listOf(
            "Boom" to "boom",
            "OTP" to "otp",
            "Live App" to "live",
            "Rec" to "rec",
            "Focus" to "focus"
        )
        for ((lbl, code) in quickTests) {
            val chip = TextView(this).apply {
                text = lbl
                setTextColor(Color.WHITE)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(Color.argb(38, 255, 255, 255))
                    setStroke(dp(1), Color.argb(55, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                layoutParams = lp
                setOnClickListener { runTestTrigger(code) }
            }
            testStrip.addView(chip)
        }
        heroCard.addView(testStrip)
        root.addView(heroCard)

        // 3. Category Tab Bar
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.parseColor("#121620"))
                setStroke(dp(1), Color.argb(35, 255, 255, 255))
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, dp(10)) }
            layoutParams = lp
        }

        tabButtons.clear()
        val tabNames = listOf("Studio", "Effects", "Smart Hub", "System")
        tabNames.forEachIndexed { idx, name ->
            val tb = TextView(this).apply {
                text = name
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    activeTab = idx
                    updateTabStyles()
                    renderActiveTab()
                }
            }
            tabButtons.add(tb)
            tabBar.addView(tb)
        }
        root.addView(tabBar)

        // 4. Scrollable Workspace
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        tabContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(28))
        }
        scroll.addView(tabContent)
        root.addView(scroll)

        setContentView(root)
        refreshHeaderState()
        updatePreviewPill()
        updateTabStyles()
        renderActiveTab()
    }

    override fun onResume() {
        super.onResume()
        refreshHeaderState()
        updatePreviewPill()
    }

    private fun refreshHeaderState() {
        val running = SettleIslandService.instance != null
        statusBadge.text = if (running) "● ACTIVE OVERLAY" else "○ OVERLAY STOPPED"
        statusBadge.setTextColor(if (running) Color.parseColor("#6EE7B7") else Color.parseColor("#94A3B8"))
        toggleServiceBtn.text = if (running) "Stop Island" else "Start Island"
        toggleServiceBtn.setTextColor(if (running) Color.WHITE else Color.parseColor("#081018"))
        toggleServiceBtn.background = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(if (running) Color.parseColor("#EF4444") else Color.parseColor("#7DD3FC"))
        }
    }

    private fun updatePreviewPill() {
        val c = Prefs.read(this)
        val fillAlpha = ((c.glassOpacity.coerceIn(10, 95) / 100f) * 220f).toInt()
        val fillCol = when (c.bg) {
            "glass", "frosted" -> Color.argb(fillAlpha, 22, 28, 40)
            "art" -> Color.argb(210, 42, 30, 56)
            else -> Color.parseColor("#0B0D12")
        }
        val strokeCol = if (c.bg == "glass" || c.bg == "frosted")
            Color.argb(150, 210, 232, 255) else Color.argb(65, 255, 255, 255)

        previewPill.background = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(fillCol)
            setStroke(dp(1), strokeCol)
        }
        previewPill.text = "SETTLE ISLAND  •  ${c.bg.uppercase()} (${c.glassBlurRadius}dp)"
    }

    private fun updateTabStyles() {
        tabButtons.forEachIndexed { idx, tv ->
            val sel = idx == activeTab
            tv.setTextColor(if (sel) Color.parseColor("#09111E") else Color.argb(185, 255, 255, 255))
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(if (sel) Color.parseColor("#93C5FD") else Color.TRANSPARENT)
            }
        }
    }

    private fun renderActiveTab() {
        tabContent.removeAllViews()
        val c = Prefs.read(this)
        when (activeTab) {
            0 -> renderStudioTab(c)
            1 -> renderEffectsTab(c)
            2 -> renderSmartHubTab(c)
            3 -> renderSystemTab(c)
        }
    }

    // TAB 1: STUDIO (Presets, Liquid Glass Optics, Geometry)
    private fun renderStudioTab(c: Prefs.Cfg) {
        val presetCard = addSectionCard("One-Tap Theme Presets", "Instant studio looks with matched glass, blur & motion")
        addChipGrid(
            presetCard,
            listOf(
                "Minimal OLED" to "oled",
                "Liquid Frosted" to "frosted",
                "Album Ambient" to "ambient",
                "Pixel RGB" to "rgb"
            ),
            ""
        ) { mode ->
            when (mode) {
                "oled" -> {
                    put("bg", "black")
                    put("movingGradient", false)
                    put("borderBeam", false)
                    put("notifParticles", "none")
                    put("glassBlurRadius", 0)
                }
                "frosted" -> {
                    put("bg", "glass")
                    put("glassBlurRadius", 44)
                    put("glassOpacity", 42)
                    put("movingGradient", false)
                    put("borderBeam", true)
                }
                "ambient" -> {
                    put("bg", "art")
                    put("showAlbumArt", true)
                    put("waveProgress", true)
                    put("movingGradient", false)
                    put("borderBeam", false)
                }
                "rgb" -> {
                    put("bg", "glass")
                    put("glassBlurRadius", 32)
                    put("movingGradient", true)
                    put("borderBeam", true)
                    put("notifParticles", "pixel_boom")
                }
            }
            updatePreviewPill()
            renderActiveTab()
            toast("Applied preset")
        }

        val glassCard = addSectionCard("Liquid Glass & Blur Optics", "Behind-window blur radius, translucency & ambient glow")
        addChipGrid(
            glassCard,
            listOf("Liquid Glass" to "glass", "OLED Black" to "black", "Album Cover" to "art"),
            c.bg
        ) { bg ->
            put("bg", bg)
            if (bg == "glass" && c.glassBlurRadius == 0) put("glassBlurRadius", 36)
            updatePreviewPill()
            renderActiveTab()
        }

        addSlider(glassCard, "Behind-Window Blur Radius", c.glassBlurRadius, 0, 64, "dp") { v ->
            put("glassBlurRadius", v)
            if (v > 0) put("bg", "glass")
            updatePreviewPill()
        }
        addSlider(glassCard, "Glass Tint Opacity", c.glassOpacity, 10, 95, "%") { v ->
            put("glassOpacity", v)
            put("bg", "glass")
            updatePreviewPill()
        }
        addSlider(glassCard, "Outer Rim Glow", (c.glow * 100f).toInt(), 0, 100, "%") { v ->
            put("glow", v / 100f)
        }

        val geomCard = addSectionCard("Island Position & Scale", "Align with your camera cutout and adjust pill size")
        addToggleRow(geomCard, "Drag-to-Position Mode", "Drag the island directly on screen to move it", c.dragMode) {
            put("dragMode", it)
        }
        addToggleRow(geomCard, "Force Expanded Preview", "Keep island expanded while tuning layout", c.preview) {
            put("preview", it)
        }
        addSlider(geomCard, "Horizontal Position (X)", c.x.toInt(), -220, 220, "px") { put("x", it.toFloat()) }
        addSlider(geomCard, "Vertical Position (Y)", c.y.toInt(), 0, 180, "px") { put("y", it.toFloat()) }
        addSlider(geomCard, "Island Scale", (c.scale * 100f).toInt(), 70, 150, "%") { put("scale", it / 100f) }
        addSlider(geomCard, "Split Gap", c.gap.toInt(), 0, 48, "dp") { put("gap", it.toFloat()) }
    }

    // TAB 2: EFFECTS (Particles, Spark Colors, Waveforms & Shaders)
    private fun renderEffectsTab(c: Prefs.Cfg) {
        val partCard = addSectionCard("Notification Particles", "Choose burst physics when alerts arrive")
        addChipGrid(
            partCard,
            listOf("None" to "none", "Sparks" to "sparks", "Confetti" to "confetti", "Pixelated Boom" to "pixel_boom"),
            c.notifParticles
        ) { style ->
            put("notifParticles", style)
            renderActiveTab()
        }

        addSubLabel(partCard, "Spark & Glow Color")
        addChipGrid(
            partCard,
            listOf("Accent" to "accent", "Gold" to "gold", "Cyan" to "cyan", "Rose" to "rose", "Emerald" to "emerald", "Rainbow" to "rainbow"),
            c.sparkColor
        ) { col ->
            put("sparkColor", col)
            renderActiveTab()
        }

        addSubLabel(partCard, "Trigger Conditions")
        addChipGrid(
            partCard,
            listOf("All Alerts" to "all", "VIP Only" to "vip", "Music Only" to "music"),
            c.particleTriggers
        ) { trig ->
            put("particleTriggers", trig)
            renderActiveTab()
        }

        val motionCard = addSectionCard("Shaders & Music Motion", "Toggle border beams, RGB gradients & audio waveform")
        addToggleRow(motionCard, "Squiggly Waveform Seekbar", "Animated audio wave progress bar in expanded player", c.waveProgress) {
            put("waveProgress", it)
        }
        addToggleRow(motionCard, "Specular Border Beam", "Traveling light highlight along the island rim", c.borderBeam) {
            put("borderBeam", it)
        }
        addToggleRow(motionCard, "RGB Moving Gradient", "Continuous rainbow color cycle across background", c.movingGradient) {
            put("movingGradient", it)
        }
    }

    // TAB 3: SMART HUB (Quick App Dock, Live App Reader, Telemetry & VIP)
    private fun renderSmartHubTab(c: Prefs.Cfg) {
        val dockCard = addSectionCard("Swappable Quick App Dock", "Tap any slot below to assign any app from your phone")
        addToggleRow(dockCard, "Enable Quick App Dock", "Show 4-slot quick launcher row on island", c.quickDockEnabled) {
            put("quickDockEnabled", it)
        }

        val dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(2))
        }
        val curLabels = c.dockLabelsRaw.split("|")
        for (slot in 0 until 4) {
            val pill = TextView(this).apply {
                text = curLabels.getOrNull(slot)?.ifBlank { "SLOT ${slot + 1}" } ?: "SLOT ${slot + 1}"
                setTextColor(Color.WHITE)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.argb(46, 125, 211, 252))
                    setStroke(dp(1), Color.argb(85, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                layoutParams = lp
                setOnClickListener {
                    showAppPickerDialog("Swap Dock Slot ${slot + 1}") { pkg, lbl ->
                        val latest = Prefs.read(this@MainActivity)
                        val pkgs = latest.dockPackagesRaw.split("|").toMutableList()
                        val lbls = latest.dockLabelsRaw.split("|").toMutableList()
                        while (pkgs.size < 4) pkgs.add("")
                        while (lbls.size < 4) lbls.add("APP")
                        val shortTag = lbl.trim().take(6).uppercase().ifEmpty { "APP" }
                        pkgs[slot] = pkg
                        lbls[slot] = shortTag
                        put("dockPackagesRaw", pkgs.joinToString("|"))
                        put("dockLabelsRaw", lbls.joinToString("|"))
                        renderActiveTab()
                        toast("Slot ${slot + 1} set to $lbl")
                    }
                }
            }
            dockRow.addView(pill)
        }
        dockCard.addView(dockRow)

        val readerCard = addSectionCard("Universal Live App Reader", "Surface live telemetry, FPS overlays & progress bars from any app")
        addToggleRow(readerCard, "Read All Active & Progress Apps", "Auto-display ongoing notifications & download progress", c.readAllApps) {
            put("readAllApps", it)
        }

        val watchedInput = makeGlassEditText(
            "Priority app keywords (e.g. amd, scene, devcheck, chrome)",
            c.watchedAppsRaw
        )
        readerCard.addView(watchedInput)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val pickAppBtn = makePillButton("Pick App", Color.argb(65, 147, 197, 253), Color.WHITE) {
            showAppPickerDialog("Add App to Live Reader") { pkg, lbl ->
                val token = lbl.split(" ").firstOrNull()?.lowercase()?.takeIf { it.length >= 3 } ?: pkg.substringAfterLast('.')
                val cur = watchedInput.text.toString().trim()
                val next = if (cur.isEmpty()) token else "$cur, $token"
                watchedInput.setText(next)
                put("watchedAppsRaw", next)
                toast("Added $lbl")
            }
        }
        val saveWatchedBtn = makePillButton("Save List", Color.parseColor("#7DD3FC"), Color.parseColor("#081018")) {
            put("watchedAppsRaw", watchedInput.text.toString().trim())
            toast("Saved watched apps")
        }
        btnRow.addView(pickAppBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        btnRow.addView(saveWatchedBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        readerCard.addView(btnRow)

        val mediaCard = addSectionCard("Media, Telemetry & Smart Tools", "Control album art, network speed / FPS readout & smart utilities")
        addToggleRow(mediaCard, "Show Album Art", "Display album cover thumbnail and background art", c.showAlbumArt) { put("showAlbumArt", it) }
        addToggleRow(mediaCard, "Spinning Album Disc", "Rotate album cover slowly while music plays", c.spinArt) { put("spinArt", it) }
        addToggleRow(mediaCard, "Show Network Speed (KB/s)", "Show live data throughput badge when idle", c.showNetSpeed) { put("showNetSpeed", it) }
        addToggleRow(mediaCard, "Show FPS Pill", "Show real-time refresh rate / FPS readout", c.showFpsPill) { put("showFpsPill", it) }
        addToggleRow(mediaCard, "Smart OTP Code Copier", "Detect 4–8 digit verification codes for 1-tap copy", c.smartOtp) { put("smartOtp", it) }
        addToggleRow(mediaCard, "Quick Clipboard Pocket", "Keep recent copied text accessible from the island", c.clipboardPocket) { put("clipboardPocket", it) }
        addToggleRow(mediaCard, "Screen Recording & Cast Pill", "Show live timer during screen capture or casting", c.screenRecCast) { put("screenRecCast", it) }
        addToggleRow(mediaCard, "Lock-Screen Stealth Outline", "Minimal low-glow outline on lock screen", c.lockDimMode) { put("lockDimMode", it) }

        addSubLabel(mediaCard, "VIP Contact Names (Comma Separated)")
        val vipInput = makeGlassEditText("e.g. Mom, Alex, Boss", c.vipRulesRaw)
        mediaCard.addView(vipInput)
        val saveVip = makePillButton("Save VIP Contacts", Color.argb(55, 255, 255, 255), Color.WHITE) {
            put("vipRulesRaw", vipInput.text.toString().trim())
            toast("Saved VIP list")
        }
        mediaCard.addView(saveVip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
    }

    // TAB 4: SYSTEM (Permissions Checklist & JSON Config Backup)
    private fun renderSystemTab(c: Prefs.Cfg) {
        val permCard = addSectionCard("Required Permissions", "Grant these so Android never blocks or kills the island")

        val canOverlay = Settings.canDrawOverlays(this)
        addPermissionRow(permCard, "Draw Over Other Apps", canOverlay) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val hasNotif = enabledListeners.contains(packageName)
        addPermissionRow(permCard, "Notification & Media Access", hasNotif) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryUnrestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(packageName) == true
        } else true
        addPermissionRow(permCard, "Unrestricted Background Battery", batteryUnrestricted) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        val backupCard = addSectionCard("Config Backup & Restore", "Save or restore your layout, glass sliders, VIPs & dock slots")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val exportBtn = makePillButton("Export JSON", Color.parseColor("#7DD3FC"), Color.parseColor("#081018")) {
            val all = getSharedPreferences("island", Context.MODE_PRIVATE).all
            val obj = org.json.JSONObject()
            for ((k, v) in all) if (v != null) obj.put(k, v)
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland Config", obj.toString(2)))
            toast("Copied JSON backup to clipboard")
        }
        val importBtn = makePillButton("Import Clipboard", Color.argb(55, 255, 255, 255), Color.WHITE) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            try {
                val obj = org.json.JSONObject(raw)
                val ed = getSharedPreferences("island", Context.MODE_PRIVATE).edit()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    when (val v = obj.get(k)) {
                        is Boolean -> ed.putBoolean(k, v)
                        is Int -> ed.putInt(k, v)
                        is Long -> ed.putLong(k, v)
                        is Double -> ed.putFloat(k, v.toFloat())
                        is String -> ed.putString(k, v)
                    }
                }
                ed.apply()
                syncOverlay()
                updatePreviewPill()
                renderActiveTab()
                toast("Restored config from clipboard!")
            } catch (_: Throwable) {
                toast("No valid SettleIsland JSON in clipboard")
            }
        }
        row.addView(exportBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(importBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        backupCard.addView(row)
    }

    private fun runTestTrigger(code: String) {
        val svc = SettleIslandService.instance
        if (svc == null) {
            toast("Tap 'Start Island' at the top first!")
            return
        }
        when (code) {
            "boom" -> svc.testPixelBoom()
            "otp" -> svc.showOtp("Security", "849201")
            "live" -> svc.updateLiveActivity("AMD Radeon Overlay", "84 FPS • 60°C", "LIVE")
            "rec" -> svc.setScreenRec(true)
            "focus" -> svc.startPomodoro(25)
        }
    }

    private fun put(key: String, value: Any) {
        val ed = getSharedPreferences("island", Context.MODE_PRIVATE).edit()
        when (value) {
            is Boolean -> ed.putBoolean(key, value)
            is Int -> ed.putInt(key, value)
            is Float -> ed.putFloat(key, value)
            is Long -> ed.putLong(key, value)
            is String -> ed.putString(key, value)
        }
        ed.apply()
        syncOverlay()
    }

    private fun syncOverlay() {
        try {
            SettleIslandService.instance?.refresh()
            val intent = Intent(this, SettleIslandService::class.java)
            if (SettleIslandService.instance != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            }
        } catch (_: Throwable) {}
    }

    private fun makeGlassCard(
        fillColor: Int = Color.parseColor("#121621"),
        strokeColor: Int = Color.argb(38, 255, 255, 255),
        radiusDp: Int = 22
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(radiusDp).toFloat()
                setColor(fillColor)
                setStroke(dp(1), strokeColor)
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            layoutParams = lp
        }
    }

    private fun addSectionCard(title: String, subtitle: String): LinearLayout {
        val card = makeGlassCard()
        card.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.argb(155, 255, 255, 255))
            textSize = 11.5f
            setPadding(0, dp(2), 0, dp(10))
        })
        tabContent.addView(card)
        return card
    }

    private fun addSubLabel(parent: LinearLayout, label: String) {
        parent.addView(TextView(this).apply {
            text = label
            setTextColor(Color.argb(200, 255, 255, 255))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(6))
        })
    }

    private fun addChipGrid(
        parent: LinearLayout,
        items: List<Pair<String, String>>,
        selectedValue: String,
        onSelect: (String) -> Unit
    ) {
        var row: LinearLayout? = null
        items.forEachIndexed { idx, (label, value) ->
            if (idx % 2 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                parent.addView(row)
            }
            val active = value == selectedValue
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (active) Color.parseColor("#081018") else Color.WHITE)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (active) Color.parseColor("#7DD3FC") else Color.argb(30, 255, 255, 255))
                    setStroke(dp(1), if (active) Color.parseColor("#BAE6FD") else Color.argb(42, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                layoutParams = lp
                setOnClickListener { onSelect(value) }
            }
            row?.addView(chip)
        }
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        current: Int,
        minVal: Int,
        maxVal: Int,
        unit: String,
        onChanged: (Int) -> Unit
    ) {
        val lbl = TextView(this).apply {
            text = "$label: $current$unit"
            setTextColor(Color.argb(230, 255, 255, 255))
            textSize = 12.5f
            setPadding(0, dp(8), 0, dp(4))
        }
        val sb = SeekBar(this).apply {
            max = maxVal - minVal
            progress = (current - minVal).coerceIn(0, maxVal - minVal)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    lbl.text = "$label: $v$unit"
                    if (fromUser) onChanged(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        parent.addView(lbl)
        parent.addView(sb)
    }

    private fun addToggleRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.argb(145, 255, 255, 255))
            textSize = 11f
        })
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol)
        row.addView(sw)
        parent.addView(row)
    }

    private fun addPermissionRow(parent: LinearLayout, title: String, granted: Boolean, onGrant: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        })
        infoCol.addView(TextView(this).apply {
            text = if (granted) "Granted & Active" else "Action Needed"
            setTextColor(if (granted) Color.parseColor("#6EE7B7") else Color.parseColor("#FBBF24"))
            textSize = 11f
        })
        val btn = makePillButton(
            if (granted) "Ready" else "Grant",
            if (granted) Color.argb(40, 110, 231, 183) else Color.parseColor("#7DD3FC"),
            if (granted) Color.parseColor("#6EE7B7") else Color.parseColor("#081018")
        ) { onGrant() }
        row.addView(infoCol)
        row.addView(btn)
        parent.addView(row)
    }

    private fun makeGlassEditText(hintText: String, initial: String): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(115, 255, 255, 255))
            textSize = 12.5f
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(28, 255, 255, 255))
                setStroke(dp(1), Color.argb(45, 255, 255, 255))
            }
        }
    }

    private fun makePillButton(label: String, bgCol: Int, txtCol: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(txtCol)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(bgCol)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun showAppPickerDialog(titleText: String, onPicked: (pkg: String, label: String) -> Unit) {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .map { ri -> ri.activityInfo.packageName to ri.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val searchBox = EditText(this).apply {
            hint = "Search installed apps..."
            setSingleLine(true)
        }
        val listView = ListView(this)
        container.addView(searchBox)
        container.addView(listView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(340)
        ))

        var filtered = apps
        val adapter = object : BaseAdapter() {
            override fun getCount() = filtered.size
            override fun getItem(pos: Int) = filtered[pos]
            override fun getItemId(pos: Int) = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val tv = (convertView as? TextView) ?: TextView(this@MainActivity).apply {
                    setPadding(dp(8), dp(11), dp(8), dp(11))
                    textSize = 13.5f
                }
                val (pkg, lbl) = filtered[pos]
                tv.text = "$lbl\n$pkg"
                return tv
            }
        }
        listView.adapter = adapter

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                filtered = if (q.isEmpty()) apps else apps.filter {
                    it.second.lowercase().contains(q) || it.first.lowercase().contains(q)
                }
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val dlg = AlertDialog.Builder(this)
            .setTitle(titleText)
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()

        listView.setOnItemClickListener { _, _, pos, _ ->
            val (pkg, lbl) = filtered[pos]
            dlg.dismiss()
            onPicked(pkg, lbl)
        }
        dlg.show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
