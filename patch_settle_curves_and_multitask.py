import os, re, subprocess

ROOT = os.getcwd()
PKG_DIR = os.path.join(ROOT, "app/src/main/java/com/settle/island")

def read_file(name):
    with open(os.path.join(PKG_DIR, name), "r", encoding="utf-8") as f:
        return f.read()

def write_file(name, content):
    path = os.path.join(PKG_DIR, name)
    open_b = content.count("{")
    close_b = content.count("}")
    assert open_b == close_b, f"Brace mismatch in {name}: {{={open_b} vs }}={close_b}"
    with open(path, "w", encoding="utf-8") as f:
        f.write(content)
    print(f"[OK] Patched {name} (braces balanced: {open_b})")

# ---------------------------------------------------------------------------
# 1. Prefs.kt: Add Expand / Appear / Split spring curve parameters
# ---------------------------------------------------------------------------
prefs = read_file("Prefs.kt")
if "animExpandBounce" not in prefs:
    prefs = prefs.replace(
        "val customNotifSfxVol: Int = 85\n    )",
        """val customNotifSfxVol: Int = 85,
        val animExpandBounce: Int = 38,
        val animExpandSnap: Int = 360,
        val animAppearBounce: Int = 42,
        val animAppearSnap: Int = 390,
        val animSplitBounce: Int = 34,
        val animSplitSnap: Int = 340
    )"""
    )
    prefs = prefs.replace(
        'customNotifSfxVol = readInt(s, "customNotifSfxVol", 85)\n        )',
        '''customNotifSfxVol = readInt(s, "customNotifSfxVol", 85),
            animExpandBounce = readInt(s, "animExpandBounce", 38),
            animExpandSnap = readInt(s, "animExpandSnap", 360),
            animAppearBounce = readInt(s, "animAppearBounce", 42),
            animAppearSnap = readInt(s, "animAppearSnap", 390),
            animSplitBounce = readInt(s, "animSplitBounce", 34),
            animSplitSnap = readInt(s, "animSplitSnap", 340)
        )'''
    )
write_file("Prefs.kt", prefs)

# ---------------------------------------------------------------------------
# 2. DeviceTelemetry.kt: Add live charging wattage estimator
# ---------------------------------------------------------------------------
dt = read_file("DeviceTelemetry.kt")
if "fun chargingWatts" not in dt:
    dt = dt.replace(
        "        return pct to chg\n    }\n}",
        """        return pct to chg
    }

    fun chargingWatts(c: Context): Int {
        return try {
            val bm = c.getSystemService(BatteryManager::class.java)
            val rawCur = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
            val absCur = kotlin.math.abs(rawCur.toLong())
            if (absCur == 0L) return 0
            val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val mv = (i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0).coerceAtLeast(3700)
            val microAmps = if (absCur < 25_000L) absCur * 1000L else absCur
            val watts = ((microAmps * mv.toLong()) / 1_000_000_000.0).toInt()
            if (watts in 1..240) watts else 0
        } catch (_: Throwable) {
            0
        }
    }
}"""
    )
write_file("DeviceTelemetry.kt", dt)

