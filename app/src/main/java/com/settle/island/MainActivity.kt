package com.settle.island

import android.animation.ValueAnimator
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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private var activeTab = 0
    private var previewExpanded = false
    private lateinit var tabContent: LinearLayout
    private lateinit var simIsland: LinearLayout
    private lateinit var simTitle: TextView
    private lateinit var simSub: TextView
    private lateinit var simDot: View
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var powerBtn: TextView
    private val tabButtons = mutableListOf<TextView>()

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuGrantHelper.REQ_CODE_SHIZUKU) {
            runOnUiThread {
                if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    val (_, msg) = ShizukuGrantHelper.grantAllPermissions(this)
                    toast(msg)
                } else {
                    toast("Shizuku permission denied")
                }
                if (activeTab == 3) renderActiveTab()
            }
        }
    }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            if (activeTab == 3) renderActiveTab()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermListener)
            Shizuku.addBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}
        window.statusBarColor = Color.parseColor("#06080D")
        window.navigationBarColor = Color.parseColor("#06080D")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#06080D"))
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }

        // ── 1. TOP STUDIO HEADER ───────────────────────────────────────────
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(12))
        }

        val titleStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "SettleIsland"
            setTextColor(Color.WHITE)
            textSize = 23f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        titleRow.addView(TextView(this).apply {
            text = "STUDIO"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(38, 125, 211, 252))
                setStroke(dp(1), Color.argb(85, 125, 211, 252))
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
            layoutParams = lp
        })

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        }
        statusLabel = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusLabel)

        titleStack.addView(titleRow)
        titleStack.addView(statusRow)

        powerBtn = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            attachSpringPress(this)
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
        header.addView(titleStack)
        header.addView(powerBtn)
        root.addView(header)

        // ── 2. INTERACTIVE MINI DYNAMIC ISLAND SIMULATOR ───────────────────
        val stageCard = makeLiquidGlassCard(
            topFill = Color.argb(44, 96, 165, 250),
            botFill = Color.argb(24, 15, 20, 32),
            topStroke = Color.argb(115, 255, 255, 255),
            botStroke = Color.argb(32, 147, 197, 253),
            radiusDp = 26
        ).apply {
            setPadding(dp(14), dp(14), dp(14), dp(12))
        }

        val viewport = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(16), dp(14), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#131D31"),
                    Color.parseColor("#0C101B"),
                    Color.parseColor("#1D1633")
                )
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.argb(45, 255, 255, 255))
            }
        }

        simIsland = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            attachSpringPress(this)
            setOnClickListener {
                previewExpanded = !previewExpanded
                updateSimulatorIsland(animate = true)
            }
        }

        val simTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        simDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
        }
        simTitle = TextView(this).apply {
            text = "SettleIsland Live"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        simTopRow.addView(simDot)
        simTopRow.addView(simTitle)

        simSub = TextView(this).apply {
            text = "Liquid Glass • Tap island to expand/collapse preview"
            setTextColor(Color.argb(180, 226, 232, 240))
            textSize = 11f
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }

        simIsland.addView(simTopRow)
        simIsland.addView(simSub)
        viewport.addView(simIsland, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        stageCard.addView(viewport)

        // Sandbox Trigger Chips
        val testRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val tests = listOf(
            "Boom" to "boom",
            "OTP" to "otp",
            "Live App" to "live",
            "Rec" to "rec",
            "Focus" to "focus"
        )
        for ((lbl, code) in tests) {
            val chip = TextView(this).apply {
                text = lbl
                setTextColor(Color.WHITE)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(8), dp(6), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(Color.argb(34, 255, 255, 255))
                    setStroke(dp(1), Color.argb(55, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                layoutParams = lp
                attachSpringPress(this)
                setOnClickListener { runTestTrigger(code) }
            }
            testRow.addView(chip)
        }
        stageCard.addView(testRow)
        root.addView(stageCard)

        // ── 3. MATERIAL 3 SEGMENTED PILL TAB BAR ───────────────────────────
        val tabShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.parseColor("#10141E"))
                setStroke(dp(1), Color.argb(40, 255, 255, 255))
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, dp(10)) }
            layoutParams = lp
        }

        tabButtons.clear()
        listOf("Studio", "Effects", "Smart Hub", "System").forEachIndexed { idx, name ->
            val tb = TextView(this).apply {
                text = name
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                attachSpringPress(this)
                setOnClickListener {
                    activeTab = idx
                    updateTabStyles()
                    renderActiveTab()
                }
            }
            tabButtons.add(tb)
            tabShell.addView(tb)
        }
        root.addView(tabShell)

        // ── 4. SCROLLABLE STUDIO WORKSPACE ─────────────────────────────────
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
        updateSimulatorIsland(animate = false)
        updateTabStyles()
        renderActiveTab()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshHeaderState()
        updateSimulatorIsland(animate = false)
    }

    private fun resolveAccentInt(acc: String): Int = when (acc.lowercase()) {
        "violet", "purple" -> Color.parseColor("#C084FC")
        "emerald", "green" -> Color.parseColor("#34D399")
        "rose", "pink", "red" -> Color.parseColor("#FB7185")
        "amber", "gold", "orange" -> Color.parseColor("#FBBF24")
        "white" -> Color.WHITE
        else -> Color.parseColor("#38BDF8")
    }

    private fun refreshHeaderState() {
        val running = SettleIslandService.instance != null
        statusLabel.text = if (running) "OVERLAY RUNNING" else "OVERLAY STOPPED"
        statusLabel.setTextColor(if (running) Color.parseColor("#6EE7B7") else Color.parseColor("#94A3B8"))
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (running) Color.parseColor("#34D399") else Color.parseColor("#64748B"))
        }
        powerBtn.text = if (running) "Stop Island" else "Start Island"
        powerBtn.setTextColor(if (running) Color.WHITE else Color.parseColor("#06101C"))
        powerBtn.background = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(if (running) Color.parseColor("#EF4444") else Color.parseColor("#7DD3FC"))
        }
    }

    private fun updateSimulatorIsland(animate: Boolean) {
        val c = Prefs.read(this)
        val accColor = resolveAccentInt(c.accent)
        val fillAlpha = ((c.glassOpacity.coerceIn(12, 95) / 100f) * 225f).toInt()
        val fillTop = when (c.bg) {
            "glass", "frosted" -> Color.argb(fillAlpha, 30, 38, 54)
            "art" -> Color.argb(215, 48, 32, 66)
            else -> Color.parseColor("#090B10")
        }
        val fillBot = when (c.bg) {
            "glass", "frosted" -> Color.argb((fillAlpha * 1.1f).toInt().coerceAtMost(245), 14, 18, 28)
            "art" -> Color.argb(230, 22, 16, 36)
            else -> Color.parseColor("#050609")
        }

        simIsland.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(fillTop, fillBot)
        ).apply {
            cornerRadius = dp(if (previewExpanded) 24 else 99).toFloat()
            setStroke(
                dp(1),
                if (c.bg == "glass" || c.bg == "frosted") Color.argb(165, 224, 242, 254)
                else Color.argb(75, Color.red(accColor), Color.green(accColor), Color.blue(accColor))
            )
        }

        simDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accColor)
        }
        simTitle.text = if (previewExpanded) "Now Playing • Liquid Glass" else "SettleIsland  •  ${c.bg.uppercase()}"
        simSub.text = "Blur ${c.glassBlurRadius}dp • Opacity ${c.glassOpacity}% • Tap to collapse"
        simSub.visibility = if (previewExpanded) View.VISIBLE else View.GONE

        if (animate) {
            simIsland.scaleX = 0.92f
            simIsland.scaleY = 0.92f
            simIsland.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(OvershootInterpolator(1.6f))
                .start()
        }
    }

    private fun updateTabStyles() {
        tabButtons.forEachIndexed { idx, tv ->
            val sel = idx == activeTab
            tv.setTextColor(if (sel) Color.parseColor("#07111F") else Color.argb(185, 255, 255, 255))
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(if (sel) Color.parseColor("#7DD3FC") else Color.TRANSPARENT)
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

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 1: STUDIO
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderStudioTab(c: Prefs.Cfg) {
        val presetCard = addSectionCard("Theme Presets", "One-tap curated studio profiles")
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
            updateSimulatorIsland(animate = true)
            renderActiveTab()
            toast("Applied preset")
        }

        val glassCard = addSectionCard("Liquid Glass & Accent", "Real behind-window blur, glass translucency & accent glow")
        addChipGrid(
            glassCard,
            listOf("Liquid Glass" to "glass", "OLED Black" to "black", "Album Cover" to "art"),
            c.bg
        ) { bg ->
            put("bg", bg)
            if (bg == "glass" && c.glassBlurRadius == 0) put("glassBlurRadius", 36)
            updateSimulatorIsland(animate = true)
            renderActiveTab()
        }

        addSubLabel(glassCard, "Accent Glow Color")
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val swatches = listOf(
            "sky" to Color.parseColor("#38BDF8"),
            "violet" to Color.parseColor("#C084FC"),
            "emerald" to Color.parseColor("#34D399"),
            "rose" to Color.parseColor("#FB7185"),
            "amber" to Color.parseColor("#FBBF24"),
            "white" to Color.WHITE
        )
        for ((name, col) in swatches) {
            val selected = c.accent.equals(name, ignoreCase = true)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(dp(if (selected) 3 else 1), if (selected) Color.WHITE else Color.argb(65, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
                layoutParams = lp
                attachSpringPress(this)
                setOnClickListener {
                    put("accent", name)
                    updateSimulatorIsland(animate = true)
                    renderActiveTab()
                }
            }
            swatchRow.addView(dot)
        }
        glassCard.addView(swatchRow)

        addCapsuleSlider(glassCard, "Behind-Window Blur", c.glassBlurRadius, 0, 64, "dp") { v ->
            put("glassBlurRadius", v)
            if (v > 0) put("bg", "glass")
            updateSimulatorIsland(animate = false)
        }
        addCapsuleSlider(glassCard, "Glass Tint Opacity", c.glassOpacity, 10, 95, "%") { v ->
            put("glassOpacity", v)
            put("bg", "glass")
            updateSimulatorIsland(animate = false)
        }
        addCapsuleSlider(glassCard, "Outer Rim Glow", (c.glow * 100f).toInt(), 0, 100, "%") { v ->
            put("glow", v / 100f)
        }

        val geomCard = addSectionCard("Position & Dimensions", "Align with your camera cutout and adjust pill size")
        addM3SwitchRow(geomCard, "Drag-to-Position Mode", "Drag the island directly on screen to move it", c.dragMode) {
            put("dragMode", it)
        }
        addM3SwitchRow(geomCard, "Force Expanded Preview", "Keep island expanded while tuning layout", c.preview) {
            put("preview", it)
        }
        addCapsuleSlider(geomCard, "Horizontal Offset (X)", c.x.toInt(), -220, 220, "px") { put("x", it.toFloat()) }
        addCapsuleSlider(geomCard, "Vertical Offset (Y)", c.y.toInt(), 0, 180, "px") { put("y", it.toFloat()) }
        addCapsuleSlider(geomCard, "Island Scale", (c.scale * 100f).toInt(), 70, 150, "%") { put("scale", it / 100f) }
        addCapsuleSlider(geomCard, "Split Pill Gap", c.gap.toInt(), 0, 48, "dp") { put("gap", it.toFloat()) }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 2: EFFECTS
    // ═══════════════════════════════════════════════════════════════════════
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

        addSubLabel(partCard, "Spark & Explosion Color")
        addChipGrid(
            partCard,
            listOf("Accent" to "accent", "Gold" to "gold", "Cyan" to "cyan", "Rose" to "rose", "Emerald" to "emerald", "Rainbow" to "rainbow"),
            c.sparkColor
        ) { col ->
            put("sparkColor", col)
            renderActiveTab()
        }

        addSubLabel(partCard, "Trigger Rules")
        addChipGrid(
            partCard,
            listOf("All Alerts" to "all", "VIP Only" to "vip", "Music Only" to "music"),
            c.particleTriggers
        ) { trig ->
            put("particleTriggers", trig)
            renderActiveTab()
        }

        val motionCard = addSectionCard("Shaders & Music Motion", "Toggle border beams, RGB gradients & audio waveform")
        addM3SwitchRow(motionCard, "Squiggly Waveform Seekbar", "Interactive animated audio wave bar in player", c.waveProgress) {
            put("waveProgress", it)
        }
        addM3SwitchRow(motionCard, "Specular Border Beam", "Traveling light highlight along the island rim", c.borderBeam) {
            put("borderBeam", it)
        }
        addM3SwitchRow(motionCard, "RGB Moving Gradient", "Continuous rainbow color cycle across background", c.movingGradient) {
            put("movingGradient", it)
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 3: SMART HUB
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderSmartHubTab(c: Prefs.Cfg) {
        val dockCard = addSectionCard("Swappable Quick App Dock", "Tap any slot below to assign any app from your phone")
        addM3SwitchRow(dockCard, "Enable Quick App Dock", "Show 4-slot quick launcher row on island", c.quickDockEnabled) {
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
                attachSpringPress(this)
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
        addM3SwitchRow(readerCard, "Read All Active & Progress Apps", "Auto-display ongoing notifications & download progress", c.readAllApps) {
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
        addM3SwitchRow(mediaCard, "Show Album Art", "Display album cover thumbnail and background art", c.showAlbumArt) { put("showAlbumArt", it) }
        addM3SwitchRow(mediaCard, "Spinning Album Disc", "Rotate album cover slowly while music plays", c.spinArt) { put("spinArt", it) }
        addM3SwitchRow(mediaCard, "Show Network Speed (KB/s)", "Show live data throughput badge when idle", c.showNetSpeed) { put("showNetSpeed", it) }
        addM3SwitchRow(mediaCard, "Show FPS Pill", "Show real-time refresh rate / FPS readout", c.showFpsPill) { put("showFpsPill", it) }
        addM3SwitchRow(mediaCard, "Smart OTP Code Copier", "Detect 4–8 digit verification codes for 1-tap copy", c.smartOtp) { put("smartOtp", it) }
        addM3SwitchRow(mediaCard, "Quick Clipboard Pocket", "Keep recent copied text accessible from the island", c.clipboardPocket) { put("clipboardPocket", it) }
        addM3SwitchRow(mediaCard, "Screen Recording & Cast Pill", "Show live timer during screen capture or casting", c.screenRecCast) { put("screenRecCast", it) }
        addM3SwitchRow(mediaCard, "Lock-Screen Stealth Outline", "Minimal low-glow outline on lock screen", c.lockDimMode) { put("lockDimMode", it) }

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

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 4: SYSTEM
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderSystemTab(c: Prefs.Cfg) {
        val shizukuCard = addSectionCard("Shizuku & Root Auto-Grant", "Grant Overlay, Notification Access & Battery whitelist in 1 tap")
        val mode = ShizukuGrantHelper.detectMode(this)
        val (statusText, statusCol) = when (mode) {
            ShizukuGrantHelper.PrivMode.SHIZUKU_READY -> "Shizuku Connected & Authorized" to Color.parseColor("#6EE7B7")
            ShizukuGrantHelper.PrivMode.SHIZUKU_NEEDS_AUTH -> "Shizuku Running — Tap Authorize" to Color.parseColor("#FBBF24")
            ShizukuGrantHelper.PrivMode.ROOT_READY -> "Root (su) Detected & Ready" to Color.parseColor("#6EE7B7")
            ShizukuGrantHelper.PrivMode.SHIZUKU_STOPPED -> "Shizuku Installed — Service Not Running" to Color.parseColor("#FBBF24")
            ShizukuGrantHelper.PrivMode.NONE -> "Shizuku Not Running (ADB / Manual Available)" to Color.parseColor("#94A3B8")
        }
        shizukuCard.addView(TextView(this).apply {
            text = "● $statusText"
            setTextColor(statusCol)
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, dp(10))
        })

        val szRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val primarySzBtn = when (mode) {
            ShizukuGrantHelper.PrivMode.SHIZUKU_READY,
            ShizukuGrantHelper.PrivMode.ROOT_READY -> makePillButton("1-Tap Grant All", Color.parseColor("#34D399"), Color.parseColor("#05150E")) {
                val (_, msg) = ShizukuGrantHelper.grantAllPermissions(this)
                toast(msg)
                renderActiveTab()
            }
            ShizukuGrantHelper.PrivMode.SHIZUKU_NEEDS_AUTH -> makePillButton("Authorize Shizuku", Color.parseColor("#7DD3FC"), Color.parseColor("#081018")) {
                ShizukuGrantHelper.requestShizukuAuth()
            }
            else -> makePillButton("Open Shizuku", Color.parseColor("#7DD3FC"), Color.parseColor("#081018")) {
                ShizukuGrantHelper.openShizukuApp(this)
            }
        }
        val adbCopyBtn = makePillButton("Copy ADB Cmd", Color.argb(55, 255, 255, 255), Color.WHITE) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val adbCmd = "adb shell \"" + ShizukuGrantHelper.buildGrantScript(this) + "\""
            cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland ADB Grant", adbCmd))
            toast("Copied ADB grant command to clipboard")
        }
        szRow1.addView(primarySzBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { marginEnd = dp(6) })
        szRow1.addView(adbCopyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        shizukuCard.addView(szRow1)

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
                updateSimulatorIsland(animate = true)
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

    // ═══════════════════════════════════════════════════════════════════════
    // CUSTOM MATERIAL 3 LIQUID-GLASS WIDGET BUILDERS
    // ═══════════════════════════════════════════════════════════════════════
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

    private fun attachSpringPress(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(95L)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(210L)
                        .setInterpolator(OvershootInterpolator(1.8f)).start()
                }
            }
            false
        }
    }

    private fun makeLiquidGlassCard(
        topFill: Int = Color.parseColor("#161C2B"),
        botFill: Int = Color.parseColor("#0E121C"),
        topStroke: Int = Color.argb(62, 255, 255, 255),
        botStroke: Int = Color.argb(18, 255, 255, 255),
        radiusDp: Int = 24
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topFill, botFill)
            ).apply {
                cornerRadius = dp(radiusDp).toFloat()
                setStroke(dp(1), topStroke)
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            layoutParams = lp
        }
    }

    private fun addSectionCard(title: String, subtitle: String): LinearLayout {
        val card = makeLiquidGlassCard()
        card.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.argb(150, 255, 255, 255))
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
                setTextColor(if (active) Color.parseColor("#06101C") else Color.WHITE)
                setPadding(dp(10), dp(11), dp(10), dp(11))
                background = GradientDrawable().apply {
                    cornerRadius = dp(15).toFloat()
                    setColor(if (active) Color.parseColor("#7DD3FC") else Color.argb(26, 255, 255, 255))
                    setStroke(dp(1), if (active) Color.parseColor("#BAE6FD") else Color.argb(45, 255, 255, 255))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                layoutParams = lp
                attachSpringPress(this)
                setOnClickListener { onSelect(value) }
            }
            row?.addView(chip)
        }
    }

    // Custom Material 3 Capsule Slider (No Stock SeekBar)
    private fun addCapsuleSlider(
        parent: LinearLayout,
        label: String,
        current: Int,
        minVal: Int,
        maxVal: Int,
        unit: String,
        onChanged: (Int) -> Unit
    ) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        val titleTv = TextView(this).apply {
            text = label
            setTextColor(Color.argb(230, 255, 255, 255))
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valBadge = TextView(this).apply {
            text = "$current$unit"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(34, 125, 211, 252))
            }
        }
        header.addView(titleTv)
        header.addView(valBadge)
        parent.addView(header)

        var curVal = current.coerceIn(minVal, maxVal)
        val trackHeight = dp(24)
        val trackFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, trackHeight)
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(28, 255, 255, 255))
                setStroke(dp(1), Color.argb(42, 255, 255, 255))
            }
        }

        val fillView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#818CF8"))
            ).apply {
                cornerRadius = dp(99).toFloat()
            }
        }
        trackFrame.addView(fillView, FrameLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.MATCH_PARENT))

        fun syncFill(widthPx: Int) {
            if (widthPx <= 0) return
            val frac = ((curVal - minVal).toFloat() / (maxVal - minVal).coerceAtLeast(1)).coerceIn(0f, 1f)
            val fillW = (dp(20) + (widthPx - dp(20)) * frac).toInt()
            fillView.layoutParams = FrameLayout.LayoutParams(fillW, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        trackFrame.post { syncFill(trackFrame.width) }
        trackFrame.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    val frac = (ev.x / v.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val next = minVal + Math.round(frac * (maxVal - minVal))
                    if (next != curVal) {
                        curVal = next
                        valBadge.text = "$curVal$unit"
                        syncFill(v.width)
                        onChanged(curVal)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
        parent.addView(trackFrame)
    }

    // Custom Spring-Animated Material 3 Pill Switch (No Stock Switch)
    private fun addM3SwitchRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        var isOn = checked
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.argb(145, 255, 255, 255))
            textSize = 11f
        })

        val pillW = dp(50)
        val pillH = dp(28)
        val thumbSize = dp(20)
        val pad = dp(4)

        val switchFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(pillW, pillH)
        }
        val thumb = View(this)
        switchFrame.addView(thumb, FrameLayout.LayoutParams(thumbSize, thumbSize, Gravity.CENTER_VERTICAL))

        fun applyVisual(animate: Boolean) {
            switchFrame.background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(if (isOn) Color.parseColor("#7DD3FC") else Color.argb(34, 255, 255, 255))
                setStroke(dp(1), if (isOn) Color.parseColor("#BAE6FD") else Color.argb(55, 255, 255, 255))
            }
            thumb.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isOn) Color.parseColor("#06101C") else Color.argb(210, 255, 255, 255))
            }
            val targetX = if (isOn) (pillW - thumbSize - pad).toFloat() else pad.toFloat()
            if (animate) {
                thumb.animate().translationX(targetX).setDuration(190L)
                    .setInterpolator(OvershootInterpolator(1.4f)).start()
            } else {
                thumb.translationX = targetX
            }
        }
        applyVisual(animate = false)

        row.setOnClickListener {
            isOn = !isOn
            row.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            applyVisual(animate = true)
            onToggle(isOn)
        }

        row.addView(textCol)
        row.addView(switchFrame)
        parent.addView(row)
    }

    private fun addPermissionRow(parent: LinearLayout, title: String, granted: Boolean, onGrant: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 13.5f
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
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(15).toFloat()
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
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(bgCol)
            }
            attachSpringPress(this)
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
