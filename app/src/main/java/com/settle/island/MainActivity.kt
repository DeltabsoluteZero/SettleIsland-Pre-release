package com.settle.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private var activeTab = 0
    private lateinit var contentContainer: LinearLayout
    private lateinit var statusSubtitle: TextView
    private lateinit var powerButton: MaterialButton

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuGrantHelper.REQ_CODE_SHIZUKU) {
            runOnUiThread {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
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
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermListener)
            Shizuku.addBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurface))
        }

        // ── 1. STANDARD MATERIAL 3 TOP HEADER CARD ─────────────────────────
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "SettleIsland"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface))
        }
        statusSubtitle = TextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        titleCol.addView(titleTv)
        titleCol.addView(statusSubtitle)

        powerButton = MaterialButton(this).apply {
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
        topBar.addView(titleCol)
        topBar.addView(powerButton)
        root.addView(topBar)

        // Compact M3 Quick Trigger Strip
        val testScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val testChips = ChipGroup(this).apply {
            isSingleLine = true
        }
        val triggers = listOf(
            "Test Boom" to "boom",
            "Test OTP" to "otp",
            "Test Live App" to "live",
            "Test Rec" to "rec",
            "Focus 25m" to "focus"
        )
        for ((label, code) in triggers) {
            val chip = Chip(this).apply {
                text = label
                isCheckable = false
                setOnClickListener { runTestTrigger(code) }
            }
            testChips.addView(chip)
        }
        testScroll.addView(testChips)
        root.addView(testScroll)

        // ── 2. SCROLLABLE MATERIAL 3 CONTENT AREA ──────────────────────────
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
        }
        scroll.addView(contentContainer)
        root.addView(scroll)

        // ── 3. STANDARD MATERIAL 3 BOTTOM NAVIGATION BAR ───────────────────
        val bottomNav = BottomNavigationView(this).apply {
            labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_LABELED
            menu.add(Menu.NONE, 0, 0, "Studio").setIcon(android.R.drawable.ic_menu_edit)
            menu.add(Menu.NONE, 1, 1, "Effects").setIcon(android.R.drawable.ic_menu_compass)
            menu.add(Menu.NONE, 2, 2, "Smart Hub").setIcon(android.R.drawable.ic_menu_manage)
            menu.add(Menu.NONE, 3, 3, "System").setIcon(android.R.drawable.ic_menu_preferences)
            setOnItemSelectedListener { item ->
                activeTab = item.itemId
                renderActiveTab()
                true
            }
        }
        root.addView(bottomNav)

        setContentView(root)
        refreshHeaderState()
        renderActiveTab()
    }

    override fun onResume() {
        super.onResume()
        refreshHeaderState()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun refreshHeaderState() {
        val running = SettleIslandService.instance != null
        statusSubtitle.text = if (running) "Overlay active • Material 3" else "Overlay stopped • Tap Start to enable"
        powerButton.text = if (running) "Stop" else "Start"
    }

    private fun renderActiveTab() {
        contentContainer.removeAllViews()
        val c = Prefs.read(this)
        when (activeTab) {
            0 -> renderStudioTab(c)
            1 -> renderEffectsTab(c)
            2 -> renderSmartHubTab(c)
            3 -> renderSystemTab(c)
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 1: STUDIO (Presets, Liquid Glass, Accent, Geometry)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderStudioTab(c: Prefs.Cfg) {
        val presetCard = addM3Card("Theme Presets", "Apply curated Material 3 & Liquid Glass profiles")
        addM3ChipGroup(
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
            renderActiveTab()
            toast("Applied preset")
        }

        val glassCard = addM3Card("Surface & Liquid Glass", "Background style, Android 12+ blur radius & accent color")
        addM3ChipGroup(
            glassCard,
            listOf("Liquid Glass" to "glass", "OLED Black" to "black", "Album Cover" to "art"),
            c.bg
        ) { bg ->
            put("bg", bg)
            if (bg == "glass" && c.glassBlurRadius == 0) put("glassBlurRadius", 36)
            renderActiveTab()
        }

        addSectionHeader(glassCard, "Accent Color")
        addM3ChipGroup(
            glassCard,
            listOf(
                "Sky" to "sky",
                "Violet" to "violet",
                "Emerald" to "emerald",
                "Rose" to "rose",
                "Amber" to "amber",
                "White" to "white"
            ),
            c.accent.lowercase()
        ) { acc ->
            put("accent", acc)
            renderActiveTab()
        }

        addM3Slider(glassCard, "Behind-Window Blur", c.glassBlurRadius, 0, 64, "dp") { v ->
            put("glassBlurRadius", v)
            if (v > 0) put("bg", "glass")
        }
        addM3Slider(glassCard, "Glass Tint Opacity", c.glassOpacity, 10, 95, "%") { v ->
            put("glassOpacity", v)
            put("bg", "glass")
        }
        addM3Slider(glassCard, "Outer Rim Glow", (c.glow * 100f).toInt(), 0, 100, "%") { v ->
            put("glow", v / 100f)
        }

        val geomCard = addM3Card("Position & Scale", "Align with your camera cutout and adjust pill size")
        addM3Switch(geomCard, "Drag-to-Position Mode", "Drag the island directly on screen", c.dragMode) { put("dragMode", it) }
        addM3Switch(geomCard, "Force Expanded Preview", "Keep island expanded while tuning layout", c.preview) { put("preview", it) }
        addM3Slider(geomCard, "Horizontal Offset (X)", c.x.toInt(), -220, 220, "px") { put("x", it.toFloat()) }
        addM3Slider(geomCard, "Vertical Offset (Y)", c.y.toInt(), 0, 180, "px") { put("y", it.toFloat()) }
        addM3Slider(geomCard, "Island Scale", (c.scale * 100f).toInt(), 70, 150, "%") { put("scale", it / 100f) }
        addM3Slider(geomCard, "Split Pill Gap", c.gap.toInt(), 0, 48, "dp") { put("gap", it.toFloat()) }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 2: EFFECTS
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderEffectsTab(c: Prefs.Cfg) {
        val partCard = addM3Card("Notification Particles", "Burst animations when notifications arrive")
        addM3ChipGroup(
            partCard,
            listOf("None" to "none", "Sparks" to "sparks", "Confetti" to "confetti", "Pixelated Boom" to "pixel_boom"),
            c.notifParticles
        ) { style ->
            put("notifParticles", style)
            renderActiveTab()
        }

        addSectionHeader(partCard, "Particle Color")
        addM3ChipGroup(
            partCard,
            listOf("Accent" to "accent", "Gold" to "gold", "Cyan" to "cyan", "Rose" to "rose", "Emerald" to "emerald", "Rainbow" to "rainbow"),
            c.sparkColor
        ) { col ->
            put("sparkColor", col)
            renderActiveTab()
        }

        addSectionHeader(partCard, "Trigger Conditions")
        addM3ChipGroup(
            partCard,
            listOf("All Alerts" to "all", "VIP Only" to "vip", "Music Only" to "music"),
            c.particleTriggers
        ) { trig ->
            put("particleTriggers", trig)
            renderActiveTab()
        }

        val motionCard = addM3Card("Shaders & Music Motion", "Border beams, gradients & audio waveform")
        addM3Switch(motionCard, "Squiggly Waveform Seekbar", "Interactive audio wave progress bar in player", c.waveProgress) { put("waveProgress", it) }
        addM3Switch(motionCard, "Specular Border Beam", "Traveling light highlight along the island rim", c.borderBeam) { put("borderBeam", it) }
        addM3Switch(motionCard, "RGB Moving Gradient", "Continuous rainbow color cycle across background", c.movingGradient) { put("movingGradient", it) }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 3: SMART HUB
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderSmartHubTab(c: Prefs.Cfg) {
        val dockCard = addM3Card("Swappable Quick App Dock", "Tap any slot button to assign any app from your phone")
        addM3Switch(dockCard, "Enable Quick App Dock", "Show 4-slot quick launcher row on island", c.quickDockEnabled) { put("quickDockEnabled", it) }

        val dockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val curLabels = c.dockLabelsRaw.split("|")
        for (slot in 0 until 4) {
            val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = curLabels.getOrNull(slot)?.ifBlank { "S${slot + 1}" } ?: "S${slot + 1}"
                textSize = 11f
                setPadding(dp(4), dp(6), dp(4), dp(6))
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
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
            dockRow.addView(btn)
        }
        dockCard.addView(dockRow)

        val readerCard = addM3Card("Universal Live App Reader", "Show live telemetry, FPS overlays & progress bars from any app")
        addM3Switch(readerCard, "Read All Active & Progress Apps", "Auto-display ongoing notifications & download progress", c.readAllApps) { put("readAllApps", it) }

        val watchedInput = addM3TextField(readerCard, "Priority app keywords (e.g. amd, scene, devcheck)", c.watchedAppsRaw)
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val pickBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Pick App"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                showAppPickerDialog("Add App to Live Reader") { pkg, lbl ->
                    val token = lbl.split(" ").firstOrNull()?.lowercase()?.takeIf { it.length >= 3 } ?: pkg.substringAfterLast('.')
                    val cur = watchedInput.text?.toString()?.trim().orEmpty()
                    val next = if (cur.isEmpty()) token else "$cur, $token"
                    watchedInput.setText(next)
                    put("watchedAppsRaw", next)
                    toast("Added $lbl")
                }
            }
        }
        val saveBtn = MaterialButton(this).apply {
            text = "Save List"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                put("watchedAppsRaw", watchedInput.text?.toString()?.trim().orEmpty())
                toast("Saved watched apps")
            }
        }
        btnRow.addView(pickBtn)
        btnRow.addView(saveBtn)
        readerCard.addView(btnRow)

        val mediaCard = addM3Card("Media, Telemetry & Smart Tools", "Album art, network speed/FPS badge & smart utilities")
        addM3Switch(mediaCard, "Show Album Art", "Display album cover thumbnail and background art", c.showAlbumArt) { put("showAlbumArt", it) }
        addM3Switch(mediaCard, "Spinning Album Disc", "Rotate album cover slowly while music plays", c.spinArt) { put("spinArt", it) }
        addM3Switch(mediaCard, "Show Network Speed (KB/s)", "Show live data throughput badge when idle", c.showNetSpeed) { put("showNetSpeed", it) }
        addM3Switch(mediaCard, "Show FPS Pill", "Show real-time refresh rate / FPS readout", c.showFpsPill) { put("showFpsPill", it) }
        addM3Switch(mediaCard, "Smart OTP Code Copier", "Detect 4–8 digit verification codes for 1-tap copy", c.smartOtp) { put("smartOtp", it) }
        addM3Switch(mediaCard, "Quick Clipboard Pocket", "Keep recent copied text accessible from the island", c.clipboardPocket) { put("clipboardPocket", it) }
        addM3Switch(mediaCard, "Screen Recording & Cast Pill", "Show live timer during screen capture or casting", c.screenRecCast) { put("screenRecCast", it) }
        addM3Switch(mediaCard, "Lock-Screen Stealth Outline", "Minimal low-glow outline on lock screen", c.lockDimMode) { put("lockDimMode", it) }

        val vipInput = addM3TextField(mediaCard, "VIP Contacts (comma separated)", c.vipRulesRaw)
        val saveVipBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Save VIP Contacts"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                put("vipRulesRaw", vipInput.text?.toString()?.trim().orEmpty())
                toast("Saved VIP list")
            }
        }
        mediaCard.addView(saveVipBtn)
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 4: SYSTEM (Shizuku Auto-Grant, Permissions & JSON Backup)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderSystemTab(c: Prefs.Cfg) {
        val shizukuCard = addM3Card("Shizuku & Root Auto-Grant", "Grant Overlay, Notification Access & Battery whitelist in 1 tap")
        val mode = ShizukuGrantHelper.detectMode(this)
        val statusText = when (mode) {
            ShizukuGrantHelper.PrivMode.SHIZUKU_READY -> "Shizuku Connected & Authorized"
            ShizukuGrantHelper.PrivMode.SHIZUKU_NEEDS_AUTH -> "Shizuku Running — Tap Authorize"
            ShizukuGrantHelper.PrivMode.ROOT_READY -> "Root (su) Detected & Ready"
            ShizukuGrantHelper.PrivMode.SHIZUKU_STOPPED -> "Shizuku Installed — Service Not Running"
            ShizukuGrantHelper.PrivMode.NONE -> "Shizuku Not Running (ADB / Manual Available)"
        }
        shizukuCard.addView(TextView(this).apply {
            text = statusText
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorPrimary))
            setPadding(0, 0, 0, dp(10))
        })

        val szRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val primarySzBtn = MaterialButton(this).apply {
            text = when (mode) {
                ShizukuGrantHelper.PrivMode.SHIZUKU_READY,
                ShizukuGrantHelper.PrivMode.ROOT_READY -> "1-Tap Grant All"
                ShizukuGrantHelper.PrivMode.SHIZUKU_NEEDS_AUTH -> "Authorize Shizuku"
                else -> "Open Shizuku"
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { marginEnd = dp(6) }
            setOnClickListener {
                when (mode) {
                    ShizukuGrantHelper.PrivMode.SHIZUKU_READY,
                    ShizukuGrantHelper.PrivMode.ROOT_READY -> {
                        val (_, msg) = ShizukuGrantHelper.grantAllPermissions(this@MainActivity)
                        toast(msg)
                        renderActiveTab()
                    }
                    ShizukuGrantHelper.PrivMode.SHIZUKU_NEEDS_AUTH -> ShizukuGrantHelper.requestShizukuAuth()
                    else -> ShizukuGrantHelper.openShizukuApp(this@MainActivity)
                }
            }
        }
        val adbBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Copy ADB Cmd"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val adbCmd = "adb shell \"" + ShizukuGrantHelper.buildGrantScript(this@MainActivity) + "\""
                cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland ADB Grant", adbCmd))
                toast("Copied ADB grant command")
            }
        }
        szRow.addView(primarySzBtn)
        szRow.addView(adbBtn)
        shizukuCard.addView(szRow)

        val permCard = addM3Card("Required Permissions", "Manual system permission status")
        addPermissionRow(permCard, "Draw Over Other Apps", Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        addPermissionRow(permCard, "Notification & Media Access", enabledListeners.contains(packageName)) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) pm?.isIgnoringBatteryOptimizations(packageName) == true else true
        addPermissionRow(permCard, "Unrestricted Background Battery", batteryOk) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        val backupCard = addM3Card("Config Backup & Restore", "Export or import all settings via JSON clipboard")
        val bRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val exportBtn = MaterialButton(this).apply {
            text = "Export JSON"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                val all = getSharedPreferences("island", Context.MODE_PRIVATE).all
                val obj = org.json.JSONObject()
                for ((k, v) in all) if (v != null) obj.put(k, v)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland Config", obj.toString(2)))
                toast("Copied JSON backup to clipboard")
            }
        }
        val importBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Import JSON"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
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
                    renderActiveTab()
                    toast("Restored config from clipboard")
                } catch (_: Throwable) {
                    toast("No valid JSON found in clipboard")
                }
            }
        }
        bRow.addView(exportBtn)
        bRow.addView(importBtn)
        backupCard.addView(bRow)
    }

    // ═══════════════════════════════════════════════════════════════════════
    // NATIVE MATERIAL 3 COMPONENT BUILDERS
    // ═══════════════════════════════════════════════════════════════════════
    private fun runTestTrigger(code: String) {
        val svc = SettleIslandService.instance
        if (svc == null) {
            toast("Tap Start at the top first")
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

    private fun addM3Card(title: String, subtitle: String): LinearLayout {
        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(1).toFloat()
            strokeWidth = dp(1)
            strokeColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant)
            setCardBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainer))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))
        }
        inner.addView(TextView(this).apply {
            text = title
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface))
        })
        inner.addView(TextView(this).apply {
            text = subtitle
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(2), 0, dp(12))
        })
        card.addView(inner)
        contentContainer.addView(card)
        return inner
    }

    private fun addSectionHeader(parent: LinearLayout, label: String) {
        parent.addView(TextView(this).apply {
            text = label
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(12), 0, dp(6))
        })
    }

    private fun addM3ChipGroup(
        parent: LinearLayout,
        items: List<Pair<String, String>>,
        selectedValue: String,
        onSelect: (String) -> Unit
    ) {
        val group = ChipGroup(this).apply {
            isSingleSelection = true
        }
        for ((label, value) in items) {
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = (value == selectedValue)
                setOnClickListener { onSelect(value) }
            }
            group.addView(chip)
        }
        parent.addView(group)
    }

    private fun addM3Slider(
        parent: LinearLayout,
        label: String,
        current: Int,
        minVal: Int,
        maxVal: Int,
        unit: String,
        onChanged: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val titleTv = TextView(this).apply {
            text = label
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valTv = TextView(this).apply {
            text = "$current$unit"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorPrimary))
        }
        row.addView(titleTv)
        row.addView(valTv)
        parent.addView(row)

        val slider = Slider(this).apply {
            valueFrom = minVal.toFloat()
            valueTo = maxVal.toFloat()
            stepSize = 1f
            value = current.coerceIn(minVal, maxVal).toFloat()
            setLabelFormatter { v -> "${v.toInt()}$unit" }
            addOnChangeListener { _, v, fromUser ->
                val iv = v.toInt()
                valTv.text = "$iv$unit"
                if (fromUser) onChanged(iv)
            }
        }
        parent.addView(slider)
    }

    private fun addM3Switch(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val sw = MaterialSwitch(this).apply {
            text = title
            isChecked = checked
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface))
            setPadding(0, dp(6), 0, dp(2))
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        parent.addView(sw)
        if (subtitle.isNotEmpty()) {
            parent.addView(TextView(this).apply {
                text = subtitle
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, 0, dp(52), dp(8))
            })
        }
    }

    private fun addM3TextField(parent: LinearLayout, hintText: String, initial: String): TextInputEditText {
        val til = TextInputLayout(this).apply {
            hint = hintText
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val et = TextInputEditText(til.context).apply {
            setText(initial)
        }
        til.addView(et)
        parent.addView(til)
        return et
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
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface))
        })
        infoCol.addView(TextView(this).apply {
            text = if (granted) "Granted" else "Not granted"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveAttrColor(
                if (granted) com.google.android.material.R.attr.colorPrimary
                else com.google.android.material.R.attr.colorError
            ))
        })
        val btn = MaterialButton(
            this,
            null,
            if (granted) com.google.android.material.R.attr.materialButtonOutlinedStyle
            else com.google.android.material.R.attr.materialButtonStyle
        ).apply {
            text = if (granted) "Done" else "Grant"
            setOnClickListener { onGrant() }
        }
        row.addView(infoCol)
        row.addView(btn)
        parent.addView(row)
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
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val searchTil = TextInputLayout(this).apply {
            hint = "Search installed apps"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val searchBox = TextInputEditText(searchTil.context).apply {
            setSingleLine(true)
        }
        searchTil.addView(searchBox)

        val listView = ListView(this)
        container.addView(searchTil)
        container.addView(listView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(320)
        ).apply { topMargin = dp(8) })

        var filtered = apps
        val adapter = object : BaseAdapter() {
            override fun getCount() = filtered.size
            override fun getItem(pos: Int) = filtered[pos]
            override fun getItemId(pos: Int) = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val tv = (convertView as? TextView) ?: TextView(this@MainActivity).apply {
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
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

        val dlg = MaterialAlertDialogBuilder(this)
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

    private fun resolveAttrColor(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