# ---------------------------------------------------------------------------
# 3. SettleIslandService.kt: Airplane Mode, Ring Modes & Charging Wattage
# ---------------------------------------------------------------------------
sis = read_file("SettleIslandService.kt")
if "lastAirplaneModeState" not in sis:
    sis = sis.replace(
        "    private var lastRingerMode = -1",
        "    private var lastRingerMode = -1\n    private var lastAirplaneModeState = -1"
    )
    sis = sis.replace(
        """                Intent.ACTION_POWER_CONNECTED -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    island?.showSystemAlert("Charging", "$pct% Battery", Color.rgb(61, 220, 151), "bolt")
                    refresh()
                }""",
        """                Intent.ACTION_POWER_CONNECTED -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    val watts = DeviceTelemetry.chargingWatts(this@SettleIslandService)
                    val titleTxt = if (watts > 0) "${watts}W Charging" else "Charging"
                    island?.showSystemAlert(titleTxt, "$pct%", Color.rgb(61, 220, 151), "bolt", 2800L)
                    refresh()
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val enabled = intent.getBooleanExtra("state", false)
                    val stateInt = if (enabled) 1 else 0
                    if (lastAirplaneModeState != stateInt) {
                        lastAirplaneModeState = stateInt
                        island?.showSystemAlert(
                            "Airplane Mode",
                            if (enabled) "On" else "Off",
                            if (enabled) Color.rgb(251, 146, 60) else Color.rgb(148, 163, 184),
                            "airplane",
                            2400L
                        )
                        refresh()
                    }
                }"""
    )
    sis = sis.replace(
        """                        val (title, sub, col) = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> Triple("Silent Mode", "Calls & alerts muted", Color.rgb(255, 107, 107))
                            AudioManager.RINGER_MODE_VIBRATE -> Triple("Vibrate Mode", "Ring muted - Vibrate on", Color.rgb(255, 212, 59))
                            else -> Triple("Ring Mode", "Sound alerts active", Color.rgb(77, 171, 247))
                        }
                        island?.showSystemAlert(title, sub, col, "bell", 2400L)""",
        """                        val (title, sub, col, icon) = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> listOf("Silent", "Muted", Color.rgb(255, 107, 107), "silent")
                            AudioManager.RINGER_MODE_VIBRATE -> listOf("Vibrate", "Haptic", Color.rgb(255, 212, 59), "vibrate")
                            else -> listOf("Ring", "Sound", Color.rgb(77, 171, 247), "bell")
                        }
                        island?.showSystemAlert(title as String, sub as String, col as Int, icon as String, 2400L)"""
    )
    sis = sis.replace(
        'addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)',
        'addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)\n                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)'
    )
    sis = sis.replace(
        '        pick(msm.getActiveSessions(cn))',
        '''        lastAirplaneModeState = try {
            android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0)
        } catch (_: Throwable) { 0 }
        pick(msm.getActiveSessions(cn))'''
    )
write_file("SettleIslandService.kt", sis)

# ---------------------------------------------------------------------------
# 4. IslandView.kt:
#    - Custom spring physics driven by Prefs Bounce/Snap curves
#    - Horizontal swipe split-bubble activity swapping
#    - Stacked Media + Navigation expanded card
#    - Vertical volumetric flashlight cone card
#    - Vector icons for Airplane / Ring / Vibrate / Silent / Charging
# ---------------------------------------------------------------------------
iv = read_file("IslandView.kt")

