package com.settle.island

import android.app.Activity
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
import android.view.WindowInsets
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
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
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PICK_FONT = 4102
        private const val REQ_PICK_SFX = 4103
        private const val REQ_EXPORT_JSON = 4104
        private const val REQ_IMPORT_JSON = 4105
        @Volatile private var crashHandlerInstalled = false
    }

    private var activeTab = 0
    private lateinit var contentContainer: LinearLayout
    private lateinit var statusSubtitle: TextView
    private lateinit var powerButton: MaterialButton

    private var latestReleaseTag: String = ""
    private var latestReleaseNotes: String = ""
    private var latestApkUrl: String = ""
    private var updateStatusMsg: String = "Tap Check for Updates to scan GitHub Releases"
    private var isDownloadingUpdate = false

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuGrantHelper.REQ_CODE_SHIZUKU) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Thread {
                    val (_, msg) = ShizukuGrantHelper.grantAllPermissions(applicationContext)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            toast(msg)
                            if (activeTab == 4) renderActiveTab()
                        }
                    }
                }.start()
            } else {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        toast("Shizuku permission denied")
                        if (activeTab == 4) renderActiveTab()
                    }
                }
            }
        }
    }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            if (activeTab == 4) renderActiveTab()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // STARTUP_CRASH_GUARD
        // GLOBAL_CRASH_RECORDER
        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val appCtx = applicationContext
            val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    appCtx.getSharedPreferences("island_crash", Context.MODE_PRIVATE).edit()
                        .putString("last_crash", android.util.Log.getStackTraceString(throwable))
                        .apply()
                } catch (_: Throwable) {}
                prevHandler?.uncaughtException(thread, throwable)
            }
        }
        super.onCreate(savedInstanceState)
        LiquidGlassAppTheme.apply(this)
        try {

        val spInit = getSharedPreferences("island", Context.MODE_PRIVATE)
        val nightPref = spInit.getString("appNightMode", "system") ?: "system"
        val targetNight = when (nightPref) {
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != targetNight) {
            AppCompatDelegate.setDefaultNightMode(targetNight)
        }
        if (spInit.getBoolean("appDynamicColors", true)) {
            DynamicColors.applyToActivityIfAvailable(this)
        }
        

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermListener)
            Shizuku.addBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}

        val activeUiStyle = spInit.getString("appDesignStyle", "opium") ?: "opium"
        if (activeUiStyle == "frosted") {
            try {
                window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                if (Build.VERSION.SDK_INT >= 30) setTranslucent(true)
                if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(120)
            } catch (_: Throwable) {}
        }
        val rootBgColor = when (activeUiStyle) {
            "opium" -> android.graphics.Color.rgb(6, 7, 11)
            "miui" -> android.graphics.Color.rgb(10, 14, 23)
            "frosted" -> android.graphics.Color.argb(90, 14, 18, 28)
            "oneplus" -> android.graphics.Color.rgb(9, 9, 11)
            else -> resolveAttrColor(com.google.android.material.R.attr.colorSurface)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(rootBgColor)
        }

        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            insets
        }

        // ── 1. STYLE-AWARE HERO HEADER ─────────────────────────────────────
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(34), dp(20), dp(10))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eyebrowBadge = TextView(this).apply {
            text = when (activeUiStyle) {
                "oneplus" -> "NEVER SETTLE • OXYGEN"
                "miui" -> "HYPEROS • CONTROL"
                "frosted" -> "MATTE FROSTED UI"
                "opium" -> "THE OPIUM EDITION"
                else -> "MATERIAL YOU"
            }
            textSize = 10.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            letterSpacing = 0.14f
            setTextColor(when (activeUiStyle) {
                "oneplus" -> android.graphics.Color.rgb(235, 0, 40)
                "miui" -> android.graphics.Color.rgb(56, 189, 248)
                "frosted" -> android.graphics.Color.argb(215, 226, 232, 240)
                "opium" -> android.graphics.Color.rgb(167, 139, 250)
                else -> resolveAttrColor(com.google.android.material.R.attr.colorPrimary)
            })
        }
        val titleTv = TextView(this).apply {
            text = "SettleIsland"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
            setTextColor(if (activeUiStyle == "default") resolveAttrColor(com.google.android.material.R.attr.colorOnSurface) else android.graphics.Color.WHITE)
            setOnClickListener {
                val (badge, msg, col) = when (activeUiStyle) {
                    "oneplus" -> Triple("NEVER SETTLE", "OxygenOS / ColorOS Mode", android.graphics.Color.rgb(235, 0, 40))
                    "miui" -> Triple("HYPEROS", "MIUI / HyperOS Control Style", android.graphics.Color.rgb(56, 189, 248))
                    "frosted" -> Triple("FROSTED", "Matte Frosted Glass UI", android.graphics.Color.rgb(226, 232, 240))
                    "opium" -> Triple("OPIUM", "The Opium Obsidian Edition", android.graphics.Color.rgb(167, 139, 250))
                    else -> Triple("MATERIAL 3", "Material You Dynamic", android.graphics.Color.rgb(96, 165, 250))
                }
                IslandView.triggerHardwarePopIn(badge, msg, col, -1f)
                toast("$badge — $msg (Hold title to switch style)")
            }
            setOnLongClickListener {
                val order = listOf("opium", "miui", "default", "frosted", "oneplus")
                val next = order[(order.indexOf(activeUiStyle) + 1) % order.size]
                spInit.edit().putString("appDesignStyle", next).apply()
                LiquidGlassAppTheme.setEnabled(this@MainActivity, false)
                recreate()
                true
            }
        }
        statusSubtitle = TextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        titleCol.addView(eyebrowBadge)
        titleCol.addView(titleTv)
        titleCol.addView(statusSubtitle)

        powerButton = MaterialButton(this).apply {
            val btnTint = when (activeUiStyle) {
                "opium" -> android.graphics.Color.rgb(124, 58, 237)
                "miui" -> android.graphics.Color.rgb(14, 165, 233)
                "frosted" -> android.graphics.Color.argb(185, 226, 232, 240)
                "oneplus" -> android.graphics.Color.rgb(235, 0, 40)
                else -> null
            }
            if (btnTint != null) {
                backgroundTintList = android.content.res.ColorStateList.valueOf(btnTint)
                setTextColor(if (activeUiStyle == "frosted") android.graphics.Color.rgb(15, 23, 42) else android.graphics.Color.WHITE)
            }
            cornerRadius = when (activeUiStyle) {
                "oneplus" -> dp(10)
                "miui" -> dp(24)
                else -> dp(18)
            }
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    toast("Grant 'Display over other apps' first")
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    return@setOnClickListener
                }
                val svc = SettleIslandService.instance
                val running = SettleIslandService.isOverlayActive || (SettleIslandService.instance?.isViewAttached() == true)
                if (running) {
                    Prefs.sp(this@MainActivity).edit().putBoolean("enabled", false).apply()
                    svc?.disableOverlay()
                    toast("SettleIsland stopped")
                } else {
                    Prefs.sp(this@MainActivity).edit().putBoolean("enabled", true).apply()
                    startIslandService(true)
                }
                try {
                    android.service.quicksettings.TileService.requestListeningState(
                        this@MainActivity,
                        android.content.ComponentName(this@MainActivity, IslandTileService::class.java)
                    )
                } catch (_: Throwable) {}
                refreshHeaderState()
                root.postDelayed({ refreshHeaderState() }, 200L)
                root.postDelayed({ refreshHeaderState() }, 600L)
            }
        }
        topBar.addView(titleCol)
        topBar.addView(powerButton)
        root.addView(topBar)

        // ── 1B. QUICK ACTION BENTO GRID (for Opium/MIUI/Frosted/OnePlus) or Strip (for Material 3) ──
        if (activeUiStyle == "default") {
            val testScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(dp(16), 0, dp(16), dp(8))
            }
            val testChips = ChipGroup(this).apply { isSingleLine = true }
            val triggers = listOf(
                "Scan Nearby" to "scan", "Test Timer" to "timer", "Test Nav" to "nav",
                "Test Boom" to "boom", "Test OTP" to "otp", "Test Live App" to "live",
                "Test Rec" to "rec", "Focus 25m" to "focus"
            )
            for ((label, code) in triggers) {
                testChips.addView(Chip(this).apply {
                    text = label; isCheckable = false
                    setOnClickListener { runTestTrigger(code) }
                })
            }
            testScroll.addView(testChips)
            root.addView(testScroll)
        } else {
            val bentoGrid = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), 0, dp(16), dp(10))
            }
            val quickBento = listOf(
                "Scan" to "scan",
                "Timer" to "timer",
                "OTP" to "otp",
                "Focus" to "focus"
            )
            for ((idx, pair) in quickBento.withIndex()) {
                val (lbl, code) = pair
                val tile = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = lbl
                    isAllCaps = false
                    isSingleLine = true
                    textSize = 12.5f
                    insetTop = 0; insetBottom = 0
                    cornerRadius = when (activeUiStyle) {
                        "oneplus" -> dp(10)
                        "miui" -> dp(20)
                        else -> dp(16)
                    }
                    setTextColor(android.graphics.Color.WHITE)
                    val tileBg = when (activeUiStyle) {
                        "miui" -> android.graphics.Color.rgb(22, 30, 48)
                        "frosted" -> android.graphics.Color.argb(110, 32, 42, 62)
                        "oneplus" -> android.graphics.Color.rgb(22, 22, 26)
                        else -> android.graphics.Color.rgb(18, 21, 32)
                    }
                    backgroundTintList = android.content.res.ColorStateList.valueOf(tileBg)
                    strokeColor = android.content.res.ColorStateList.valueOf(when (activeUiStyle) {
                        "oneplus" -> android.graphics.Color.argb(130, 235, 0, 40)
                        "miui" -> android.graphics.Color.argb(110, 56, 189, 248)
                        "frosted" -> android.graphics.Color.argb(110, 255, 255, 255)
                        else -> android.graphics.Color.argb(85, 167, 139, 250)
                    })
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx < quickBento.lastIndex) marginEnd = dp(6)
                    }
                    setOnClickListener { runTestTrigger(code) }
                }
                bentoGrid.addView(tile)
            }
            root.addView(bentoGrid)
        }

        // ── 2. SCROLLABLE TAB CONTENT ──────────────────────────────────────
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

        // ── 3. FLOATING PILL NAV (for Opium/MIUI/Frosted/OnePlus) or Docked M3 Nav ──
        val bottomNav = BottomNavigationView(this).apply {
            labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_LABELED
            menu.add(Menu.NONE, 0, 0, "Studio").setIcon(android.R.drawable.ic_menu_edit)
            menu.add(Menu.NONE, 1, 1, "Effects").setIcon(android.R.drawable.ic_menu_compass)
            menu.add(Menu.NONE, 2, 2, "Hub").setIcon(android.R.drawable.ic_menu_manage)
            menu.add(Menu.NONE, 3, 3, "Updates").setIcon(android.R.drawable.stat_sys_download_done)
            menu.add(Menu.NONE, 4, 4, "System").setIcon(android.R.drawable.ic_menu_preferences)
            setOnItemSelectedListener { item ->
                activeTab = item.itemId
                renderActiveTab()
                true
            }
            if (activeUiStyle != "default") {
                val pillBg = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(28).toFloat()
                    setColor(when (activeUiStyle) {
                        "miui" -> android.graphics.Color.rgb(18, 24, 38)
                        "frosted" -> android.graphics.Color.argb(145, 22, 28, 44)
                        "oneplus" -> android.graphics.Color.rgb(18, 18, 20)
                        else -> android.graphics.Color.rgb(15, 17, 25)
                    })
                    setStroke(dp(1), when (activeUiStyle) {
                        "oneplus" -> android.graphics.Color.argb(135, 235, 0, 40)
                        "miui" -> android.graphics.Color.argb(95, 56, 189, 248)
                        "frosted" -> android.graphics.Color.argb(110, 255, 255, 255)
                        else -> android.graphics.Color.argb(75, 167, 139, 250)
                    })
                }
                background = pillBg
                clipToOutline = true
                elevation = dp(8).toFloat()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(dp(14), dp(4), dp(14), dp(10))
                }
            }
        }
        root.addView(bottomNav)

        setContentView(root)
        refreshHeaderState()
        renderActiveTab()
        if (Prefs.read(this).autoScanUpdates) checkGitHubUpdates(silent = true)
        if (!Prefs.sp(this).getBoolean("tutorial_done", false)) {
            root.post { if (!isFinishing && !isDestroyed) showInteractiveTutorial(0) }
        }
    
        } catch (t: Throwable) {
            if (t is ClassCastException) {
                // Auto-clear type-mismatched SharedPreferences and recreate cleanly
                Prefs.sp(this).edit().clear().apply()
                recreate()
                return
            }
            val tv = android.widget.TextView(this).apply {
                text = "SettleIsland Startup Error:\n\n" + android.util.Log.getStackTraceString(t)
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(android.graphics.Color.parseColor("#111827"))
                setPadding(40, 80, 40, 80)
                textSize = 12f
                setTextIsSelectable(true)
            }
            val sv = android.widget.ScrollView(this).apply { addView(tv) }
            setContentView(sv)
        }
    }

    override fun onResume() {
        attachOemHealthCardIfNeeded()
        attachWave5ToolsCardIfNeeded()
        super.onResume()
        LiquidGlassAppTheme.apply(this)
        refreshHeaderState()
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        } catch (_: Throwable) {}
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_FONT && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val outFile = File(filesDir, "custom_font.ttf")
                contentResolver.openInputStream(uri)?.use { inp ->
                    outFile.outputStream().use { out -> inp.copyTo(out) }
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Custom Font"
                put("font", "custom")
                put("customFontName", name)
                put("customFontRev", System.currentTimeMillis())
                renderActiveTab()
                toast("Loaded font: $name")
            } catch (t: Throwable) {
                toast("Font import failed: ${t.message}")
            }
        } else if (requestCode == REQ_PICK_SFX && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val outFile = File(filesDir, "custom_notif_sfx.audio")
                contentResolver.openInputStream(uri)?.use { inp ->
                    outFile.outputStream().use { out -> inp.copyTo(out) }
                }
                var displayName = ""
                try {
                    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                        if (cur.moveToFirst()) displayName = cur.getString(0).orEmpty()
                    }
                } catch (_: Throwable) {}
                if (displayName.isBlank()) {
                    displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Custom SFX"
                }
                put("customNotifSfxEnabled", true)
                put("customNotifSfxName", displayName)
                renderActiveTab()
                val sfxErr = SettleIslandService.playCustomNotifSfx(this, forcePreview = true)
                toast(if (sfxErr == null) "Loaded SFX: $displayName" else "Loaded $displayName, but: $sfxErr")
            } catch (t: Throwable) {
                toast("Audio import failed: ${t.message}")
            }
        } else if (requestCode == REQ_EXPORT_JSON && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(Prefs.exportJson(this).toByteArray(Charsets.UTF_8))
                }
                toast("Saved config JSON file")
            } catch (t: Throwable) {
                toast("Export failed: ${t.message}")
            }
        } else if (requestCode == REQ_IMPORT_JSON && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (Prefs.importJson(this, raw)) {
                    syncOverlay()
                    renderActiveTab()
                    toast("Restored config from JSON file")
                } else {
                    toast("Invalid JSON config file")
                }
            } catch (t: Throwable) {
                toast("Import failed: ${t.message}")
            }
        }
    }

    private fun refreshHeaderState() {
        val running = SettleIslandService.isOverlayActive || (SettleIslandService.instance?.isViewAttached() == true)
        statusSubtitle.text = if (running) "Overlay active - Material 3" else "Overlay stopped - Tap Start to enable"
        powerButton.text = if (running) "Stop" else "Start"
    }

    private fun renderActiveTab() {
        contentContainer.removeAllViews()
        val c = Prefs.read(this)
        when (activeTab) {
            0 -> renderStudioTab(c)
            1 -> renderEffectsTab(c)
            2 -> renderSmartHubTab(c)
            3 -> renderUpdatesTab(c)
            4 -> renderSystemTab(c)
        }
        LiquidGlassAppTheme.apply(this)
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 0: STUDIO (Presets, Surface, Album Sync Color, Fonts & Geometry)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderStudioTab(c: Prefs.Cfg) {
        // ── INTERACTIVE LIVE STUDIO PREVIEW CARD ───────────────────────────
        val previewCard = addM3Card("Live Island Preview", "Tap preview pill or test a live state right below")
        addM3ChipGroup(
            previewCard,
            listOf("Demo Media" to "demo", "Timer" to "timer", "OTP" to "otp", "Boom" to "boom"),
            ""
        ) { trigger ->
            if (trigger == "demo") {
                val next = !Prefs.read(this).preview
                put("preview", next)
            } else {
                runTestTrigger(trigger)
            }
        }
        var previewOpen = false
        val previewPill = MaterialCardView(this).apply {
            radius = dp(24).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = dp(1)
            strokeColor = resolveAttrColor(com.google.android.material.R.attr.colorOutline)
            setCardBackgroundColor(
                if (c.bg == "glass" || c.bg == "frosted")
                    resolveAttrColor(com.google.android.material.R.attr.colorSecondaryContainer)
                else
                    resolveAttrColor(com.google.android.material.R.attr.colorSurfaceVariant)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val previewInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val previewTitle = TextView(this).apply {
            text = "SettleIsland  |  ${c.bg.uppercase()}  |  ${c.viz.uppercase()}"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(
                if (c.bg == "glass" || c.bg == "frosted")
                    resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer)
                else
                    resolveAttrColor(com.google.android.material.R.attr.colorOnSurface)
            )
            typeface = when (c.font.lowercase()) {
                "mono" -> android.graphics.Typeface.MONOSPACE
                "serif" -> android.graphics.Typeface.SERIF
                else -> android.graphics.Typeface.SANS_SERIF
            }
        }
        val previewSub = TextView(this).apply {
            text = "Blur ${c.glassBlurRadius}dp - Opacity ${c.glassOpacity}% - Accent: ${c.accent.uppercase()} - Tap to collapse"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(
                if (c.bg == "glass" || c.bg == "frosted")
                    resolveAttrColor(com.google.android.material.R.attr.colorOnSecondaryContainer)
                else
                    resolveAttrColor(com.google.android.material.R.attr.colorOnSurface)
            )
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }
        previewInner.addView(previewTitle)
        previewInner.addView(previewSub)
        previewPill.addView(previewInner)
        previewPill.setOnClickListener {
            previewOpen = !previewOpen
            previewSub.visibility = if (previewOpen) View.VISIBLE else View.GONE
        }
        previewCard.addView(previewPill)

        // ── DEDICATED LIQUID GLASS ON/OFF CARD ─────────────────────────────
        val lgOn = (c.bg == "glass" || c.bg == "frosted")
        val lgCard = addM3Card("Liquid Glass", "Crystal-clear optical refraction, behind-window blur & curved bevel")
        addM3Switch(lgCard, "Enable Liquid Glass", "Turn translucent refractive glass on or off", lgOn) { enabled ->
            if (enabled) {
                put("bg", "glass")
                if (c.glassBlurRadius < 10) put("glassBlurRadius", 50)
                if (c.glassOpacity > 45) put("glassOpacity", 18)
            } else {
                put("bg", "black")
            }
            renderActiveTab()
        }
        addM3Slider(lgCard, "Behind-Window Blur", c.glassBlurRadius, 0, 64, "dp") { v ->
            put("glassBlurRadius", v)
            if (v > 0) put("bg", "glass")
        }
        addM3Slider(lgCard, "Glass Tint Opacity", c.glassOpacity, 5, 95, "%") { v ->
            put("glassOpacity", v)
            put("bg", "glass")
        }
        val crossBlurSupported = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(android.view.WindowManager::class.java)?.isCrossWindowBlurEnabled == true)
        } else false
        lgCard.addView(TextView(this).apply {
            text = if (crossBlurSupported) {
                "Hardware Cross-Window Blur: Supported & Active"
            } else {
                "Hardware Cross-Window Blur: Blocked by ROM / Battery Saver (using optical frost)"
            }
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(if (crossBlurSupported) android.graphics.Color.rgb(52, 211, 153) else android.graphics.Color.rgb(251, 191, 36))
            setPadding(0, dp(6), 0, dp(4))
        })
        if (!crossBlurSupported && Build.VERSION.SDK_INT >= 31) {
            lgCard.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Open Developer Options (Check Window Blurs)"
                isAllCaps = false
                setOnClickListener {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    } catch (_: Throwable) {
                        toast("Enable Developer Options in Android Settings first")
                    }
                }
            })
        }

        // ── APP THEME & MATERIAL YOU ON/OFF CARD ───────────────────────────
        val spTheme = getSharedPreferences("island", Context.MODE_PRIVATE)
        val nightPref = spTheme.getString("appNightMode", "system") ?: "system"
        val dynEnabled = spTheme.getBoolean("appDynamicColors", true)
        val isDarkNow = when (nightPref) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val appThemeCard = addM3Card("App Theme & Material You", "Toggle Dark Mode and wallpaper-based Material 3 colors")
        addM3Switch(appThemeCard, "Dark Theme", "Switch SettleIsland app between Dark and Light mode", isDarkNow) { darkOn ->
            val modeStr = if (darkOn) "dark" else "light"
            spTheme.edit().putString("appNightMode", modeStr).apply()
            AppCompatDelegate.setDefaultNightMode(
                if (darkOn) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
            recreate()
        }
        addM3Switch(appThemeCard, "Material You Dynamic Colors", "Tint app surfaces from your wallpaper palette", dynEnabled) { dynOn ->
            spTheme.edit().putBoolean("appDynamicColors", dynOn).apply()
            recreate()
        }
        val designStyle = spTheme.getString("appDesignStyle", "opium") ?: "opium"
        addSectionHeader(appThemeCard, "App Design Style")
        addM3ChipGroup(
            appThemeCard,
            listOf(
                "1. Opium" to "opium",
                "2. MIUI / HyperOS" to "miui",
                "3. Material 3" to "default",
                "4. Frosted Glass" to "frosted",
                "5. Oppo / OnePlus" to "oneplus"
            ),
            designStyle
        ) { sel ->
            spTheme.edit().putString("appDesignStyle", sel).apply()
            LiquidGlassAppTheme.setEnabled(this@MainActivity, false)
            recreate()
        }
        addSectionHeader(appThemeCard, "Theme Mode")
        addM3ChipGroup(
            appThemeCard,
            listOf("Follow System" to "system", "Dark" to "dark", "Light" to "light"),
            nightPref
        ) { sel ->
            spTheme.edit().putString("appNightMode", sel).apply()
            AppCompatDelegate.setDefaultNightMode(
                when (sel) {
                    "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
            recreate()
        }

        val presetCard = addM3Card("Theme Presets", "Apply curated Material 3, Album Sync & Liquid Glass profiles")
        addM3ChipGroup(
            presetCard,
            listOf(
                "Minimal OLED" to "oled",
                "Liquid Frosted" to "frosted",
                "Album Poster" to "ambient",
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
                    put("glassBlurRadius", 52)
                    put("glassOpacity", 16)
                    put("movingGradient", false)
                    put("borderBeam", true)
                }
                "ambient" -> {
                    put("bg", "art")
                    put("accent", "art")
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

        val glassCard = addM3Card("Surface, Album Sync & Liquid Glass", "Background style, Album Sync accent color, blur & typography")
        addM3ChipGroup(
            glassCard,
            listOf(
                "Liquid Glass" to "glass",
                "Album Cover" to "art",
                "OLED Black" to "black",
                "Gradient" to "gradient"
            ),
            c.bg
        ) { bg ->
            put("bg", bg)
            if (bg == "glass" && c.glassBlurRadius == 0) put("glassBlurRadius", 50)
            renderActiveTab()
        }

        addSectionHeader(glassCard, "Accent & Album Sync Color")
        addM3ChipGroup(
            glassCard,
            listOf(
                "Album Sync" to "art",
                "Dynamic" to "dynamic",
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
            if (acc == "art") put("showAlbumArt", true)
            renderActiveTab()
        }

        addSectionHeader(glassCard, "Island Shape")
        addM3ChipGroup(
            glassCard,
            Prefs.Shape.values().map { it.label to it.key },
            c.shape.key
        ) { sh ->
            put("shape", sh)
            put("gap", Prefs.Shape.of(sh).gap)
            renderActiveTab()
        }

        addSectionHeader(glassCard, "Font Style")
        val fontChipItems = mutableListOf(
            "Sans" to "sans",
            "Mono" to "mono",
            "Serif" to "serif",
            "Rounded" to "rounded"
        )
        if (c.customFontName.isNotBlank()) {
            fontChipItems.add("Custom (${c.customFontName.take(10)})" to "custom")
        }
        addM3ChipGroup(glassCard, fontChipItems, c.font.lowercase()) { fnt ->
            put("font", fnt)
            renderActiveTab()
        }

        val importFontBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = if (c.customFontName.isNotBlank()) "Change Custom Font (${c.customFontName})" else "Import Custom Font (.ttf / .otf)"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
            setOnClickListener {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                @Suppress("DEPRECATION")
                startActivityForResult(pick, REQ_PICK_FONT)
            }
        }
        glassCard.addView(importFontBtn)

        addM3Slider(glassCard, "Behind-Window Blur", c.glassBlurRadius, 0, 64, "dp") { v ->
            put("glassBlurRadius", v)
            if (v > 0) put("bg", "glass")
        }
        addM3Slider(glassCard, "Glass Tint Opacity", c.glassOpacity, 5, 95, "%") { v ->
            put("glassOpacity", v)
            put("bg", "glass")
        }
        addM3Slider(glassCard, "Outer Rim Glow", (c.glow * 100f).toInt(), 0, 100, "%") { v ->
            put("glow", v.toFloat())
        }

        val geomCard = addM3Card("Position & Scale", "Align with your camera cutout and adjust pill size")
        val autoCutoutBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Auto-Snap to Camera Cutout"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            setOnClickListener {
                snapToCameraCutout()
            }
        }
        geomCard.addView(autoCutoutBtn)
        addM3Switch(geomCard, "Drag-to-Position Mode", "Drag the island directly on screen", c.dragMode) { put("dragMode", it) }
        addM3Switch(geomCard, "Force Expanded Preview", "Keep island expanded while tuning layout", c.preview) { put("preview", it) }
        addM3Slider(geomCard, "Horizontal Offset (X)", c.x.toInt(), -220, 220, "px") { put("x", it.toFloat()) }
        addM3Slider(geomCard, "Vertical Offset (Y)", c.y.toInt(), 0, 180, "px") { put("y", it.toFloat()) }
        addM3Slider(geomCard, "Island Scale", (c.scale * 100f).toInt(), 70, 150, "%") { put("size", it.toFloat()) }
        addM3Slider(geomCard, "Camera Gap", c.gap.toInt(), 0, 140, "dp") { put("gap", it.toFloat()) }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 1: EFFECTS (Particles, Visualizer, Shaders & Motion)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderEffectsTab(c: Prefs.Cfg) {

        // ── INTERACTIVE ANIMATION CURVES CARD (Expand / Appear / Split) ────
        val curveCard = addM3Card("Animation Curves", "Pick a smooth cubic template or tune custom spring/bezier motion")
        addM3ChipGroup(
            curveCard,
            listOf(
                "Silk Cubic" to "silk_cubic",
                "Snappy Expo" to "snappy_expo",
                "Soft Cushion" to "soft_cushion",
                "iOS Spring" to "ios_spring",
                "Custom Cubic" to "custom_cubic"
            ),
            c.animCurveTemplate
        ) { tpl ->
            put("animCurveTemplate", tpl)
            renderActiveTab()
        }
        var curveMode = "expand"
        val curveGraph = object : View(this) {
            private val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            private val guidePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(5).toFloat(), dp(5).toFloat()), 0f)
            }
            private val curvePath = android.graphics.Path()
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cfgNow = Prefs.read(this@MainActivity)
                val (bounceVal, snapVal) = when (curveMode) {
                    "appear" -> cfgNow.animAppearBounce to cfgNow.animAppearSnap
                    "split" -> cfgNow.animSplitBounce to cfgNow.animSplitSnap
                    else -> cfgNow.animExpandBounce to cfgNow.animExpandSnap
                }
                val w = width.toFloat()
                val h = height.toFloat()
                val padX = dp(14).toFloat()
                val padTop = dp(18).toFloat()
                val padBot = dp(14).toFloat()
                val targetY = padTop + (h - padTop - padBot) * 0.28f
                guidePaint.color = resolveAttrColor(com.google.android.material.R.attr.colorOutline)
                canvas.drawLine(padX, targetY, w - padX, targetY, guidePaint)

                curvePath.reset()
                val steps = 110
                if (cfgNow.animCurveTemplate == "ios_spring") {
                    val zeta = (1.02f - (bounceVal / 100f) * 0.78f).coerceIn(0.24f, 1.05f)
                    val k = snapVal.coerceIn(160, 700).toFloat()
                    val cDamp = 2f * zeta * kotlin.math.sqrt(k)
                    var pos = 0f
                    var vel = 0f
                    val dt = 0.006f
                    for (i in 0..steps) {
                        val x = padX + (w - padX * 2f) * (i.toFloat() / steps.toFloat())
                        val y = (h - padBot) - (h - padBot - targetY) * pos
                        if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                        val a = (1f - pos) * k - vel * cDamp
                        vel += a * dt
                        pos += vel * dt
                    }
                } else {
                    val (x1, y1, x2, y2) = when (cfgNow.animCurveTemplate) {
                        "snappy_expo" -> listOf(0.16f, 1.0f, 0.30f, 1.0f)
                        "soft_cushion" -> listOf(0.25f, 0.90f, 0.35f, 1.0f)
                        "custom_cubic" -> listOf(
                            cfgNow.cubicX1.coerceIn(0.01f, 0.99f), cfgNow.cubicY1.coerceIn(0f, 1.5f),
                            cfgNow.cubicX2.coerceIn(0.01f, 0.99f), cfgNow.cubicY2.coerceIn(0f, 1.5f)
                        )
                        else -> listOf(0.22f, 1.0f, 0.36f, 1.0f)
                    }
                    val interp = android.view.animation.PathInterpolator(x1, y1, x2, y2)
                    for (i in 0..steps) {
                        val tNorm = i.toFloat() / steps.toFloat()
                        val pos = interp.getInterpolation(tNorm)
                        val x = padX + (w - padX * 2f) * tNorm
                        val y = (h - padBot) - (h - padBot - targetY) * pos
                        if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                    }
                }
                linePaint.color = resolveAttrColor(com.google.android.material.R.attr.colorPrimary)
                canvas.drawPath(curvePath, linePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            }
            setBackgroundColor(android.graphics.Color.argb(26, 128, 138, 160))
        }

        val curveSlidersHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildCurveSliders() {
            curveSlidersHost.removeAllViews()
            val cur = Prefs.read(this)
            val (bKey, sKey, bCur, sCur) = when (curveMode) {
                "appear" -> listOf("animAppearBounce", "animAppearSnap", cur.animAppearBounce, cur.animAppearSnap)
                "split" -> listOf("animSplitBounce", "animSplitSnap", cur.animSplitBounce, cur.animSplitSnap)
                else -> listOf("animExpandBounce", "animExpandSnap", cur.animExpandBounce, cur.animExpandSnap)
            }
            addM3Slider(curveSlidersHost, "Bounce", bCur as Int, 0, 80, "%") { v ->
                put(bKey as String, v)
                curveGraph.invalidate()
            }
            addM3Slider(curveSlidersHost, "Snap", sCur as Int, 180, 650, "") { v ->
                put(sKey as String, v)
                curveGraph.invalidate()
            }
            addM3Slider(curveSlidersHost, "Wobble Strength", cur.wobbleStrengthPct, 0, 220, "%") { v ->
                put("wobbleStrengthPct", v)
            }
            if (cur.animCurveTemplate == "custom_cubic") {
                addM3Slider(curveSlidersHost, "Cubic P1 X", (cur.cubicX1 * 100).toInt(), 1, 99, "%") { v ->
                    put("cubicX1", v / 100f); curveGraph.invalidate()
                }
                addM3Slider(curveSlidersHost, "Cubic P1 Y", (cur.cubicY1 * 100).toInt(), 0, 140, "%") { v ->
                    put("cubicY1", v / 100f); curveGraph.invalidate()
                }
                addM3Slider(curveSlidersHost, "Cubic P2 X", (cur.cubicX2 * 100).toInt(), 1, 99, "%") { v ->
                    put("cubicX2", v / 100f); curveGraph.invalidate()
                }
                addM3Slider(curveSlidersHost, "Cubic P2 Y", (cur.cubicY2 * 100).toInt(), 0, 140, "%") { v ->
                    put("cubicY2", v / 100f); curveGraph.invalidate()
                }
            }
        }

        addM3ChipGroup(
            curveCard,
            listOf("Expand" to "expand", "Appear" to "appear", "Split" to "split"),
            curveMode
        ) { mode ->
            curveMode = mode
            rebuildCurveSliders()
            curveGraph.invalidate()
        }
        curveCard.addView(curveGraph)
        curveCard.addView(curveSlidersHost)
        rebuildCurveSliders()

        val resetCurveBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Reset Curves"
            setOnClickListener {
                Prefs.sp(this@MainActivity).edit()
                    .putInt("animExpandBounce", 38).putInt("animExpandSnap", 360)
                    .putInt("animAppearBounce", 42).putInt("animAppearSnap", 390)
                    .putInt("animSplitBounce", 34).putInt("animSplitSnap", 340)
                    .apply()
                SettleIslandService.instance?.refresh(); IslandView.forceReloadConfig(this@MainActivity)
                rebuildCurveSliders()
                curveGraph.invalidate()
                toast("Animation curves reset")
            }
        }
        curveCard.addView(resetCurveBtn)

        val gestureCard = addM3Card("Long-Press Gesture", "Choose what happens when you hold the compact pill")
        addM3ChipGroup(
            gestureCard,
            listOf(
                "Open App" to "open",
                "Quick Dock" to "dock",
                "Play/Pause" to "play_pause",
                "Next Track" to "next",
                "Screenshot" to "screenshot",
                "Lock Screen" to "lock"
            ),
            c.pillLongPressAction
        ) { act ->
            put("pillLongPressAction", act)
            renderActiveTab()
        }

        val dblTapCard = addM3Card("Double-Tap Gesture", "Optional shortcut when double-tapping the compact pill")
        addM3ChipGroup(
            dblTapCard,
            listOf(
                "Off (Instant Expand)" to "none",
                "Play/Pause" to "play_pause",
                "Next Track" to "next",
                "Screenshot" to "screenshot",
                "Lock Screen" to "lock"
            ),
            c.pillDoubleTapAction
        ) { act ->
            put("pillDoubleTapAction", act)
            renderActiveTab()
        }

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
            Prefs.SPARK_COLORS.map { it.second to it.first },
            c.sparkColor
        ) { col ->
            put("sparkColor", col)
            renderActiveTab()
        }

        addSectionHeader(partCard, "Trigger Conditions")
        addM3ChipGroup(
            partCard,
            Prefs.PARTICLE_TRIGGERS.map { it.second to it.first },
            c.particleTriggers
        ) { trig ->
            put("particleTriggers", trig)
            renderActiveTab()
        }

        val vizCard = addM3Card("Audio Visualizer & Shaders", "Waveform style, sensitivity, border beams & gradients")
        addM3ChipGroup(
            vizCard,
            listOf("3D Orbs" to "orbs", "Bars" to "bars", "Wave" to "wave", "Dots" to "dots", "None" to "none"),
            c.viz.lowercase()
        ) { vz ->
            put("viz", vz)
            renderActiveTab()
        }
        addM3Slider(vizCard, "Visualizer Gain", (c.vizGain * 100f).toInt(), 50, 250, "%") { v ->
            put("vizGain", v.toFloat())
        }
        addM3Switch(vizCard, "Compact Visualizer", "Show mini equalizer inside compact pill", c.showVizCompact) { put("showVizCompact", it) }
        addM3Switch(vizCard, "Squiggly Waveform Seekbar", "Interactive audio wave progress bar in player", c.waveProgress) { put("waveProgress", it) }
        addM3Switch(vizCard, "Specular Border Beam", "Traveling light highlight along the island rim", c.borderBeam) { put("borderBeam", it) }
        addM3Switch(vizCard, "RGB Moving Gradient", "Continuous rainbow color cycle across background", c.movingGradient) { put("movingGradient", it) }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 2: SMART HUB (Quick Dock, Live App Reader, System Pills, VIP & Blocklist)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderSmartHubTab(c: Prefs.Cfg) {
        val nearbyCard = addM3Card("Nearby Device Radar", "Scan nearby Bluetooth/BLE earbuds, watches & controllers onto the island")
        val foundList = NearbyDeviceScanner.devices
        val nearbyStatus = TextView(this).apply {
            text = when {
                NearbyDeviceScanner.isScanning -> "Scanning nearby devices..."
                foundList.isNotEmpty() -> foundList.joinToString("\n") { d ->
                    val bat = if (d.battery >= 0) " - ${d.battery}%" else ""
                    val tag = if (d.connected) "Connected" else "${d.rssi} dBm"
                    "- ${d.name} (${d.kind})$bat — $tag"
                }
                else -> "No nearby devices scanned yet"
            }
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, 0, 0, dp(10))
        }
        nearbyCard.addView(nearbyStatus)

        val scanRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val scanNowBtn = MaterialButton(this).apply {
            text = if (NearbyDeviceScanner.isScanning) "Scanning..." else "Scan Nearby Devices"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(6) }
            setOnClickListener {
                if (!NearbyDeviceScanner.hasScanPermission(this@MainActivity)) {
                    requestNearbyPermissions()
                } else {
                    NearbyDeviceScanner.startScan(this@MainActivity) {
                        runOnUiThread { if (activeTab == 2) renderActiveTab() }
                    }
                    renderActiveTab()
                }
            }
        }
        val dismissRadarBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Dismiss Pill"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                NearbyDeviceScanner.dismissBanner()
                syncOverlay()
                renderActiveTab()
            }
        }
        scanRow.addView(scanNowBtn)
        scanRow.addView(dismissRadarBtn)
        nearbyCard.addView(scanRow)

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

        val readerCard = addM3Card("Universal Live App Reader", "Surface live telemetry, FPS overlays & progress bars from any app")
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

        val mediaCard = addM3Card("Media, Hardware Pills & Smart Tools", "Album art, audio device badge, system pills & smart utilities")
        val outputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val switchSessionBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Switch Media App"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                SettleIslandService.instance?.switchMediaSession(1)
                val activeName = LiveActivityHub.getActiveSessionTitle(this@MainActivity).ifEmpty { "Single media session" }
                toast("Active session: $activeName")
            }
        }
        val switchOutBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Switch Audio Output"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                SettleIslandService.instance?.cycleAudioOutput()
            }
        }
        outputRow.addView(switchSessionBtn)
        outputRow.addView(switchOutBtn)
        mediaCard.addView(outputRow)
        addM3Switch(mediaCard, "Show Album Art", "Display album cover thumbnail and background art", c.showAlbumArt) { put("showAlbumArt", it) }
        addM3Switch(mediaCard, "Spinning Album Disc", "Rotate album cover slowly while music plays", c.spinArt) { put("spinArt", it) }
        addM3Switch(mediaCard, "Show Remaining Track Time", "Display countdown (-1:24) instead of total track length", c.remainingTime) { put("remainingTime", it) }
        addM3Switch(mediaCard, "Audio Output / Device Badge", "Show Bluetooth earbuds or speaker icon on player", c.showDeviceBadge) { put("showDeviceBadge", it) }
        addM3Switch(mediaCard, "System Hardware Pills", "Show volume, ringer/silent, DND & connectivity pills", c.systemPills) { put("systemPills", it) }
        addM3Switch(mediaCard, "Per-App Profiles", "Adapt island behavior per active foreground app", c.perAppProfiles) { put("perAppProfiles", it) }
        addM3Switch(mediaCard, "Show Network Speed (KB/s)", "Show live data throughput badge when idle", c.showNetSpeed) { put("showNetSpeed", it) }
        addM3Switch(mediaCard, "Show FPS Pill", "Show real-time refresh rate / FPS readout", c.showFpsPill) { put("showFpsPill", it) }
        addM3Switch(mediaCard, "Smart Game & Telemetry HUD", "Show compact FPS, temp & ping badge in landscape games", getSharedPreferences("island", Context.MODE_PRIVATE).getBoolean("gameHudMode", true)) { put("gameHudMode", it) }
        addM3Switch(mediaCard, "Battery & Charging Pill", "Animate charging status & battery percentage", c.showBattery) { put("showBattery", it) }
        addM3Switch(mediaCard, "Privacy Mic / Camera Dots", "Show indicator dots when mic or camera is active", c.privacyDots) { put("privacyDots", it) }
        addM3Switch(mediaCard, "Flashlight Pill", "Show active torch toggle on island", c.flashlightPill) { put("flashlightPill", it) }
        addM3Switch(mediaCard, "Built-In Timer & Chronometer", "Show countdowns & stopwatch pills", c.builtInTimer) {
            put("builtInTimer", it)
            put("chronometerPill", it)
        }
        addM3Switch(mediaCard, "Navigation & Call Pills", "Compact turn-by-turn & active call badges", c.navAndCallPills) { put("navAndCallPills", it) }
        addM3Switch(mediaCard, "Live Deliveries & Orders", "Track rider ETA and order progress bars", c.liveDeliveries) { put("liveDeliveries", it) }
        addM3Switch(mediaCard, "Smart OTP Code Copier", "Detect 4–8 digit verification codes for 1-tap copy", c.smartOtp) { put("smartOtp", it) }
        addM3Switch(mediaCard, "Quick Clipboard Pocket", "Keep recent copied text accessible from the island", c.clipboardPocket) { put("clipboardPocket", it) }
        addM3Switch(mediaCard, "Screen Recording & Cast Pill", "Show live timer during screen capture or casting", c.screenRecCast) { put("screenRecCast", it) }
        addM3Switch(mediaCard, "Swipe Volume Gesture", "Swipe horizontally on island to adjust media volume", c.swipeVolume) { put("swipeVolume", it) }

        val filterCard = addM3Card("VIP Contacts & Blocked Apps", "Boost priority senders or mute noisy apps from the island")
        val vipInput = addM3TextField(filterCard, "VIP Contacts (comma separated)", c.vipRulesRaw)
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val saveVipBtn = MaterialButton(this).apply {
            text = "Save VIPs"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                put("vipRulesRaw", vipInput.text?.toString()?.trim().orEmpty())
                toast("Saved VIP list")
            }
        }
        val blockAppsBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Blocked Apps (${c.blockedApps.size})"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                showBlockedAppsDialog()
            }
        }
        filterRow.addView(saveVipBtn)
        filterRow.addView(blockAppsBtn)
        filterCard.addView(filterRow)
        filterCard.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Compact-Only Apps (${c.compactOnlyApps.size})"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            setOnClickListener { showCompactOnlyAppsDialog() }
        })
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 3: UPDATES (GitHub OTA Release Scanner & Changelog)
    // ═══════════════════════════════════════════════════════════════════════
    private fun renderUpdatesTab(c: Prefs.Cfg) {
        val installedVer = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
        } catch (_: Throwable) { "1.0" }

        val updCard = addM3Card(
            "SettleIsland Updates",
            "Installed version: $installedVer - Repo: DeltabsoluteZero/SettleIsland-Pre-release"
        )

        addM3Switch(updCard, "Auto-Check Updates on Launch", "Scan GitHub Releases automatically when opening app", c.autoScanUpdates) {
            put("autoScanUpdates", it)
        }

        updCard.addView(TextView(this).apply {
            text = if (latestReleaseTag.isNotEmpty()) "Latest Build: $latestReleaseTag" else updateStatusMsg
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorPrimary))
            setPadding(0, dp(8), 0, dp(4))
        })

        if (latestReleaseNotes.isNotEmpty()) {
            updCard.addView(TextView(this).apply {
                text = latestReleaseNotes
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, dp(4), 0, dp(10))
            })
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val scanBtn = MaterialButton(this).apply {
            text = "Check for Updates"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                toast("Checking GitHub Releases...")
                checkGitHubUpdates(silent = false)
            }
        }
        val openRepoBtn = MaterialButton(this).apply {
            text = when {
                isDownloadingUpdate -> "Downloading..."
                latestApkUrl.endsWith(".apk", ignoreCase = true) -> "1-Tap Update"
                else -> "Open Releases"
            }
            isEnabled = !isDownloadingUpdate
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                if (latestApkUrl.endsWith(".apk", ignoreCase = true)) {
                    downloadAndInstallApk(latestApkUrl)
                } else {
                    val target = latestApkUrl.ifEmpty { "https://github.com/DeltabsoluteZero/SettleIsland-Pre-release/releases" }
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                }
            }
        }
        btnRow.addView(scanBtn)
        btnRow.addView(openRepoBtn)
        updCard.addView(btnRow)
    }

    private fun checkGitHubUpdates(silent: Boolean) {
        Thread {
            try {
                val conn = (URL("https://api.github.com/repos/DeltabsoluteZero/SettleIsland-Pre-release/releases").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "SettleIsland-Android")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                if (code in 200..299 && body.trim().startsWith("[")) {
                    val arr = JSONArray(body)
                    if (arr.length() > 0) {
                        val rel = arr.getJSONObject(0)
                        val tag = rel.optString("tag_name", rel.optString("name", "Latest"))
                        val notes = rel.optString("body", "").take(450)
                        var apk = rel.optString("html_url", "")
                        val assets = rel.optJSONArray("assets")
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.getJSONObject(i)
                                val url = a.optString("browser_download_url", "")
                                if (url.endsWith(".apk", ignoreCase = true)) {
                                    apk = url
                                    break
                                }
                            }
                        }
                        latestReleaseTag = tag
                        latestReleaseNotes = notes
                        latestApkUrl = apk
                        updateStatusMsg = "Latest Build: $tag"
                        runOnUiThread {
                            if (activeTab == 3) renderActiveTab()
                            if (!silent) toast("Found release: $tag")
                        }
                        return@Thread
                    }
                }
                updateStatusMsg = "No public GitHub releases found yet (HTTP $code)"
                runOnUiThread {
                    if (activeTab == 3) renderActiveTab()
                    if (!silent) toast(updateStatusMsg)
                }
            } catch (t: Throwable) {
                updateStatusMsg = "Update check failed: ${t.message ?: "Network error"}"
                runOnUiThread {
                    if (activeTab == 3) renderActiveTab()
                    if (!silent) toast(updateStatusMsg)
                }
            }
        }.start()
    }


    private fun downloadAndInstallApk(apkUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            toast("Allow 'Install unknown apps' for SettleIsland, then tap 1-Tap Update again")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        if (isDownloadingUpdate) return
        isDownloadingUpdate = true
        updateStatusMsg = "Downloading update (0%)..."
        if (activeTab == 3) renderActiveTab()

        Thread {
            try {
                val otaDir = File(cacheDir, "ota").apply { mkdirs() }
                otaDir.listFiles()?.forEach { it.delete() }
                val apkFile = File(otaDir, "SettleIsland-update.apk")

                var currentUrl = apkUrl
                var conn: HttpURLConnection? = null
                for (redirect in 0 until 6) {
                    val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "SettleIsland-Android")
                        connectTimeout = 12000
                        readTimeout = 20000
                    }
                    val code = c.responseCode
                    if (code in 301..308) {
                        val loc = c.getHeaderField("Location") ?: break
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        c.disconnect()
                    } else {
                        conn = c
                        break
                    }
                }

                val activeConn = conn ?: throw IllegalStateException("Redirect loop")
                val totalBytes = activeConn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1

                activeConn.inputStream.use { inp ->
                    apkFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct && (pct % 5 == 0 || pct == 100)) {
                                    lastPct = pct
                                    runOnUiThread {
                                        updateStatusMsg = "Downloading update ($pct%)..."
                                        if (activeTab == 3) renderActiveTab()
                                    }
                                }
                            }
                        }
                    }
                }

                val contentUri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "$packageName.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                val (silentOk, silentMsg) = ShizukuGrantHelper.silentInstallApk(this@MainActivity, apkFile.absolutePath)
                runOnUiThread {
                    isDownloadingUpdate = false
                    if (silentOk) {
                        updateStatusMsg = silentMsg
                        if (activeTab == 3) renderActiveTab()
                        toast(silentMsg)
                    } else {
                        updateStatusMsg = "Ready to install ($latestReleaseTag)"
                        if (activeTab == 3) renderActiveTab()
                        startActivity(installIntent)
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    isDownloadingUpdate = false
                    updateStatusMsg = "Download failed: ${t.message ?: "Error"}"
                    if (activeTab == 3) renderActiveTab()
                    toast(updateStatusMsg)
                }
            }
        }.start()
    }

    // ═══════════════════════════════════════════════════════════════════════
    // TAB 4: SYSTEM (Shizuku Auto-Grant, Permissions, Behavior & Backup)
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

        addPermissionRow(permCard, "Microphone (Audio Visualizer Sync)", AudioSyncEngine.hasMicPermission(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 5101)
        }
        addPermissionRow(permCard, "Nearby Bluetooth Devices", NearbyDeviceScanner.hasScanPermission(this)) {
            requestNearbyPermissions()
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

        val behaviorCard = addM3Card("Behavior, Peek & Auto-Hide", "Notification popups, collapse timers, lockscreen & OLED protection")
        addM3Switch(behaviorCard, "Notification Popups", "Expand island briefly when new alerts arrive", c.notifEnabled) { put("notifEnabled", it) }
        addM3Switch(behaviorCard, "Compact Peek Mode", "Show compact preview ticker instead of full banner", c.peek) { put("peek", it) }
        addM3Slider(behaviorCard, "Popup Duration", c.notifDuration, 2, 15, "s") { put("notifDuration", it) }
        addM3Switch(
            behaviorCard,
            "Custom Notification SFX",
            if (c.customNotifSfxName.isNotBlank()) "Picked sound: ${c.customNotifSfxName}" else "Pick your own audio file to play on incoming notifications",
            c.customNotifSfxEnabled
        ) { put("customNotifSfxEnabled", it) }
        addM3Slider(behaviorCard, "Custom SFX Volume", c.customNotifSfxVol, 10, 100, "%") { put("customNotifSfxVol", it) }
        addM3Switch(behaviorCard, "Play SFX in silent / vibrate mode", "Plays at media volume even when the phone is muted", Prefs.sp(this).getBoolean("customNotifSfxWhenSilent", false)) { put("customNotifSfxWhenSilent", it) }

        val sfxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val pickSfxBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = if (c.customNotifSfxName.isNotBlank()) "Change SFX" else "Pick Audio SFX"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(4) }
            setOnClickListener {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                }
                startActivityForResult(pick, REQ_PICK_SFX)
            }
        }
        val testSfxBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Preview"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                if (c.customNotifSfxName.isNotBlank()) marginEnd = dp(4)
            }
            setOnClickListener {
                val f = File(filesDir, "custom_notif_sfx.audio")
                if (!f.exists() || f.length() <= 0L) {
                    toast("Pick an audio file first")
                } else {
                    val sfxErr = SettleIslandService.playCustomNotifSfx(this@MainActivity, forcePreview = true)
                    toast(sfxErr ?: "Playing your SFX...")
                }
            }
        }
        sfxRow.addView(pickSfxBtn)
        sfxRow.addView(testSfxBtn)
        if (c.customNotifSfxName.isNotBlank()) {
            val clearSfxBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Clear"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f).apply { marginStart = dp(4) }
                setOnClickListener {
                    try { File(filesDir, "custom_notif_sfx.audio").delete() } catch (_: Throwable) {}
                    put("customNotifSfxEnabled", false)
                    put("customNotifSfxName", "")
                    renderActiveTab()
                    toast("Cleared custom notification SFX")
                }
            }
            sfxRow.addView(clearSfxBtn)
        }
        behaviorCard.addView(sfxRow)
        addM3Slider(behaviorCard, "Auto-Collapse Expanded Delay", c.collapse, 0, 30, "s") { put("collapse", it) }
        addM3Slider(behaviorCard, "Auto-Hide Idle Pill After", c.hideAfter, 0, 60, "s") { put("hideAfter", it) }
        addM3Switch(behaviorCard, "Tap Outside to Collapse", "Close expanded island when tapping outside", c.outsideCollapse) { put("outsideCollapse", it) }
        addM3Switch(behaviorCard, "Haptic Feedback", "Vibrate subtly on island taps and actions", c.haptics) { put("haptics", it) }
        addM3Switch(behaviorCard, "Show Paused Media", "Keep compact music pill visible when paused", c.showPaused) { put("paused", it) }
        addM3Switch(behaviorCard, "Hide in Fullscreen Landscape", "Auto-hide island while watching videos or gaming", c.hideLandscape) { put("hideLandscape", it) }
        addM3Switch(behaviorCard, "Hide on Lockscreen", "Hide floating island completely when device is locked", c.hideLockscreen) { put("hideLockscreen", it) }
        addM3Switch(behaviorCard, "Lock-Screen Stealth Outline", "Minimal low-glow outline on lock screen", c.lockDimMode) { put("lockDimMode", it) }
        addM3Switch(behaviorCard, "OLED Burn-In Pixel Shift", "Subtly shift idle pill position to protect screen", c.burnInShift) { put("burnInShift", it) }
        addM3Switch(behaviorCard, "Persistent Charging Pill", "Keep battery & temp pill visible while plugged in", c.persistentChargingPill) { put("persistentChargingPill", it) }
        addM3Switch(behaviorCard, "Auto-Dim at Night", "Lower island brightness late at night", c.autoDimNight) { put("autoDimNight", it) }
        addM3Slider(behaviorCard, "Night Dim Brightness", c.nightDimPct, 40, 95, "%") { put("nightDimPct", it) }

        val oemCard = addM3Card(
            "OEM Battery & Performance Safeguards",
            "Prevent HyperOS, One UI, or ColorOS from killing SettleIsland in the background"
        )
        val oemRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val autostartBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "OEM Autostart"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                openOemBatterySettings()
            }
        }
        val usageStatsBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "App Blacklist Access"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        oemRow.addView(autostartBtn)
        oemRow.addView(usageStatsBtn)
        oemCard.addView(oemRow)

        val backupCard = addM3Card("Config Backup & Restore", "Export or import all settings via JSON clipboard")
        val bRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val exportBtn = MaterialButton(this).apply {
            text = "Export JSON"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("SettleIsland Config", Prefs.exportJson(this@MainActivity)))
                toast("Copied JSON backup to clipboard")
            }
        }
        val importBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Import JSON"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                if (Prefs.importJson(this@MainActivity, raw)) {
                    syncOverlay()
                    renderActiveTab()
                    toast("Restored config from clipboard")
                } else {
                    toast("No valid JSON found in clipboard")
                }
            }
        }
        bRow.addView(exportBtn)
        bRow.addView(importBtn)
        backupCard.addView(bRow)
        val fileRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        fileRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Save .json File"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "settleisland-backup.json")
                }
                @Suppress("DEPRECATION") startActivityForResult(i, REQ_EXPORT_JSON)
            }
        })
        fileRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Load .json File"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT_JSON)
            }
        })
        backupCard.addView(fileRow)
    }

    // ═══════════════════════════════════════════════════════════════════════
    // NATIVE MATERIAL 3 COMPONENT BUILDERS & DIALOGS
    // ═══════════════════════════════════════════════════════════════════════
    private fun runTestTrigger(code: String) {
        if (code == "timer") {
            LiveActivityHub.timerItem = LiveActivityHub.LiveItem(
                kind = LiveActivityHub.ActivityKind.TIMER,
                title = "Kitchen Timer",
                subtitle = "5m countdown active",
                badge = "TIMER",
                accentHex = "#FBBF24",
                targetTimeMs = System.currentTimeMillis() + 5 * 60_000L,
                isCountdown = true
            )
            syncOverlay()
            toast("Started 5m Live Timer pill")
            return
        }
        if (code == "nav") {
            LiveActivityHub.navItem = LiveActivityHub.LiveItem(
                kind = LiveActivityHub.ActivityKind.NAVIGATION,
                title = "↱ 250m - Turn right",
                subtitle = "Sukhumvit Rd - 6 min ETA",
                badge = "NAV",
                accentHex = "#34D399"
            )
            syncOverlay()
            toast("Started Google Maps Navigation pill")
            return
        }
        if (code == "scan") {
            if (!NearbyDeviceScanner.hasScanPermission(this)) {
                requestNearbyPermissions()
                return
            }
            toast("Scanning nearby Bluetooth devices...")
            NearbyDeviceScanner.startScan(this) {
                runOnUiThread { if (activeTab == 2) renderActiveTab() }
            }
            return
        }
        val svc = SettleIslandService.instance
        if (svc == null) {
            toast("Tap Start at the top first")
            return
        }
        when (code) {
            "boom" -> svc.testPixelBoom()
            "otp" -> svc.showOtp("Security", "849201")
            "live" -> svc.updateLiveActivity("AMD Radeon Overlay", "84 FPS - 60°C", "LIVE")
            "rec" -> svc.setScreenRec(true)
            "focus" -> svc.startPomodoro(25)
        }
    }

    private fun put(key: String, value: Any) {
        if (key.contains("blur", ignoreCase = true)) {
            val bVal = (value as? Number)?.toInt() ?: value?.toString()?.toIntOrNull() ?: 20
            getSharedPreferences("island", Context.MODE_PRIVATE).edit()
                .putInt("blur", bVal)
                .putInt("glassBlur", bVal)
                .putInt("glassBlurRadius", bVal)
                .putInt("blurRadius", bVal)
                .apply()
            SettleIslandService.instance?.refresh(); IslandView.forceReloadConfig(this@MainActivity)
        }
        when (key) {
            "shape", "islandShape", "pillShape", "style" -> {
                val sVal = value?.toString() ?: "pill"
                getSharedPreferences("island", Context.MODE_PRIVATE).edit()
                    .putString("shape", sVal)
                    .putString("islandShape", sVal)
                    .apply()
            }
            "radius", "cornerRadius", "roundness" -> {
                val rVal = (value as? Number)?.toFloat() ?: value?.toString()?.toFloatOrNull() ?: 24f
                getSharedPreferences("island", Context.MODE_PRIVATE).edit()
                    .putFloat("radius", rVal)
                    .putFloat("cornerRadius", rVal)
                    .putInt("radiusInt", rVal.toInt())
                    .apply()
            }
        }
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
    
        // LIVE_STYLE_SYNC
        try {
            SettleIslandService.instance?.refresh(); IslandView.forceReloadConfig(this@MainActivity)
        } catch (_: Throwable) {}
    }

    private fun syncOverlay() {
        try {
            val svc = SettleIslandService.instance
            if (svc != null) svc.refresh() else if (Settings.canDrawOverlays(this)) startIslandService(false)
        } catch (_: Throwable) {}
    }

    /** SettleIslandService is a NotificationListenerService: Android starts it, we can only ask for a (re)bind. */
    private fun startIslandService(verbose: Boolean) {
        val svc = SettleIslandService.instance
        if (svc != null) {
            svc.enableOverlay()
            if (verbose) toast("SettleIsland started")
            return
        }
        try {
            android.service.notification.NotificationListenerService.requestRebind(
                android.content.ComponentName(this, SettleIslandService::class.java)
            )
        } catch (_: Throwable) {}
        val granted = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().contains(packageName)
        if (!granted) {
            if (verbose) {
                toast("Allow Notification access for SettleIsland first")
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        } else if (verbose) toast("Starting SettleIsland...")
    }

    private fun showCompactOnlyAppsDialog() {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .map { ri -> ri.activityInfo.packageName to ri.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val sp = getSharedPreferences("island", Context.MODE_PRIVATE)
        val compactSet = sp.getStringSet("compactOnlyApps", emptySet()).orEmpty().toMutableSet()
        val labels = apps.map { "${it.second} (${it.first})" }.toTypedArray()
        val checked = BooleanArray(apps.size) { i -> apps[i].first in compactSet }
        MaterialAlertDialogBuilder(this)
            .setTitle("Compact-Only Apps")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].first
                if (isChecked) compactSet.add(pkg) else compactSet.remove(pkg)
            }
            .setPositiveButton("Save") { _, _ ->
                sp.edit().putStringSet("compactOnlyApps", compactSet).apply()
                syncOverlay()
                renderActiveTab()
                toast("Updated compact-only apps (${compactSet.size})")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBlockedAppsDialog() {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .map { ri -> ri.activityInfo.packageName to ri.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        val sp = getSharedPreferences("island", Context.MODE_PRIVATE)
        val blocked = sp.getStringSet("blockedApps", emptySet()).orEmpty().toMutableSet()

        val labels = apps.map { "${it.second} (${it.first})" }.toTypedArray()
        val checked = BooleanArray(apps.size) { i -> apps[i].first in blocked }

        MaterialAlertDialogBuilder(this)
            .setTitle("Blocked Apps")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val pkg = apps[which].first
                if (isChecked) blocked.add(pkg) else blocked.remove(pkg)
            }
            .setPositiveButton("Save") { _, _ ->
                sp.edit().putStringSet("blockedApps", blocked).apply()
                syncOverlay()
                renderActiveTab()
                toast("Updated blocked apps (${blocked.size})")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addM3Card(title: String, subtitle: String): LinearLayout {
        val styleKey = getSharedPreferences("island", Context.MODE_PRIVATE).getString("appDesignStyle", "opium") ?: "opium"
        val card = MaterialCardView(this).apply {
            when (styleKey) {
                "opium" -> {
                    radius = dp(22).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    strokeColor = android.graphics.Color.argb(72, 148, 163, 184)
                    setCardBackgroundColor(android.graphics.Color.rgb(18, 21, 30))
                }
                "miui" -> {
                    radius = dp(24).toFloat()
                    cardElevation = dp(2).toFloat()
                    strokeWidth = dp(1)
                    strokeColor = android.graphics.Color.argb(85, 56, 189, 248)
                    setCardBackgroundColor(android.graphics.Color.rgb(24, 28, 38))
                }
                "frosted" -> {
                    radius = dp(20).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    strokeColor = android.graphics.Color.argb(95, 255, 255, 255)
                    setCardBackgroundColor(android.graphics.Color.argb(115, 30, 38, 54))
                }
                "oneplus" -> {
                    radius = dp(16).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    strokeColor = android.graphics.Color.argb(145, 235, 0, 40)
                    setCardBackgroundColor(android.graphics.Color.rgb(20, 20, 22))
                }
                else -> {
                    radius = dp(20).toFloat()
                    cardElevation = dp(1).toFloat()
                    strokeWidth = dp(1)
                    strokeColor = resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant)
                    setCardBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainer))
                }
            }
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
        val group = ChipGroup(this).apply { isSingleSelection = true }
        for ((label, value) in items) {
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = (value.equals(selectedValue, ignoreCase = true))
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


    private fun requestNearbyPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            arrayOf(
                android.Manifest.permission.BLUETOOTH,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
        requestPermissions(perms, 5102)
    }

    private fun snapToCameraCutout() {
        val screenW = resources.displayMetrics.widthPixels
        val density = resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cutout = window.decorView.rootWindowInsets?.displayCutout
            val rect = cutout?.boundingRects?.firstOrNull()
            if (rect != null && rect.width() > 0) {
                val wDp = rect.width() / density
                val k = if (wDp < 44f) "punch" else if (wDp < 110f) "drop" else "notch"
                val sh = Prefs.Shape.of(k)
                val offsetX = (rect.centerX() - (screenW / 2)) / density
                val offsetY = (rect.exactCenterY() / density - sh.ch / 2f).coerceAtLeast(0f)
                put("shape", k)
                put("gap", (wDp + 8f).coerceIn(10f, 140f))
                put("x", offsetX)
                put("y", offsetY)
                renderActiveTab()
                toast("Snapped to your ${sh.label.lowercase()} (X=${offsetX.toInt()}dp, Y=${offsetY.toInt()}dp)")
                return
            }
        }
        put("x", 0f)
        put("y", dp(6).toFloat())
        renderActiveTab()
        toast("Centered at top status bar (no cutout inset reported)")
    }


    private fun openOemBatterySettings() {
        val candidates = listOf(
            Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            Intent().setClassName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            Intent().setClassName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                if (packageManager.resolveActivity(intent, 0) != null) {
                    startActivity(intent)
                    return
                }
            } catch (_: Throwable) {}
        }
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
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


    private fun attachOemHealthCardIfNeeded() {
        try {
            val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
            fun findFirstLinear(vg: android.view.ViewGroup): android.widget.LinearLayout? {
                for (i in 0 until vg.childCount) {
                    val ch = vg.getChildAt(i)
                    if (ch is android.widget.LinearLayout && ch.orientation == android.widget.LinearLayout.VERTICAL) return ch
                    if (ch is android.view.ViewGroup) {
                        findFirstLinear(ch)?.let { return it }
                    }
                }
                return null
            }
            val targetContainer = findFirstLinear(content) ?: return
            if (targetContainer.findViewWithTag<android.view.View>("oem_health_card") != null) return

            val overlayOk = if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.provider.Settings.canDrawOverlays(this)
            } else true
            val notifOk = androidx.core.app.NotificationManagerCompat
                .getEnabledListenerPackages(this)
                .contains(packageName)
            val batteryOk = if (android.os.Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isIgnoringBatteryOptimizations(packageName) == true
            } else true

            val card = android.widget.LinearLayout(this).apply {
                tag = "oem_health_card"
                orientation = android.widget.LinearLayout.VERTICAL
                val pad = (14 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                val bg = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 18 * resources.displayMetrics.density
                    setColor(android.graphics.Color.argb(38, 56, 189, 248))
                    setStroke((1 * resources.displayMetrics.density).toInt(), android.graphics.Color.argb(95, 56, 189, 248))
                }
                background = bg
                val lp = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                val m = (10 * resources.displayMetrics.density).toInt()
                lp.setMargins(m, m, m, m)
                layoutParams = lp
            }

            val titleTv = android.widget.TextView(this).apply {
                text = if (overlayOk && notifOk && batteryOk) {
                    "System Health: All Permissions & Battery Ready"
                } else {
                    "System Health Check (Tap to Fix Missing Items)"
                }
                textSize = 13.5f
                setTextColor(android.graphics.Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            card.addView(titleTv)

            val blurOk = if (android.os.Build.VERSION.SDK_INT >= 31) {
                (getSystemService(android.view.WindowManager::class.java)?.isCrossWindowBlurEnabled == true)
            } else false
            val statusTv = android.widget.TextView(this).apply {
                text = "Overlay: ${if (overlayOk) "OK" else "Missing"}  |  Notifications: ${if (notifOk) "OK" else "Missing"}  |  Battery: ${if (batteryOk) "Unrestricted" else "Restricted"}  |  Blur: ${if (blurOk) "On" else "Blocked"}"
                textSize = 12f
                setTextColor(android.graphics.Color.rgb(203, 213, 225))
            }
            card.addView(statusTv)

            card.setOnClickListener {
                try {
                    when {
                        !overlayOk && android.os.Build.VERSION.SDK_INT >= 23 ->
                            startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
                        !notifOk ->
                            startActivity(android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                        !batteryOk && android.os.Build.VERSION.SDK_INT >= 23 ->
                            startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
                    }
                } catch (_: Throwable) {}
            }

            val insertIdx = (0 until targetContainer.childCount).firstOrNull { targetContainer.getChildAt(it) is ScrollView } ?: targetContainer.childCount
            targetContainer.addView(card, insertIdx)
        } catch (_: Throwable) {}
    }



    private fun exportPresetShareCode(): String {
        val sp = Prefs.sp(this)
        val json = org.json.JSONObject()
        for ((k, v) in sp.all) {
            if (v != null) json.put(k, v)
        }
        return "SI1:" + android.util.Base64.encodeToString(
            json.toString().toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )
    }

    private fun importPresetShareCode(rawCode: String): Boolean {
        return try {
            val trimmed = rawCode.trim()
            val b64 = if (trimmed.startsWith("SI1:")) trimmed.removePrefix("SI1:") else trimmed
            val decoded = String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8)
            val json = org.json.JSONObject(decoded)
            val ed = Prefs.sp(this).edit()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                when (val v = json.get(k)) {
                    is Boolean -> ed.putBoolean(k, v)
                    is Int -> ed.putInt(k, v)
                    is Long -> ed.putLong(k, v)
                    is Double -> ed.putFloat(k, v.toFloat())
                    is String -> ed.putString(k, v)
                    is org.json.JSONArray -> {
                        val set = LinkedHashSet<String>()
                        for (i in 0 until v.length()) set.add(v.getString(i))
                        ed.putStringSet(k, set)
                    }
                }
            }
            ed.apply()
            renderActiveTab()
            SettleIslandService.instance?.refresh()
            IslandView.forceReloadConfig(this)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun showPresetShareCodeDialog() {
        val currentCode = exportPresetShareCode()
        val input = android.widget.EditText(this).apply {
            setText(currentCode)
            setSelectAllOnFocus(true)
            maxLines = 4
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Preset Share Code (Export / Import)")
            .setMessage("Copy your code to share your layout & Prismatic Glass settings, or paste a code below and tap Import.")
            .setView(input)
            .setPositiveButton("Import Code") { _, _ ->
                val ok = importPresetShareCode(input.text.toString())
                android.widget.Toast.makeText(
                    this,
                    if (ok) "Preset imported & applied!" else "Invalid preset code",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton("Copy Code") { _, _ ->
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("SettleIsland Preset", currentCode))
                android.widget.Toast.makeText(this, "Preset code copied!", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun checkGitHubOtaChangelogAndInstall() {
        android.widget.Toast.makeText(this, "Checking GitHub Releases...", android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val url = java.net.URL("https://api.github.com/repos/DeltabsoluteZero/SettleIsland-Pre-release/releases/latest")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                val body = try {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                val json = org.json.JSONObject(body)
                val tag = json.optString("tag_name", "Latest")
                val notes = json.optString("body", "No changelog notes provided.").ifBlank { "Bug fixes and visual improvements." }
                val assets = json.optJSONArray("assets")
                var apkUrl = json.optString("html_url", "")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", apkUrl)
                            break
                        }
                    }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    android.app.AlertDialog.Builder(this)
                        .setTitle("Release $tag")
                        .setMessage(notes)
                        .setPositiveButton("Download & Install APK") { _, _ ->
                            if (apkUrl.isNotEmpty()) {
                                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(apkUrl)))
                            }
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "OTA check failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun showInteractiveTutorial(step: Int) {
        if (isFinishing || isDestroyed) return
        val steps = listOf(
            "1. Enable SettleIsland" to "Tap 'Start' at the top and grant Display Over Other Apps + Notification Access so media, timers, and alerts appear in the island.",
            "2. Touch & Gesture Controls" to "Tap the compact pill to expand. Swipe left/right on the pill to switch between Music, Timers, and Alerts. Swipe up on an expanded card to dismiss.",
            "3. Smooth Cubic & Templates" to "Open Effects -> Animation Curves to pick Silk Cubic, Snappy Expo, Soft Cushion, iOS Spring, or tune your own Custom Cubic Bezier curve.",
            "4. Snap to Your Camera" to "Open Studio -> Auto-Snap to Camera Cutout (or enable Drag Mode) to align the island perfectly with your punch-hole or notch."
        )
        val idx = step.coerceIn(0, steps.lastIndex)
        val (title, body) = steps[idx]
        val isLast = idx == steps.lastIndex
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("$title  (${idx + 1}/${steps.size})")
            .setMessage(body)
            .setPositiveButton(if (isLast) "Finish" else "Next") { _, _ ->
                if (isLast) {
                    Prefs.sp(this).edit().putBoolean("tutorial_done", true).apply()
                } else {
                    showInteractiveTutorial(idx + 1)
                }
            }
            .setNeutralButton("Skip") { _, _ ->
                Prefs.sp(this).edit().putBoolean("tutorial_done", true).apply()
                toast("Tutorial skipped (reopen anytime via Tutorial button)")
            }
        if (idx > 0) {
            dlg.setNegativeButton("Back") { _, _ -> showInteractiveTutorial(idx - 1) }
        }
        dlg.show()
    }

    private fun attachWave5ToolsCardIfNeeded() {
        try {
            val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
            fun findFirstLinear(vg: android.view.ViewGroup): android.widget.LinearLayout? {
                for (i in 0 until vg.childCount) {
                    val ch = vg.getChildAt(i)
                    if (ch is android.widget.LinearLayout && ch.orientation == android.widget.LinearLayout.VERTICAL) return ch
                    if (ch is android.view.ViewGroup) findFirstLinear(ch)?.let { return it }
                }
                return null
            }
            val container = findFirstLinear(content) ?: return
            if (container.findViewWithTag<android.view.View>("wave5_tools_row") != null) return

            val row = android.widget.LinearLayout(this).apply {
                tag = "wave5_tools_row"
                orientation = android.widget.LinearLayout.HORIZONTAL
                val m = (10 * resources.displayMetrics.density).toInt()
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(m, 0, m, m) }
            }

            val shareBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Share"
                isAllCaps = false
                isSingleLine = true
                textSize = 12f
                insetTop = 0; insetBottom = 0
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                setOnClickListener { showPresetShareCodeDialog() }
            }
            val otaBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Changelog"
                isAllCaps = false
                isSingleLine = true
                textSize = 12f
                insetTop = 0; insetBottom = 0
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply { marginEnd = dp(6) }
                setOnClickListener { checkGitHubOtaChangelogAndInstall() }
            }
            val tutBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Tutorial"
                isAllCaps = false
                isSingleLine = true
                textSize = 12f
                insetTop = 0; insetBottom = 0
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showInteractiveTutorial(0) }
            }
            row.addView(shareBtn)
            row.addView(otaBtn)
            row.addView(tutBtn)
            val insertIdx = (0 until container.childCount).firstOrNull { container.getChildAt(it) is ScrollView } ?: container.childCount
            container.addView(row, insertIdx)
        } catch (_: Throwable) {}
    }

}