if "private var splitSwapped = false" not in iv:
    # A. Split bubble state & stacked Media+Nav helpers
    iv = iv.replace(
        """    private fun hasSplitBubble(): Boolean {
        val primaryPlaying = playing || demo
        val secondaryActive = (IslandView.timerMode != 0) || hasActiveTimer || hasDownloadProgress || localStopwatchRunning
        return primaryPlaying && secondaryActive && !notifActive && !sysAlertActive && !navActive && !callActive && !torchActive && !cfg.dragMode
    }""",
        """    private var splitSwapped = false

    private fun hasSplitBubble(): Boolean {
        val primaryPlaying = playing || demo
        val secondaryActive = (IslandView.timerMode != 0) || hasActiveTimer || hasDownloadProgress || localStopwatchRunning
        val torchPlusTimer = torchActive && cfg.flashlightPill && secondaryActive
        return ((primaryPlaying && secondaryActive) || torchPlusTimer) && !notifActive && !sysAlertActive && !navActive && !callActive && !cfg.dragMode
    }

    private fun isStackedMediaNav(): Boolean {
        val hasMedia = playing || demo || title.isNotEmpty() || artist.isNotEmpty() || duration > 0L || playerPkg.isNotEmpty()
        return hasMedia && navActive && !notifActive && !callActive && !torchActive && !sysAlertActive
    }"""
    )

    iv = iv.replace(
        """        navActive -> dp(116f) + off()
        isStackedTimerTorch() -> dp(196f) + off()
        torchActive -> dp(116f) + off()
        sysAlertActive -> dp(86f) + off()
        isStackedMediaTimer() -> dp(238f) + off()""",
        """        isStackedMediaNav() -> dp(284f) + off()
        navActive -> dp(116f) + off()
        isStackedTimerTorch() -> dp(196f) + off()
        torchActive -> dp(164f) + off()
        sysAlertActive -> dp(86f) + off()
        isStackedMediaTimer() -> dp(238f) + off()"""
    )

    # B. Horizontal swipe on collapsed pill swaps split-bubble activities
    iv = iv.replace(
        """                    // B. Swipe left/right cycles Music <-> Notifications <-> Live Cards
                    val totalSlots = (if (playing) LiveActivityHub.activeSessions.size.coerceAtLeast(1) else 0) +""",
        """                    // B0. Swipe left/right when Split Bubble is active swaps primary <-> secondary pill
                    if (hasSplitBubble() && abs(dx) > dp(22f) && abs(dx) > abs(dy) * 1.15f) {
                        splitSwapped = !splitSwapped
                        carouselAnimX = if (dx < 0f) bw * 0.28f else -bw * 0.28f
                        carouselDragX = 0f
                        dismissDragY = 0f
                        jellyX = if (dx < 0f) -0.075f else 0.075f
                        jellyY = -0.038f
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        postInvalidateOnAnimation()
                        return true
                    }

                    // B. Swipe left/right cycles Music <-> Notifications <-> Live Cards
                    val totalSlots = (if (playing) LiveActivityHub.activeSessions.size.coerceAtLeast(1) else 0) +"""
    )

    # C. Expanded touch handling for Stacked Media + Nav buttons & Vertical Flashlight Cone
    iv = iv.replace(
        """                // Expanded OTP Pill -> 1-tap copy""",
        """                // Stacked Media + Navigation bottom action pills (Exit Nav / Open Maps)
                if (isStackedMediaNav() && ev.y >= bh - dp(56f)) {
                    if (localX < bw * 0.5f) {
                        clearNavigation()
                    } else {
                        try {
                            val launch = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                            if (launch != null) {
                                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(launch)
                            }
                        } catch (_: Throwable) {}
                        collapseNow()
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    invalidate()
                    return true
                }

                // Expanded OTP Pill -> 1-tap copy"""
    )

    # D. Wire custom Bounce & Snap spring curves into step loop
    iv = iv.replace(
        """        if (activeAnim) {
            val stiffW = if (expanded) 340f else 380f
            val dampW  = if (expanded) 29.0f else 41.0f
            val stiffH = if (expanded) 285f else 410f
            val dampH  = if (expanded) 26.5f else 43.0f
            val stiffK = if (expanded) 310f else 390f
            val dampK  = if (expanded) 27.5f else 42.0f""",
        """        if (activeAnim) {
            val baseSnap = (if (expanded) cfg.animExpandSnap else cfg.animAppearSnap).coerceIn(160, 700).toFloat()
            val bounceFrac = ((if (expanded) cfg.animExpandBounce else cfg.animAppearBounce).coerceIn(0, 85)) / 100f
            val zeta = (1.02f - bounceFrac * 0.78f).coerceIn(0.24f, 1.05f)
            val stiffW = baseSnap * 0.96f
            val dampW  = 2f * zeta * kotlin.math.sqrt(stiffW)
            val stiffH = baseSnap * 0.88f
            val dampH  = 2f * zeta * kotlin.math.sqrt(stiffH)
            val stiffK = baseSnap * 0.92f
            val dampK  = 2f * zeta * kotlin.math.sqrt(stiffK)"""
    )

    # E. Vertical volumetric flashlight cone when standalone torchActive is expanded
    old_torch_expanded = """                val emitterCx = dp(32f)
                val emitterCy = o + stackOffset + dp(30f)
                val emitterR = dp(17f)

                val beamLen = dp(52f) + dp(44f) * torchFrac
                val beamHalfH = dp(10f) + dp(11f) * torchFrac
                edge.reset()
                edge.moveTo(emitterCx + dp(4f), emitterCy - dp(6f))
                edge.lineTo(emitterCx + beamLen, emitterCy - beamHalfH)
                edge.lineTo(emitterCx + beamLen, emitterCy + beamHalfH)
                edge.lineTo(emitterCx + dp(4f), emitterCy + dp(6f))
                edge.close()
                p.shader = LinearGradient(
                    emitterCx, emitterCy, emitterCx + beamLen, emitterCy,
                    Color.argb(((95f + 95f * torchFrac) * contentA).toInt().coerceIn(0, 255), 255, 224, 102),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                c.drawPath(edge, p)
                p.shader = null"""

    new_torch_expanded = """                if (!stacked) {
                    val coneBaseCx = w * 0.5f
                    val coneBaseY = h - dp(38f)
                    val coneTopY = o + dp(14f) + (coneBaseY - (o + dp(14f))) * (1f - torchFrac.coerceIn(0.08f, 1f))
                    val spreadHalfW = dp(24f) + dp(46f) * torchFrac
                    edge.reset()
                    edge.moveTo(coneBaseCx - dp(8f), coneBaseY)
                    edge.lineTo(coneBaseCx - spreadHalfW, coneTopY)
                    edge.lineTo(coneBaseCx + spreadHalfW, coneTopY)
                    edge.lineTo(coneBaseCx + dp(8f), coneBaseY)
                    edge.close()
                    p.shader = LinearGradient(
                        coneBaseCx, coneBaseY, coneBaseCx, coneTopY,
                        Color.argb(((150f + 95f * torchFrac) * contentA).toInt().coerceIn(0, 255), 255, 236, 155),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    c.drawPath(edge, p)
                    p.shader = null
                }

                val emitterCx = dp(32f)
                val emitterCy = o + stackOffset + dp(30f)
                val emitterR = dp(17f)

                val beamLen = dp(52f) + dp(44f) * torchFrac
                val beamHalfH = dp(10f) + dp(11f) * torchFrac
                edge.reset()
                edge.moveTo(emitterCx + dp(4f), emitterCy - dp(6f))
                edge.lineTo(emitterCx + beamLen, emitterCy - beamHalfH)
                edge.lineTo(emitterCx + beamLen, emitterCy + beamHalfH)
                edge.lineTo(emitterCx + dp(4f), emitterCy + dp(6f))
                edge.close()
                p.shader = LinearGradient(
                    emitterCx, emitterCy, emitterCx + beamLen, emitterCy,
                    Color.argb(((95f + 95f * torchFrac) * contentA).toInt().coerceIn(0, 255), 255, 224, 102),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                c.drawPath(edge, p)
                p.shader = null"""
    iv = iv.replace(old_torch_expanded, new_torch_expanded)

    # F. Navigation & System Alert Icons (Airplane / Vibrate / Silent / Ring / Charging)
    iv = iv.replace(
        "        // ---- TURN-BY-TURN NAVIGATION PILL ---------------------------------------------------\n        if (navActive && !notifActive && !sysAlertActive) {",
        "        // ---- TURN-BY-TURN NAVIGATION PILL (standalone when no media playing) -----------------\n        if (navActive && !isStackedMediaNav() && !notifActive && !sysAlertActive) {"
    )

    old_sys_alert = """            if (sysIconKind == "bell") {
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r * 0.7f), 180f, 180f, true, p)
                c.drawRect(cx - r, cy, cx + r, cy + r * 0.6f, p)
                c.drawCircle(cx, cy + r * 0.85f, r * 0.25f, p)
            } else {
                drawBoltIcon(c, cx, cy, r * 1.15f)
            }"""

    new_sys_alert = """            when (sysIconKind) {
                "airplane" -> {
                    c.drawRoundRect(cx - r * 1.1f, cy - r * 0.16f, cx + r * 1.1f, cy + r * 0.16f, r * 0.15f, r * 0.15f, p)
                    edge.reset()
                    edge.moveTo(cx - r * 0.1f, cy - r * 1.05f)
                    edge.lineTo(cx + r * 0.35f, cy)
                    edge.lineTo(cx - r * 0.1f, cy + r * 1.05f)
                    edge.lineTo(cx - r * 0.32f, cy)
                    edge.close()
                    c.drawPath(edge, p)
                }
                "vibrate" -> {
                    c.drawRoundRect(cx - r * 0.45f, cy - r * 0.8f, cx + r * 0.45f, cy + r * 0.8f, r * 0.2f, r * 0.2f, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f)
                    c.drawLine(cx - r * 0.78f, cy - r * 0.45f, cx - r * 0.78f, cy + r * 0.45f, p)
                    c.drawLine(cx + r * 0.78f, cy - r * 0.45f, cx + r * 0.78f, cy + r * 0.45f, p)
                    p.style = Paint.Style.FILL
                }
                "silent" -> {
                    c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r * 0.7f), 180f, 180f, true, p)
                    c.drawRect(cx - r, cy, cx + r, cy + r * 0.6f, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.8f); p.color = Color.WHITE
                    c.drawLine(cx - r * 0.95f, cy - r * 0.95f, cx + r * 0.95f, cy + r * 0.95f, p)
                    p.style = Paint.Style.FILL; p.color = sysColor
                }
                "bell" -> {
                    c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r * 0.7f), 180f, 180f, true, p)
                    c.drawRect(cx - r, cy, cx + r, cy + r * 0.6f, p)
                    c.drawCircle(cx, cy + r * 0.85f, r * 0.25f, p)
                }
                else -> drawBoltIcon(c, cx, cy, r * 1.15f)
            }"""
    iv = iv.replace(old_sys_alert, new_sys_alert)

    # G. Swapped compact pill rendering + Stacked Media+Nav bottom card
    iv = iv.replace(
        "        // ---- STACKED MEDIA + TIMER TOP SUB-CARD STRIP ---------------------------------------",
        """        // ---- STACKED MEDIA + NAVIGATION BOTTOM CARD -----------------------------------------
        if (isStackedMediaNav() && kc > 0.35f) {
            val na = ((kc - 0.35f) / 0.65f).coerceIn(0f, 1f)
            val nAlpha = (255f * na).toInt().coerceIn(0, 255)
            val cardL = dp(12f)
            val cardR = w - dp(12f)
            val cardT = h - dp(86f)
            val cardB = h - dp(10f)
            p.style = Paint.Style.FILL
            p.color = Color.argb((42f * na).toInt(), 255, 255, 255)
            c.drawRoundRect(cardL, cardT, cardR, cardB, dp(20f), dp(20f), p)

            p.color = Color.argb((64f * na).toInt(), 77, 171, 247)
            c.drawCircle(cardL + dp(22f), cardT + dp(22f), dp(14f), p)
            p.color = Color.argb(nAlpha, 77, 171, 247)
            drawNavArrow(c, cardL + dp(22f), cardT + dp(22f), dp(8.5f), navDir)

            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(13f); p.color = Color.argb(nAlpha, 255, 255, 255)
            val navHead = if (navDistance.isNotEmpty()) "$navDistance - $navStreet" else navStreet.ifEmpty { "Active Navigation" }
            drawShadowedText(c, fitText(navHead, cardR - cardL - dp(54f)), cardL + dp(44f), cardT + dp(26f), p)
            applyTextShadow(false)

            val btnY0 = cardB - dp(32f)
            val btnY1 = cardB - dp(8f)
            val midBtn = (cardL + cardR) * 0.5f
            p.color = Color.argb((65f * na).toInt(), 255, 92, 92)
            c.drawRoundRect(cardL + dp(8f), btnY0, midBtn - dp(4f), btnY1, dp(12f), dp(12f), p)
            p.color = Color.argb((65f * na).toInt(), 77, 171, 247)
            c.drawRoundRect(midBtn + dp(4f), btnY0, cardR - dp(8f), btnY1, dp(12f), dp(12f), p)

            p.typeface = boldTypeface; p.textSize = dp(11f); p.textAlign = Paint.Align.CENTER
            p.color = Color.argb(nAlpha, 255, 160, 160)
            c.drawText("Exit navigation", (cardL + dp(8f) + midBtn - dp(4f)) * 0.5f, btnY0 + dp(16f), p)
            p.color = Color.argb(nAlpha, 160, 215, 255)
            c.drawText("Open", (midBtn + dp(4f) + cardR - dp(8f)) * 0.5f, btnY0 + dp(16f), p)
            p.textAlign = Paint.Align.LEFT
        }

        // ---- STACKED MEDIA + TIMER TOP SUB-CARD STRIP ---------------------------------------"""
    )

    # Render swapped secondary activity inside main compact pill when splitSwapped == true
    iv = iv.replace(
        "        // ---- ALBUM ART (TURN ON / OFF ABLE) -------------------------------------------------",
        """        // ---- SWAPPED SPLIT-BUBBLE PRIMARY SLOT (Timer/Stopwatch/Download in main pill) ------
        if (hasSplitBubble() && splitSwapped && kc < 0.35f) {
            val swapCol = when {
                IslandView.timerMode == 1 -> Color.rgb(251, 146, 60)
                IslandView.timerMode == 2 -> Color.rgb(56, 189, 248)
                else -> acc
            }
            val rBadge = dp(9f)
            val bx = dp(18f)
            val by = hc * 0.5f
            p.style = Paint.Style.FILL
            p.color = Color.argb(56, Color.red(swapCol), Color.green(swapCol), Color.blue(swapCol))
            c.drawCircle(bx, by, rBadge, p)
            p.color = swapCol
            c.drawCircle(bx, by, rBadge * 0.48f, p)

            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(12.5f); p.color = Color.WHITE
            val primarySwapTxt = when {
                IslandView.timerMode != 0 -> IslandView.formatTimerText()
                hasActiveTimer -> timerDisplay()
                hasDownloadProgress -> "$dlTitle ($dlPct%)"
                else -> fmt(localStopwatchMs())
            }
            drawShadowedText(c, fitText(primarySwapTxt, w - dp(42f)), bx + rBadge + dp(8f), by + dp(4.2f), p)
            applyTextShadow(false)
            c.restore()
            drawSplitSecondaryBubble(c, acc, dim)
            updateAndDrawParticles(c, dt)
            c.restore()
            postInvalidateOnAnimation()
            return
        }

        // ---- ALBUM ART (TURN ON / OFF ABLE) -------------------------------------------------"""
    )

    # When splitSwapped == true, draw mini album art inside the detached secondary bubble
    iv = iv.replace(
        """        if (IslandView.timerMode != 0) {""",
        """        if (splitSwapped && (playing || demo)) {
            val artPad = dp(2.5f)
            c.save()
            edge.reset(); edge.addCircle(cx, cy, r - artPad, Path.Direction.CW); c.clipPath(edge)
            artLayer(c, art, cx - r + artPad, cy - r + artPad, (r - artPad) * 2f, acc, alpha)
            c.restore()
        } else if (IslandView.timerMode != 0) {"""
    )

write_file("IslandView.kt", iv)

# ---------------------------------------------------------------------------
# 5. MainActivity.kt: Interactive "Animation Curves" card (Expand/Appear/Split)
# ---------------------------------------------------------------------------
ma = read_file("MainActivity.kt")
if "Animation Curves" not in ma:
    curve_block = """
        // ── INTERACTIVE ANIMATION CURVES CARD (Expand / Appear / Split) ────
        val curveCard = addM3Card("Animation Curves", "Tune spring overshoot and settle speed with live curve preview")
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

                val zeta = (1.02f - (bounceVal / 100f) * 0.78f).coerceIn(0.24f, 1.05f)
                val k = snapVal.coerceIn(160, 700).toFloat()
                val cDamp = 2f * zeta * kotlin.math.sqrt(k)
                var pos = 0f
                var vel = 0f
                val dt = 0.006f
                val steps = 110
                curvePath.reset()
                for (i in 0..steps) {
                    val x = padX + (w - padX * 2f) * (i.toFloat() / steps.toFloat())
                    val y = (h - padBot) - (h - padBot - targetY) * pos
                    if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                    val a = (1f - pos) * k - vel * cDamp
                    vel += a * dt
                    pos += vel * dt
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
"""
    ma = ma.replace(
        '    private fun renderEffectsTab(c: Prefs.Cfg) {',
        '    private fun renderEffectsTab(c: Prefs.Cfg) {\n' + curve_block
    )
write_file("MainActivity.kt", ma)
print("[DONE] All 5 files upgraded and verified.")
