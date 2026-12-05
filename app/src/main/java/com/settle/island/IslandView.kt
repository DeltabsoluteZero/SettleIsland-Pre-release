package com.settle.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.media.session.PlaybackState
import android.os.PowerManager
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.io.File
import java.util.Random
import kotlin.math.*

/** Damped-spring curve: a small, natural overshoot that settles smoothly. */
private class SpringInterp(private val zeta: Float = .72f, private val w0: Float = 18f, private val secs: Float = .65f) : TimeInterpolator {
    override fun getInterpolation(t: Float): Float {
        if (t >= 1f) return 1f
        val x = t * secs; val wd = w0 * sqrt(1f - zeta * zeta)
        return 1f - exp(-zeta * w0 * x) * (cos(wd * x) + zeta * w0 / wd * sin(wd * x))
    }
}

/**
 * The island. Features:
 * - Clean vector icons (zero emojis on the island)
 * - Left / Right TWS earbud battery detection (L:85% R:90%)
 * - Notification particle burst system (Sparks / Stars / Confetti)
 * - Per-sender custom text tags & accent colors when someone texts you
 */
class IslandView(ctx: Context) : View(ctx) {
    var onAction: (String) -> Unit = {}
    var onSeek: (Long) -> Unit = {}
    var onSwitchPlayer: () -> Unit = {}
    var onSetVolume: (Int) -> Unit = {}
    var onNotifTap: () -> Unit = {}
    var onNotifAction: (Int) -> Unit = {}
    var onNotifReply: (Int) -> Unit = {}
    var onToggleTorchOff: () -> Unit = {}
    var onSetTorchLevel: (Int) -> Unit = {}
    var onCopyOtp: (String) -> Unit = {}
    var onCopyClipPocket: () -> Unit = {}
    var onLaunchDockSlot: (Int) -> Unit = {}
    var onAdjustVolume: (Int) -> Unit = {}
    var onDragPosition: (Float, Float) -> Unit = { _, _ -> }
    var onPinchScale: (Float) -> Unit = {}

    var cfg: Prefs.Cfg = Prefs.read(ctx)
        set(v) {
            field = v
            syncFont()
            updateFpsLoop()
            requestLayout()
            invalidate()
        }

    companion object {

        @Volatile var callActive: Boolean = false
        @Volatile var callCaller: String = ""
        @Volatile var callApp: String = ""
        @Volatile var callStartMs: Long = 0L
        @Volatile var callMuted: Boolean = false
        @Volatile var callSpeaker: Boolean = false
        @Volatile var callMuteIntent: android.app.PendingIntent? = null
        @Volatile var callSpeakerIntent: android.app.PendingIntent? = null
        @Volatile var callEndIntent: android.app.PendingIntent? = null

        @Volatile var fftBass: Float = 0f
        @Volatile var fftMid: Float = 0f
        @Volatile var fftTreble: Float = 0f

        @Volatile var shizukuGranted: Boolean = false
        @Volatile var batteryTempC: Float = 0f
        @Volatile var isLandscapeMode: Boolean = false

        val clipStash = java.util.concurrent.CopyOnWriteArrayList<String>()

        fun pushClipboardStash(raw: String) {
            val clean = raw.trim().replace("\n", " ")
            if (clean.isEmpty() || clean.length > 64) return
            clipStash.remove(clean)
            clipStash.add(0, clean)
            while (clipStash.size > 3) {
                clipStash.removeAt(clipStash.size - 1)
            }
        }

        fun publishActiveCall(
            caller: String,
            appName: String,
            startElapsedMs: Long,
            mutePi: android.app.PendingIntent?,
            speakerPi: android.app.PendingIntent?,
            endPi: android.app.PendingIntent?
        ) {
            callActive = true
            callCaller = caller.ifEmpty { "Active Call" }
            callApp = appName
            if (callStartMs <= 0L) {
                callStartMs = if (startElapsedMs > 0L) startElapsedMs else SystemClock.elapsedRealtime()
            }
            if (mutePi != null) callMuteIntent = mutePi
            if (speakerPi != null) callSpeakerIntent = speakerPi
            if (endPi != null) callEndIntent = endPi
            SettleIslandService.instance?.refresh()
        }

        fun clearActiveCall() {
            callActive = false
            callCaller = ""
            callApp = ""
            callStartMs = 0L
            callMuted = false
            callSpeaker = false
            callMuteIntent = null
            callSpeakerIntent = null
            callEndIntent = null
            SettleIslandService.instance?.refresh()
        }

        fun formatCallDuration(): String {
            if (!callActive || callStartMs <= 0L) return "00:00"
            val sec = ((SystemClock.elapsedRealtime() - callStartMs) / 1000L).coerceAtLeast(0L)
            val m = sec / 60L
            val s = sec % 60L
            return String.format("%02d:%02d", m, s)
        }


        @Volatile var navManeuver: String = ""
        @Volatile var navDistance: String = ""
        @Volatile var navEta: String = ""
        @Volatile var navUpdatedMs: Long = 0L

        @Volatile var dlTitle: String = ""
        @Volatile var dlPercent: Int = -1
        @Volatile var dlUpdatedMs: Long = 0L

        @Volatile var keepScreenOnActive: Boolean = false

        fun publishNavigation(maneuver: String, distance: String, eta: String) {
            navManeuver = maneuver
            navDistance = distance
            navEta = eta
            navUpdatedMs = SystemClock.elapsedRealtime()
            SettleIslandService.instance?.refresh()
        }

        fun clearNavigation() {
            navManeuver = ""
            navDistance = ""
            navEta = ""
            navUpdatedMs = 0L
        }

        fun hasValidNavigation(): Boolean {
            if (navManeuver.isEmpty() && navDistance.isEmpty()) return false
            if (SystemClock.elapsedRealtime() - navUpdatedMs > 20_000L) {
                clearNavigation()
                return false
            }
            return true
        }

        fun publishDownloadProgress(title: String, progress: Int, maxVal: Int) {
            if (maxVal <= 0 || progress < 0) return
            dlTitle = title.ifEmpty { "Downloading" }
            dlPercent = ((progress * 100f) / maxVal.toFloat()).toInt().coerceIn(0, 100)
            dlUpdatedMs = SystemClock.elapsedRealtime()
            SettleIslandService.instance?.refresh()
        }

        fun clearDownloadProgress() {
            dlTitle = ""
            dlPercent = -1
            dlUpdatedMs = 0L
        }

        fun hasValidDownload(): Boolean {
            if (dlPercent < 0) return false
            val age = SystemClock.elapsedRealtime() - dlUpdatedMs
            if ((dlPercent >= 100 && age > 2_500L) || age > 15_000L) {
                clearDownloadProgress()
                return false
            }
            return true
        }


        @Volatile var activeOtpCode: String = ""
        @Volatile var activeOtpSource: String = ""
        @Volatile var activeOtpStartMs: Long = 0L
        @Volatile var activeOtpExpiresMs: Long = 0L
        @Volatile var otpCopiedUntilMs: Long = 0L

        @Volatile var timerMode: Int = 0
        @Volatile var timerRunning: Boolean = false
        @Volatile var timerTotalMs: Long = 300_000L
        @Volatile var timerRemainingMs: Long = 300_000L
        @Volatile var timerEndElapsedMs: Long = 0L
        @Volatile var swAccumulatedMs: Long = 0L
        @Volatile var swStartElapsedMs: Long = 0L

        @Volatile var hwPopTitle: String = ""
        @Volatile var hwPopSub: String = ""
        @Volatile var hwPopColor: Int = Color.rgb(56, 189, 248)
        @Volatile var hwPopProgress: Float = -1f
        @Volatile var hwPopStartMs: Long = 0L
        @Volatile var hwPopUntilMs: Long = 0L
        @Volatile var isGameForeground: Boolean = false
        @Volatile var activeInstance: IslandView? = null

        fun forceReloadConfig(ctx: Context? = null) {
            activeInstance?.post { activeInstance?.reloadDesignConfigNow() }
        }

        fun publishOtpCode(code: String, source: String) {
            val now = SystemClock.elapsedRealtime()
            activeOtpCode = code
            activeOtpSource = source
            activeOtpStartMs = now
            activeOtpExpiresMs = now + 25_000L
            otpCopiedUntilMs = 0L
            SettleIslandService.instance?.refresh()
        }

        fun clearOtpCode() {
            activeOtpCode = ""
            activeOtpSource = ""
            activeOtpExpiresMs = 0L
            otpCopiedUntilMs = 0L
        }

        fun hasValidOtp(): Boolean {
            if (activeOtpCode.isEmpty()) return false
            val now = SystemClock.elapsedRealtime()
            if (otpCopiedUntilMs > 0L && now >= otpCopiedUntilMs) {
                clearOtpCode()
                return false
            }
            if (now >= activeOtpExpiresMs) {
                clearOtpCode()
                return false
            }
            return true
        }

        fun startQuickTimer(minutes: Int = 5) {
            val now = SystemClock.elapsedRealtime()
            val dur = (minutes.coerceAtLeast(1) * 60_000L)
            timerMode = 1; timerRunning = true; timerTotalMs = dur; timerRemainingMs = dur; timerEndElapsedMs = now + dur
        }

        fun startStopwatch() {
            val now = SystemClock.elapsedRealtime()
            timerMode = 2; timerRunning = true; swAccumulatedMs = 0L; swStartElapsedMs = now
        }

        fun addTimerMinute() {
            if (timerMode != 1) { startQuickTimer(1); return }
            timerTotalMs += 60_000L
            if (timerRunning) timerEndElapsedMs += 60_000L else timerRemainingMs += 60_000L
        }

        fun toggleTimerPause() {
            val now = SystemClock.elapsedRealtime()
            when (timerMode) {
                1 -> if (timerRunning) {
                    timerRemainingMs = (timerEndElapsedMs - now).coerceAtLeast(0L)
                    timerRunning = false
                } else {
                    if (timerRemainingMs <= 0L) timerRemainingMs = timerTotalMs
                    timerEndElapsedMs = now + timerRemainingMs
                    timerRunning = true
                }
                2 -> if (timerRunning) {
                    swAccumulatedMs += (now - swStartElapsedMs).coerceAtLeast(0L)
                    timerRunning = false
                } else {
                    swStartElapsedMs = now
                    timerRunning = true
                }
            }
        }

        fun resetTimer() {
            timerMode = 0; timerRunning = false; timerRemainingMs = 0L; timerEndElapsedMs = 0L; swAccumulatedMs = 0L; swStartElapsedMs = 0L
        }

        fun getCurrentTimerMs(): Long {
            val now = SystemClock.elapsedRealtime()
            return when (timerMode) {
                1 -> if (timerRunning) {
                    val rem = timerEndElapsedMs - now
                    if (rem <= 0L) { timerRunning = false; timerRemainingMs = 0L; 0L } else rem
                } else timerRemainingMs
                2 -> if (timerRunning) swAccumulatedMs + (now - swStartElapsedMs).coerceAtLeast(0L) else swAccumulatedMs
                else -> 0L
            }
        }

        fun formatTimerText(): String {
            val ms = getCurrentTimerMs()
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val hrs = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return when {
                timerMode == 2 && hrs == 0L -> String.format("%02d:%02d.%d", mins, secs, ((ms % 1000L) / 100L).toInt())
                hrs > 0L -> String.format("%d:%02d:%02d", hrs, mins, secs)
                else -> String.format("%02d:%02d", mins, secs)
            }
        }

        fun getTimerProgress(): Float = when (timerMode) {
            1 -> (getCurrentTimerMs().toFloat() / timerTotalMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            2 -> ((getCurrentTimerMs() % 60_000L).toFloat() / 60_000f).coerceIn(0f, 1f)
            else -> 0f
        }

        fun triggerHardwarePopIn(title: String, sub: String, color: Int, progress: Float = -1f) {
            val now = SystemClock.elapsedRealtime()
            hwPopTitle = title; hwPopSub = sub; hwPopColor = color; hwPopProgress = progress
            hwPopStartMs = now; hwPopUntilMs = now + 2_800L
            SettleIslandService.instance?.refresh()
        }

        fun hasValidHardwarePopIn(): Boolean {
            if (hwPopTitle.isEmpty()) return false
            if (SystemClock.elapsedRealtime() >= hwPopUntilMs) {
                hwPopTitle = ""; hwPopSub = ""; hwPopProgress = -1f; return false
            }
            return true
        }










        // Built-in interactive Timer / Stopwatch state (0 = off, 1 = countdown timer, 2 = stopwatch)












        const val Z_BODY = 0
        const val Z_BAR = 1
        const val Z_CTRL = 2
        const val Z_ART = 3
        const val Z_PLAYER = 4
        const val Z_VOL = 5
        const val Z_LYRICS_BTN = 6

        val DEMO_TRACKS = listOf(
            Triple("Preview Song — SettleIsland", "Interactive Demo", 215_000L),
            Triple("Midnight Synthwave", "Demo Track 2", 168_000L),
            Triple("Neon Horizon (Extended Mix)", "Demo Track 3", 252_000L)
        )
    }

    private data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var color: Int,
        var rot: Float,
        var vRot: Float,
        var life: Float,
        var maxLife: Float
    )

    private val d: Float get() = resources.displayMetrics.density * cfg.scale
    private fun dp(v: Float) = v * d
    private fun hasGap() = cfg.shape.gap > 0f
    private fun off() = if (hasGap()) dp(30f) else 0f

    private var splitSwapped = false

    private fun hasSplitBubble(): Boolean {
        val primaryPlaying = playing || demo
        val secondaryActive = (IslandView.timerMode != 0) || hasActiveTimer || hasDownloadProgress || localStopwatchRunning
        val torchPlusTimer = torchActive && cfg.flashlightPill && secondaryActive
        return ((primaryPlaying && secondaryActive) || torchPlusTimer) && !notifActive && !sysAlertActive && !navActive && !callActive && !cfg.dragMode
    }

    private fun isStackedMediaNav(): Boolean {
        val hasMedia = playing || demo || title.isNotEmpty() || artist.isNotEmpty() || duration > 0L || playerPkg.isNotEmpty()
        return hasMedia && navActive && !notifActive && !callActive && !torchActive && !sysAlertActive
    }

    fun currentTouchBoxSize(): Pair<Int, Int> {
        val activeBig = isExpandedLayoutBounds()
        return if (activeBig) {
            (wE() + dp(12f)).roundToInt() to (hE() + dp(12f)).roundToInt()
        } else {
            val splitPad = if (hasSplitBubble()) (hC() + dp(10f)).roundToInt() else 0
            ((wC() + dp(12f)).roundToInt() + splitPad) to (hC() + dp(12f) + (if (cfg.dragMode) dp(26f) else 0f)).roundToInt()
        }
    }

    private fun isExpandedLayoutBounds(): Boolean {
        return expanded || k > 0.01f || kW > 0.01f || kH > 0.01f
    }

    private fun wC(): Float {
        val mediaShown = playing || demo || title.isNotEmpty()
        val fpsExtra = if (cfg.showFpsPill && !expanded && !mediaShown && !hasGap()) 34f else 0f
        val netExtra = if (cfg.showNetSpeed && !mediaShown && !hasGap()) 44f else 0f
        val base = if (hasGap()) cfg.gap + (cfg.shape.cw - cfg.shape.gap) else cfg.shape.cw + fpsExtra + netExtra
        return min(dp(base), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    }
    private fun hC() = dp(cfg.shape.ch)
    private fun wE() = min(dp(364f), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    private fun isTimerActivityActive(): Boolean =
        timerMode != 0 || hasActiveTimer || (cfg.builtInTimer && (localStopwatchRunning || localStopwatchAccumMs > 0L))

    private fun isStackedTimerTorch(): Boolean =
        isTimerActivityActive() && torchActive && cfg.flashlightPill && !notifActive && !callActive && !sysAlertActive

    private fun isStackedMediaTimer(): Boolean {
        val hasMedia = playing || demo || title.isNotEmpty() || artist.isNotEmpty() || duration > 0L || playerPkg.isNotEmpty()
        return hasMedia && isTimerActivityActive() && !notifActive && !callActive && !torchActive && !sysAlertActive
    }

    private fun hE(): Float = when {
        notifActive -> {
            val base = if (notifActions.isNotEmpty()) dp(154f) else dp(120f)
            val replyExtra = if (replyInputOpen) dp(48f) else 0f
            base + replyExtra + off()
        }
        callActive -> dp(136f) + off()
        isStackedMediaNav() -> dp(284f) + off()
        navActive -> dp(116f) + off()
        isStackedTimerTorch() -> dp(196f) + off()
        torchActive -> dp(164f) + off()
        sysAlertActive -> dp(86f) + off()
        isStackedMediaTimer() -> dp(238f) + off()
        else -> dp(196f) + off()
    }
    private fun bodyW() = min(lerp(wC(), wE(), kW), width.toFloat())
    private fun bodyH() = min(lerp(hC(), if (smoothHE > 1f) smoothHE else hE(), kH), height.toFloat())
    private fun splitExtraW(): Float = if (hasSplitBubble()) (hC() + dp(10f)) * (1f - k) else 0f
    private fun bodyLeft() = (width - (bodyW() + splitExtraW())) / 2f

    // Particle burst state
    private val particles = ArrayList<Particle>(64)
    private var boomFlash = 0f
    private var boomX = 0f
    private var boomY = 0f
    private val rng = Random()

    // Media state
    private var title = ""; private var artist = ""; private var albumName = ""
    private var art: Bitmap? = null; private var prevArt: Bitmap? = null; private var artT = 1f
    private var artAccent = Color.rgb(124, 92, 255)
    private var artAccent2 = Color.rgb(61, 220, 151)
    private var playerAppName = ""; private var playerPkg = ""; private var playerAppIcon: Bitmap? = null; private var playerCount = 1
    private var playing = false; private var optimisticUntil = 0L; private var seekLockUntil = 0L
    private var duration = 0L; private var demo = false; private var demoIdx = 0
    private var basePos = 0L; private var baseTime = 0L; private var speed = 1f
    private var lyricsDrawerOpen = false
    private var liveLyricLine = ""

    // Device, TWS L/R Earbuds, FPS, Network & Privacy telemetry
    private var deviceName = "Speaker"; private var deviceKind = "speaker"; private var deviceCodec = ""
    private var btDeviceBat = -1
    private var leftBatPct = -1; private var rightBatPct = -1; private var caseBatPct = -1
    private var volumePct = 80; private var batteryPct = 100; private var charging = false
    private var currentFps = 60
    private var fpsFrames = 0; private var fpsWindowStart = 0L; private var fpsRunning = false
    private var netSpeedLabel = "0 KB/s"
    var micInUse = false; private set
    var camInUse = false; private set
    var torchActive = false; private set
    private var torchLevel = 1
    private var torchMaxLevel = 1
    private var torchFrac = 1f
    private var scrubbingTorch = false
    private var lastTorchStep = -1

    // Charge-Up -> Detonation Pixelated Boom state + Quick App Dock + Volume HUD + Pomodoro
    var boomChargePhase = 0f // > 0f while charging up before detonation
    var boomChargeColor = Color.WHITE
    private var pendingBoomBlast = false
    private var pendingBoomC1 = Color.WHITE
    private var pendingBoomC2 = Color.CYAN
    private var pendingBoomVip = false

    var quickDockOpen = false; private set
    private val clearQuickDock = Runnable { quickDockOpen = false; invalidate() }
    var lastTapUpMs = 0L
    private var tapCountHelper = 0
    var volumeHudLevel = -1; private set
    private val clearVolumeHud = Runnable { volumeHudLevel = -1; invalidate() }

    var pomodoroEndMs = 0L; private set

    // Screen Recording & Cast Live Activity
    var screenRecActive = false; private set
    var screenRecStartMs = 0L
    var castActive = false; private set
    var castTargetName = ""

    // Smart OTP, Live Activity (Delivery/Ride/Score), Lock-screen & Clipboard Pocket
    var otpCode = ""; private set
    var otpApp = ""; private set
    private val clearOtp = Runnable { otpCode = ""; otpApp = ""; requestLayout(); invalidate() }

    var liveActivityTitle = ""; private set
    var liveActivitySub = ""; private set
    var liveActivityBadge = ""; private set
    private val clearLiveActivity = Runnable { liveActivityTitle = ""; liveActivitySub = ""; liveActivityBadge = ""; requestLayout(); invalidate() }

    var deviceLocked = false; private set
    var clipPocketPreview = ""; private set
    var clipPocketOpen = false; private set
    private val clearClipPocket = Runnable { clipPocketOpen = false; requestLayout(); invalidate() }

    // Built-in focus stopwatch/timer
    var localStopwatchRunning = false; private set
    private var localStopwatchStartMs = 0L
    private var localStopwatchAccumMs = 0L

    // System hardware alert state
    var sysAlertActive = false; private set
    private var sysTitle = ""; private var sysSub = ""
    private var sysColor = Color.rgb(61, 220, 151); private var sysIconKind = "bolt"
    private val clearSysAlert = Runnable {
        sysAlertActive = false
        if (!notifActive && !demo) setExpanded(false)
        invalidate()
    }

    // Turn-by-turn navigation state
    var navActive = false; private set
    private var navDistance = ""; private var navStreet = ""; private var navDir = "straight"

    // Incoming / active call state
    var callActive = false; private set
    private var callName = ""; private var callSub = ""; private var callStartWallMs = 0L
    private var callIcon: Bitmap? = null

    // External chronometer / timer state
    var hasActiveTimer = false; private set
    private var timerLabel = "Timer"
    private var timerTargetMs = 0L
    private var timerCountDown = true

    // Live download progress ring state
    var hasDownloadProgress = false; private set
    private var dlApp = ""; private var dlTitle = ""; private var dlPct = 0; private var dlIcon: Bitmap? = null
    private val clearDownload = Runnable {
        hasDownloadProgress = false
        val wantBig = expanded || k > 0.003f || kW > 0.003f || kH > 0.003f || particles.isNotEmpty()
        if (wantBig != wasExpandedLayout) {
            wasExpandedLayout = wantBig
            requestLayout()
        }
        invalidate()
    }

    // Notification alert state
    var notifActive = false; private set
    private var replyInputOpen = false
    private var notifApp = ""; private var notifTitle = ""; private var notifText = ""
    private var notifCustomTag = ""; private var notifOverrideColor: Int? = null
    private var notifIcon: Bitmap? = null
    private var notifActions: List<String> = emptyList()
    private var notifReplyFlags: List<Boolean> = emptyList()
    private val clearNotif = Runnable {
        if (!replyInputOpen) {
            notifActive = false
            notifCustomTag = ""
            notifOverrideColor = null
            setExpanded(false)
            requestLayout()
            invalidate()
        }
    }

    // Custom font cache
    private var loadedFontKey = ""
    private var baseTypeface: Typeface = Typeface.DEFAULT
    private var boldTypeface: Typeface = Typeface.DEFAULT_BOLD

    // Animation, jelly morph, double-tap ripple & touch state
    private var k = 0f
    private var cubicProgress = 0f
    private var cubicStartK = 0f
    private var cubicStartKW = 0f
    private var cubicStartKH = 0f
    private var cubicLastTarget = -1f
    private var lastCubicKey = ""
    private var cachedCubicInterp: android.view.animation.PathInterpolator? = null
    private fun getCubicInterpolator(): android.view.animation.PathInterpolator {
        val key = "${cfg.animCurveTemplate}:${cfg.cubicX1}:${cfg.cubicY1}:${cfg.cubicX2}:${cfg.cubicY2}"
        cachedCubicInterp?.let { if (lastCubicKey == key) return it }
        val (x1, y1, x2, y2) = when (cfg.animCurveTemplate) {
            "snappy_expo" -> listOf(0.16f, 1.0f, 0.30f, 1.0f)
            "soft_cushion" -> listOf(0.25f, 0.90f, 0.35f, 1.0f)
            "custom_cubic" -> listOf(
                cfg.cubicX1.coerceIn(0.01f, 0.99f), cfg.cubicY1.coerceIn(0f, 1.5f),
                cfg.cubicX2.coerceIn(0.01f, 0.99f), cfg.cubicY2.coerceIn(0f, 1.5f)
            )
            else -> listOf(0.22f, 1.0f, 0.36f, 1.0f) // silk_cubic
        }
        val interp = android.view.animation.PathInterpolator(x1, y1, x2, y2)
        cachedCubicInterp = interp
        lastCubicKey = key
        return interp
    }
    private var expanded = false
    private var carouselDragX = 0f
    private var carouselAnimX = 0f
    private var dismissDragY = 0f
    private var dismissAnimY = 0f
    private var isSwipingCarousel = false
    private var pendingDismissCard: LiveActivityHub.LiveItem? = null
    private var lastSpringFrameMs = 0L
    private var pageSlideOffset = 0f
    private var swipeDownY = -1f
    private var swipeDownX = -1f
    private var activePillPage = 0
    private var wasAnimatingSlide = false
    private var press = 0f; private var pop = 1f; private var scrub = -1f
    private var jellyX = 0f; private var jellyY = 0f
    private var rippleSide = 0; private var rippleAlpha = 0f
    private var volDrag = false; private var volStartY = 0f; private var volStartPct = 80
    private var dragStartRawX = 0f; private var dragStartRawY = 0f
    private var dragStartCfgX = 0f; private var dragStartCfgY = 0f
    private var pinchStartScale = 1f
    private var artAngle = 0f; private var lastFrameMs = 0L
    private var anim: ValueAnimator? = null; private var pressAnim: ValueAnimator? = null
    private var artAnim: ValueAnimator? = null; private var popAnim: ValueAnimator? = null
    private var jellyAnim: ValueAnimator? = null; private var rippleAnim: ValueAnimator? = null
    @Volatile private var ext: FloatArray? = null
    @Volatile private var extTime = 0L
    private val agcPeak = FloatArray(4) { 28f }
    private val bars = FloatArray(4); private var bass = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val tmpTextPaint = android.text.TextPaint()
    private val clip = Path(); private val edge = Path(); private val icon = Path(); private val gooPath = Path()
    private val gradMatrix = Matrix()
    private var cachedBorderLg: LinearGradient? = null
    private var cachedBorderLgSig = 0L
    private var cachedBorderSg: SweepGradient? = null
    private var cachedBorderSgSig = 0L
    private var cachedBeamSg: SweepGradient? = null
    private var cachedBeamSgSig = 0L
    private var lastPillTapMs = 0L
    private val pendingPillExpand = Runnable {
        if (!expanded && !cfg.dragMode && !LiveActivityHub.isCompactOnlyApp(context, cfg)) {
            expanded = true
            springVelK = 1.75f; velKW = 2.15f; velKH = 1.35f
            jellyY = 0.045f
            jellyX = -0.022f
            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            wasExpandedLayout = true
            post { requestLayout() }
            postInvalidateOnAnimation()
        }
    }
    private val collapse = Runnable { if (!demo && !notifActive && !sysAlertActive && !torchActive && !cfg.dragMode) setExpanded(false) }
    private val pendingSingleBodyTap = Runnable { if (expanded && !demo && !notifActive && !sysAlertActive && !torchActive && !cfg.dragMode) setExpanded(false) }
    private var x0 = 0f; private var y0 = 0f; private var longFired = false; private var zone = Z_BODY
    private var lastBodyTapMs = 0L; private var lastBodyTapX = 0f; private var lastBodyTapY = 0f
    private val longPress = Runnable {
        longFired = true
        buzz()
        if (!playing && !demo && title.isEmpty() && cfg.clipboardPocket && clipPocketPreview.isNotEmpty()) {
            clipPocketOpen = !clipPocketOpen
            removeCallbacks(clearClipPocket)
            if (clipPocketOpen) postDelayed(clearClipPocket, 9000L)
            invalidate()
        } else {
            when (cfg.pillLongPressAction) {
                "dock" -> {
                    expanded = true
                    quickDockOpen = true
                    postInvalidateOnAnimation()
                }
                "play_pause" -> onAction("play")
                "next" -> onAction("next")
                "screenshot" -> SettleIslandService.instance?.performShizukuQuickAction("screenshot")
                "lock" -> SettleIslandService.instance?.performShizukuQuickAction("lock")
                else -> onAction("open")
            }
        }
    }

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinchStartScale = cfg.scale
            return cfg.dragMode
        }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!cfg.dragMode) return false
            val nextPct = (pinchStartScale * detector.scaleFactor * 100f).coerceIn(70f, 140f)
            onPinchScale(nextPct)
            return true
        }
    })

    private val fpsPulseRunnable: Runnable = Runnable {
        if (!fpsRunning) return@Runnable
        fpsFrames = 0
        fpsWindowStart = 0L
        Choreographer.getInstance().postFrameCallback(frameCb)
    }

    private val frameCb: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!fpsRunning) return
            if (fpsWindowStart == 0L) fpsWindowStart = frameTimeNanos
            fpsFrames++
            val elapsed = frameTimeNanos - fpsWindowStart
            if (elapsed >= 120_000_000L && fpsFrames >= 4) {
                currentFps = ((fpsFrames * 1_000_000_000.0) / elapsed).roundToInt().coerceIn(1, 240)
                invalidate()
                removeCallbacks(fpsPulseRunnable)
                postDelayed(fpsPulseRunnable, 880L)
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        syncFont()
    }

    override fun onAttachedToWindow() {
        activeInstance = this
        reloadDesignConfigNow()
        try {
            val sp = Prefs.sp(context)
            sp.registerOnSharedPreferenceChangeListener(liveDesignPrefListener)
            boundPrefs = sp
        } catch (_: Throwable) {}
        super.onAttachedToWindow()
        updateFpsLoop()
    }

    override fun onDetachedFromWindow() {
        if (activeInstance === this) activeInstance = null
        try {
            boundPrefs?.unregisterOnSharedPreferenceChangeListener(liveDesignPrefListener)
            boundPrefs = null
        } catch (_: Throwable) {}
        fpsRunning = false
        removeCallbacks(fpsPulseRunnable)
        removeCallbacks(pendingPillExpand)
        Choreographer.getInstance().removeFrameCallback(frameCb)
        super.onDetachedFromWindow()
    }

    private fun updateFpsLoop() {
        val want = isAttachedToWindow && windowVisibility == VISIBLE && !deviceLocked && cfg.showFpsPill && !expanded && !playing
        if (want && !fpsRunning) {
            fpsRunning = true
            fpsFrames = 0
            fpsWindowStart = 0L
            removeCallbacks(fpsPulseRunnable)
            Choreographer.getInstance().postFrameCallback(frameCb)
        } else if (!want && fpsRunning) {
            fpsRunning = false
            removeCallbacks(fpsPulseRunnable)
            Choreographer.getInstance().removeFrameCallback(frameCb)
        }
    }

    private fun syncFont() {
        val key = "${cfg.font}:${cfg.customFontRev}"
        if (key == loadedFontKey) return
        loadedFontKey = key
        val tf = when (cfg.font) {
            "mono" -> Typeface.MONOSPACE
            "serif" -> Typeface.SERIF
            "light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "condensed" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            "custom" -> {
                val f = File(context.filesDir, "custom_font.ttf")
                if (f.exists() && f.length() > 0L) {
                    try { Typeface.createFromFile(f) } catch (_: Exception) { Typeface.DEFAULT }
                } else Typeface.DEFAULT
            }
            else -> Typeface.DEFAULT
        }
        baseTypeface = tf
        boldTypeface = try { Typeface.create(tf, Typeface.BOLD) } catch (_: Exception) { Typeface.DEFAULT_BOLD }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    private fun fmt(ms: Long): String {
        val neg = ms < 0
        val a = abs(ms)
        val hrs = a / 3_600_000
        val mins = (a / 60_000) % 60
        val secs = (a / 1000) % 60
        return if (hrs > 0) {
            "${if (neg) "-" else ""}$hrs:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
        } else {
            "${if (neg) "-" else ""}$mins:${secs.toString().padStart(2, '0')}"
        }
    }
    private fun buzz() { if (cfg.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    private fun dimFactor(): Float {
        if (!cfg.autoDimNight) return 1f
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val pm = context.getSystemService(PowerManager::class.java)
        val powerSave = pm?.isPowerSaveMode == true
        return when {
            powerSave -> 0.62f
            night -> (cfg.nightDimPct.coerceIn(40, 95) / 100f)
            else -> 1f
        }
    }

    private fun colorForKey(key: String): Int {
        val s = key.trim()
        if (s.startsWith("#")) {
            return try { Color.parseColor(s) } catch (_: Throwable) { Color.parseColor("#38BDF8") }
        }
        s.toIntOrNull()?.let { return it }
        return when (s.lowercase()) {
            "cyan", "sky", "blue", "default" -> Color.parseColor("#38BDF8")
            "indigo" -> Color.parseColor("#818CF8")
            "violet", "purple", "lavender" -> Color.parseColor("#C084FC")
            "emerald", "green", "mint", "teal" -> Color.parseColor("#34D399")
            "rose", "pink", "magenta" -> Color.parseColor("#FB7185")
            "red", "crimson" -> Color.parseColor("#EF4444")
            "amber", "gold", "yellow", "orange" -> Color.parseColor("#FBBF24")
            "white", "silver", "glass" -> Color.WHITE
            else -> Color.parseColor("#38BDF8")
        }
    }

    private fun accents(): Pair<Int, Int> {
        if (notifActive && notifOverrideColor != null) {
            val c1 = notifOverrideColor!!
            val hsv = FloatArray(3)
            Color.colorToHSV(c1, hsv)
            hsv[0] = (hsv[0] + 36f) % 360f
            return c1 to Color.HSVToColor(hsv)
        }
        if (cfg.perAppProfiles && cfg.accent == "art" && playerPkg.isNotEmpty()) {
            when {
                playerPkg.contains("spotify") -> return 0xFF1ED760.toInt() to 0xFF1DB954.toInt()
                playerPkg.contains("youtube") -> return 0xFFFF0033.toInt() to 0xFFFF6B6B.toInt()
                playerPkg.contains("soundcloud") -> return 0xFFFF5500.toInt() to 0xFFFF9E44.toInt()
                playerPkg.contains("apple.android.music") -> return 0xFFFA243C.toInt() to 0xFFFF758F.toInt()
            }
        }
        if (cfg.accent == "art") return artAccent to artAccent2
        val primary = colorForKey(cfg.accent)
        val hsv = FloatArray(3)
        Color.colorToHSV(primary, hsv)
        hsv[0] = (hsv[0] + 42f) % 360f
        hsv[1] = max(hsv[1], 0.45f)
        return primary to Color.HSVToColor(hsv)
    }

    private fun extractDualAccent(bmp: Bitmap) {
        try {
            val grid = Bitmap.createScaledBitmap(bmp, 8, 8, true)
            var bestScore = -1f
            val bestHsv = floatArrayOf(255f, 0.7f, 0.9f)
            val allHsv = ArrayList<FloatArray>(64)
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val px = grid.getPixel(x, y)
                    val hsv = FloatArray(3)
                    Color.colorToHSV(px, hsv)
                    allHsv.add(hsv)
                    val score = hsv[1] * 0.72f + hsv[2] * 0.28f
                    if (score > bestScore) {
                        bestScore = score
                        bestHsv[0] = hsv[0]; bestHsv[1] = hsv[1]; bestHsv[2] = hsv[2]
                    }
                }
            }
            val c1Hsv = floatArrayOf(bestHsv[0], max(bestHsv[1], 0.52f), max(bestHsv[2], 0.82f))
            artAccent = Color.HSVToColor(c1Hsv)

            var bestContrast = -1f
            var c2Hsv: FloatArray? = null
            for (h in allHsv) {
                if (h[2] < 0.22f) continue
                val dh = min(abs(h[0] - c1Hsv[0]), 360f - abs(h[0] - c1Hsv[0])) / 180f
                val ds = abs(h[1] - c1Hsv[1])
                val contrast = dh * 0.8f + ds * 0.2f + h[1] * 0.25f
                if (contrast > bestContrast) {
                    bestContrast = contrast
                    c2Hsv = h
                }
            }
            artAccent2 = if (c2Hsv != null && bestContrast > 0.28f) {
                Color.HSVToColor(floatArrayOf(c2Hsv[0], max(c2Hsv[1], 0.50f), max(c2Hsv[2], 0.80f)))
            } else {
                Color.HSVToColor(floatArrayOf((c1Hsv[0] + 48f) % 360f, c1Hsv[1], c1Hsv[2]))
            }
        } catch (_: Throwable) {}
    }

    private fun pos(): Long {
        val now = SystemClock.elapsedRealtime()
        val v = if (playing) basePos + ((now - baseTime) * speed).toLong() else basePos
        return if (duration > 0) {
            if (demo && playing) v % duration else v.coerceIn(0, duration)
        } else max(v, 0)
    }

    private fun timerDisplay(): String {
        val now = System.currentTimeMillis()
        val diff = if (timerCountDown) max(0L, timerTargetMs - now) else max(0L, now - timerTargetMs)
        return fmt(diff)
    }

    private fun localStopwatchMs(): Long {
        return localStopwatchAccumMs + if (localStopwatchRunning) max(0L, SystemClock.elapsedRealtime() - localStopwatchStartMs) else 0L
    }

    // ---- Particle Burst Engine --------------------------------------------------------------
    fun spawnNotifParticles(c1: Int, c2: Int, vipBoost: Boolean = false) {
        if (cfg.notifParticles != "pixel_boom") {
            boomChargePhase = 0f
            pendingBoomBlast = false
        }
        if (cfg.notifParticles == "pixel_boom") {
            particles.clear()
            boomChargePhase = 1.0f
            boomChargeColor = c1
            pendingBoomBlast = true
            pendingBoomC1 = c1
            pendingBoomC2 = c2
            pendingBoomVip = vipBoost
            // Spawn inward-converging charge pixels around the island perimeter
            val wNow = max(width.toFloat(), dp(140f))
            val hNow = max(height.toFloat(), dp(36f))
            val cx = wNow / 2f
            val cy = hNow / 2f
            val count = if (vipBoost) 22 else 14
            for (i in 0 until count) {
                val ang = (i.toFloat() / count) * (Math.PI.toFloat() * 2f) + (Math.random().toFloat() * 0.35f)
                val dist = max(wNow * 0.62f, dp(72f)) + Math.random().toFloat() * dp(28f)
                val px = cx + cos(ang) * dist
                val py = cy + sin(ang) * (dist * 0.55f)
                val vx = (cx - px) * 3.4f
                val vy = (cy - py) * 3.4f
                val hue = ((i * 360f / count) + (System.nanoTime() % 360L)) % 360f
                val col = Color.HSVToColor(floatArrayOf(hue, 0.92f, 1.0f))
                particles.add(Particle(x = px, y = py, vx = vx, vy = vy, size = dp(3.5f), color = col, life = 0.28f, maxLife = 0.28f, rot = 0f, vRot = 0f))
            }
            postInvalidateOnAnimation()
            return
        }
        val mode = cfg.notifParticles
        if (mode == "off" || mode == "none") return
        val cx = max(wE(), dp(260f)) / 2f
        val cy = dp(52f)

        if (mode == "pixel_boom") {
            boomFlash = 1f
            boomX = cx
            boomY = cy
            val count = if (vipBoost) 54 else 42
            for (i in 0 until count) {
                val angle = rng.nextFloat() * 2f * PI.toFloat()
                val spd = dp(65f + rng.nextFloat() * 175f)
                val hue = ((i * (360f / count)) + rng.nextFloat() * 24f) % 360f
                val rainbowCol = Color.HSVToColor(floatArrayOf(hue, 0.88f, 1f))
                val life = 0.95f + rng.nextFloat() * 0.75f
                particles.add(
                    Particle(
                        x = cx + (rng.nextFloat() - 0.5f) * dp(26f),
                        y = cy + (rng.nextFloat() - 0.5f) * dp(18f),
                        vx = cos(angle) * spd * 1.38f,
                        vy = sin(angle) * spd * 0.85f - dp(35f),
                        size = dp(3.2f + rng.nextFloat() * 3.2f),
                        color = rainbowCol,
                        rot = 0f,
                        vRot = (rng.nextFloat() - 0.5f) * 180f,
                        life = life,
                        maxLife = life
                    )
                )
            }
            invalidate()
            return
        }

        val count = if (vipBoost) 38 else 26
        val sparkBase = if (cfg.sparkColor == "accent") c1 else colorForKey(cfg.sparkColor)
        val hsv = FloatArray(3)
        Color.colorToHSV(sparkBase, hsv)
        val sparkBright = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.55f).coerceIn(0f, 1f), 1f))

        val palette = if (mode == "sparks") {
            intArrayOf(sparkBase, sparkBright, sparkBase, Color.WHITE)
        } else {
            intArrayOf(c1, c2, Color.WHITE, Color.rgb(255, 212, 59))
        }

        for (i in 0 until count) {
            val angle = (rng.nextFloat() * 2f * PI.toFloat())
            val spd = dp(55f + rng.nextFloat() * 145f)
            val vx = cos(angle) * spd * 1.45f
            val vy = sin(angle) * spd * 0.72f - dp(25f)
            val life = 0.85f + rng.nextFloat() * 0.65f
            particles.add(
                Particle(
                    x = cx + (rng.nextFloat() - 0.5f) * dp(140f),
                    y = cy + (rng.nextFloat() - 0.5f) * dp(26f),
                    vx = vx,
                    vy = vy,
                    size = dp(2.4f + rng.nextFloat() * 3.4f),
                    color = palette[rng.nextInt(palette.size)],
                    rot = rng.nextFloat() * 360f,
                    vRot = (rng.nextFloat() - 0.5f) * 420f,
                    life = life,
                    maxLife = life
                )
            )
        }
        invalidate()
    }

    private fun updateAndDrawParticles(c: Canvas, dt: Float) {
        val mode = cfg.notifParticles

        // Rainbow light box & shockwave for Pixelated Boom
        if (boomFlash > 0.01f && mode == "pixel_boom") {
            val prog = 1f - boomFlash
            val alpha = (boomFlash * 215f).toInt().coerceIn(0, 255)
            val boxW = dp(34f) + prog * dp(190f)
            val boxH = dp(22f) + prog * dp(86f)
            val rect = RectF(boomX - boxW / 2f, boomY - boxH / 2f, boomX + boxW / 2f, boomY + boxH / 2f)

            val rainbowColors = intArrayOf(
                Color.argb(alpha, 255, 77, 109),
                Color.argb(alpha, 255, 212, 59),
                Color.argb(alpha, 61, 220, 151),
                Color.argb(alpha, 77, 171, 247),
                Color.argb(alpha, 168, 85, 247),
                Color.argb(alpha, 255, 77, 109)
            )
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb((alpha * 0.42f).toInt(), 255, 90, 120),
                    Color.argb((alpha * 0.42f).toInt(), 255, 220, 80),
                    Color.argb((alpha * 0.42f).toInt(), 70, 235, 170),
                    Color.argb((alpha * 0.42f).toInt(), 90, 175, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            c.drawRoundRect(rect, dp(6f), dp(6f), p)
            p.shader = null

            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.6f * boomFlash + 0.8f)
            p.shader = SweepGradient(boomX, boomY, rainbowColors, null)
            c.drawRoundRect(rect, dp(6f), dp(6f), p)
            p.shader = null
            p.style = Paint.Style.FILL

            boomFlash = (boomFlash - dt * 2.4f).coerceAtLeast(0f)
        }

        if (particles.isEmpty()) return
        val it = particles.iterator()
        while (it.hasNext()) {
            val pt = it.next()
            pt.life -= dt
            if (pt.life <= 0f) {
                it.remove()
                continue
            }
            pt.x += pt.vx * dt
            pt.y += pt.vy * dt
            pt.vx *= (1f - 1.8f * dt).coerceAtLeast(0.7f)
            pt.vy += dp(160f) * dt
            pt.rot = (pt.rot + pt.vRot * dt) % 360f

            val frac = (pt.life / pt.maxLife).coerceIn(0f, 1f)
            val alpha = (frac * 255).toInt().coerceIn(0, 255)
            p.style = Paint.Style.FILL
            p.color = Color.argb(alpha, Color.red(pt.color), Color.green(pt.color), Color.blue(pt.color))

            when (mode) {
                "pixel_boom" -> {
                    // Crisp pixelated square block + bright inner pixel core
                    val sz = pt.size * (0.55f + 0.45f * frac)
                    val px = (pt.x / dp(2f)).roundToInt() * dp(2f)
                    val py = (pt.y / dp(2f)).roundToInt() * dp(2f)
                    c.drawRect(px - sz, py - sz, px + sz, py + sz, p)
                    p.color = Color.argb((alpha * 0.65f).toInt(), 255, 255, 255)
                    c.drawRect(px - sz * 0.4f, py - sz * 0.4f, px + sz * 0.4f, py + sz * 0.4f, p)
                }
                "confetti" -> {
                    c.save()
                    c.translate(pt.x, pt.y)
                    c.rotate(pt.rot)
                    c.drawRoundRect(-pt.size, -pt.size * 0.45f, pt.size, pt.size * 0.45f, dp(1f), dp(1f), p)
                    c.restore()
                }
                "stars" -> {
                    c.save()
                    c.translate(pt.x, pt.y)
                    c.rotate(pt.rot)
                    val rOuter = pt.size * 1.35f
                    val rInner = pt.size * 0.42f
                    icon.reset()
                    icon.moveTo(0f, -rOuter)
                    icon.lineTo(rInner, -rInner)
                    icon.lineTo(rOuter, 0f)
                    icon.lineTo(rInner, rInner)
                    icon.lineTo(0f, rOuter)
                    icon.lineTo(-rInner, rInner)
                    icon.lineTo(-rOuter, 0f)
                    icon.lineTo(-rInner, -rInner)
                    icon.close()
                    c.drawPath(icon, p)
                    c.restore()
                }
                else -> {
                    c.drawCircle(pt.x, pt.y, pt.size * (0.5f + 0.5f * frac), p)
                }
            }
        }
    }

    // ---- public updates from service --------------------------------------------------------
    fun setDeviceTelemetry(route: DeviceTelemetry.AudioRoute, bat: Pair<Int, Boolean>) {
        deviceName = route.name
        deviceKind = route.kind
        deviceCodec = route.codec
        btDeviceBat = route.btBatteryPct
        leftBatPct = route.leftBatPct
        rightBatPct = route.rightBatPct
        caseBatPct = route.caseBatPct
        if (!volDrag) volumePct = route.volumePct
        batteryPct = bat.first
        charging = bat.second
        invalidate()
    }

    fun setNetworkSpeed(label: String) {
        netSpeedLabel = label
        if ((cfg.showNetSpeed && !playing)) invalidate()
    }

    fun setPrivacyIndicators(mic: Boolean, cam: Boolean) {
        if (micInUse != mic || camInUse != cam) {
            micInUse = mic
            camInUse = cam
            requestLayout()
            invalidate()
        }
    }

    private fun detonatePixelBoom() {
        val wNow = max(width.toFloat(), dp(140f))
        val hNow = max(height.toFloat(), dp(36f))
        val cx = wNow / 2f
        val cy = hNow / 2f
        boomFlash = 1.0f
        postInvalidateOnAnimation()
        springJelly(0.085f, -0.055f)
        val count = if (pendingBoomVip) 38 else 26
        val baseHue = (System.nanoTime() / 1_000_000L % 360L).toFloat()
        for (i in 0 until count) {
            val ang = (i.toFloat() / count) * (Math.PI.toFloat() * 2f) + (Math.random().toFloat() * 0.25f)
            val spd = dp(65f) + Math.random().toFloat() * dp(135f)
            val vx = cos(ang) * spd
            val vy = sin(ang) * spd * 0.85f - dp(18f)
            val hue = (baseHue + i * (360f / count)) % 360f
            val col = Color.HSVToColor(floatArrayOf(hue, 0.95f, 1.0f))
            val sz = dp(3.8f + (i % 3) * 1.4f)
            val life = 0.55f + (i % 4) * 0.08f
            particles.add(Particle(x = cx, y = cy, vx = vx, vy = vy, size = sz, color = col, life = life, maxLife = life, rot = 0f, vRot = 0f))
        }
    }

    fun startPomodoro(minutes: Int = 25) {
        pomodoroEndMs = System.currentTimeMillis() + minutes * 60_000L
        requestLayout()
        invalidate()
    }

    fun stopPomodoro() {
        pomodoroEndMs = 0L
        requestLayout()
        invalidate()
    }

    fun showVolumeHud(pct: Int) {
        volumeHudLevel = pct.coerceIn(0, 100)
        removeCallbacks(clearVolumeHud)
        postDelayed(clearVolumeHud, 1800L)
        invalidate()
    }

    fun setScreenRecording(active: Boolean, startWallMs: Long = System.currentTimeMillis()) {
        if (screenRecActive != active) {
            screenRecActive = active
            if (active && screenRecStartMs == 0L) screenRecStartMs = startWallMs
            if (!active) screenRecStartMs = 0L
            requestLayout()
            invalidate()
        }
    }

    fun setCastSession(active: Boolean, target: String = "") {
        if (castActive != active || castTargetName != target) {
            castActive = active
            castTargetName = target
            requestLayout()
            invalidate()
        }
    }

    fun showOtpCode(app: String, code: String) {
        if (!cfg.smartOtp || code.isBlank()) return
        otpApp = app
        otpCode = code
        removeCallbacks(clearOtp)
        postDelayed(clearOtp, 14_000L)
        val (c1, c2) = accents()
        if (cfg.particleTriggers == "all" || cfg.particleTriggers == "notif") {
            spawnNotifParticles(c1, c2, vipBoost = true)
        }
        requestLayout()
        invalidate()
    }

    fun setLiveActivity(titleStr: String, subStr: String, badgeStr: String) {
        if (!cfg.liveDeliveries) return
        liveActivityTitle = titleStr
        liveActivitySub = subStr
        liveActivityBadge = badgeStr
        removeCallbacks(clearLiveActivity)
        postDelayed(clearLiveActivity, 45_000L)
        requestLayout()
        invalidate()
    }

    fun clearLiveActivity() {
        removeCallbacks(clearLiveActivity)
        liveActivityTitle = ""
        liveActivitySub = ""
        liveActivityBadge = ""
        requestLayout()
        invalidate()
    }

    fun setDeviceLocked(locked: Boolean) {
        if (deviceLocked != locked) {
            deviceLocked = locked
            if (locked) setExpanded(false)
            updateFpsLoop()
            invalidate()
        }
    }

    fun setClipboardPreview(text: String) {
        clipPocketPreview = text.trim().replace('\n', ' ')
        if (clipPocketOpen) invalidate()
    }

    fun triggerHardwareBurst() {
        if (cfg.particleTriggers == "all" || cfg.particleTriggers == "hardware") {
            val (c1, c2) = accents()
            spawnNotifParticles(c1, c2, vipBoost = false)
        }
    }

    fun setTorchState(on: Boolean, level: Int = torchLevel, maxLevel: Int = torchMaxLevel) {
        val wasOn = torchActive
        torchActive = on
        torchMaxLevel = maxLevel.coerceAtLeast(1)
        torchLevel = if (on) level.coerceIn(1, torchMaxLevel) else 0
        if (!scrubbingTorch) {
            torchFrac = if (on) {
                if (torchMaxLevel > 1) (torchLevel.toFloat() / torchMaxLevel.toFloat()).coerceIn(0.05f, 1f) else 1f
            } else 0f
        }
        if (!wasOn && on && cfg.flashlightPill) {
            setExpanded(true)
        } else if (wasOn && !on && expanded && !demo && !notifActive && !callActive && !sysAlertActive) {
            setExpanded(false)
        }
        requestLayout()
        invalidate()
    }

    fun setPlayerMeta(appName: String, pkg: String, appIcon: Bitmap?, count: Int = 1) {
        playerAppName = appName
        playerPkg = pkg
        playerAppIcon = appIcon
        playerCount = count.coerceAtLeast(1)
        invalidate()
    }

    fun setLyricLine(line: String) {
        currentLyricLine = line.trim()
        liveLyricLine = line
        invalidate()
    }

    fun setNavigation(distance: String, street: String, dir: String) {
        navDistance = distance
        navStreet = street
        navDir = dir
        navActive = true
        requestLayout()
        invalidate()
    }

    fun clearNavigation() {
        if (!navActive) return
        navActive = false
        requestLayout()
        invalidate()
    }

    fun setCall(caller: String, sub: String, startMs: Long, iconBmp: Bitmap?, actions: List<String>) {
        callName = caller
        callSub = sub
        callStartWallMs = startMs
        callIcon = iconBmp
        notifActions = actions.take(3)
        callActive = true
        setExpanded(true)
        requestLayout()
        invalidate()
    }

    fun clearCall() {
        if (!callActive) return
        callActive = false
        setExpanded(false)
        requestLayout()
        invalidate()
    }

    fun showSystemAlert(t: String, sub: String, color: Int, iconType: String = "bolt", durationMs: Long = 3200L) {
        if (notifActive || callActive || demo) return
        sysTitle = t
        sysSub = sub
        sysColor = color
        sysIconKind = iconType
        sysAlertActive = true
        removeCallbacks(collapse)
        removeCallbacks(clearSysAlert)
        requestLayout()
        setExpanded(true)
        postDelayed(clearSysAlert, durationMs)
        invalidate()
    }

    fun setExternalTimer(label: String, targetWallMs: Long, isCountDown: Boolean) {
        timerLabel = label.ifBlank { "Timer" }
        timerTargetMs = targetWallMs
        timerCountDown = isCountDown
        hasActiveTimer = true
        requestLayout()
        invalidate()
    }

    fun clearExternalTimer() {
        if (!hasActiveTimer) return
        hasActiveTimer = false
        requestLayout()
        invalidate()
    }

    fun setDownloadProgress(app: String, t: String, pct: Int, iconBmp: Bitmap?) {
        dlApp = app
        dlTitle = t.ifBlank { app }
        dlPct = pct.coerceIn(0, 100)
        dlIcon = iconBmp
        hasDownloadProgress = true
        removeCallbacks(clearDownload)
        postDelayed(clearDownload, 15_000L)
        requestLayout()
        invalidate()
    }

    fun clearDownloadProgress() {
        if (!hasDownloadProgress) return
        removeCallbacks(clearDownload)
        hasDownloadProgress = false
        requestLayout()
        invalidate()
    }

    fun showNotification(
        app: String,
        t: String,
        text: String,
        iconBmp: Bitmap?,
        actions: List<String> = emptyList(),
        replyFlags: List<Boolean> = emptyList(),
        customTag: String = "",
        overrideColorKey: String? = null
    ) {
        notifApp = app
        notifTitle = t.ifBlank { app }
        notifText = text
        notifCustomTag = customTag
        notifOverrideColor = overrideColorKey?.let { colorForKey(it) }
        notifIcon = iconBmp
        notifActions = actions.take(3)
        notifReplyFlags = replyFlags.take(3)
        replyInputOpen = false
        sysAlertActive = false
        notifActive = true
        removeCallbacks(collapse)
        removeCallbacks(clearSysAlert)
        removeCallbacks(clearNotif)
        requestLayout()
        setExpanded(true)
        val (c1, c2) = accents()
        spawnNotifParticles(notifOverrideColor ?: c1, c2, vipBoost = customTag.isNotEmpty() || overrideColorKey != null)
        postDelayed(clearNotif, cfg.notifDuration.coerceIn(2, 12) * 1000L)
        invalidate()
    }

    fun setReplyInputOpen(open: Boolean) {
        replyInputOpen = open
        removeCallbacks(clearNotif)
        if (!open && notifActive) {
            postDelayed(clearNotif, 2500L)
        }
        requestLayout()
        invalidate()
    }

    fun dismissNotification() {
        removeCallbacks(clearNotif)
        replyInputOpen = false
        notifActive = false
        notifCustomTag = ""
        notifOverrideColor = null
        setExpanded(false)
        requestLayout()
        invalidate()
    }

    fun setTrack(t: String, a: String, bmp: Bitmap?, dur: Long, album: String = "") {
        demo = false
        val changed = t != title
        if (changed || bmp !== art) {
            prevArt = art
            artAnim?.cancel(); artT = 0f
            artAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380; addUpdateListener { artT = it.animatedValue as Float; invalidate() }; start()
            }
        }
        if (changed) liveLyricLine = ""
        title = t; artist = a; albumName = album; art = bmp; duration = dur
        bmp?.let { extractDualAccent(it) }
        if (changed && cfg.peek && !notifActive && !sysAlertActive && !callActive && !torchActive && !cfg.dragMode) peek()
        invalidate()
    }

    /** Called when no media session is left, so a stale title / play button never shows up again. */
    fun clearMedia() {
        demo = false
        playing = false
        title = ""; artist = ""; albumName = ""; art = null; duration = 0L
        basePos = 0L
        liveLyricLine = ""; currentLyricLine = ""
        invalidate()
    }

    fun setPlayback(s: PlaybackState?) {
        if (s == null) return
        demo = false
        val now = SystemClock.elapsedRealtime()
        val nextPlaying = s.state == PlaybackState.STATE_PLAYING || s.state == PlaybackState.STATE_BUFFERING
        if (now >= optimisticUntil || nextPlaying == playing) {
            val was = playing
            playing = nextPlaying
            if (was != playing) {
                popButton()
                updateFpsLoop()
            }
        }
        if (now >= seekLockUntil) {
            basePos = s.position
            baseTime = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else now
        }
        speed = if (s.playbackSpeed > 0f) s.playbackSpeed else 1f
        syncAutoLayoutBounds()
        invalidate()
    }

    fun setDemo(on: Boolean) {
        demo = on
        if (on) {
            notifActive = false
            replyInputOpen = false
            sysAlertActive = false
            removeCallbacks(clearNotif)
            removeCallbacks(clearSysAlert)
            demoIdx = 0
            loadDemoTrack(0)
            removeCallbacks(collapse)
            if (!cfg.dragMode) setExpanded(true)
        } else {
            removeCallbacks(collapse)
        }
        syncAutoLayoutBounds()
        invalidate()
    }

    fun setDragAlignmentMode(on: Boolean) {
        if (on) setExpanded(false)
        requestLayout()
        invalidate()
    }

    /** Real-time FFT capture with adaptive frequency bands and Automatic Gain Control (AGC). */
    fun feed(f: ByteArray) {
        val n = f.size / 2
        if (n < 8) return
        val b0End = max(1, n / 48)
        val b1End = max(b0End + 1, n / 14)
        val b2End = max(b1End + 1, n / 3)
        val b3End = max(b2End + 1, (n * 3) / 4)
        val ranges = arrayOf(1..b0End, (b0End + 1)..b1End, (b1End + 1)..b2End, (b2End + 1)..b3End)

        val out = FloatArray(4)
        var anySignal = false
        for (b in 0..3) {
            var peak = 0f
            var sum = 0f
            var c = 0
            for (i in ranges[b]) {
                if (i < n) {
                    val mag = hypot(f[2 * i].toFloat(), f[2 * i + 1].toFloat())
                    if (mag > peak) peak = mag
                    sum += mag
                    c++
                }
            }
            val raw = if (c == 0) 0f else (peak * 0.65f + (sum / c) * 0.35f)
            if (raw > 0.25f) anySignal = true
            agcPeak[b] = max(raw, max(4f, agcPeak[b] * 0.955f))
            val norm = ((raw / agcPeak[b]) * cfg.vizGain).coerceIn(0f, 1f)
            out[b] = norm.pow(0.68f)
        }
        if (anySignal) {
            ext = out
            extTime = SystemClock.elapsedRealtime()
            postInvalidateOnAnimation()
        }
    }

    private fun loadDemoTrack(idx: Int) {
        val (t, a, dur) = DEMO_TRACKS[idx]
        title = t; artist = a; albumName = "SettleIsland Demo"; art = null; duration = dur
        playing = true; basePos = 0L; baseTime = SystemClock.elapsedRealtime(); speed = 1f
        val demoAccents = listOf(
            Color.rgb(124, 92, 255) to Color.rgb(61, 220, 151),
            Color.rgb(61, 220, 151) to Color.rgb(77, 171, 247),
            Color.rgb(77, 171, 247) to Color.rgb(255, 107, 107)
        )
        val pair = demoAccents[idx % demoAccents.size]
        artAccent = pair.first
        artAccent2 = pair.second
        popButton()
        invalidate()
    }

    // ---- animation ---------------------------------------------------------------------------
    private fun setExpanded(e: Boolean) {
        if (expanded == e) return
        expanded = e
        anim?.cancel()
        anim = null
        updateFpsLoop()
        if (e) {
            wasExpandedLayout = true
            requestLayout()
        } else {
            springVelK = -1.55f
            velKW = -1.25f
            velKH = -1.95f
        }
        postInvalidateOnAnimation()
    }

    private fun peek() { setExpanded(true); removeCallbacks(collapse); postDelayed(collapse, cfg.collapse * 1000L) }
    private fun scheduleCollapse() {
        removeCallbacks(collapse)
        if (expanded && !demo && !notifActive && !sysAlertActive && !callActive && !torchActive && !cfg.dragMode) postDelayed(collapse, cfg.collapse * 1000L)
    }

    private fun pressTo(v: Float) {
        pressAnim?.cancel()
        pressAnim = ValueAnimator.ofFloat(press, v).apply {
            if (v > 0f) { duration = 110; interpolator = DecelerateInterpolator() } else { duration = 320; interpolator = SpringInterp(.55f, 22f, .32f) }
            addUpdateListener { press = it.animatedValue as Float; invalidate() }; start()
        }
    }

    private fun popButton() {
        popAnim?.cancel()
        popAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420; interpolator = SpringInterp(.45f, 24f, .42f)
            addUpdateListener { pop = it.animatedValue as Float; invalidate() }; start()
        }
    }

    fun springJelly(fromX: Float = jellyX, fromY: Float = jellyY) {
        jellyAnim?.cancel()
        jellyAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 440
            interpolator = SpringInterp(.42f, 24f, .44f)
            addUpdateListener {
                val f = it.animatedValue as Float
                jellyX = lerp(fromX, 0f, f)
                jellyY = lerp(fromY, 0f, f)
                invalidate()
            }
            start()
        }
    }

    private fun triggerSeekRipple(side: Int) {
        rippleSide = side
        rippleAnim?.cancel()
        rippleAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 540
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                rippleAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!expanded && oldw > 0 && w != oldw) {
            jellyX = 0f
            jellyY = 0f
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val activeBig = isExpandedLayoutBounds()
        val fixedW = (wE() + dp(24f)).roundToInt()
        if (activeBig) {
            val targetH = hE()
            setMeasuredDimension(fixedW, (targetH + dp(20f)).roundToInt())
        } else {
            setMeasuredDimension(
                fixedW,
                (hC() + dp(6f) + (if (cfg.dragMode) dp(26f) else 0f)).roundToInt()
            )
        }
    }

    // ---- touch: drag-to-position, zones, scrubbing, double-tap seek, volume drag ------------
    /** Button rects are stored in the island's drawing space (shifted by bodyLeft + burn-in); map the touch into it. */
    private var touchBurnX = 0f
    private var touchBurnY = 0f
    private fun inRect(r: android.graphics.RectF, ev: MotionEvent): Boolean =
        r.contains(ev.x - bodyLeft() - touchBurnX, ev.y - touchBurnY)

    private fun zoneAt(x: Float, y: Float): Int {
        if (!expanded || notifActive || sysAlertActive || callActive || navActive || torchActive) return Z_BODY
        val o = off()
        val localX = x - bodyLeft()
        val hasPlayerBadge = playerAppIcon != null || playerAppName.isNotEmpty()
        val playerReserve = if (hasPlayerBadge) (if (playerCount > 1) dp(44f) else dp(28f)) else 0f
        return when {
            y >= o + dp(128f) -> Z_CTRL
            !lyricsDrawerOpen && y in (o + dp(68f))..(o + dp(128f)) && duration > 0 -> Z_BAR
            y in o..(o + dp(44f)) && localX in (bodyW() - dp(44f) - playerReserve)..(bodyW() - playerReserve - dp(6f)) -> Z_LYRICS_BTN
            hasPlayerBadge && y in o..(o + dp(44f)) && localX >= bodyW() - playerReserve - dp(6f) -> Z_PLAYER
            cfg.showAlbumArt && y in (o + dp(12f))..(o + dp(80f)) && localX in dp(12f)..dp(84f) -> Z_ART
            localX >= bodyW() - dp(38f) && y in (o + dp(44f))..(o + dp(125f)) -> Z_VOL
            else -> Z_BODY
        }
    }
    private fun fracAt(x: Float) = ((x - bodyLeft() - dp(20f)) / (bodyW() - dp(40f))).coerceIn(0f, 1f)

    fun collapseIsland() {
        quickDockOpen = false
        volumeHudLevel = -1
        removeCallbacks(clearQuickDock)
        removeCallbacks(clearVolumeHud)
        try {
            val f = this::class.java.declaredFields.firstOrNull { it.name in listOf("expanded", "isExpanded", "clipPocketOpen") }
            f?.let {
                it.isAccessible = true
                if (it.type == Boolean::class.javaPrimitiveType) it.setBoolean(this, false)
            }
        } catch (_: Throwable) {}
        requestLayout()
        invalidate()
    }

    private var scrubbingTrack = false
    private var collapseCooldownUntil = 0L
    private var springVelK = 0f
    private var kW = 0f
    private var kH = 0f
    private var velKW = 0f
    private var velKH = 0f
    private var carouselVelX = 0f
    private var lastFrameNano = 0L
    private var wasExpandedLayout = false
    private var touchHeld = false
    private var smoothHE = 0f
    private var velHE = 0f
    private var notifSpring = 1f
    private var velNotifSpring = 0f
    private var prevNotifActive = false
    private var dismissVelY = 0f
    private var lastPreviewPref = false
    private var lastAutoExpandedTrack = ""
    private var scrubFrac = -1f

    private fun launchQuickDockSlot(slotIdx: Int) {
        val pkgs = cfg.dockPackagesRaw.split("|")
        val targetPkg = pkgs.getOrNull(slotIdx)?.trim().orEmpty()
        if (targetPkg.isNotEmpty()) {
            try {
                val launch = context.packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launch != null) {
                    context.startActivity(launch)
                    return
                }
            } catch (_: Throwable) {}
        }
        // Fallback default intents for built-in labels (CAM / MUSIC / WEB / GEAR) or open MainActivity to assign '+'
        val labels = cfg.dockLabelsRaw.split("|")
        val lbl = labels.getOrNull(slotIdx)?.trim()?.uppercase().orEmpty()
        val fallbackIntent = when (lbl) {
            "CAM", "CAMERA" -> android.content.Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "WEB", "BROWSER" -> android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"))
            "GEAR", "SETTINGS" -> android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
            else -> android.content.Intent(context, MainActivity::class.java).putExtra("open_dock_slot", slotIdx)
        }.apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(fallbackIntent)
        } catch (_: Throwable) {
            try {
                context.startActivity(
                    android.content.Intent(context, MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {}
        }
    }


    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (expanded && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (callActive) {
                if (inRect(callMuteRect, ev)) {
                    callMuted = !callMuted
                    try { callMuteIntent?.send() } catch (_: Throwable) {}
                    try {
                        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                        am?.isMicrophoneMute = callMuted
                    } catch (_: Throwable) {}
                    invalidate()
                    return true
                }
                if (inRect(callSpeakerRect, ev)) {
                    callSpeaker = !callSpeaker
                    try { callSpeakerIntent?.send() } catch (_: Throwable) {}
                    try {
                        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                        am?.isSpeakerphoneOn = callSpeaker
                    } catch (_: Throwable) {}
                    invalidate()
                    return true
                }
                if (inRect(callEndRect, ev)) {
                    try { callEndIntent?.send() } catch (_: Throwable) {}
                    clearActiveCall()
                    return true
                }
            }
            if (inRect(lockBtnRect, ev)) {
                SettleIslandService.instance?.performShizukuQuickAction("lock")
                return true
            }
            if (inRect(shotBtnRect, ev)) {
                SettleIslandService.instance?.performShizukuQuickAction("screenshot")
                return true
            }
            if (inRect(clipSlotRects[0], ev) && clipStash.isNotEmpty()) {
                val txt = clipStash[0]
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("SettleIsland", txt))
                    triggerPoofBurst(clipSlotRects[0].centerX(), clipSlotRects[0].centerY(), Color.rgb(56, 189, 248))
                } catch (_: Throwable) {}
                return true
            }
        }
        if (expanded && ev.actionMasked == MotionEvent.ACTION_DOWN && inRect(keepAwakeBtnRect, ev)) {
            keepScreenOnActive = !keepScreenOnActive
            SettleIslandService.instance?.setKeepScreenOn(keepScreenOnActive)
            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            invalidate()
            return true
        }
        val now = SystemClock.uptimeMillis()
        val bw = bodyW()
        val bh = bodyH()
        val bLeft = bodyLeft()
        val bRight = bLeft + bw + splitExtraW()

        fun resetTouchState() {
            if (touchHeld) triggerTouchReleaseWobble()
            touchHeld = false
            scrubbingTrack = false
            scrubbingTorch = false
            lastTorchStep = -1
            scrubbingVolume = false
            lastVolStep = -1
            scrubFrac = -1f
            swipeDownX = -1f
            swipeDownY = -1f
            isSwipingCarousel = false
        }

        fun collapseNow() {
            anim?.cancel()
            anim = null
            quickDockOpen = false; lyricsDrawerOpen = false; expanded = false
            updateFpsLoop()
            wobblyX = 0f; wobblyY = 0f; wobblyVelX = 0f; wobblyVelY = 0f
            springVelK = -1.35f
            velKW = -1.35f
            velKH = -1.45f
            collapseCooldownUntil = 0L
            if (cfg.preview) {
                demo = false
                Prefs.sp(context).edit().putBoolean("preview", false).apply()
            }
            postInvalidateOnAnimation()
        }

        // 0A. Outside Touch Escape: tapping anywhere outside an expanded island closes it immediately
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            touchHeld = false
            resetTouchState()
            if (expanded && !cfg.dragMode) {
                collapseNow()
            }
            return false
        }

        if (ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            resetTouchState()
            invalidate()
            return false
        }

        // 0B. Pill Hitbox Gate (includes right-side '....' visualizer dots with generous 8dp edge margin)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && !scrubbingTrack) {
            val tolX = dp(10f)
            val tolY = dp(12f)
            if (ev.x < bLeft - tolX || ev.x > bRight + tolX || ev.y < -tolY || ev.y > bh + tolY) {
                if (expanded && !cfg.dragMode) {
                    collapseNow()
                }
                return false
            }
        }

        // 1. Drag-to-position mode when enabled in Studio
        if (cfg.dragMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeDownX = ev.rawX
                    swipeDownY = ev.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (swipeDownX >= 0f) {
                        val dx = ev.rawX - swipeDownX
                        val dy = ev.rawY - swipeDownY
                        swipeDownX = ev.rawX
                        swipeDownY = ev.rawY
                        val nx = (cfg.x + dx).coerceIn(-350f, 350f)
                        val ny = (cfg.y + dy).coerceIn(0f, 400f)
                        Prefs.sp(context).edit().putFloat("x", nx).putFloat("y", ny).apply()
                        SettleIslandService.instance?.refresh()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    resetTouchState()
                    return true
                }
            }
        }

        // 1B. Active flashlight beam brightness scrubbing
        if (scrubbingTorch) {
            val trackL = bLeft + dp(16f)
            val trackR = (bLeft + bw - dp(16f)).coerceAtLeast(trackL + dp(20f))
            val frac = ((ev.x - trackL) / (trackR - trackL)).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    torchFrac = frac
                    if (torchMaxLevel > 1) {
                        val step = (frac * torchMaxLevel).roundToInt().coerceIn(1, torchMaxLevel)
                        if (step != lastTorchStep) {
                            lastTorchStep = step
                            torchLevel = step
                            onSetTorchLevel(step)
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    resetTouchState()
                    if (frac < 0.04f) {
                        onToggleTorchOff()
                    } else if (torchMaxLevel > 1) {
                        val step = (frac * torchMaxLevel).roundToInt().coerceIn(1, torchMaxLevel)
                        torchLevel = step
                        torchFrac = (step.toFloat() / torchMaxLevel.toFloat()).coerceIn(0.05f, 1f)
                        onSetTorchLevel(step)
                    } else {
                        torchFrac = frac.coerceIn(0.05f, 1f)
                    }
                    invalidate()
                    return true
                }
            }
        }

        // 2. Active seekbar scrubbing
        if (scrubbingTrack) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    scrubFrac = fracAt(ev.x)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val finalFrac = scrubFrac
                    resetTouchState()
                    if (finalFrac >= 0f) {
                        SettleIslandService.seekFraction(context, finalFrac)
                    }
                    invalidate()
                    return true
                }
            }
        }

        // 3. COMPACT PILL: Tap anywhere (including '....' dots) expands; Left/Right swipes cards; Up dismisses
        if (!expanded) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchHeld = true
                    swipeDownX = ev.x
                    swipeDownY = ev.y
                    isSwipingCarousel = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (swipeDownX >= 0f) {
                        val dx = ev.x - swipeDownX
                        val dy = ev.y - swipeDownY
                        if (!isSwipingCarousel && (abs(dx) > dp(10f) || dy < -dp(12f))) {
                            isSwipingCarousel = true
                        }
                        if (isSwipingCarousel) {
                            if (abs(dx) >= abs(dy)) {
                                carouselDragX = (dx * 0.78f).coerceIn(-bw * 0.65f, bw * 0.65f)
                                dismissDragY = 0f
                            } else if (dy < 0f) {
                                dismissDragY = (dy * 0.85f).coerceIn(-bh * 1.1f, 0f)
                                carouselDragX = 0f
                            }
                            invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val startX = swipeDownX
                    val startY = swipeDownY
                    val dx = if (startX >= 0f) ev.x - startX else 0f
                    val dy = if (startY >= 0f) ev.y - startY else 0f
                    resetTouchState()

                    // A. Swipe up dismisses active notification / live card
                    if (dy < -dp(20f) && abs(dy) > abs(dx) * 1.2f) {
                        if (notifActive) {
                            dismissAnimY = -dp(6f)
                            dismissVelY = -620f
                    triggerPoofBurst(width * 0.5f, height * 0.5f, Color.rgb(145, 228, 255))
                            carouselDragX = 0f
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            postInvalidateOnAnimation()
                            return true
                        }
                        val cards = LiveActivityHub.getSwipeableCards()
                        if (cards.isNotEmpty()) {
                            val idx = if (playing) (activePillPage - 1).coerceAtLeast(0) else activePillPage
                            pendingDismissCard = cards[idx % cards.size]
                            dismissAnimY = -dp(6f)
                            dismissVelY = -620f
                    triggerPoofBurst(width * 0.5f, height * 0.5f, Color.rgb(145, 228, 255))
                            carouselDragX = 0f
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            postInvalidateOnAnimation()
                            return true
                        }
                    }

                    // B0. Swipe left/right when Split Bubble is active swaps primary <-> secondary pill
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
                    val totalSlots = (if (playing) LiveActivityHub.activeSessions.size.coerceAtLeast(1) else 0) +
                        LiveActivityHub.getSwipeableCards().size
                    if (abs(dx) > dp(24f) && abs(dx) > abs(dy) * 1.2f && totalSlots > 1) {
                        val dir = if (dx < 0f) 1 else -1
                        if (playing && LiveActivityHub.activeSessions.size > 1 && activePillPage == 0) {
                            SettleIslandService.instance?.switchMediaSession(dir)
                        } else {
                            activePillPage = (activePillPage + dir + totalSlots) % totalSlots
                        }
                        carouselAnimX = if (dx < 0f) bw * 0.42f else -bw * 0.42f
                        carouselDragX = 0f
                        dismissDragY = 0f
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        postInvalidateOnAnimation()
                        return true
                    }

                    // OTP Pill 1-tap copy
                    if (hasValidOtp() && abs(dx) < dp(16f) && abs(dy) < dp(16f)) {
                        copyOtpToClipboard()
                        return true
                    }

                    // B2. LiveActivityHub Card 1-tap direct app launch
                    val activeHubCard = LiveActivityHub.getCardAtPillPage(playing || demo, activePillPage)
                    if (activeHubCard != null && abs(dx) < dp(16f) && abs(dy) < dp(16f)) {
                        carouselAnimX = 0f
                        carouselDragX = 0f
                        dismissDragY = 0f
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        if (LiveActivityHub.launchCard(context, activeHubCard)) {
                            activePillPage = 0
                            invalidate()
                            return true
                        }
                    }

                    // C. Tap anywhere on compact pill (including '....' dots) expands smoothly
                    carouselAnimX = carouselDragX
                    carouselDragX = 0f
                    dismissDragY = 0f
                    if (abs(dx) < dp(16f) && abs(dy) < dp(16f)) {
                        if (cfg.pillDoubleTapAction == "none") {
                            pendingPillExpand.run()
                        } else {
                            val tapNow = android.os.SystemClock.uptimeMillis()
                            if (tapNow - lastPillTapMs <= 260L) {
                                removeCallbacks(pendingPillExpand)
                                lastPillTapMs = 0L
                                if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                when (cfg.pillDoubleTapAction) {
                                    "play_pause" -> onAction("play")
                                    "next" -> onAction("next")
                                    "screenshot" -> SettleIslandService.instance?.performShizukuQuickAction("screenshot")
                                    "lock" -> SettleIslandService.instance?.performShizukuQuickAction("lock")
                                }
                            } else {
                                lastPillTapMs = tapNow
                                removeCallbacks(pendingPillExpand)
                                postDelayed(pendingPillExpand, 260L)
                            }
                        }
                    }
                    invalidate()
                    return true
                }
            }
            return true
        }

        // 4. EXPANDED ISLAND
        val baseO = off()
        val o = baseO + (if (isStackedMediaTimer()) dp(40f) else 0f)
        val localX = ev.x - bLeft
        val seekTop = o + dp(76f)
        val ctrlTop = o + dp(122f)
        val dockStripTop = bh - dp(54f)
        val hasMediaTrack = playing || demo || title.isNotEmpty() || artist.isNotEmpty() || duration > 0L || playerPkg.isNotEmpty()

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchHeld = true
                swipeDownX = ev.x
                swipeDownY = ev.y
                val torchStackOff = if (isStackedTimerTorch()) dp(58f) else 0f
                val torchTrackTop = o + torchStackOff + dp(56f)
                if (torchActive && cfg.flashlightPill && !notifActive && !callActive && !sysAlertActive &&
                    ev.y in torchTrackTop..(bh - dp(8f)) && localX in dp(12f)..(bw - dp(12f))) {
                    scrubbingTorch = true
                    val trackL = bLeft + dp(16f)
                    val trackR = (bLeft + bw - dp(16f)).coerceAtLeast(trackL + dp(20f))
                    val frac = ((ev.x - trackL) / (trackR - trackL)).coerceIn(0f, 1f)
                    torchFrac = frac
                    if (torchMaxLevel > 1) {
                        val step = (frac * torchMaxLevel).roundToInt().coerceIn(1, torchMaxLevel)
                        lastTorchStep = step
                        torchLevel = step
                        onSetTorchLevel(step)
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                    return true
                }
                val volTop = o + dp(122f)
                val volBot = o + dp(132f)
                if (hasMediaTrack && !quickDockOpen && ev.y in volTop..volBot && localX in dp(18f)..(bw - dp(18f))) {
                    scrubbingVolume = true
                    val trackL = bLeft + dp(42f)
                    val trackR = (bLeft + bw - dp(58f)).coerceAtLeast(trackL + dp(20f))
                    setMediaVolumeFromFrac(((ev.x - trackL) / (trackR - trackL)).coerceIn(0f, 1f))
                    invalidate()
                } else if (hasMediaTrack && !quickDockOpen && ev.y in seekTop..volTop && localX in dp(16f)..(bw - dp(16f))) {
                    scrubbingTrack = true
                    scrubFrac = fracAt(ev.x)
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val startX = swipeDownX
                val startY = swipeDownY
                val dx = if (startX >= 0f) ev.x - startX else 0f
                val dy = if (startY >= 0f) ev.y - startY else 0f
                resetTouchState()

                val isTap = abs(dx) < dp(18f) && abs(dy) < dp(18f)

                // Swipe up anywhere on expanded card dismisses notification or collapses cleanly
                if (dy < -dp(22f) && abs(dy) > abs(dx) * 1.15f) {
                    if (notifActive) {
                        dismissAnimY = -dp(8f)
                        dismissVelY = -780f
                    triggerPoofBurst(width * 0.5f, height * 0.5f, Color.rgb(145, 228, 255))
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        postInvalidateOnAnimation()
                        return true
                    }
                    collapseNow()
                    return true
                }

                if (!isTap) {
                    invalidate()
                    return true
                }

                // Stacked Media + Navigation bottom action pills (Exit Nav / Open Maps)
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

                // Expanded OTP Pill -> 1-tap copy
                if (hasValidOtp()) {
                    copyOtpToClipboard()
                    return true
                }

                // Expanded Built-in Timer / Stopwatch card taps (when no media/notif is active)
                if (!hasMediaTrack && !notifActive && ev.y >= seekTop - dp(48f) && ev.y < dockStripTop) {
                    if (timerMode == 0) {
                        if (localX < bw * 0.5f) startQuickTimer(5) else startStopwatch()
                    } else {
                        val third = bw / 3f
                        when {
                            localX < third -> addTimerMinute()
                            localX < third * 2f -> toggleTimerPause()
                            else -> { triggerPoofBurst(bLeft + bw * 0.5f, bh * 0.5f, Color.rgb(251, 146, 60)); resetTimer() }
                        }
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    postInvalidateOnAnimation()
                    return true
                }

                // Expanded Notification Card -> Action chips or open notification
                if (notifActive) {
                    val actionRowTop = o + dp(96f)
                    if (notifActions.isNotEmpty() && ev.y >= actionRowTop) {
                        val count = notifActions.size.coerceAtLeast(1)
                        val actionIdx = ((localX / bw.coerceAtLeast(1f)) * count).toInt().coerceIn(0, count - 1)
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        SettleIslandService.instance?.triggerNotifAction(actionIdx)
                        invalidate()
                        return true
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    collapseNow()
                    SettleIslandService.instance?.openCurrentNotif()
                    return true
                }

                // Stacked Media + Timer top banner taps
                if (isStackedMediaTimer() && ev.y < o) {
                    val pauseLeft = bw - dp(84f)
                    val closeLeft = bw - dp(48f)
                    when {
                        localX >= closeLeft -> {
                            triggerPoofBurst(bLeft + bw - dp(28f), baseO + dp(24f), Color.rgb(251, 146, 60))
                            if (timerMode != 0) resetTimer()
                            if (hasActiveTimer) clearExternalTimer()
                            localStopwatchRunning = false
                            localStopwatchAccumMs = 0L
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                            requestLayout()
                            invalidate()
                            return true
                        }
                        localX >= pauseLeft -> {
                            if (timerMode != 0) {
                                toggleTimerPause()
                            } else if (localStopwatchRunning || localStopwatchAccumMs > 0L) {
                                if (localStopwatchRunning) {
                                    localStopwatchAccumMs += (android.os.SystemClock.elapsedRealtime() - localStopwatchStartMs).coerceAtLeast(0L)
                                    localStopwatchRunning = false
                                } else {
                                    localStopwatchStartMs = android.os.SystemClock.elapsedRealtime()
                                    localStopwatchRunning = true
                                }
                            }
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                            invalidate()
                            return true
                        }
                        else -> {
                            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                            collapseNow()
                            return true
                        }
                    }
                }

                // Stacked Timer + Flashlight Card or Single Flashlight Card taps
                if (torchActive && !notifActive && !callActive && !sysAlertActive) {
                    if (isStackedTimerTorch() && ev.y < o + dp(80f)) {
                        val pauseLeft = bw - dp(92f)
                        val closeLeft = bw - dp(52f)
                        when {
                            localX >= closeLeft -> {
                                triggerPoofBurst(bLeft + bw - dp(32f), o + dp(42f), Color.rgb(251, 146, 60))
                                if (timerMode != 0) resetTimer()
                                if (hasActiveTimer) clearExternalTimer()
                                localStopwatchRunning = false
                                localStopwatchAccumMs = 0L
                                if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                requestLayout()
                                invalidate()
                                return true
                            }
                            localX >= pauseLeft -> {
                                if (timerMode != 0) {
                                    toggleTimerPause()
                                } else if (localStopwatchRunning || localStopwatchAccumMs > 0L) {
                                    if (localStopwatchRunning) {
                                        localStopwatchAccumMs += (android.os.SystemClock.elapsedRealtime() - localStopwatchStartMs).coerceAtLeast(0L)
                                        localStopwatchRunning = false
                                    } else {
                                        localStopwatchStartMs = android.os.SystemClock.elapsedRealtime()
                                        localStopwatchRunning = true
                                    }
                                }
                                if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                invalidate()
                                return true
                            }
                        }
                    }
                    val torchStackOff = if (isStackedTimerTorch()) dp(58f) else 0f
                    if (localX >= bw - dp(54f) && ev.y in (o + torchStackOff)..(o + torchStackOff + dp(56f))) {
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        onToggleTorchOff()
                        invalidate()
                        return true
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    collapseNow()
                    return true
                }

                // Top Header (y < seekTop)
                if (ev.y < seekTop) {
                    if (cfg.showAlbumArt && cfg.quickDockEnabled && localX in dp(10f)..dp(84f) && ev.y in (o + dp(10f))..(o + dp(78f))) {
                        quickDockOpen = !quickDockOpen
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        invalidate()
                        return true
                    }
                    if (hasMediaTrack && localX >= bw - dp(54f) && ev.y <= o + dp(46f)) {
                        SettleIslandService.instance?.cycleAudioOutput()
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        invalidate()
                        return true
                    }
                    if (hasMediaTrack && localX in (bw - dp(92f))..(bw - dp(54f)) && ev.y <= o + dp(46f)) {
                        lyricsDrawerOpen = !lyricsDrawerOpen
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        invalidate()
                        return true
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    collapseNow()
                    return true
                }

                // Quick Dock / Idle Utility Strip (CAM | CLOCK | FLASHLIGHT | WEB/GEAR) — ONLY in bottom 54dp strip, and auto-closes after tap
                if (quickDockOpen || (!hasMediaTrack && cfg.quickDockEnabled)) {
                    if (ev.y >= dockStripTop) {
                        val slotIdx = ((localX / bw.coerceAtLeast(1f)) * 4f).toInt().coerceIn(0, 3)
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        launchQuickDockSlot(slotIdx)
                        collapseNow()
                    } else {
                        // Tapping anywhere above the bottom dock buttons immediately escapes/collapses
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        collapseNow()
                    }
                    return true
                }

                // Middle Seekbar Strip (seekTop..ctrlTop)
                if (ev.y < ctrlTop && hasMediaTrack) {
                    if (localX in dp(16f)..(bw - dp(16f))) {
                        SettleIslandService.seekFraction(context, fracAt(ev.x))
                        if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                    invalidate()
                    return true
                }

                // Bottom Transport Controls (y >= ctrlTop)
                if (callActive) {
                    SettleIslandService.instance?.toggleCallMute()
                    invalidate()
                    return true
                }

                if (hasMediaTrack) {
                    val centerX = bw * 0.5f
                    when {
                        localX < centerX - dp(36f) -> SettleIslandService.skipPrev(context)
                        localX <= centerX + dp(36f) -> {
                            val wasPlaying = playing
                            playing = !wasPlaying
                            optimisticUntil = now + 1100L
                            pop = 0f
                            SettleIslandService.togglePlayPause(context, wasPlaying)
                        }
                        else -> SettleIslandService.skipNext(context)
                    }
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                } else {
                    if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    collapseNow()
                }
                invalidate()
                return true
            }
        }
        return true
    }

    private fun triggerAction(act: String) {
        val now = SystemClock.elapsedRealtime()
        if (demo) {
            when (act) {
                "toggle" -> {
                    if (playing) {
                        basePos = pos()
                        playing = false
                    } else {
                        baseTime = now
                        playing = true
                    }
                    popButton()
                    springJelly(0f, -0.035f)
                    invalidate()
                }
                "next" -> {
                    demoIdx = (demoIdx + 1) % DEMO_TRACKS.size
                    springJelly(-0.055f, 0.015f)
                    loadDemoTrack(demoIdx)
                }
                "prev" -> {
                    springJelly(0.055f, 0.015f)
                    if (pos() > 3000L) {
                        basePos = 0L; baseTime = now; popButton(); invalidate()
                    } else {
                        demoIdx = (demoIdx - 1 + DEMO_TRACKS.size) % DEMO_TRACKS.size
                        loadDemoTrack(demoIdx)
                    }
                }
                "open" -> onAction("open")
            }
            return
        }
        if (act == "toggle") {
            if (playing) basePos = pos() else baseTime = now
            playing = !playing
            optimisticUntil = now + 500L
            popButton()
            springJelly(0f, -0.035f)
            invalidate()
        } else if (act == "next") {
            springJelly(-0.055f, 0.015f)
            if (cfg.particleTriggers == "all" || cfg.particleTriggers == "track") {
                val (c1, c2) = accents(); spawnNotifParticles(c1, c2, false)
            }
        } else if (act == "prev") {
            springJelly(0.055f, 0.015f)
            if (cfg.particleTriggers == "all" || cfg.particleTriggers == "track") {
                val (c1, c2) = accents(); spawnNotifParticles(c1, c2, false)
            }
        }
        onAction(act)
    }

    /** The control row never misses: the nearest of prev / play / next always gets the tap. */
    private fun controlTap(x: Float) {
        buzz()
        val rel = (x - bodyLeft()) - bodyW() / 2
        when {
            abs(rel) <= dp(42f) -> triggerAction("toggle")
            rel < 0 -> triggerAction("prev")
            else -> triggerAction("next")
        }
    }

    private fun released(e: MotionEvent) {
        val dx = e.x - x0; val dy = e.y - y0
        when {
            abs(dx) > dp(48f) && abs(dx) > abs(dy) -> {
                if (!playing && !demo && title.isEmpty() && localStopwatchAccumMs > 0L) {
                    buzz()
                    localStopwatchRunning = false
                    localStopwatchAccumMs = 0L
                    requestLayout()
                    invalidate()
                } else {
                    buzz()
                    triggerAction(if (dx < 0) "next" else "prev")
                }
            }
            dy > dp(36f) && !expanded -> setExpanded(true)
            dy < -dp(36f) && expanded -> setExpanded(false)
            !expanded -> setExpanded(true)
            else -> {
                val now = SystemClock.elapsedRealtime()
                if (duration > 0 && !navActive && (now - lastBodyTapMs) < 320L && hypot(e.x - lastBodyTapX, e.y - lastBodyTapY) < dp(68f)) {
                    removeCallbacks(pendingSingleBodyTap)
                    lastBodyTapMs = 0L
                    val isLeft = (e.x - bodyLeft()) < bodyW() / 2f
                    val delta = if (isLeft) -10_000L else 10_000L
                    val tgt = (pos() + delta).coerceIn(0L, duration)
                    onSeek(tgt); buzz()
                    basePos = tgt; baseTime = now; seekLockUntil = now + 1500L
                    triggerSeekRipple(if (isLeft) -1 else 1)
                } else if (duration > 0 && !navActive) {
                    lastBodyTapMs = now; lastBodyTapX = e.x; lastBodyTapY = e.y
                    removeCallbacks(pendingSingleBodyTap)
                    postDelayed(pendingSingleBodyTap, 260L)
                } else {
                    setExpanded(false)
                }
            }
        }
    }

    // ---- drawing helpers ------------------------------------------------------------------------
    private fun fitText(s: String, maxW: Float): String {
        if (maxW <= 0f || s.isEmpty()) return ""
        val n = p.breakText(s, true, maxW, null)
        return if (n >= s.length) s else s.take(max(0, n - 1)) + "…"
    }

    private fun applyTextShadow(enable: Boolean) {
        if (enable && (cfg.bg == "transparent" || cfg.movingGradient)) {
            p.setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(200, 0, 0, 0))
        } else {
            p.clearShadowLayer()
        }
    }

    private fun tri(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int) {
        icon.reset(); icon.moveTo(cx + dir * s, cy); icon.lineTo(cx - dir * s, cy - s * 1.15f); icon.lineTo(cx - dir * s, cy + s * 1.15f)
        icon.close(); c.drawPath(icon, p)
    }

    private fun drawBoltIcon(c: Canvas, cx: Float, cy: Float, r: Float) {
        p.style = Paint.Style.FILL
        icon.reset()
        icon.moveTo(cx + r * 0.15f, cy - r)
        icon.lineTo(cx - r * 0.65f, cy + r * 0.08f)
        icon.lineTo(cx - r * 0.05f, cy + r * 0.08f)
        icon.lineTo(cx - r * 0.18f, cy + r)
        icon.lineTo(cx + r * 0.65f, cy - r * 0.08f)
        icon.lineTo(cx + r * 0.05f, cy - r * 0.08f)
        icon.close()
        c.drawPath(icon, p)
    }

    private fun drawMusicNoteIcon(c: Canvas, cx: Float, cy: Float, r: Float) {
        p.style = Paint.Style.FILL
        c.drawCircle(cx - r * 0.35f, cy + r * 0.55f, r * 0.32f, p)
        c.drawRect(cx - r * 0.12f, cy - r * 0.7f, cx + r * 0.08f, cy + r * 0.55f, p)
        c.drawRect(cx - r * 0.12f, cy - r * 0.7f, cx + r * 0.52f, cy - r * 0.45f, p)
    }

    /** Rounded body; "attached" shapes (notch, waterdrop) are flat on top so they hang off the screen edge. */
    private fun body(out: Path, l: Float, t: Float, r: Float, b: Float, rad: Float) {
        val tr = if (cfg.shape.attached) 0f else rad
        out.reset(); out.addRoundRect(l, t, r, b, floatArrayOf(tr, tr, tr, tr, rad, rad, rad, rad), Path.Direction.CW)
    }

    private fun artLayer(c: Canvas, b: Bitmap?, l: Float, t: Float, s: Float, acc: Int, alpha: Int) {
        p.style = Paint.Style.FILL
        if (b != null) {
            p.alpha = alpha; c.drawBitmap(b, null, RectF(l, t, l + s, t + s), p); p.alpha = 255
        } else {
            p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawRect(l, t, l + s, t + s, p)
            if (cfg.spinArt) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f)
                p.color = Color.argb((alpha * 0.35f).toInt(), 255, 255, 255)
                c.drawCircle(l + s / 2f, t + s / 2f, s * 0.3f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(l + s / 2f, t + s / 2f, s * 0.09f, p)
            }
        }
    }

    private fun drawNavArrow(c: Canvas, cx: Float, cy: Float, r: Float, dir: String) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(2.4f)
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        icon.reset()
        when (dir) {
            "left" -> {
                icon.moveTo(cx + r * 0.35f, cy + r * 0.7f)
                icon.lineTo(cx + r * 0.35f, cy - r * 0.15f)
                icon.lineTo(cx - r * 0.55f, cy - r * 0.15f)
                c.drawPath(icon, p)
                icon.reset()
                icon.moveTo(cx - r * 0.2f, cy - r * 0.5f)
                icon.lineTo(cx - r * 0.6f, cy - r * 0.15f)
                icon.lineTo(cx - r * 0.2f, cy + r * 0.2f)
                c.drawPath(icon, p)
            }
            "right" -> {
                icon.moveTo(cx - r * 0.35f, cy + r * 0.7f)
                icon.lineTo(cx - r * 0.35f, cy - r * 0.15f)
                icon.lineTo(cx + r * 0.55f, cy - r * 0.15f)
                c.drawPath(icon, p)
                icon.reset()
                icon.moveTo(cx + r * 0.2f, cy - r * 0.5f)
                icon.lineTo(cx + r * 0.6f, cy - r * 0.15f)
                icon.lineTo(cx + r * 0.2f, cy + r * 0.2f)
                c.drawPath(icon, p)
            }
            else -> {
                icon.moveTo(cx, cy + r * 0.7f)
                icon.lineTo(cx, cy - r * 0.65f)
                c.drawPath(icon, p)
                icon.reset()
                icon.moveTo(cx - r * 0.42f, cy - r * 0.25f)
                icon.lineTo(cx, cy - r * 0.7f)
                icon.lineTo(cx + r * 0.42f, cy - r * 0.25f)
                c.drawPath(icon, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    private fun drawViz(c: Canvas, cx: Float, cy: Float, mh: Float, t: Float, acc: Int, alpha: Int) {
        if (alpha <= 4) return
        val vw = dp(26f)
        p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
        when (cfg.viz) {
                "orbs" -> draw3dOrbsVisualizer(c, width.toFloat() - dp(24f), height.toFloat() * 0.5f, dp(28f), height.toFloat() * 0.72f, acc)
            "wave" -> {
                edge.reset()
                for (i in 0..10) {
                    val x = cx - vw / 2 + vw * i / 10f
                    val a = bars[min(3, i * 4 / 11)]
                    val y = cy + sin(i * .9f + t * 7f) * a * mh / 2
                    if (i == 0) edge.moveTo(x, y) else edge.lineTo(x, y)
                }
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.2f); p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
                c.drawPath(edge, p); p.style = Paint.Style.FILL
            }
            "dots" -> for (i in 0..3) c.drawCircle(cx - vw / 2 + vw * (i + .5f) / 4, cy, dp(2f) + bars[i] * dp(4f), p)
            "ring" -> {
                val r = dp(4f) + bass * (mh * 0.42f)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.2f)
                c.drawCircle(cx, cy, r, p)
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, dp(2.4f) + bars[2] * dp(2.4f), p)
            }
            else -> {
                val bw = dp(3.5f); val g = dp(2.5f); val bx0 = cx - (4 * bw + 3 * g) / 2
                for (i in 0..3) {
                    val bh = max(dp(3f), bars[i] * mh); val x = bx0 + i * (bw + g)
                    c.drawRoundRect(x, cy - bh / 2, x + bw, cy + bh / 2, bw / 2, bw / 2, p)
                }
            }
        }
    }

    private fun drawDeviceIcon(c: Canvas, cx: Float, cy: Float, r: Float, kind: String) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.3f)
        when (kind) {
            "bt", "wired", "usb" -> {
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r * 0.8f), 180f, 180f, false, p)
                p.style = Paint.Style.FILL
                c.drawRoundRect(cx - r - dp(1f), cy - dp(0.5f), cx - r + dp(2.4f), cy + r * 0.85f, dp(1.2f), dp(1.2f), p)
                c.drawRoundRect(cx + r - dp(2.4f), cy - dp(0.5f), cx + r + dp(1f), cy + r * 0.85f, dp(1.2f), dp(1.2f), p)
            }
            else -> {
                p.style = Paint.Style.FILL
                icon.reset()
                icon.moveTo(cx - r * 0.8f, cy - r * 0.35f)
                icon.lineTo(cx - r * 0.3f, cy - r * 0.35f)
                icon.lineTo(cx + r * 0.25f, cy - r * 0.85f)
                icon.lineTo(cx + r * 0.25f, cy + r * 0.85f)
                icon.lineTo(cx - r * 0.3f, cy + r * 0.35f)
                icon.lineTo(cx - r * 0.8f, cy + r * 0.35f)
                icon.close()
                c.drawPath(icon, p)
                p.style = Paint.Style.STROKE
                c.drawArc(RectF(cx, cy - r * 0.55f, cx + r * 0.85f, cy + r * 0.55f), -50f, 100f, false, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    /** Formats clean text-only L/R earbud battery info with zero emojis. */
    private fun formatBtBatteryText(): String {
        val hasL = leftBatPct in 0..100
        val hasR = rightBatPct in 0..100
        val hasC = caseBatPct in 0..100
        return when {
            hasL && hasR && hasC -> "L:$leftBatPct% R:$rightBatPct% C:$caseBatPct%"
            hasL && hasR -> "L:$leftBatPct% R:$rightBatPct%"
            hasL -> "L:$leftBatPct%"
            hasR -> "R:$rightBatPct%"
            btDeviceBat in 0..100 -> "$btDeviceBat%"
            else -> ""
        }
    }

    /** Fluid liquid-gooey metaball bridge + detached circular secondary bubble. */
    private fun drawSplitSecondaryBubble(c: Canvas, acc: Int, dim: Float) {
        if (!hasSplitBubble() || k > 0.35f) return
        val morph = (1f - k / 0.35f).coerceIn(0f, 1f)
        val alpha = (morph * 255).toInt().coerceIn(0, 255)
        if (alpha <= 8) return
        val bs = hC()
        val r = bs / 2f
        val mainRight = bodyLeft() + bodyW()
        val gap = dp(8f) * morph
        val bx = mainRight + gap
        val cx = bx + r
        val cy = r

        val fillCol = if (cfg.bg == "glass" || cfg.bg == "frosted" || cfg.bg == "transparent") {
            Color.argb((alpha * 0.84f).toInt(), 16, 18, 24)
        } else {
            Color.argb(alpha, 0, 0, 0)
        }
        p.style = Paint.Style.FILL
        p.color = fillCol

        if (gap < dp(12f)) {
            val neckHalf = r * (0.58f * (1f - morph * 0.45f))
            val x1 = mainRight - dp(4f)
            val x2 = cx
            val midX = (x1 + x2) / 2f
            gooPath.reset()
            gooPath.moveTo(x1, cy - r * 0.88f)
            gooPath.cubicTo(midX, cy - neckHalf, midX, cy - neckHalf, x2, cy - r * 0.88f)
            gooPath.lineTo(x2, cy + r * 0.88f)
            gooPath.cubicTo(midX, cy + neckHalf, midX, cy + neckHalf, x1, cy + r * 0.88f)
            gooPath.close()
            c.drawPath(gooPath, p)
        }

        c.drawCircle(cx, cy, r, p)

        val secondaryCol = when {
            IslandView.timerMode == 1 -> Color.rgb(251, 146, 60)
            IslandView.timerMode == 2 -> Color.rgb(56, 189, 248)
            else -> acc
        }

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.4f)
        p.color = Color.argb((alpha * 0.65f * dim).toInt(), Color.red(secondaryCol), Color.green(secondaryCol), Color.blue(secondaryCol))
        c.drawCircle(cx, cy, r - dp(0.8f), p)

        val rRing = r - dp(3.5f)
        p.strokeWidth = dp(2.2f)
        p.strokeCap = Paint.Cap.ROUND

        if (splitSwapped && (playing || demo)) {
            val artPad = dp(2.5f)
            c.save()
            edge.reset(); edge.addCircle(cx, cy, r - artPad, Path.Direction.CW); c.clipPath(edge)
            artLayer(c, art, cx - r + artPad, cy - r + artPad, (r - artPad) * 2f, acc, alpha)
            c.restore()
        } else if (IslandView.timerMode != 0) {
            p.color = Color.argb(alpha / 3, 255, 255, 255)
            c.drawCircle(cx, cy, rRing, p)
            p.color = Color.argb(alpha, Color.red(secondaryCol), Color.green(secondaryCol), Color.blue(secondaryCol))
            c.drawArc(RectF(cx - rRing, cy - rRing, cx + rRing, cy + rRing), -90f, 360f * IslandView.getTimerProgress(), false, p)
            p.style = Paint.Style.FILL
            p.typeface = boldTypeface
            p.textSize = dp(7.8f)
            p.color = Color.argb(alpha, 255, 255, 255)
            p.textAlign = Paint.Align.CENTER
            val shortTxt = IslandView.formatTimerText().let { if (it.length > 5) it.takeLast(5) else it }
            drawShadowedText(c, shortTxt, cx, cy + dp(2.8f), p)
            p.textAlign = Paint.Align.LEFT
        } else if (hasDownloadProgress) {
            p.color = Color.argb(alpha / 3, 255, 255, 255)
            c.drawCircle(cx, cy, rRing, p)
            p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawArc(RectF(cx - rRing, cy - rRing, cx + rRing, cy + rRing), -90f, 360f * (dlPct / 100f), false, p)
            p.style = Paint.Style.FILL
            p.typeface = boldTypeface; p.textSize = dp(8.5f); p.color = Color.argb(alpha, 255, 255, 255)
            p.textAlign = Paint.Align.CENTER
            drawShadowedText(c, "$dlPct", cx, cy + dp(3f), p)
            p.textAlign = Paint.Align.LEFT
        } else if (hasActiveTimer) {
            p.style = Paint.Style.FILL
            p.typeface = boldTypeface; p.textSize = dp(8.5f)
            p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            p.textAlign = Paint.Align.CENTER
            val secsOnly = ((max(0L, timerTargetMs - System.currentTimeMillis()) / 1000L) % 60).toString().padStart(2, '0')
            drawShadowedText(c, ":$secsOnly", cx, cy + dp(3f), p)
            p.textAlign = Paint.Align.LEFT
        } else if (localStopwatchRunning) {
            p.style = Paint.Style.FILL
            p.typeface = boldTypeface; p.textSize = dp(8.5f)
            p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            p.textAlign = Paint.Align.CENTER
            val secsOnly = ((localStopwatchMs() / 1000L) % 60).toString().padStart(2, '0')
            drawShadowedText(c, ":$secsOnly", cx, cy + dp(3f), p)
            p.textAlign = Paint.Align.LEFT
        }
        p.style = Paint.Style.FILL
    }
    private var orbSpinPhase = 0f
    private var lastOrbFrameMs = 0L

    private fun draw3dOrbsVisualizer(
        c: Canvas,
        cx: Float,
        cy: Float,
        areaW: Float,
        areaH: Float,
        primaryColor: Int
    ) {
        val now = android.os.SystemClock.uptimeMillis()
        val dt = if (lastOrbFrameMs == 0L) 0.016f else ((now - lastOrbFrameMs).coerceIn(1L, 64L) / 1000f)
        lastOrbFrameMs = now

        // Sample bass & treble energy from audio visualizer bars
        var bass = 0.28f
        var treble = 0.28f
        try {
            if (bars.isNotEmpty()) {
                val midIdx = (bars.size / 2).coerceAtLeast(1)
                var bSum = 0f
                for (i in 0 until midIdx) bSum += bars[i]
                var tSum = 0f
                for (i in midIdx until bars.size) tSum += bars[i]
                bass = ((bSum / midIdx) * cfg.vizGain).coerceIn(0.14f, 1.65f)
                val tCount = (bars.size - midIdx).coerceAtLeast(1)
                treble = ((tSum / tCount) * cfg.vizGain).coerceIn(0.14f, 1.65f)
            }
        } catch (_: Throwable) {}

        val energy = ((bass + treble) * 0.5f).coerceIn(0.15f, 1.5f)
        val spinSpeed = if (playing) (2.7f + energy * 3.9f) else 0.95f
        orbSpinPhase = (orbSpinPhase + dt * spinSpeed) % (Math.PI.toFloat() * 2f)

        // 3D tilted elliptical orbit radii
        val orbitRx = (areaW * 0.37f).coerceAtLeast(dp(7.5f))
        val orbitRy = (areaH * 0.25f).coerceAtLeast(dp(3.4f))
        val tiltRad = 0.28f
        val cosT = Math.cos(tiltRad.toDouble()).toFloat()
        val sinT = Math.sin(tiltRad.toDouble()).toFloat()

        // Secondary hue-shifted orb color for clear dual-orb 3D separation
        val hsv = FloatArray(3)
        Color.colorToHSV(primaryColor, hsv)
        hsv[0] = (hsv[0] + 52f) % 360f
        hsv[1] = hsv[1].coerceIn(0.58f, 1f)
        hsv[2] = 1f
        val secondaryColor = Color.HSVToColor(hsv)

        // 1. Subtle 3D orbital motion trails
        val oldStyle = p.style
        val oldStroke = p.strokeWidth
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.1f)
        for (orbIdx in 0..1) {
            val baseAngle = orbSpinPhase + if (orbIdx == 0) 0f else Math.PI.toFloat()
            val trailColor = if (orbIdx == 0) primaryColor else secondaryColor
            for (seg in 1..6) {
                val a0 = baseAngle - (seg - 1) * 0.22f
                val a1 = baseAngle - seg * 0.22f
                val lx0 = Math.cos(a0.toDouble()).toFloat() * orbitRx
                val ly0 = Math.sin(a0.toDouble()).toFloat() * orbitRy
                val lx1 = Math.cos(a1.toDouble()).toFloat() * orbitRx
                val ly1 = Math.sin(a1.toDouble()).toFloat() * orbitRy
                val sx0 = cx + (lx0 * cosT - ly0 * sinT)
                val sy0 = cy + (lx0 * sinT + ly0 * cosT)
                val sx1 = cx + (lx1 * cosT - ly1 * sinT)
                val sy1 = cy + (lx1 * sinT + ly1 * cosT)
                val alpha = ((7 - seg) * 18).coerceIn(14, 110)
                p.color = Color.argb(alpha, Color.red(trailColor), Color.green(trailColor), Color.blue(trailColor))
                c.drawLine(sx0, sy0, sx1, sy1, p)
            }
        }
        p.style = Paint.Style.FILL
        p.strokeWidth = oldStroke

        // 2. Compute 3D coordinates & perspective depth (z in [-1..1])
        val baseOrbR = (minOf(areaW, areaH) * 0.21f).coerceIn(dp(2.7f), dp(8.0f))
        val xs = FloatArray(2)
        val ys = FloatArray(2)
        val zs = FloatArray(2)
        val rs = FloatArray(2)
        val cols = intArrayOf(primaryColor, secondaryColor)

        for (idx in 0..1) {
            val angle = orbSpinPhase + if (idx == 0) 0f else Math.PI.toFloat()
            val lx = Math.cos(angle.toDouble()).toFloat() * orbitRx
            val ly = Math.sin(angle.toDouble()).toFloat() * orbitRy
            val z = Math.sin(angle.toDouble()).toFloat()
            xs[idx] = cx + (lx * cosT - ly * sinT)
            ys[idx] = cy + (lx * sinT + ly * cosT)
            zs[idx] = z
            val pulse = if (idx == 0) (0.88f + bass * 0.35f) else (0.88f + treble * 0.35f)
            val depthScale = 0.72f + 0.36f * ((z + 1f) * 0.5f)
            rs[idx] = baseOrbR * pulse * depthScale
        }

        // 3. Painter's algorithm depth sort: draw back orb first, front orb overlapping on top
        val order = if (zs[0] <= zs[1]) intArrayOf(0, 1) else intArrayOf(1, 0)
        for (idx in order) {
            val ox = xs[idx]
            val oy = ys[idx]
            val orad = rs[idx]
            val col = cols[idx]
            val depth01 = ((zs[idx] + 1f) * 0.5f).coerceIn(0f, 1f)
            val alpha = (155 + depth01 * 100f).toInt().coerceIn(140, 255)

            // Outer volumetric glow halo
            val haloR = orad * 2.2f
            p.shader = android.graphics.RadialGradient(
                ox, oy, haloR,
                intArrayOf(
                    Color.argb((alpha * 0.55f).toInt(), Color.red(col), Color.green(col), Color.blue(col)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            c.drawCircle(ox, oy, haloR, p)

            // 3D shaded sphere (off-center white specular highlight -> vibrant body -> deep shadow rim)
            val rCol = Color.red(col)
            val gCol = Color.green(col)
            val bCol = Color.blue(col)
            val deepCol = Color.argb(alpha, (rCol * 0.35f).toInt(), (gCol * 0.35f).toInt(), (bCol * 0.35f).toInt())
            val midCol  = Color.argb(alpha, rCol, gCol, bCol)
            val specCol = Color.argb(alpha, 255, 255, 255)

            p.shader = android.graphics.RadialGradient(
                ox - orad * 0.32f,
                oy - orad * 0.32f,
                orad * 1.35f,
                intArrayOf(specCol, midCol, deepCol),
                floatArrayOf(0f, 0.45f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            c.drawCircle(ox, oy, orad, p)
            p.shader = null
        }

        p.style = oldStyle
        if (playing) {
            postInvalidateOnAnimation()
        }
    }

    private var cachedFontKey = ""
    private var cachedTypeface: android.graphics.Typeface = android.graphics.Typeface.SANS_SERIF

    private fun resolveActiveTypeface(): android.graphics.Typeface {
        val key = "${cfg.font}|${cfg.customFontRev}"
        if (key == cachedFontKey) return cachedTypeface
        cachedFontKey = key
        cachedTypeface = when (cfg.font.lowercase()) {
            "mono", "monospace" -> android.graphics.Typeface.MONOSPACE
            "serif" -> android.graphics.Typeface.SERIF
            "rounded" -> android.graphics.Typeface.create("sans-serif-rounded", android.graphics.Typeface.NORMAL)
            "custom" -> {
                try {
                    val f = java.io.File(context.filesDir, "custom_font.ttf")
                    if (f.exists() && f.length() > 0L) android.graphics.Typeface.createFromFile(f)
                    else android.graphics.Typeface.SANS_SERIF
                } catch (_: Throwable) {
                    android.graphics.Typeface.SANS_SERIF
                }
            }
            else -> android.graphics.Typeface.SANS_SERIF
        }
        return cachedTypeface
    }

    fun updateLyricLine(line: String) {
        val clean = line.trim()
        if (clean != liveLyricLine) {
            liveLyricLine = clean
            postInvalidateOnAnimation()
        }
    }

    private fun resolveAccentColor(): Int = when (cfg.accent.lowercase()) {
        "violet", "purple" -> Color.parseColor("#C084FC")
        "emerald", "green" -> Color.parseColor("#34D399")
        "rose", "pink", "red" -> Color.parseColor("#FB7185")
        "amber", "gold", "orange" -> Color.parseColor("#FBBF24")
        "white" -> Color.WHITE
        else -> Color.parseColor("#38BDF8")
    }

    fun isIslandExpanded(): Boolean = expanded

    private fun resolveShapeMode(): String {
        val sp = context.getSharedPreferences("island", android.content.Context.MODE_PRIVATE)
        val raw = sp.getString("shape", sp.getString("islandShape", ""))?.trim().orEmpty()
        if (raw.isNotEmpty()) return raw.lowercase()
        return try {
            val f = cfg.javaClass.getDeclaredField("shape")
            f.isAccessible = true
            (f.get(cfg) as? String)?.lowercase() ?: "pill"
        } catch (_: Throwable) {
            "pill"
        }
    }

    private fun resolveCornerRadiusPx(w: Float, h: Float): Float {
        val maxR = minOf(w, h) * 0.5f
        val sp = context.getSharedPreferences("island", android.content.Context.MODE_PRIVATE)
        val customDp = if (sp.contains("cornerRadius")) sp.getFloat("cornerRadius", -1f)
                       else if (sp.contains("radius")) sp.getFloat("radius", -1f)
                       else -1f
        val shape = resolveShapeMode()
        return when {
            shape.contains("box") || shape.contains("rect") || shape.contains("sharp") -> dp(6f).coerceAtMost(maxR)
            shape.contains("squircle") || shape.contains("rounded") -> dp(14f).coerceAtMost(maxR)
            customDp >= 0f -> dp(customDp).coerceIn(dp(4f), maxR)
            else -> maxR
        }
    }

    private fun buildIslandShapePath(w: Float, h: Float): android.graphics.Path {
        val path = android.graphics.Path()
        val shape = resolveShapeMode()
        val r = resolveCornerRadiusPx(w, h)

        if (shape.contains("notch") || shape.contains("flat")) {
            // Flat top edge flush with status bar, rounded bottom corners
            val radii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            path.addRoundRect(0f, 0f, w, h, radii, android.graphics.Path.Direction.CW)
        } else if (shape.contains("split") && !expanded && w > dp(90f)) {
            // Dual split-pill framing center camera cutout
            val gapPx = dp(cfg.gap.coerceAtLeast(18f)).coerceAtMost(w * 0.34f)
            val leftW = ((w - gapPx) * 0.5f).coerceAtLeast(dp(24f))
            val rightL = leftW + gapPx
            val lr = minOf(leftW, h) * 0.5f
            val rr = minOf(w - rightL, h) * 0.5f
            path.addRoundRect(0f, 0f, leftW, h, lr, lr, android.graphics.Path.Direction.CW)
            path.addRoundRect(rightL, 0f, w, h, rr, rr, android.graphics.Path.Direction.CW)
        } else {
            path.addRoundRect(0f, 0f, w, h, r, r, android.graphics.Path.Direction.CW)
        }
        return path
    }

    private var lastMeasuredLayoutSig: String = ""
    private fun computeLayoutSig(): String =
        "${cfg.shape.key}:${cfg.scale}:${cfg.gap}:${cfg.dragMode}:${isExpandedLayoutBounds()}:${hasSplitBubble()}:${wC().roundToInt()}:${hE().roundToInt()}"

    private fun syncAutoLayoutBounds() {
        val sig = computeLayoutSig()
        if (sig != lastMeasuredLayoutSig) {
            lastMeasuredLayoutSig = sig
            requestLayout()
        }
    }

    fun applyConfig(newCfg: Prefs.Cfg) {
        val prevCfg = cfg
        cfg = newCfg
        if (prevCfg.font != newCfg.font || prevCfg.customFontRev != newCfg.customFontRev) {
            cachedFontKey = ""
            p.typeface = resolveActiveTypeface()
        }
        val nowSpringMs = android.os.SystemClock.uptimeMillis()
        val springDt = if (lastSpringFrameMs == 0L) 0.016f else ((nowSpringMs - lastSpringFrameMs).coerceIn(1L, 48L) / 1000f)
        lastSpringFrameMs = nowSpringMs
        val smoothK = (1f - kotlin.math.exp(-22f * springDt)).coerceIn(0.08f, 0.65f)
        // Single Visualizer owned by SettleIslandService.ensureViz()
        if (kotlin.math.abs(pageSlideOffset) > 0.5f) {
            pageSlideOffset *= 0.72f
        } else {
            pageSlideOffset = 0f
        }
        val sig = computeLayoutSig()
        if (sig != lastMeasuredLayoutSig) {
            lastMeasuredLayoutSig = sig
            requestLayout()
        }
        invalidate()
    }


    private var frostedGrainShader: android.graphics.BitmapShader? = null
    private fun getFrostedGrainShader(): android.graphics.BitmapShader {
        frostedGrainShader?.let { return it }
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        var seed = 7331
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            val bright = ((seed shr 15) and 1) == 1
            val a = ((seed shr 23) and 0x1F) + 12
            pixels[i] = if (bright) {
                Color.argb(a, 248, 252, 255)
            } else {
                Color.argb((a * 0.65f).toInt(), 185, 208, 238)
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        val shader = android.graphics.BitmapShader(
            bmp,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT
        )
        val m = android.graphics.Matrix()
        val cellScale = dp(1.75f).coerceAtLeast(1.5f)
        m.setScale(cellScale, cellScale)
        shader.setLocalMatrix(m)
        frostedGrainShader = shader
        return shader
    }

    private fun drawLiquidGlassLayer(c: Canvas, w: Float, h: Float, rad: Float, acc: Int) {
        val shimmerFrac = (cfg.glassBlurRadius.coerceIn(0, 60) / 50f).coerceIn(0f, 1.2f)

        c.save()
        c.clipPath(clip)

        // 1. Prismatic chromatic dispersion band inside the curved glass wall
        val bandW = dp(4.2f + shimmerFrac * 2.6f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = bandW
        p.maskFilter = android.graphics.BlurMaskFilter(
            dp((1.8f + shimmerFrac * 1.8f).coerceIn(1.5f, 4.5f)),
            android.graphics.BlurMaskFilter.Blur.NORMAL
        )
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(210, 255, 255, 255),
                Color.argb(145, 110, 225, 255),
                Color.argb(135, 210, 175, 255),
                Color.argb(120, 255, 195, 230),
                Color.argb(185, 195, 238, 255)
            ),
            floatArrayOf(0f, 0.28f, 0.55f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)
        p.maskFilter = null
        p.shader = null

        // 2. Sculpted upper convex glass meniscus reflection
        val sheenH = min(h * 0.44f, dp(17f))
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, 0f, sheenH,
            intArrayOf(
                Color.argb(128, 255, 255, 255),
                Color.argb(34, 225, 245, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, sheenH, p)
        p.shader = null

        // 3. Bottom internal prism bounce glow
        p.shader = LinearGradient(
            0f, h - dp(9f), 0f, h,
            intArrayOf(Color.TRANSPARENT, Color.argb(85, 165, 215, 255)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, h - dp(9f), w, h, p)
        p.shader = null

        c.restore()

        // 4. Dual Fresnel specular crystal rim
        body(edge, dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f), rad)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.4f)
        p.color = Color.argb(72, 160, 220, 255)
        c.drawPath(edge, p)

        body(edge, dp(0.65f), dp(0.65f), w - dp(0.65f), h - dp(0.65f), rad)
        p.strokeWidth = dp(1.25f)
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(255, 255, 255, 255),
                Color.argb(175, 145, 228, 255),
                Color.argb(165, 222, 192, 255),
                Color.argb(235, 235, 248, 255)
            ),
            floatArrayOf(0f, 0.35f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(edge, p)
        p.shader = null
        p.style = Paint.Style.FILL
    }

    private fun parseFlexibleColor(raw: String?, fallback: Int): Int {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return fallback
        if (s.startsWith("#")) {
            return try { android.graphics.Color.parseColor(s) } catch (_: Throwable) { fallback }
        }
        s.toIntOrNull()?.let { return it }
        return when (s.lowercase()) {
            "cyan", "sky", "blue", "default" -> android.graphics.Color.parseColor("#38BDF8")
            "indigo" -> android.graphics.Color.parseColor("#818CF8")
            "violet", "purple", "lavender" -> android.graphics.Color.parseColor("#C084FC")
            "emerald", "green", "mint", "teal" -> android.graphics.Color.parseColor("#34D399")
            "rose", "pink", "magenta" -> android.graphics.Color.parseColor("#FB7185")
            "red", "crimson" -> android.graphics.Color.parseColor("#EF4444")
            "amber", "gold", "yellow", "orange" -> android.graphics.Color.parseColor("#FBBF24")
            "white", "silver", "glass" -> android.graphics.Color.WHITE
            "black", "amoled", "dark" -> android.graphics.Color.parseColor("#0B0F19")
            else -> fallback
        }
    }

    private fun isLiquidGlassActive(): Boolean {
        val sp = context.getSharedPreferences("island", android.content.Context.MODE_PRIVATE)
        return sp.getBoolean("liquidGlass", false) ||
            cfg.bg.equals("glass", ignoreCase = true) ||
            cfg.bg.equals("frosted", ignoreCase = true)
    }



    private val posterMatrix = android.graphics.Matrix()
    private val posterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun drawFullAlbumPosterBg(
        c: Canvas,
        w: Float,
        h: Float,
        rad: Float,
        dim: Float,
        acc: Int,
        acc2: Int,
        kc: Float
    ) {
        // 1. Rich album-accent ambient base (shown while art loads or in Demo/Preview)
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        c.drawPath(clip, p)

        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb((195 * dim).toInt().coerceIn(40, 220), Color.red(acc), Color.green(acc), Color.blue(acc)),
                Color.argb((165 * dim).toInt().coerceIn(35, 200), Color.red(acc2), Color.green(acc2), Color.blue(acc2)),
                Color.argb(225, 10, 12, 18)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)
        p.shader = null

        val curBmp = art
        val oldBmp = prevArt

        c.save()
        c.clipPath(clip)

        fun drawCoverBitmap(bmp: Bitmap, alphaVal: Int) {
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0 || alphaVal <= 0) return
            val scale = max(w / bmp.width.toFloat(), h / bmp.height.toFloat())
            val dx = (w - bmp.width * scale) * 0.5f
            val dy = (h - bmp.height * scale) * 0.5f
            posterMatrix.reset()
            posterMatrix.postScale(scale, scale)
            posterMatrix.postTranslate(dx, dy)
            posterPaint.alpha = alphaVal.coerceIn(0, 255)
            c.drawBitmap(bmp, posterMatrix, posterPaint)
        }

        // 2. Smooth 120Hz crossfade between previous and current album cover
        if (oldBmp != null && artT < 0.999f) {
            drawCoverBitmap(oldBmp, 255)
            if (curBmp != null) {
                drawCoverBitmap(curBmp, (artT.coerceIn(0f, 1f) * 255f).toInt())
            }
        } else if (curBmp != null) {
            drawCoverBitmap(curBmp, 255)
        }

        // 3. Cinematic legibility scrim: preserves vivid poster art while keeping text & controls crisp
        val topScrimA = lerp(112f, 68f, kc).toInt().coerceIn(48, 150)
        val midScrimA = lerp(124f, 108f, kc).toInt().coerceIn(72, 165)
        val botScrimA = lerp(132f, 186f, kc).toInt().coerceIn(96, 210)
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.argb(topScrimA, 6, 8, 14),
                Color.argb(midScrimA, 8, 10, 16),
                Color.argb(botScrimA, 4, 6, 10)
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // Apply night/lock dim factor cleanly over the poster
        if (dim < 0.99f) {
            p.color = Color.argb(((1f - dim) * 190f).toInt().coerceIn(0, 210), 0, 0, 0)
            c.drawRect(0f, 0f, w, h, p)
        }

        c.restore()

        // 4. Subtle glossy poster edge rim
        body(edge, dp(0.6f), dp(0.6f), w - dp(0.6f), h - dp(0.6f), rad)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.0f)
        p.color = Color.argb(76, 255, 255, 255)
        c.drawPath(edge, p)
        p.style = Paint.Style.FILL
    }


    private val metaballPath = android.graphics.Path()
    private val lyricRect = android.graphics.RectF()
    private var currentLyricLine = ""

    private fun drawMetaballTwinBridge(c: Canvas, w: Float, h: Float, kc: Float, acc: Int, dim: Float) {
        if (!hasSplitBubble()) return
        val bridgeStrength = (1f - kc * 1.85f).coerceIn(0f, 1f)
        if (bridgeStrength <= 0.02f) return

        val hc = hC()
        val gapPx = dp(10f)
        val cy = hc * 0.5f
        val leftAnchorX = w - min(hc * 0.34f, dp(12f))
        val rightAnchorX = w + gapPx + min(hc * 0.34f, dp(12f))
        val midX = (leftAnchorX + rightAnchorX) * 0.5f
        val waistHalfH = (hc * 0.24f * bridgeStrength).coerceAtLeast(dp(2.2f))

        metaballPath.reset()
        metaballPath.moveTo(leftAnchorX, cy - hc * 0.36f * bridgeStrength)
        metaballPath.quadTo(midX, cy - waistHalfH, rightAnchorX, cy - hc * 0.34f * bridgeStrength)
        metaballPath.lineTo(rightAnchorX, cy + hc * 0.34f * bridgeStrength)
        metaballPath.quadTo(midX, cy + waistHalfH, leftAnchorX, cy + hc * 0.36f * bridgeStrength)
        metaballPath.close()

        p.style = Paint.Style.FILL
        p.color = when (cfg.bg) {
            "tint" -> Color.rgb(
                (Color.red(acc) * 0.22f * dim).toInt(),
                (Color.green(acc) * 0.22f * dim).toInt(),
                (Color.blue(acc) * 0.22f * dim).toInt()
            )
            "glass", "frosted" -> Color.argb((85 * bridgeStrength).toInt().coerceIn(18, 105), 232, 244, 255)
            else -> Color.BLACK
        }
        c.drawPath(metaballPath, p)

        // Subtle rim highlight along the pinched liquid neck
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(0.9f)
        p.color = Color.argb((85 * bridgeStrength).toInt().coerceIn(0, 110), 255, 255, 255)
        c.drawPath(metaballPath, p)
        p.style = Paint.Style.FILL
    }

    private fun drawExpandedLyricStrip(c: Canvas, w: Float, o: Float, kc: Float, acc: Int) {
        if (!lyricsDrawerOpen || kc < 0.72f) return
        if (!(playing || demo || title.isNotEmpty())) return

        val alphaFrac = ((kc - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val stripTop = o + dp(51f)
        val stripBot = o + dp(73f)
        val padX = dp(16f)

        lyricRect.set(padX, stripTop, w - padX, stripBot)
        p.style = Paint.Style.FILL
        p.color = Color.argb((125f * alphaFrac).toInt(), 255, 255, 255).let {
            Color.argb((42f * alphaFrac).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
        }
        c.drawRoundRect(lyricRect, dp(8f), dp(8f), p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(0.8f)
        p.color = Color.argb((65f * alphaFrac).toInt(), 255, 255, 255)
        c.drawRoundRect(lyricRect, dp(8f), dp(8f), p)
        p.style = Paint.Style.FILL

        // Pulsing lyric indicator dot
        p.color = Color.argb((235f * alphaFrac).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
        c.drawCircle(padX + dp(10f), (stripTop + stripBot) * 0.5f, dp(3.0f), p)

        val fallbackLine = buildString {
            append(title.ifEmpty { "Now Playing" })
            if (artist.isNotEmpty()) append("  |  ").append(artist)
            else if (albumName.isNotEmpty()) append("  |  ").append(albumName)
        }
        val line = currentLyricLine.ifEmpty { fallbackLine }

        p.textSize = dp(10.5f)
        p.color = Color.argb((235f * alphaFrac).toInt(), 245, 248, 255)
        val textLeft = padX + dp(18f)
        val textRight = w - padX - dp(8f)
        c.save()
        c.clipRect(textLeft, stripTop, textRight, stripBot)
        val tw = p.measureText(line)
        val avail = (textRight - textLeft).coerceAtLeast(1f)
        val scrollX = if (tw > avail) {
            val overflow = tw - avail + dp(16f)
            val phase = ((SystemClock.elapsedRealtime() % 7000L) / 7000f)
            textLeft - overflow * phase
        } else {
            textLeft
        }
        drawShadowedText(c, line, scrollX, (stripTop + stripBot) * 0.5f + dp(3.6f), p)
        c.restore()
    }

    private fun drawDragAlignmentHud(c: Canvas, w: Float, h: Float) {
        if (!cfg.dragMode) return
        val cx = w * 0.5f
        val cyan = Color.rgb(56, 189, 248)

        // Precision center reticle ticks for camera punch-hole / notch alignment
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.5f)
        p.color = cyan
        c.drawLine(cx, -dp(4f), cx, dp(10f), p)
        c.drawLine(cx - dp(10f), dp(3f), cx + dp(10f), dp(3f), p)

        // Floating coordinate readout pill below the island
        val hudText = "X:${cfg.x.toInt()}  Y:${cfg.y.toInt()}  GAP:${cfg.gap.toInt()}"
        p.textSize = dp(10f)
        val tw = p.measureText(hudText)
        val boxW = tw + dp(16f)
        val boxH = dp(18f)
        val boxTop = h + dp(5f)

        p.style = Paint.Style.FILL
        p.color = Color.argb(215, 10, 15, 26)
        c.drawRoundRect(cx - boxW * 0.5f, boxTop, cx + boxW * 0.5f, boxTop + boxH, dp(9f), dp(9f), p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1f)
        p.color = Color.argb(170, 56, 189, 248)
        c.drawRoundRect(cx - boxW * 0.5f, boxTop, cx + boxW * 0.5f, boxTop + boxH, dp(9f), dp(9f), p)

        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        drawShadowedText(c, hudText, cx - tw * 0.5f, boxTop + dp(12.5f), p)
    }


    private fun applyLegibilityShadow(paint: Paint) {
        val col = paint.color
        val r = Color.red(col)
        val g = Color.green(col)
        val b = Color.blue(col)
        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        if (lum < 0.35f) {
            paint.clearShadowLayer()
            return
        }
        val textAlpha = (Color.alpha(col) / 255f).coerceIn(0f, 1f)
        val isGlass = cfg.bg == "glass" || cfg.bg == "frosted"
        val isPoster = cfg.bg == "art" || cfg.bg == "poster" || cfg.bg == "album"
        when {
            isGlass -> paint.setShadowLayer(
                dp(2.6f), 0f, dp(1.0f),
                Color.argb((195f * textAlpha).toInt(), 4, 8, 18)
            )
            isPoster -> paint.setShadowLayer(
                dp(2.2f), 0f, dp(0.9f),
                Color.argb((175f * textAlpha).toInt(), 0, 0, 0)
            )
            else -> paint.setShadowLayer(
                dp(1.6f), 0f, dp(0.7f),
                Color.argb((120f * textAlpha).toInt(), 0, 0, 0)
            )
        }
    }

    private fun drawShadowedText(c: Canvas, text: String, x: Float, y: Float, paint: Paint) {
        applyLegibilityShadow(paint)
        c.drawText(text, x, y, paint)
        paint.clearShadowLayer()
    }





    private var scrubbingVolume = false
    private var lastVolStep = -1
    private val volBarRect = android.graphics.RectF()
    private val timerBtnRect = android.graphics.RectF()

    private fun getMediaVolumeFrac(): Float {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return 0.5f
            val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val maxV = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (cur.toFloat() / maxV.toFloat()).coerceIn(0f, 1f)
        } catch (_: Throwable) { 0.5f }
    }

    private fun setMediaVolumeFromFrac(frac: Float) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
            val maxV = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val targetStep = (frac.coerceIn(0f, 1f) * maxV).roundToInt().coerceIn(0, maxV)
            if (targetStep != lastVolStep) {
                lastVolStep = targetStep
                am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, targetStep, 0)
                if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
        } catch (_: Throwable) {}
    }

    private fun copyOtpToClipboard() {
        val code = activeOtpCode
        if (code.isEmpty()) return
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("OTP Code", code))
            otpCopiedUntilMs = SystemClock.elapsedRealtime() + 1_150L
            triggerPoofBurst(width * 0.5f, height * 0.35f, Color.rgb(52, 211, 153))
            if (cfg.haptics) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            postInvalidateOnAnimation()
        } catch (_: Throwable) {}
    }

    private fun drawWave2VolumeSlider(c: Canvas, w: Float, o: Float, kc: Float, acc: Int) {
        if (kc < 0.78f) return
        if (!(playing || demo || title.isNotEmpty() || duration > 0L)) return

        val alphaFrac = ((kc - 0.78f) / 0.22f).coerceIn(0f, 1f)
        val top = o + dp(112f)
        val bot = o + dp(131f)
        val left = dp(18f)
        val right = w - dp(18f)
        val cy = (top + bot) * 0.5f

        volBarRect.set(left, top, right, bot)
        p.style = Paint.Style.FILL
        p.color = Color.argb((42f * alphaFrac).toInt(), 255, 255, 255)
        c.drawRoundRect(volBarRect, dp(11f), dp(11f), p)

        // Speaker icon
        p.color = Color.argb((220f * alphaFrac).toInt(), 240, 246, 255)
        val spX = left + dp(11f)
        c.drawRect(spX - dp(2.5f), cy - dp(2.5f), spX, cy + dp(2.5f), p)
        metaballPath.reset()
        metaballPath.moveTo(spX, cy - dp(2.5f))
        metaballPath.lineTo(spX + dp(3.8f), cy - dp(5.2f))
        metaballPath.lineTo(spX + dp(3.8f), cy + dp(5.2f))
        metaballPath.lineTo(spX, cy + dp(2.5f))
        metaballPath.close()
        c.drawPath(metaballPath, p)

        val volFrac = getMediaVolumeFrac()
        val trackL = left + dp(24f)
        val trackR = right - dp(40f)
        val trackW = (trackR - trackL).coerceAtLeast(dp(20f))

        // Track background
        p.color = Color.argb((55f * alphaFrac).toInt(), 255, 255, 255)
        c.drawRoundRect(trackL, cy - dp(2.4f), trackR, cy + dp(2.4f), dp(2.4f), dp(2.4f), p)

        // Active fill
        p.color = Color.argb((240f * alphaFrac).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
        c.drawRoundRect(trackL, cy - dp(2.4f), trackL + trackW * volFrac, cy + dp(2.4f), dp(2.4f), dp(2.4f), p)

        // Thumb knob
        p.color = Color.argb((255f * alphaFrac).toInt(), 255, 255, 255)
        c.drawCircle(trackL + trackW * volFrac, cy, if (scrubbingVolume) dp(5.8f) else dp(4.4f), p)

        // Percentage text
        p.textSize = dp(9.8f)
        p.color = Color.argb((225f * alphaFrac).toInt(), 240, 246, 255)
        drawShadowedText(c, "${(volFrac * 100f).roundToInt()}%", trackR + dp(7f), cy + dp(3.4f), p)
    }

    private fun drawWave2OtpOverlay(c: Canvas, w: Float, h: Float, kc: Float) {
        if (!hasValidOtp()) return
        val now = SystemClock.elapsedRealtime()
        val isCopied = otpCopiedUntilMs > now
        val totalSpan = (activeOtpExpiresMs - activeOtpStartMs).coerceAtLeast(1L).toFloat()
        val remFrac = ((activeOtpExpiresMs - now).toFloat() / totalSpan).coerceIn(0f, 1f)

        c.save()
        c.clipPath(clip)

        // Clean frosted dark-emerald backdrop over pill for instant OTP readability
        p.style = Paint.Style.FILL
        p.color = if (isCopied) Color.argb(235, 14, 52, 36) else Color.argb(232, 12, 18, 30)
        c.drawRect(0f, 0f, w, h, p)

        val cy = h * 0.5f
        val accent = if (isCopied) Color.rgb(52, 211, 153) else Color.rgb(56, 189, 248)

        // Left OTP shield/key badge
        p.color = Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent))
        c.drawCircle(dp(20f), cy, dp(11f), p)
        p.textSize = dp(10.5f)
        p.color = accent
        drawShadowedText(c, "#", dp(16.8f), cy + dp(3.8f), p)

        // Formatted OTP code (e.g. 482 910)
        val raw = activeOtpCode
        val formatted = if (raw.length == 6) "${raw.substring(0, 3)} ${raw.substring(3)}" else raw
        p.textSize = if (kc > 0.5f) dp(20f) else dp(13.5f)
        p.color = Color.WHITE
        drawShadowedText(c, formatted, dp(36f), cy + (if (kc > 0.5f) dp(6.5f) else dp(4.6f)), p)

        // Right COPY / COPIED chip + countdown ring
        val badgeW = dp(58f)
        val badgeH = dp(20f)
        val badgeR = w - dp(10f)
        val badgeL = badgeR - badgeW
        p.color = Color.argb(56, Color.red(accent), Color.green(accent), Color.blue(accent))
        c.drawRoundRect(badgeL, cy - badgeH * 0.5f, badgeR, cy + badgeH * 0.5f, dp(10f), dp(10f), p)

        p.textSize = dp(9.5f)
        p.color = accent
        val label = if (isCopied) "COPIED" else "COPY"
        val lw = p.measureText(label)
        drawShadowedText(c, label, badgeL + (badgeW - lw) * 0.5f, cy + dp(3.4f), p)

        // Countdown progress bar along bottom edge
        p.color = accent
        c.drawRect(0f, h - dp(2.2f), w * remFrac, h, p)

        c.restore()
        postInvalidateOnAnimation()
    }

    private fun drawWave2InteractiveTimerCard(c: Canvas, w: Float, h: Float, o: Float, kc: Float, acc: Int) {
        if (timerMode == 0 && !(expanded && !(playing || demo || title.isNotEmpty() || notifActive))) return

        // Compact pill mode when timer is active & no music is playing
        if (kc < 0.35f && timerMode != 0 && !(playing || demo || notifActive)) {
            c.save()
            c.clipPath(clip)
            p.style = Paint.Style.FILL
            p.color = Color.argb(228, 12, 16, 26)
            c.drawRect(0f, 0f, w, h, p)

            val cy = h * 0.5f
            val ringR = dp(9.5f)
            val ringCx = dp(19f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.2f)
            p.color = Color.argb(55, 255, 255, 255)
            c.drawCircle(ringCx, cy, ringR, p)
            p.color = Color.rgb(251, 146, 60)
            c.drawArc(
                ringCx - ringR, cy - ringR, ringCx + ringR, cy + ringR,
                -90f, 360f * getTimerProgress(), false, p
            )

            p.style = Paint.Style.FILL
            p.textSize = dp(12.5f)
            p.color = Color.WHITE
            drawShadowedText(c, formatTimerText(), dp(35f), cy + dp(4.3f), p)

            val tag = if (timerMode == 1) "TIMER" else "SW"
            p.textSize = dp(9.2f)
            p.color = Color.rgb(251, 146, 60)
            val tw = p.measureText(tag)
            drawShadowedText(c, tag, w - tw - dp(14f), cy + dp(3.3f), p)
            c.restore()
            if (timerRunning) postInvalidateOnAnimation()
            return
        }

        // Expanded interactive card (when timer is active OR when idle island is expanded)
        if (kc < 0.75f) return
        if (playing || demo || title.isNotEmpty() || notifActive) return

        val alphaFrac = ((kc - 0.75f) / 0.25f).coerceIn(0f, 1f)
        val top = o + dp(14f)
        val rowBot = h - dp(62f)
        if (rowBot <= top + dp(34f)) return

        val orange = Color.rgb(251, 146, 60)
        if (timerMode == 0) {
            // Quick-launch row for Built-in 5m Timer & Stopwatch
            val midX = w * 0.5f
            val pad = dp(16f)
            val btnH = dp(34f)
            val btnY = top + dp(14f)

            timerBtnRect.set(pad, btnY, midX - dp(6f), btnY + btnH)
            p.style = Paint.Style.FILL
            p.color = Color.argb((48f * alphaFrac).toInt(), 251, 146, 60)
            c.drawRoundRect(timerBtnRect, dp(12f), dp(12f), p)
            p.textSize = dp(11.5f)
            p.color = Color.argb((245f * alphaFrac).toInt(), 255, 255, 255)
            val t1 = "⏱ 5m TIMER"
            drawShadowedText(c, t1, timerBtnRect.centerX() - p.measureText(t1) * 0.5f, timerBtnRect.centerY() + dp(4f), p)

            timerBtnRect.set(midX + dp(6f), btnY, w - pad, btnY + btnH)
            p.color = Color.argb((46f * alphaFrac).toInt(), 56, 189, 248)
            c.drawRoundRect(timerBtnRect, dp(12f), dp(12f), p)
            val t2 = "⏱ STOPWATCH"
            drawShadowedText(c, t2, timerBtnRect.centerX() - p.measureText(t2) * 0.5f, timerBtnRect.centerY() + dp(4f), p)
            return
        }

        // Active Timer / Stopwatch readout + circular progress ring + [+1m] [PAUSE/PLAY] [RESET]
        val ringCx = dp(38f)
        val ringCy = top + dp(24f)
        val ringR = dp(16f)

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(3f)
        p.color = Color.argb((55f * alphaFrac).toInt(), 255, 255, 255)
        c.drawCircle(ringCx, ringCy, ringR, p)
        p.color = Color.argb((245f * alphaFrac).toInt(), 251, 146, 60)
        c.drawArc(
            ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR,
            -90f, 360f * getTimerProgress(), false, p
        )

        p.style = Paint.Style.FILL
        p.textSize = dp(22f)
        p.color = Color.argb((250f * alphaFrac).toInt(), 255, 255, 255)
        drawShadowedText(c, formatTimerText(), dp(64f), ringCy + dp(7.5f), p)

        // Three direct control buttons: [+1m] | [PAUSE/RESUME] | [RESET]
        val ctrlY = top + dp(52f)
        val ctrlH = dp(28f)
        val pad = dp(16f)
        val gap = dp(8f)
        val eachW = ((w - pad * 2f - gap * 2f) / 3f).coerceAtLeast(dp(40f))
        val labels = arrayOf(
            if (timerMode == 1) "+1m" else "LAP",
            if (timerRunning) "PAUSE" else "RESUME",
            "RESET"
        )
        for (i in 0..2) {
            val bx = pad + i.toFloat() * (eachW + gap)
            timerBtnRect.set(bx, ctrlY, bx + eachW, ctrlY + ctrlH)
            p.color = if (i == 1) {
                Color.argb((72f * alphaFrac).toInt(), 251, 146, 60)
            } else {
                Color.argb((42f * alphaFrac).toInt(), 255, 255, 255)
            }
            c.drawRoundRect(timerBtnRect, dp(10f), dp(10f), p)
            p.textSize = dp(10.5f)
            p.color = Color.argb((245f * alphaFrac).toInt(), 255, 255, 255)
            val lw = p.measureText(labels[i])
            drawShadowedText(c, labels[i], timerBtnRect.centerX() - lw * 0.5f, timerBtnRect.centerY() + dp(3.8f), p)
        }
        if (timerRunning) postInvalidateOnAnimation()
    }


    private var w3LastNetBytes = 0L
    private var w3LastNetMs = 0L
    private var w3NetLabel = "0 KB/s"
    private var w3SmoothedFps = 60f

    private fun updateGameTelemetry(frameDt: Float) {
        if (frameDt > 0.001f) {
            val instFps = (1f / frameDt).coerceIn(15f, 144f)
            w3SmoothedFps += (instFps - w3SmoothedFps) * 0.14f
        }
        val now = SystemClock.elapsedRealtime()
        if (w3LastNetMs == 0L) {
            w3LastNetMs = now
            w3LastNetBytes = android.net.TrafficStats.getTotalRxBytes() + android.net.TrafficStats.getTotalTxBytes()
        } else if (now - w3LastNetMs >= 1_000L) {
            val curBytes = android.net.TrafficStats.getTotalRxBytes() + android.net.TrafficStats.getTotalTxBytes()
            val deltaBytes = (curBytes - w3LastNetBytes).coerceAtLeast(0L)
            val dtSec = ((now - w3LastNetMs) / 1000f).coerceAtLeast(0.2f)
            val bps = deltaBytes / dtSec
            w3NetLabel = if (bps >= 1_048_576f) {
                String.format("%.1fMB/s", bps / 1_048_576f)
            } else {
                "${(bps / 1024f).roundToInt()}KB/s"
            }
            w3LastNetBytes = curBytes
            w3LastNetMs = now
        }
    }

    private fun drawWave3HardwarePopIn(c: Canvas, w: Float, h: Float, kc: Float) {
        if (!hasValidHardwarePopIn()) return
        val now = SystemClock.elapsedRealtime()
        val span = (hwPopUntilMs - hwPopStartMs).coerceAtLeast(1L).toFloat()
        val elapsed = (now - hwPopStartMs).coerceAtLeast(0L).toFloat()
        val remFrac = (1f - elapsed / span).coerceIn(0f, 1f)
        val entryScale = (0.84f + (elapsed / 160f).coerceIn(0f, 1f) * 0.16f)

        c.save()
        c.clipPath(clip)
        c.scale(entryScale, entryScale, w * 0.5f, h * 0.5f)

        p.style = Paint.Style.FILL
        p.color = Color.argb(234, 11, 15, 25)
        c.drawRect(0f, 0f, w, h, p)

        val cy = h * 0.5f
        val col = hwPopColor
        val ringCx = dp(20f)
        val ringR = dp(10.5f)

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(2.2f)
        p.color = Color.argb(60, Color.red(col), Color.green(col), Color.blue(col))
        c.drawCircle(ringCx, cy, ringR, p)

        val sweep = if (hwPopProgress >= 0f) 360f * hwPopProgress.coerceIn(0f, 1f) else 360f
        p.color = col
        c.drawArc(ringCx - ringR, cy - ringR, ringCx + ringR, cy + ringR, -90f, sweep, false, p)

        val upperTitle = hwPopTitle.uppercase()
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        when {
            upperTitle.contains("AIRPLANE") -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.6f)
                c.drawLine(ringCx - dp(4.5f), cy, ringCx + dp(4.5f), cy, p)
                c.drawLine(ringCx - dp(0.5f), cy - dp(4.5f), ringCx + dp(1.5f), cy, p)
                c.drawLine(ringCx - dp(0.5f), cy + dp(4.5f), ringCx + dp(1.5f), cy, p)
                c.drawLine(ringCx - dp(4f), cy - dp(2.2f), ringCx - dp(2.8f), cy, p)
                c.drawLine(ringCx - dp(4f), cy + dp(2.2f), ringCx - dp(2.8f), cy, p)
            }
            upperTitle.contains("WI-FI") || upperTitle.contains("WIFI") -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.5f)
                c.drawArc(ringCx - dp(5f), cy - dp(3.5f), ringCx + dp(5f), cy + dp(5.5f), -135f, 90f, false, p)
                c.drawArc(ringCx - dp(2.8f), cy - dp(1.3f), ringCx + dp(2.8f), cy + dp(4.3f), -135f, 90f, false, p)
                p.style = Paint.Style.FILL
                c.drawCircle(ringCx, cy + dp(3.2f), dp(1.2f), p)
            }
            upperTitle.contains("BT") || upperTitle.contains("BLUETOOTH") -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.45f)
                c.drawLine(ringCx, cy - dp(4.6f), ringCx, cy + dp(4.6f), p)
                c.drawLine(ringCx, cy - dp(4.6f), ringCx + dp(3.2f), cy - dp(2.1f), p)
                c.drawLine(ringCx + dp(3.2f), cy - dp(2.1f), ringCx - dp(2.8f), cy + dp(2.2f), p)
                c.drawLine(ringCx, cy + dp(4.6f), ringCx + dp(3.2f), cy + dp(2.1f), p)
                c.drawLine(ringCx + dp(3.2f), cy + dp(2.1f), ringCx - dp(2.8f), cy - dp(2.2f), p)
            }
            upperTitle.contains("CHARG") || upperTitle.contains("UNPLUG") -> {
                p.style = Paint.Style.FILL
                val bolt = android.graphics.Path().apply {
                    moveTo(ringCx + dp(1.2f), cy - dp(5f))
                    lineTo(ringCx - dp(2.8f), cy + dp(0.6f))
                    lineTo(ringCx - dp(0.2f), cy + dp(0.6f))
                    lineTo(ringCx - dp(1.2f), cy + dp(5f))
                    lineTo(ringCx + dp(2.8f), cy - dp(0.6f))
                    lineTo(ringCx + dp(0.2f), cy - dp(0.6f))
                    close()
                }
                c.drawPath(bolt, p)
            }
            else -> {
                p.style = Paint.Style.FILL
                c.drawCircle(ringCx, cy, dp(3.4f), p)
            }
        }

        p.style = Paint.Style.FILL
        p.textSize = if (kc > 0.5f) dp(14f) else dp(11.5f)
        p.color = Color.WHITE
        drawShadowedText(c, hwPopTitle, dp(36f), cy + dp(4f), p)

        if (hwPopSub.isNotEmpty()) {
            p.textSize = if (kc > 0.5f) dp(13f) else dp(10.8f)
            p.color = col
            val sw = p.measureText(hwPopSub)
            drawShadowedText(c, hwPopSub, w - sw - dp(14f), cy + dp(3.8f), p)
        }

        p.color = col
        c.drawRect(0f, h - dp(2.2f), w * remFrac, h, p)

        c.restore()
        postInvalidateOnAnimation()
    }

    private fun drawWave3GameModeHud(c: Canvas, w: Float, h: Float, kc: Float) {
        if (!isGameForeground || kc > 0.30f) return
        if (playing || demo || notifActive || hasValidOtp() || hasValidHardwarePopIn() || timerMode != 0) return

        c.save()
        c.clipPath(clip)

        p.style = Paint.Style.FILL
        p.color = Color.argb(226, 10, 14, 24)
        c.drawRect(0f, 0f, w, h, p)

        val cy = h * 0.5f
        val neonViolet = Color.rgb(168, 85, 247)

        p.color = Color.argb(54, 168, 85, 247)
        c.drawRoundRect(dp(8f), cy - dp(9f), dp(50f), cy + dp(9f), dp(9f), dp(9f), p)
        p.textSize = dp(9.2f)
        p.color = neonViolet
        drawShadowedText(c, "GAME", dp(14.5f), cy + dp(3.2f), p)

        val fpsInt = w3SmoothedFps.roundToInt()
        val fpsColor = when {
            fpsInt >= 55 -> Color.rgb(52, 211, 153)
            fpsInt >= 38 -> Color.rgb(251, 191, 36)
            else -> Color.rgb(248, 113, 113)
        }
        p.textSize = dp(10.5f)
        p.color = fpsColor
        val fpsTxt = "${fpsInt}fps"
        drawShadowedText(c, fpsTxt, dp(57f), cy + dp(3.6f), p)

        p.color = Color.rgb(56, 189, 248)
        val nw = p.measureText(w3NetLabel)
        drawShadowedText(c, w3NetLabel, w - nw - dp(12f), cy + dp(3.6f), p)

        c.restore()
        postInvalidateOnAnimation()
    }


    private fun dispatchPlayPauseFallback(wasPlaying: Boolean) {
        try {
            dispatchPlayPauseFallback(playing)
        } catch (_: Throwable) {}
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
            val code = if (wasPlaying) {
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
            } else {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY
            }
            val now = android.os.SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
            if (!wasPlaying) {
                // Also send toggle key if player ignores explicit KEYCODE_MEDIA_PLAY
                postDelayed({
                    if (!playing) {
                        val t = android.os.SystemClock.uptimeMillis()
                        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
                        am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
                    }
                }, 160L)
            }
        } catch (_: Throwable) {}
    }


    private var wobblyX = 0f
    private var wobblyY = 0f
    private var wobblyVelX = 0f
    private var wobblyVelY = 0f
    private var wasTouchPressed = false
    private var boundPrefs: android.content.SharedPreferences? = null

    private val liveDesignPrefListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            post { reloadDesignConfigNow() }
        }

    fun reloadDesignConfigNow() {
        try {
            cfg = Prefs.read(context)
            frostedGrainShader = null
            updateFpsLoop()
            val sig = computeLayoutSig()
            if (sig != lastMeasuredLayoutSig) {
                lastMeasuredLayoutSig = sig
                requestLayout()
            }
            invalidate()
        } catch (_: Throwable) {}
    }

    

    

    private fun triggerTouchReleaseWobble() {
        if (!expanded && (k > 0.002f || kW > 0.002f || kH > 0.002f)) return
        val mult = (cfg.wobbleStrengthPct.coerceIn(0, 220) / 100f)
        if (mult <= 0.01f) return
        wobblyVelX = 0.42f * mult
        wobblyVelY = -0.48f * mult
        postInvalidateOnAnimation()
    }

    private fun stepWobblySpring(dt: Float): Boolean {
        val sub = 6
        val hDt = (dt.coerceIn(0.001f, 0.05f)) / sub.toFloat()
        val mult = (cfg.wobbleStrengthPct.coerceIn(0, 220) / 100f)
        val stiffness = 420f
        val damping = (34.0f - (mult - 1f).coerceAtLeast(0f) * 11f).coerceIn(16f, 38f)
        for (i in 0 until sub) {
            val ax = -stiffness * wobblyX - damping * wobblyVelX
            val ay = -stiffness * wobblyY - damping * wobblyVelY
            wobblyVelX += ax * hDt
            wobblyVelY += ay * hDt
            wobblyX += wobblyVelX * hDt
            wobblyY += wobblyVelY * hDt
        }
        val active = (kotlin.math.abs(wobblyX) > 0.0007f || kotlin.math.abs(wobblyY) > 0.0007f ||
            kotlin.math.abs(wobblyVelX) > 0.002f || kotlin.math.abs(wobblyVelY) > 0.002f)
        if (!active) {
            wobblyX = 0f
            wobblyY = 0f
            wobblyVelX = 0f
            wobblyVelY = 0f
        }
        return active
    }


    private class PoofParticle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var alpha: Float = 1f,
        var life: Float,
        var maxLife: Float,
        var color: Int
    )

    private val poofParticles = java.util.ArrayList<PoofParticle>(32)
    private var posterLastArtRef: Bitmap? = null
    private var posterFadeArt: Bitmap? = null
    private var posterFadeStartMs: Long = 0L

    fun triggerPoofBurst(cx: Float = width * 0.5f, cy: Float = height * 0.5f, baseColor: Int = Color.rgb(145, 228, 255)) {
        val count = 24
        val startX = if (cx > 1f) cx else dp(120f)
        val startY = if (cy > 1f) cy else dp(22f)
        for (i in 0 until count) {
            val angle = (i.toFloat() / count.toFloat()) * (Math.PI * 2.0) + ((i % 3) - 1) * 0.14
            val speed = dp(52f + (i % 5) * 26f)
            val vx = (kotlin.math.cos(angle) * speed).toFloat()
            val vy = (kotlin.math.sin(angle) * speed).toFloat() - dp(18f)
            val col = when (i % 4) {
                0 -> Color.WHITE
                1 -> baseColor
                2 -> Color.rgb(165, 232, 255)
                else -> Color.rgb(218, 192, 255)
            }
            poofParticles.add(
                PoofParticle(
                    x = startX + (kotlin.math.cos(angle) * dp(6f)).toFloat(),
                    y = startY + (kotlin.math.sin(angle) * dp(4f)).toFloat(),
                    vx = vx,
                    vy = vy,
                    size = dp(2.2f + (i % 3) * 1.15f),
                    alpha = 1f,
                    life = 0f,
                    maxLife = 0.42f + (i % 4) * 0.06f,
                    color = col
                )
            )
        }
        postInvalidateOnAnimation()
    }

    private fun updateAndDrawPoofParticles(c: Canvas, dt: Float) {
        if (poofParticles.isEmpty()) return
        val stepDt = dt.coerceIn(0.001f, 0.05f)
        val prevStyle = p.style
        p.style = Paint.Style.FILL
        var i = poofParticles.size - 1
        while (i >= 0) {
            val pt = poofParticles[i]
            pt.life += stepDt
            if (pt.life >= pt.maxLife) {
                poofParticles.removeAt(i)
                i--
                continue
            }
            val prog = (pt.life / pt.maxLife).coerceIn(0f, 1f)
            // Air drag + gentle upward float
            pt.vx *= (1f - 3.6f * stepDt).coerceAtLeast(0.75f)
            pt.vy = pt.vy * (1f - 3.2f * stepDt).coerceAtLeast(0.75f) - dp(24f) * stepDt
            pt.x += pt.vx * stepDt
            pt.y += pt.vy * stepDt

            val fade = (1f - prog) * (1f - prog)
            val curR = pt.size * (1f - prog * 0.55f)
            // Soft outer halo
            p.color = Color.argb((115f * fade).toInt(), Color.red(pt.color), Color.green(pt.color), Color.blue(pt.color))
            c.drawCircle(pt.x, pt.y, curR * 2.8f, p)
            // Bright core spark
            p.color = Color.argb((245f * fade).toInt(), Color.red(pt.color), Color.green(pt.color), Color.blue(pt.color))
            c.drawCircle(pt.x, pt.y, curR, p)
            i--
        }
        p.style = prevStyle
        if (poofParticles.isNotEmpty()) postInvalidateOnAnimation()
    }

    private fun drawAnimatedPosterCover(c: Canvas, w: Float, h: Float, rad: Float, acc: Int, acc2: Int, kc: Float) {
        val curArt = art
        if (curArt !== posterLastArtRef) {
            if (posterLastArtRef != null && posterLastArtRef?.isRecycled == false) {
                posterFadeArt = posterLastArtRef
                posterFadeStartMs = SystemClock.elapsedRealtime()
            }
            posterLastArtRef = curArt
        }

        c.save()
        c.clipPath(clip)

        // Deep rich fallback gradient when no track artwork is loaded
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.rgb(
                    (Color.red(acc) * 0.42f).toInt().coerceIn(14, 120),
                    (Color.green(acc) * 0.42f).toInt().coerceIn(18, 120),
                    (Color.blue(acc) * 0.48f).toInt().coerceIn(26, 140)
                ),
                Color.rgb(12, 16, 26),
                Color.rgb(
                    (Color.red(acc2) * 0.36f).toInt().coerceIn(12, 110),
                    (Color.green(acc2) * 0.36f).toInt().coerceIn(14, 110),
                    (Color.blue(acc2) * 0.42f).toInt().coerceIn(20, 130)
                )
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        val now = SystemClock.elapsedRealtime()
        // Smooth Ken Burns slow zoom + gentle drift while music plays
        val tSec = (now % 24_000L) / 1000f
        val breathe = if (playing || demo) (0.5f - 0.5f * kotlin.math.cos((tSec / 12f) * Math.PI).toFloat()) else 0f
        val zoom = 1.04f + breathe * 0.08f
        val panX = if (playing || demo) kotlin.math.sin((tSec / 12f) * Math.PI).toFloat() * dp(5f) else 0f

        fun drawScaledBitmap(bmp: Bitmap?, alphaInt: Int, extraScale: Float) {
            if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
            val bw = bmp.width.toFloat()
            val bh = bmp.height.toFloat()
            val baseScale = max(w / bw, h / bh) * extraScale
            val dw = bw * baseScale
            val dh = bh * baseScale
            val dx = (w - dw) * 0.5f + panX
            val dy = (h - dh) * 0.5f
            val m = android.graphics.Matrix()
            m.setScale(baseScale, baseScale)
            m.postTranslate(dx, dy)
            p.isFilterBitmap = true
            p.alpha = alphaInt.coerceIn(0, 255)
            c.drawBitmap(bmp, m, p)
            p.alpha = 255
        }

        // Crossfade previous track cover -> current track cover over 360ms
        val fadeElapsed = now - posterFadeStartMs
        val fadeFrac = if (posterFadeArt != null && fadeElapsed in 0L..360L) {
            (fadeElapsed / 360f).coerceIn(0f, 1f)
        } else {
            posterFadeArt = null
            1f
        }

        if (fadeFrac < 1f) {
            drawScaledBitmap(posterFadeArt, ((1f - fadeFrac) * 255f).toInt(), zoom + 0.03f)
            postInvalidateOnAnimation()
        }
        drawScaledBitmap(curArt, (fadeFrac * 255f).toInt(), zoom)

        // Cinematic dual-layer readability scrim (keeps white titles & seekbar crisp over bright album covers)
        val topScrimA = if (kc > 0.45f) 115 else 92
        val botScrimA = if (kc > 0.45f) 195 else 135
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.argb(topScrimA, 8, 10, 16),
                Color.argb(68, 8, 10, 16),
                Color.argb(botScrimA, 6, 8, 14)
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // Subtle top glossy highlight & prismatic edge rim around poster cover
        p.shader = LinearGradient(
            0f, 0f, 0f, min(h * 0.35f, dp(14f)),
            intArrayOf(Color.argb(72, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, min(h * 0.35f, dp(14f)), p)
        p.shader = null

        c.restore()

        // Crisp luminous rim
        body(edge, dp(0.65f), dp(0.65f), w - dp(0.65f), h - dp(0.65f), rad)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.15f)
        p.color = Color.argb(125, 255, 255, 255)
        c.drawPath(edge, p)
        p.style = Paint.Style.FILL

        if (playing || demo) postInvalidateOnAnimation()
    }


    private fun drawReactiveIslandGlow(c: Canvas, w: Float, h: Float, rad: Float, acc: Int, acc2: Int, kc: Float) {
        val hasActiveMedia = (playing || demo || art != null || title.isNotEmpty())
        val isGlass = (cfg.bg == "glass" || cfg.bg == "frosted")
        val isPoster = (cfg.bg == "art" || cfg.bg == "poster" || cfg.bg == "album")
        if (!hasActiveMedia && !isGlass && !isPoster && !notifActive && !hasValidOtp() && !hasValidHardwarePopIn()) return

        val primary = when {
            hasValidOtp() -> Color.rgb(56, 189, 248)
            hasValidHardwarePopIn() -> hwPopColor
            hasActiveMedia -> acc
            else -> Color.rgb(125, 211, 252)
        }
        val secondary = when {
            hasActiveMedia -> acc2
            else -> Color.rgb(196, 181, 253)
        }

        // Subtle breathing pulse when music is playing or expanded
        val now = SystemClock.elapsedRealtime()
        val pulse = if (playing || demo) {
            (0.80f + 0.14f * kotlin.math.sin((now % 2400L) / 2400.0 * Math.PI * 2.0).toFloat() + fftBass * 0.24f).coerceIn(0.75f, 1.25f)
        } else {
            0.90f
        }

        val prevStyle = p.style
        val prevShader = p.shader
        val prevMask = p.maskFilter

        // 1. Soft outer ambient halo bleeding outside the island rim
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(if (kc > 0.45f) 5.5f else 4.0f)
        p.maskFilter = android.graphics.BlurMaskFilter(
            dp(if (kc > 0.45f) 9.5f else 6.5f),
            android.graphics.BlurMaskFilter.Blur.NORMAL
        )
        val outerAlpha = ((if (isPoster || isGlass) 138f else 108f) * pulse).toInt().coerceIn(55, 175)
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(outerAlpha, Color.red(primary), Color.green(primary), Color.blue(primary)),
                Color.argb((outerAlpha * 0.85f).toInt(), Color.red(secondary), Color.green(secondary), Color.blue(secondary)),
                Color.argb(outerAlpha, Color.red(primary), Color.green(primary), Color.blue(primary))
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)

        // 2. Inner luminous edge bloom clipped strictly inside the pill/card
        c.save()
        c.clipPath(clip)
        p.strokeWidth = dp(if (kc > 0.45f) 4.5f else 3.2f)
        p.maskFilter = android.graphics.BlurMaskFilter(
            dp(if (kc > 0.45f) 6.0f else 4.2f),
            android.graphics.BlurMaskFilter.Blur.NORMAL
        )
        val innerAlpha = ((if (isPoster || isGlass) 155f else 115f) * pulse).toInt().coerceIn(60, 190)
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(innerAlpha, 255, 255, 255),
                Color.argb(innerAlpha, Color.red(primary), Color.green(primary), Color.blue(primary)),
                Color.argb(innerAlpha, Color.red(secondary), Color.green(secondary), Color.blue(secondary))
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)
        c.restore()

        p.maskFilter = prevMask
        p.shader = prevShader
        p.style = prevStyle

        if (playing || demo) postInvalidateOnAnimation()
    }


    private fun drawFabulousPrismaticBeam(c: Canvas, w: Float, h: Float, rad: Float, acc: Int, acc2: Int, kc: Float) {
        val shimmerFrac = (cfg.glassBlurRadius.coerceIn(0, 60) / 50f).coerceIn(0.25f, 1.35f)
        val hasMedia = (playing || demo || art != null || title.isNotEmpty())
        val isActive = (playing || demo || kc > 0.35f || notifActive || hasValidOtp() || hasValidHardwarePopIn())

        val cPrimary = if (hasMedia) acc else Color.rgb(110, 228, 255)
        val cSecondary = if (hasMedia) acc2 else Color.rgb(208, 175, 255)
        val cRose = Color.rgb(255, 185, 232)

        val now = SystemClock.elapsedRealtime()
        // Smooth ease-in-out sweep cycle (4.6s primary, 3.3s secondary counter-glint)
        val rawT1 = ((now % 4600L) / 4600f)
        val easeT1 = 0.5f - 0.5f * kotlin.math.cos(rawT1 * Math.PI).toFloat()
        val rawT2 = (((now + 1900L) % 3300L) / 3300f)
        val easeT2 = 0.5f - 0.5f * kotlin.math.cos(rawT2 * Math.PI).toFloat()

        // Audio-reactive breathing boost
        val pulse = if (playing || demo) {
            0.88f + 0.22f * kotlin.math.sin((now % 1800L) / 1800.0 * Math.PI * 2.0).toFloat()
        } else {
            0.85f
        }
        val boost = (if (isActive) 1.18f else 0.92f) * shimmerFrac * pulse

        val prevStyle = p.style
        val prevShader = p.shader
        val prevMask = p.maskFilter

        c.save()
        c.clipPath(clip)

        // LAYER 1: Wide Volumetric Aurora Wash sweeping across the crystal interior
        val sweep1X = lerp(-w * 0.45f, w * 1.45f, easeT1)
        val band1W = max(w * 0.38f, dp(42f))
        val a1Core = (64f * boost).toInt().coerceIn(28, 118)
        val a1Side = (44f * boost).toInt().coerceIn(18, 88)

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            sweep1X - band1W, 0f,
            sweep1X + band1W, h * 0.95f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(a1Side, Color.red(cPrimary), Color.green(cPrimary), Color.blue(cPrimary)),
                Color.argb(a1Core, 255, 255, 255),
                Color.argb(a1Side, Color.red(cSecondary), Color.green(cSecondary), Color.blue(cSecondary)),
                Color.argb((a1Side * 0.65f).toInt(), Color.red(cRose), Color.green(cRose), Color.blue(cRose)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.26f, 0.48f, 0.68f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)

        // LAYER 2: Razor-sharp Specular Diamond Filament (counter-sweeping glint)
        val sweep2X = lerp(w * 1.30f, -w * 0.30f, easeT2)
        val band2W = max(w * 0.14f, dp(16f))
        val a2Core = (88f * boost).toInt().coerceIn(36, 148)
        val a2Edge = (48f * boost).toInt().coerceIn(18, 86)

        p.shader = LinearGradient(
            sweep2X - band2W, h,
            sweep2X + band2W, 0f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(a2Edge, 155, 235, 255),
                Color.argb(a2Core, 255, 255, 255),
                Color.argb(a2Edge, 225, 195, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.34f, 0.50f, 0.66f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)

        // LAYER 3: Traveling Chromatic Rim Flare (ignites the curved border where the beam hits)
        val flareX = lerp(dp(12f), w - dp(12f), easeT1)
        val flareR = max(h * 0.85f, dp(34f))
        val flareA = (135f * boost).toInt().coerceIn(55, 215)

        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(if (kc > 0.45f) 3.2f else 2.4f)
        p.maskFilter = android.graphics.BlurMaskFilter(dp(2.4f), android.graphics.BlurMaskFilter.Blur.NORMAL)
        p.shader = android.graphics.RadialGradient(
            flareX, dp(2f), flareR,
            intArrayOf(
                Color.argb(flareA, 255, 255, 255),
                Color.argb((flareA * 0.82f).toInt(), Color.red(cPrimary), Color.green(cPrimary), Color.blue(cPrimary)),
                Color.argb((flareA * 0.55f).toInt(), Color.red(cSecondary), Color.green(cSecondary), Color.blue(cSecondary)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)

        // Bottom counter-flare for 3D optical lens symmetry
        val botFlareX = lerp(w - dp(12f), dp(12f), easeT1)
        p.shader = android.graphics.RadialGradient(
            botFlareX, h - dp(2f), flareR * 0.9f,
            intArrayOf(
                Color.argb((flareA * 0.85f).toInt(), 255, 255, 255),
                Color.argb((flareA * 0.70f).toInt(), Color.red(cSecondary), Color.green(cSecondary), Color.blue(cSecondary)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawPath(clip, p)

        c.restore()

        p.maskFilter = prevMask
        p.shader = prevShader
        p.style = prevStyle

        postInvalidateOnAnimation()
    }


    private var adaptiveArtLuma = 0.35f
    private var lastLumaArtRef: Bitmap? = null
    private val keepAwakeBtnRect = android.graphics.RectF()

    private fun updateAdaptiveArtLuminance() {
        val bmp = art
        if (bmp === lastLumaArtRef) return
        lastLumaArtRef = bmp
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            adaptiveArtLuma = 0.35f
            return
        }
        try {
            var sum = 0f
            var samples = 0
            val stepX = (bmp.width / 6).coerceAtLeast(1)
            val stepY = (bmp.height / 6).coerceAtLeast(1)
            var x = stepX / 2
            while (x < bmp.width) {
                var y = stepY / 2
                while (y < bmp.height) {
                    val px = bmp.getPixel(x, y)
                    val lum = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f
                    sum += lum
                    samples++
                    y += stepY
                }
                x += stepX
            }
            adaptiveArtLuma = if (samples > 0) (sum / samples.toFloat()).coerceIn(0.08f, 0.92f) else 0.35f
        } catch (_: Throwable) {
            adaptiveArtLuma = 0.35f
        }
    }

    private fun drawOrbitingAudioSparks(c: Canvas, w: Float, h: Float, o: Float, kc: Float, acc: Int, acc2: Int) {
        if (!(playing || demo)) return
        val now = SystemClock.elapsedRealtime()
        val prevStyle = p.style
        p.style = Paint.Style.FILL

        // Compact pill: orbiting micro-sparks around left album cover badge
        if (kc < 0.45f) {
            val alphaScale = (1f - kc / 0.45f).coerceIn(0f, 1f)
            val cx = dp(20f)
            val cy = h * 0.5f
            val orbitR = dp(15.5f)
            for (i in 0 until 4) {
                val angle = (now / 1100.0) * Math.PI + i * (Math.PI * 0.5)
                val sx = cx + (kotlin.math.cos(angle) * orbitR).toFloat()
                val sy = cy + (kotlin.math.sin(angle) * orbitR).toFloat()
                val col = if (i % 2 == 0) acc else acc2
                p.color = Color.argb((120f * alphaScale).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(sx, sy, dp(3.2f), p)
                p.color = Color.argb((240f * alphaScale).toInt(), 255, 255, 255)
                c.drawCircle(sx, sy, dp(1.35f), p)
            }
        } else {
            // Expanded card: floating harmonic sparks rising gently along the waveform seekbar
            val alphaScale = ((kc - 0.45f) / 0.55f).coerceIn(0f, 1f)
            val seekY = o + dp(96f)
            for (i in 0 until 6) {
                val phase = (((now + i * 420L) % 2400L) / 2400f)
                val sx = lerp(dp(24f), w - dp(24f), ((i * 0.17f + phase * 0.15f) % 1f))
                val sy = seekY - phase * dp(18f) - kotlin.math.sin(phase * Math.PI * 2.0).toFloat() * dp(3f)
                val fade = kotlin.math.sin(phase * Math.PI).toFloat().coerceIn(0f, 1f) * alphaScale
                val col = if (i % 2 == 0) acc else acc2
                p.color = Color.argb((110f * fade).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(sx, sy, dp(3.6f), p)
                p.color = Color.argb((235f * fade).toInt(), 255, 255, 255)
                c.drawCircle(sx, sy, dp(1.4f), p)
            }
        }

        p.style = prevStyle
        postInvalidateOnAnimation()
    }

    private fun drawSharedElementCoverMorph(c: Canvas, w: Float, h: Float, o: Float, kc: Float, acc: Int, acc2: Int) {
        if (kc !in 0.04f..0.94f) return
        val bmp = art ?: return
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return

        // Interpolate from compact left cover badge -> expanded card artwork frame
        val startL = dp(6f); val startT = (h - dp(28f)) * 0.5f; val startS = dp(28f)
        val endL = dp(16f); val endT = o + dp(14f); val endS = dp(68f)

        val curL = lerp(startL, endL, kc)
        val curT = lerp(startT, endT, kc)
        val curS = lerp(startS, endS, kc)
        val curRad = lerp(curS * 0.5f, dp(16f), kc)

        c.save()
        // Subtle 3D perspective tilt peak mid-transition
        val tiltDeg = kotlin.math.sin(kc * Math.PI).toFloat() * 14f
        val cam = android.graphics.Camera()
        val m3d = android.graphics.Matrix()
        cam.save()
        cam.rotateY(tiltDeg)
        cam.getMatrix(m3d)
        cam.restore()
        val cx = curL + curS * 0.5f
        val cy = curT + curS * 0.5f
        m3d.preTranslate(-cx, -cy)
        m3d.postTranslate(cx, cy)
        c.concat(m3d)

        val morphPath = android.graphics.Path()
        morphPath.addRoundRect(curL, curT, curL + curS, curT + curS, curRad, curRad, android.graphics.Path.Direction.CW)
        c.clipPath(morphPath)

        val sc = max(curS / bmp.width.toFloat(), curS / bmp.height.toFloat())
        val dw = bmp.width.toFloat() * sc
        val dh = bmp.height.toFloat() * sc
        val bm = android.graphics.Matrix()
        bm.setScale(sc, sc)
        bm.postTranslate(curL + (curS - dw) * 0.5f, curT + (curS - dh) * 0.5f)
        p.isFilterBitmap = true
        p.alpha = 255
        c.drawBitmap(bmp, bm, p)

        c.restore()

        // Luminous morph border
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1.2f)
        p.color = Color.argb(175, 255, 255, 255)
        c.drawRoundRect(curL, curT, curL + curS, curT + curS, curRad, curRad, p)
        p.style = Paint.Style.FILL
    }

    private fun drawLiveNavigationOverlay(c: Canvas, w: Float, h: Float, kc: Float) {
        if (!hasValidNavigation()) return
        if (hasValidOtp() || hasValidHardwarePopIn()) return

        c.save()
        c.clipPath(clip)

        p.style = Paint.Style.FILL
        p.color = Color.argb(236, 10, 22, 34)
        c.drawRect(0f, 0f, w, h, p)

        val cy = h * 0.5f
        val navGreen = Color.rgb(52, 211, 153)
        val navCyan = Color.rgb(56, 189, 248)

        // Turn-by-turn directional badge
        p.color = Color.argb(52, 52, 211, 153)
        c.drawCircle(dp(20f), cy, dp(11f), p)
        p.textSize = dp(12.5f)
        p.color = navGreen
        val arrow = when {
            navManeuver.contains("left", true) || navManeuver.contains("ซ้าย") -> "↰"
            navManeuver.contains("right", true) || navManeuver.contains("ขวา") -> "↱"
            navManeuver.contains("u-turn", true) || navManeuver.contains("กลับรถ") -> "↶"
            else -> "↑"
        }
        c.drawText(arrow, dp(15.5f), cy + dp(4.5f), p)

        // Primary distance or maneuver
        val primaryTxt = navDistance.ifEmpty { navManeuver }
        p.textSize = if (kc > 0.5f) dp(15f) else dp(11.8f)
        p.color = Color.WHITE
        c.drawText(primaryTxt, dp(36f), cy + dp(4f), p)

        // Right ETA / Maneuver chip
        val rightTxt = if (kc > 0.5f) navManeuver else navEta
        if (rightTxt.isNotEmpty()) {
            p.textSize = dp(10.5f)
            p.color = navCyan
            val rw = p.measureText(rightTxt)
            c.drawText(rightTxt, w - rw - dp(14f), cy + dp(3.8f), p)
        }

        c.restore()
    }

    private fun drawLiveDownloadOverlay(c: Canvas, w: Float, h: Float, kc: Float) {
        if (!hasValidDownload()) return
        if (hasValidOtp() || hasValidHardwarePopIn() || hasValidNavigation()) return

        c.save()
        c.clipPath(clip)

        p.style = Paint.Style.FILL
        p.color = Color.argb(234, 12, 18, 30)
        c.drawRect(0f, 0f, w, h, p)

        val cy = h * 0.5f
        val sky = Color.rgb(56, 189, 248)
        val frac = (dlPercent.coerceIn(0, 100) / 100f)

        // Circular download progress ring
        val ringCx = dp(20f)
        val ringR = dp(9.5f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(2.3f)
        p.color = Color.argb(55, 255, 255, 255)
        c.drawCircle(ringCx, cy, ringR, p)
        p.color = if (dlPercent >= 100) Color.rgb(52, 211, 153) else sky
        c.drawArc(ringCx - ringR, cy - ringR, ringCx + ringR, cy + ringR, -90f, 360f * frac, false, p)

        p.style = Paint.Style.FILL
        p.textSize = dp(11f)
        p.color = Color.WHITE
        val label = if (dlPercent >= 100) "Downloaded" else dlTitle
        val maxW = (w - dp(92f)).coerceAtLeast(dp(40f))
        val trimmed = android.text.TextUtils.ellipsize(label, tmpTextPaint.apply { set(p) }, maxW, android.text.TextUtils.TruncateAt.END).toString()
        c.drawText(trimmed, dp(35f), cy + dp(3.8f), p)

        val pctTxt = "${dlPercent}%"
        p.color = if (dlPercent >= 100) Color.rgb(52, 211, 153) else sky
        c.drawText(pctTxt, w - p.measureText(pctTxt) - dp(13f), cy + dp(3.8f), p)

        // Bottom linear progress bar
        c.drawRect(0f, h - dp(2.2f), w * frac, h, p)

        c.restore()
        postInvalidateOnAnimation()
    }

    private fun drawKeepScreenOnChip(c: Canvas, w: Float, h: Float, kc: Float) {
        if (kc < 0.78f) { keepAwakeBtnRect.setEmpty(); return }
        val alphaFrac = ((kc - 0.78f) / 0.22f).coerceIn(0f, 1f)
        val chipW = dp(64f)
        val chipH = dp(20f)
        val right = w - dp(16f)
        val left = right - chipW
        val bottom = h - dp(10f)
        val top = bottom - chipH

        keepAwakeBtnRect.set(left, top, right, bottom)
        val prevStyle = p.style
        p.style = Paint.Style.FILL
        p.color = if (keepScreenOnActive) {
            Color.argb((88f * alphaFrac).toInt(), 251, 191, 36)
        } else {
            Color.argb((38f * alphaFrac).toInt(), 255, 255, 255)
        }
        c.drawRoundRect(keepAwakeBtnRect, dp(10f), dp(10f), p)

        p.textSize = dp(8.8f)
        p.color = if (keepScreenOnActive) {
            Color.argb((250f * alphaFrac).toInt(), 253, 224, 71)
        } else {
            Color.argb((210f * alphaFrac).toInt(), 235, 242, 255)
        }
        val tag = if (keepScreenOnActive) "AWAKE" else "SLEEP"
        val tw = p.measureText(tag)
        c.drawText(tag, left + (chipW - tw) * 0.5f, top + dp(13.2f), p)
        p.style = prevStyle
    }


    private val callMuteRect = android.graphics.RectF()
    private val callSpeakerRect = android.graphics.RectF()
    private val callEndRect = android.graphics.RectF()
    private val lockBtnRect = android.graphics.RectF()
    private val shotBtnRect = android.graphics.RectF()
    private val clipClearRect = android.graphics.RectF()
    private val clipSlotRects = arrayOf(
        android.graphics.RectF(),
        android.graphics.RectF(),
        android.graphics.RectF()
    )

    private fun drawActiveCallOverlay(c: Canvas, w: Float, h: Float, o: Float, kc: Float) {
        if (!callActive) return
        c.save()
        c.clipPath(clip)

        val emerald = Color.rgb(52, 211, 153)
        val crimson = Color.rgb(248, 113, 113)
        val sky = Color.rgb(56, 189, 248)

        p.style = Paint.Style.FILL
        p.color = Color.argb(242, 9, 20, 18)
        c.drawRect(0f, 0f, w, h, p)

        if (kc < 0.45f) {
            val cy = h * 0.5f
            p.color = Color.argb(65, 52, 211, 153)
            c.drawCircle(dp(19f), cy, dp(10.5f), p)
            p.color = emerald
            c.drawCircle(dp(19f), cy, dp(4.2f), p)

            p.textSize = dp(11.5f)
            p.color = Color.WHITE
            val maxW = (w - dp(95f)).coerceAtLeast(dp(40f))
            val trimmed = android.text.TextUtils.ellipsize(
                callCaller, tmpTextPaint.apply { set(p) }, maxW, android.text.TextUtils.TruncateAt.END
            ).toString()
            c.drawText(trimmed, dp(34f), cy + dp(4f), p)

            val dur = formatCallDuration()
            p.color = emerald
            c.drawText(dur, w - p.measureText(dur) - dp(13f), cy + dp(4f), p)
        } else {
            val alphaFrac = ((kc - 0.35f) / 0.65f).coerceIn(0f, 1f)
            val topY = o + dp(14f)

            // Pulsing call avatar ring
            p.color = Color.argb((68f * alphaFrac).toInt(), 52, 211, 153)
            c.drawCircle(dp(34f), topY + dp(20f), dp(18f), p)
            p.color = Color.argb((240f * alphaFrac).toInt(), 52, 211, 153)
            c.drawCircle(dp(34f), topY + dp(20f), dp(7f), p)

            p.textSize = dp(15f)
            p.color = Color.argb((255f * alphaFrac).toInt(), 255, 255, 255)
            c.drawText(callCaller, dp(60f), topY + dp(17f), p)

            p.textSize = dp(11.5f)
            p.color = Color.argb((235f * alphaFrac).toInt(), 52, 211, 153)
            val sub = "${callApp.ifEmpty { "Voice Call" }}  |  ${formatCallDuration()}"
            c.drawText(sub, dp(60f), topY + dp(34f), p)

            // Live voice waveform bars
            val waveY = topY + dp(56f)
            val now = SystemClock.elapsedRealtime()
            for (b in 0 until 14) {
                val bx = dp(24f) + b * ((w - dp(48f)) / 14f)
                val amp = (0.28f + 0.72f * kotlin.math.abs(kotlin.math.sin((now / 190.0) + b * 0.65)).toFloat()) *
                    (0.55f + fftBass * 0.65f)
                val bh = dp(14f) * amp.coerceIn(0.2f, 1.25f)
                p.color = Color.argb((195f * alphaFrac).toInt(), 52, 211, 153)
                c.drawRoundRect(bx, waveY - bh * 0.5f, bx + dp(4.5f), waveY + bh * 0.5f, dp(2.2f), dp(2.2f), p)
            }

            // Interactive Call Action Buttons: Mute | Speaker | End Call
            val btnY = h - dp(44f)
            val btnH = dp(30f)
            val gap = dp(10f)
            val btnW = (w - dp(32f) - gap * 2f) / 3f

            callMuteRect.set(dp(16f), btnY, dp(16f) + btnW, btnY + btnH)
            callSpeakerRect.set(callMuteRect.right + gap, btnY, callMuteRect.right + gap + btnW, btnY + btnH)
            callEndRect.set(callSpeakerRect.right + gap, btnY, callSpeakerRect.right + gap + btnW, btnY + btnH)

            fun drawCallBtn(rect: android.graphics.RectF, label: String, active: Boolean, activeCol: Int) {
                p.color = if (active) {
                    Color.argb((185f * alphaFrac).toInt(), Color.red(activeCol), Color.green(activeCol), Color.blue(activeCol))
                } else {
                    Color.argb((42f * alphaFrac).toInt(), 255, 255, 255)
                }
                c.drawRoundRect(rect, dp(15f), dp(15f), p)
                p.textSize = dp(11f)
                p.color = Color.argb((250f * alphaFrac).toInt(), 255, 255, 255)
                val tw = p.measureText(label)
                c.drawText(label, rect.centerX() - tw * 0.5f, rect.centerY() + dp(3.8f), p)
            }

            drawCallBtn(callMuteRect, if (callMuted) "Muted" else "Mute", callMuted, sky)
            drawCallBtn(callSpeakerRect, if (callSpeaker) "Speaker On" else "Speaker", callSpeaker, emerald)
            drawCallBtn(callEndRect, "End", true, crimson)
        }

        c.restore()
        postInvalidateOnAnimation()
    }

    private fun drawClipboardStashAndShizukuDock(c: Canvas, w: Float, h: Float, kc: Float) {
        if (kc < 0.78f || callActive) { shotBtnRect.setEmpty(); lockBtnRect.setEmpty(); for (r in clipSlotRects) r.setEmpty(); return }
        val alphaFrac = ((kc - 0.78f) / 0.22f).coerceIn(0f, 1f)
        val prevStyle = p.style
        p.style = Paint.Style.FILL

        val dockBottom = h - dp(10f)
        val dockTop = dockBottom - dp(20f)
        var cursorRight = w - dp(84f) // Leave room for AWAKE on far right

        // 1. Shizuku Screenshot & Lock Chips
        val shotW = dp(52f)
        shotBtnRect.set(cursorRight - shotW, dockTop, cursorRight, dockBottom)
        p.color = Color.argb((38f * alphaFrac).toInt(), 56, 189, 248)
        c.drawRoundRect(shotBtnRect, dp(10f), dp(10f), p)
        p.textSize = dp(8.5f)
        p.color = Color.argb((235f * alphaFrac).toInt(), 186, 230, 253)
        c.drawText("SHOT", shotBtnRect.centerX() - p.measureText("SHOT") * 0.5f, dockTop + dp(13f), p)
        cursorRight = shotBtnRect.left - dp(6f)

        val lockW = dp(50f)
        lockBtnRect.set(cursorRight - lockW, dockTop, cursorRight, dockBottom)
        p.color = Color.argb((38f * alphaFrac).toInt(), 192, 132, 252)
        c.drawRoundRect(lockBtnRect, dp(10f), dp(10f), p)
        p.color = Color.argb((235f * alphaFrac).toInt(), 233, 213, 255)
        c.drawText("LOCK", lockBtnRect.centerX() - p.measureText("LOCK") * 0.5f, dockTop + dp(13f), p)
        cursorRight = lockBtnRect.left - dp(6f)

        // 2. Live Battery Temperature Pill (if available)
        if (batteryTempC > 5f) {
            val tempTxt = String.format("%.1f°C", batteryTempC)
            val tempW = dp(40f)
            p.color = Color.argb((34f * alphaFrac).toInt(), 52, 211, 153)
            c.drawRoundRect(cursorRight - tempW, dockTop, cursorRight, dockBottom, dp(10f), dp(10f), p)
            p.color = Color.argb((235f * alphaFrac).toInt(), 167, 243, 208)
            c.drawText(tempTxt, cursorRight - tempW + dp(5.5f), dockTop + dp(13f), p)
            cursorRight -= (tempW + dp(6f))
        }

        // 3. 3-Slot Clipboard Stash Chip (shows latest copied snippet on left side of dock)
        for (r in clipSlotRects) r.setEmpty()
        clipClearRect.setEmpty()
        if (clipStash.isNotEmpty() && cursorRight > dp(74f)) {
            val latest = clipStash[0]
            val maxChipW = (cursorRight - dp(16f)).coerceAtMost(dp(110f))
            if (maxChipW > dp(44f)) {
                clipSlotRects[0].set(dp(16f), dockTop, dp(16f) + maxChipW, dockBottom)
                p.color = Color.argb((42f * alphaFrac).toInt(), 255, 255, 255)
                c.drawRoundRect(clipSlotRects[0], dp(10f), dp(10f), p)
                p.color = Color.argb((235f * alphaFrac).toInt(), 248, 250, 252)
                val label = android.text.TextUtils.ellipsize(
                    "CLIP: $latest", tmpTextPaint.apply { set(p) }, maxChipW - dp(10f), android.text.TextUtils.TruncateAt.END
                ).toString()
                c.drawText(label, dp(21f), dockTop + dp(13f), p)
            }
        }

        p.style = prevStyle
    }

    override fun onDraw(c: Canvas) {
        updateAdaptiveArtLuminance()
        // Nanosecond frame delta + 4x sub-stepped asymmetric liquid spring solver
        var wave2DrawnThisFrame = false
        val nowNano = System.nanoTime()
        if (lastFrameNano == 0L) {
            kW = k
            kH = k
        }
        val rawDtSec = if (lastFrameNano == 0L) 0.008f else ((nowNano - lastFrameNano) / 1_000_000_000f)
        lastFrameNano = nowNano
        val frameDt = if (rawDtSec > 0.05f) 0.008f else rawDtSec.coerceIn(0.001f, 0.033f)
        val wobblyActive = stepWobblySpring(frameDt)
        updateGameTelemetry(frameDt)

        val targetK = if (expanded) 1f else 0f
        val subSteps = 6
        val subDt = frameDt / subSteps

        val useCubic = cfg.animCurveTemplate != "ios_spring"
        if (useCubic && cubicLastTarget != targetK) {
            cubicLastTarget = targetK
            cubicStartK = k
            cubicStartKW = kW
            cubicStartKH = kH
            cubicProgress = 0f
        }
        val activeAnim = if (useCubic) {
            cubicProgress < 0.999f || abs(targetK - k) > 0.001f || abs(targetK - kW) > 0.001f || abs(targetK - kH) > 0.001f
        } else {
            abs(targetK - k) > 0.0005f ||
                abs(targetK - kW) > 0.0005f ||
                abs(targetK - kH) > 0.0005f ||
                abs(springVelK) > 0.0005f ||
                abs(velKW) > 0.0005f ||
                abs(velKH) > 0.0005f
        }

        if (activeAnim && useCubic) {
            val baseSnap = (if (expanded) cfg.animExpandSnap else cfg.animAppearSnap).coerceIn(160, 700).toFloat()
            val durSec = (480f / baseSnap).coerceIn(0.18f, 0.55f)
            cubicProgress = min(1f, cubicProgress + frameDt / durSec)
            val interp = getCubicInterpolator()
            val e = interp.getInterpolation(cubicProgress).coerceIn(0f, 1.02f)
            val eLead = interp.getInterpolation(min(1f, cubicProgress * 1.12f)).coerceIn(0f, 1.02f)
            if (expanded) {
                k = lerp(cubicStartK, targetK, e).coerceIn(0f, 1.02f)
                kW = lerp(cubicStartKW, targetK, eLead).coerceIn(0f, 1.02f)
                kH = lerp(cubicStartKH, targetK, e).coerceIn(0f, 1.02f)
            } else {
                k = lerp(cubicStartK, targetK, e).coerceIn(0f, 1.02f)
                kW = lerp(cubicStartKW, targetK, e).coerceIn(0f, 1.02f)
                kH = lerp(cubicStartKH, targetK, eLead).coerceIn(0f, 1.02f)
            }
            springVelK = 0f; velKW = 0f; velKH = 0f
            val nowBig = isExpandedLayoutBounds()
            if (nowBig != wasExpandedLayout) {
                wasExpandedLayout = nowBig
                if (!nowBig) {
                    smoothHE = hE(); velHE = 0f
                    jellyX = 0f; jellyY = 0f; wobblyX = 0f; wobblyY = 0f; wobblyVelX = 0f; wobblyVelY = 0f
                }
                post { requestLayout() }
            }
            postInvalidateOnAnimation()
        } else if (activeAnim) {
            val baseSnap = (if (expanded) cfg.animExpandSnap else cfg.animAppearSnap).coerceIn(160, 700).toFloat()
            val bounceFrac = ((if (expanded) cfg.animExpandBounce else cfg.animAppearBounce).coerceIn(0, 85)) / 100f
            val zeta = (1.02f - bounceFrac * 0.78f).coerceIn(0.24f, 1.05f)
            val stiffW = baseSnap * 0.96f
            val dampW  = 2f * zeta * kotlin.math.sqrt(stiffW)
            val stiffH = baseSnap * 0.88f
            val dampH  = 2f * zeta * kotlin.math.sqrt(stiffH)
            val stiffK = baseSnap * 0.92f
            val dampK  = 2f * zeta * kotlin.math.sqrt(stiffK)

            for (step in 0 until subSteps) {
                val aW = (targetK - kW) * stiffW - velKW * dampW
                velKW += aW * subDt
                kW = (kW + velKW * subDt).coerceIn(0f, 1.04f)

                val aH = (targetK - kH) * stiffH - velKH * dampH
                velKH += aH * subDt
                kH = (kH + velKH * subDt).coerceIn(0f, 1.04f)

                val aK = (targetK - k) * stiffK - springVelK * dampK
                springVelK += aK * subDt
                k = (k + springVelK * subDt).coerceIn(0f, 1.04f)

                if (!expanded) {
                    if (kW <= 0.002f) { kW = 0f; velKW = 0f }
                    if (kH <= 0.002f) { kH = 0f; velKH = 0f }
                    if (k  <= 0.002f) { k  = 0f; springVelK = 0f }
                }
            }

            if (abs(targetK - kW) < 0.002f && abs(velKW) < 0.006f &&
                abs(targetK - kH) < 0.002f && abs(velKH) < 0.006f &&
                abs(targetK - k)  < 0.002f && abs(springVelK) < 0.006f) {
                k = targetK
                kW = targetK
                kH = targetK
                springVelK = 0f
                velKW = 0f
                velKH = 0f
            }

            val nowBig = isExpandedLayoutBounds()
            if (nowBig != wasExpandedLayout) {
                wasExpandedLayout = nowBig
                if (!nowBig) {
                    smoothHE = hE()
                    velHE = 0f
                    jellyX = 0f
                    jellyY = 0f
                    wobblyX = 0f
                    wobblyY = 0f
                    wobblyVelX = 0f
                    wobblyVelY = 0f
                }
                post { requestLayout() }
            }
            postInvalidateOnAnimation()
        } else {
            cubicProgress = 1f
            cubicLastTarget = targetK
            k = targetK
            kW = targetK
            kH = targetK
            springVelK = 0f
            velKW = 0f
            velKH = 0f
            val nowBig = isExpandedLayoutBounds()
            if (nowBig != wasExpandedLayout) {
                wasExpandedLayout = nowBig
                if (!nowBig) {
                    smoothHE = hE()
                    velHE = 0f
                    jellyX = 0f
                    jellyY = 0f
                    wobblyX = 0f
                    wobblyY = 0f
                    wobblyVelX = 0f
                    wobblyVelY = 0f
                }
                post { requestLayout() }
            }
        }

        // Cushioned touch compression & jelly squash-and-stretch recovery
        val targetPress = if (touchHeld || scrubbingTrack) 1f else 0f
        val pressRate = (1f - kotlin.math.exp(-32f * frameDt)).coerceIn(0.10f, 0.65f)
        val jellyDecay = (1f - kotlin.math.exp(-22f * frameDt)).coerceIn(0.06f, 0.50f)
        if (abs(targetPress - press) > 0.001f || abs(jellyX) > 0.001f || abs(jellyY) > 0.001f) {
            press += (targetPress - press) * pressRate
            if (abs(targetPress - press) < 0.002f) press = targetPress
            jellyX += (0f - jellyX) * jellyDecay
            jellyY += (0f - jellyY) * jellyDecay
            postInvalidateOnAnimation()
        }

        
        // Smooth 120Hz height morphing across Media <-> Notification states
        val targetHE = hE()
        if (smoothHE <= 1f) {
            smoothHE = targetHE
        } else if (abs(targetHE - smoothHE) > 0.35f || abs(velHE) > 0.5f) {
            val aHE = (targetHE - smoothHE) * 280f - velHE * 23.5f
            velHE += aHE * frameDt
            smoothHE += velHE * frameDt
            if (abs(targetHE - smoothHE) < 0.5f && abs(velHE) < 1.5f) {
                smoothHE = targetHE
                velHE = 0f
                if (expanded) post { requestLayout() }
            }
            postInvalidateOnAnimation()
        } else {
            smoothHE = targetHE
            velHE = 0f
        }
        val sigNow = computeLayoutSig()
        if (sigNow != lastMeasuredLayoutSig) {
            lastMeasuredLayoutSig = sigNow
            post { requestLayout() }
        }

        // Notification arrival spring (smooth drop-in + scale settle)
        if (notifActive && !prevNotifActive) {
            notifSpring = 0.72f
            velNotifSpring = 3.2f
            dismissAnimY = 0f
            dismissVelY = 0f
                    triggerPoofBurst(width * 0.5f, height * 0.5f, Color.rgb(145, 228, 255))
        }
        prevNotifActive = notifActive
        if (abs(1f - notifSpring) > 0.001f || abs(velNotifSpring) > 0.002f) {
            val aNs = (1f - notifSpring) * 310f - velNotifSpring * 22f
            velNotifSpring += aNs * frameDt
            notifSpring = (notifSpring + velNotifSpring * frameDt).coerceIn(0.65f, 1.05f)
            if (abs(1f - notifSpring) < 0.002f && abs(velNotifSpring) < 0.005f) {
                notifSpring = 1f
                velNotifSpring = 0f
            }
            postInvalidateOnAnimation()
        }

        // Spring-accelerated swipe-up dismissal for notifications & live cards
        if (dismissVelY < -1f || dismissAnimY < -0.5f) {
            dismissVelY -= 2600f * frameDt
            dismissAnimY += dismissVelY * frameDt
            if (abs(dismissAnimY) > max(bodyH() * 0.72f, dp(34f))) {
                dismissAnimY = 0f
                dismissVelY = 0f
                    triggerPoofBurst(width * 0.5f, height * 0.5f, Color.rgb(145, 228, 255))
                if (notifActive) {
                    dismissNotification()
                } else {
                    pendingDismissCard?.let { LiveActivityHub.dismissCard(it) }
                    pendingDismissCard = null
                }
            }
            postInvalidateOnAnimation()
        }

        // Damped spring for horizontal carousel card swipes
        if (abs(carouselAnimX) > 0.25f || abs(carouselVelX) > 0.5f) {
            val aCar = (0f - carouselAnimX) * 290f - carouselVelX * 23f
            carouselVelX += aCar * frameDt
            carouselAnimX += carouselVelX * frameDt
            if (abs(carouselAnimX) < 0.35f && abs(carouselVelX) < 1.5f) {
                carouselAnimX = 0f
                carouselVelX = 0f
            }
            postInvalidateOnAnimation()
        }

        val sh = cfg.shape; val w = bodyW(); val h = bodyH()
        if (w <= 0f || h <= 0f) return
        val kc = k.coerceIn(0f, 1f)
        val dim = dimFactor()
        val (baseAcc, baseAcc2) = accents()
        val acc = when {
            callActive -> Color.rgb(61, 220, 151)
            navActive -> Color.rgb(77, 171, 247)
            torchActive -> Color.rgb(255, 212, 59)
            sysAlertActive -> sysColor
            else -> baseAcc
        }
        val acc2 = if (callActive || navActive || torchActive || sysAlertActive) acc else baseAcc2
        val baseO = off(); val o = baseO + (if (isStackedMediaTimer()) dp(40f) * kc else 0f); val wc = wC(); val hc = hC(); val gp = dp(cfg.gap)
        val rad = lerp(dp(sh.cr), dp(34f), min(kW, kH).coerceIn(0f, 1f)).coerceAtMost(min(w, h) / 2)
        val nowMs = SystemClock.elapsedRealtime()
        val rawDtMs = nowMs - lastFrameMs
        val dt = if (lastFrameMs == 0L || rawDtMs > 64L) 0.008f else (rawDtMs / 1000f).coerceIn(0.001f, 0.033f)
        lastFrameMs = nowMs
        val t = (nowMs % 3_600_000L) / 1000f


        // OLED burn-in micro-shift
        val burnShiftX = if (cfg.burnInShift && !cfg.dragMode) sin((System.currentTimeMillis() % 60_000L) / 60_000f * (2f * PI.toFloat())) * dp(1.5f) else 0f
        val burnShiftY = if (cfg.burnInShift && !cfg.dragMode) cos((System.currentTimeMillis() % 90_000L) / 90_000f * (2f * PI.toFloat())) * dp(1.2f) else 0f

        if (playing && cfg.spinArt && cfg.showAlbumArt && !notifActive && !sysAlertActive && !callActive && !navActive && !torchActive) {
            artAngle = (artAngle + dt * 36f) % 360f
        } else if (!cfg.spinArt) {
            artAngle = 0f
        }

        val liveExt = if (nowMs - extTime < 450L) ext else null
        val attack = if (liveExt != null) 0.72f else 0.55f
        val release = if (liveExt != null) 0.24f else 0.16f
        for (i in bars.indices) {
            val beatPulse = (0.5f + 0.5f * sin(t * 7.8f + i * 1.15f)).pow(2.2f)
            val sim = if ((playing || demo) && !deviceLocked) {
                (0.22f + 0.74f * beatPulse * cfg.vizGain.coerceAtLeast(0.6f)).coerceIn(0.16f, 1f)
            } else 0.04f
            val target = if (liveExt != null && i < liveExt.size) liveExt[i] else sim
            bars[i] += (target - bars[i]) * (if (target > bars[i]) attack else release)
            if (!playing && !demo && bars[i] < 0.045f) bars[i] = 0.04f
        }
        val rawBass = max(bars[0], (bars[0] + bars[1]) * 0.55f)
        bass += (rawBass - bass) * (if (rawBass > bass) 0.65f else 0.22f)

        val sc = (1f - .022f * press)
        val liquidStretch = ((velKW - velKH) * 0.011f).coerceIn(-0.05f, 0.05f)
        val scX = sc * (1f + jellyX - jellyY * 0.35f + liquidStretch)
        val scY = sc * (1f + jellyY - jellyX * 0.35f - liquidStretch * 0.65f)
        c.save()
        if (touchHeld || wobblyActive) {
            val wMult = (cfg.wobbleStrengthPct.coerceIn(0, 220) / 100f)
            val pressSquashX = if (touchHeld) 0.016f * wMult else 0f
            val pressSquashY = if (touchHeld) -0.022f * wMult else 0f
            val sx = (1f + wobblyX + pressSquashX).coerceIn(0.86f, 1.16f)
            val sy = (1f + wobblyY + pressSquashY).coerceIn(0.84f, 1.18f)
            c.scale(sx, sy, bodyLeft() + w * 0.5f, h * 0.5f)
            if (wobblyActive) postInvalidateOnAnimation()
        }
        touchBurnX = burnShiftX; touchBurnY = burnShiftY
        c.translate(burnShiftX, burnShiftY)
        val nSc = if (notifActive) notifSpring else 1f
        c.scale(scX * nSc, scY * nSc, width / 2f, 0f)
        if (dismissAnimY != 0f) c.translate(0f, dismissAnimY)
        c.translate(bodyLeft(), 0f)

        // body background
        body(clip, 0f, 0f, w, h, rad)
        p.style = Paint.Style.FILL
        when (cfg.bg) {
            "transparent" -> {
                p.color = Color.argb(46, 12, 14, 20)
                c.drawPath(clip, p)
                p.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(38, 255, 255, 255), Color.argb(8, 255, 255, 255), Shader.TileMode.CLAMP)
                c.drawPath(clip, p)
                p.shader = null
            }
            "tint" -> {
                p.color = Color.rgb((Color.red(acc) * .22f * dim).toInt(), (Color.green(acc) * .22f * dim).toInt(), (Color.blue(acc) * .22f * dim).toInt())
                c.drawPath(clip, p)
            }
            "glass", "frosted" -> {
                // Liquid Glass: frosted body, caustic colour blobs, chromatic rim, rotating specular, morph shine
                val glint = ((abs(velKW) + abs(velKH)) * 0.20f).coerceIn(0f, 1f)
                LiquidGlass.drawBody(c, p, clip, w, h, d, acc, acc2, t, dim, cfg.glassOpacity, glint, press)
            }
            "gradient" -> {
                val ga = acc
                val gb = acc2
                p.shader = LinearGradient(
                    0f, 0f, w, h,
                    Color.rgb((Color.red(ga) * .34f * dim).toInt(), (Color.green(ga) * .34f * dim).toInt(), (Color.blue(ga) * .34f * dim).toInt()),
                    Color.rgb((Color.red(gb) * .16f * dim).toInt(), (Color.green(gb) * .16f * dim).toInt(), (Color.blue(gb) * .16f * dim).toInt()),
                    Shader.TileMode.CLAMP
                )
                c.drawPath(clip, p)
                p.shader = null
            }
            "neon" -> {
                p.color = Color.rgb(6, 6, 10)
                c.drawPath(clip, p)
                p.shader = LinearGradient(
                    0f, 0f, w, h,
                    Color.argb((58 * dim).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc)),
                    Color.argb((36 * dim).toInt(), Color.red(acc2), Color.green(acc2), Color.blue(acc2)),
                    Shader.TileMode.CLAMP
                )
                c.drawPath(clip, p)
                p.shader = null
            }
            "art", "poster", "album" -> {
                drawAnimatedPosterCover(c, w, h, rad, acc, acc2, kc)
            }
            else -> {
                p.color = if (cfg.bg == "glass" || cfg.bg == "frosted") Color.TRANSPARENT else Color.BLACK
                c.drawPath(clip, p)
            }
        }
        if (cfg.bg != "glass" && cfg.bg != "frosted") {
            if (cfg.bg != "glass" && cfg.bg != "frosted") drawReactiveIslandGlow(c, w, h, rad, acc, acc2, kc)
        }

        drawMetaballTwinBridge(c, w, h, kc, acc, dim)

        // Diagonal Left (top-left) to South-Right (bottom-right) moving gradient color wash
        if (cfg.movingGradient && cfg.bg != "glass" && cfg.bg != "frosted") {
            val baseAlpha = when (cfg.bg) {
                "black" -> 104
                "transparent" -> 88
                "glass" -> 94
                "neon" -> 122
                else -> 110
            }
            val bodyAlpha = (baseAlpha * dim).toInt().coerceIn(0, 255)
            val hsvMid = FloatArray(3)
            Color.colorToHSV(acc, hsvMid)
            hsvMid[0] = (hsvMid[0] + 24f) % 360f
            hsvMid[1] = max(hsvMid[1], 0.55f)
            hsvMid[2] = max(hsvMid[2], 0.85f)
            val accMid = Color.HSVToColor(hsvMid)

            val g1 = Color.argb(bodyAlpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            val g2 = Color.argb((bodyAlpha * 0.88f).toInt(), Color.red(accMid), Color.green(accMid), Color.blue(accMid))
            val g3 = Color.argb(bodyAlpha, Color.red(acc2), Color.green(acc2), Color.blue(acc2))

            val diagLen = hypot(w, h).coerceAtLeast(1f)
            val ux = w / diagLen
            val uy = h / diagLen
            val slide = (t * dp(46f)) % (diagLen * 2f)
            val lg = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(g1, g2, g3, g2, g1),
                floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                Shader.TileMode.REPEAT
            )
            gradMatrix.setTranslate(ux * slide, uy * slide)
            lg.setLocalMatrix(gradMatrix)
            p.shader = lg
            c.drawPath(clip, p)
            p.shader = null
        }

        // dual-tone ambient border glow ring + orbiting border-beam comet
        val glowBoost = if (cfg.bg == "neon" || cfg.movingGradient) 1.45f else 1f
        val glowAlpha = ((48 + bass * 207) * cfg.glow * glowBoost * dim).toInt().coerceIn(0, 255)
        if (cfg.dragMode || glowAlpha > 2) {
            body(edge, dp(.85f), dp(.85f), w - dp(.85f), h - dp(.85f), rad)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(if (cfg.dragMode) 2.4f else if (cfg.bg == "neon" || cfg.movingGradient) 2.0f else 1.5f)
            if (cfg.dragMode) {
                p.color = Color.rgb(77, 171, 247)
                c.drawPath(edge, p)
            } else {
                val c1 = Color.argb(glowAlpha, Color.red(acc), Color.green(acc), Color.blue(acc))
                val c2 = Color.argb(glowAlpha, Color.red(acc2), Color.green(acc2), Color.blue(acc2))
                if (cfg.movingGradient && cfg.bg != "glass" && cfg.bg != "frosted") {
                    val diagLen = hypot(w, h).coerceAtLeast(1f)
                    val ux = w / diagLen
                    val uy = h / diagLen
                    val slide = (t * dp(46f)) % (diagLen * 2f)
                    val lgSig = (w.toBits().toLong() shl 32) xor h.toBits().toLong() xor (c1.toLong() * 31L + c2.toLong())
                    val lg = cachedBorderLg?.takeIf { cachedBorderLgSig == lgSig } ?: LinearGradient(0f, 0f, w, h, intArrayOf(c1, c2, c1), null, Shader.TileMode.REPEAT).also {
                        cachedBorderLg = it; cachedBorderLgSig = lgSig
                    }
                    gradMatrix.setTranslate(ux * slide, uy * slide)
                    lg.setLocalMatrix(gradMatrix)
                    p.shader = lg
                    c.drawPath(edge, p)
                    p.shader = null
                } else if (cfg.bg == "neon" || cfg.bg == "glass") {
                    val sgSig = (w.toBits().toLong() shl 32) xor h.toBits().toLong() xor (c1.toLong() * 31L + c2.toLong())
                    val sg = cachedBorderSg?.takeIf { cachedBorderSgSig == sgSig } ?: SweepGradient(w / 2f, h / 2f, intArrayOf(c1, c2, c1), null).also {
                        cachedBorderSg = it; cachedBorderSgSig = sgSig
                    }
                    p.shader = sg
                    c.drawPath(edge, p)
                    p.shader = null
                } else {
                    p.color = c1
                    c.drawPath(edge, p)
                }
            }
        } else if (cfg.bg == "glass" || cfg.bg == "transparent") {
            body(edge, dp(.75f), dp(.75f), w - dp(.75f), h - dp(.75f), rad)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.1f)
            p.color = Color.argb(90, 255, 255, 255)
            c.drawPath(edge, p)
        }

        // Orbiting Border Beam Comet Trail
        if (cfg.borderBeam && !cfg.dragMode) {
            body(edge, dp(1f), dp(1f), w - dp(1f), h - dp(1f), rad)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.4f)
            val beamTail = Color.argb(0, Color.red(acc), Color.green(acc), Color.blue(acc))
            val beamMid = Color.argb((210 * dim).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
            val beamHead = Color.argb((255 * dim).toInt(), 255, 255, 255)
            val beamSig = (w.toBits().toLong() shl 32) xor h.toBits().toLong() xor (beamMid.toLong() * 31L + beamHead.toLong())
            val sg = cachedBeamSg?.takeIf { cachedBeamSgSig == beamSig } ?: SweepGradient(
                w / 2f, h / 2f,
                intArrayOf(beamTail, beamTail, beamMid, beamHead, beamTail),
                floatArrayOf(0f, 0.72f, 0.90f, 0.98f, 1f)
            ).also { cachedBeamSg = it; cachedBeamSgSig = beamSig }
            gradMatrix.setRotate((t * 145f) % 360f, w / 2f, h / 2f)
            sg.setLocalMatrix(gradMatrix)
            p.shader = sg
            c.drawPath(edge, p)
            p.shader = null
        }

        p.style = Paint.Style.FILL
        c.save(); c.clipPath(clip)

        // Lock-Screen Stealth Monochrome Outline Mode
        if (deviceLocked && cfg.lockDimMode && !callActive && !notifActive) {
            body(edge, dp(1f), dp(1f), w - dp(1f), h - dp(1f), rad)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1.2f)
            p.color = Color.argb(95, 255, 255, 255)
            c.drawPath(edge, p)
            p.style = Paint.Style.FILL
            if (playing || demo) {
                drawViz(c, w / 2f, h / 2f, dp(12f), t, Color.argb(140, 255, 255, 255), 140)
            }
            c.restore(); c.restore()
            if (playing || demo) postInvalidateOnAnimation()
            return
        }

        // Smart OTP One-Tap Copy Pill
        if (otpCode.isNotEmpty() && !callActive) {
            applyTextShadow(true)
            val badgeTxt = "COPY"
            p.typeface = boldTypeface; p.textSize = dp(10.5f)
            val badgeW = p.measureText(badgeTxt) + dp(14f)
            val bx = w - dp(12f) - badgeW
            val by = (h - dp(20f)) / 2f
            p.style = Paint.Style.FILL
            p.color = Color.argb(68, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawRoundRect(bx, by, bx + badgeW, by + dp(20f), dp(10f), dp(10f), p)
            p.color = acc
            p.textAlign = Paint.Align.CENTER
            drawShadowedText(c, badgeTxt, bx + badgeW / 2f, h / 2f + dp(3.8f), p)
            p.textAlign = Paint.Align.LEFT

            p.typeface = boldTypeface; p.textSize = dp(13f); p.color = Color.WHITE
            val maxCodeW = max(0f, bx - dp(18f))
            drawShadowedText(c, fitText("OTP $otpCode", maxCodeW), dp(14f), h / 2f + dp(4.5f), p)
            applyTextShadow(false)
            c.restore(); c.restore()
            if (particles.isNotEmpty() || boomFlash > 0.01f) postInvalidateOnAnimation()
            return
        }

        // Clipboard Pocket Pill
        if (clipPocketOpen && clipPocketPreview.isNotEmpty()) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(10f); p.color = acc
            drawShadowedText(c, "CLIP", dp(14f), h / 2f + dp(3.8f), p)
            val cw = p.measureText("CLIP") + dp(8f)
            p.typeface = baseTypeface; p.textSize = dp(11.5f); p.color = Color.WHITE
            drawShadowedText(c, fitText(clipPocketPreview, max(0f, w - dp(28f) - cw)), dp(14f) + cw, h / 2f + dp(4f), p)
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // Charge-Up Rainbow Core (compressing energy ring & flash box before Pixelated Boom)
        if (cfg.notifParticles == "pixel_boom" && boomChargePhase > 0.001f) {
            val progress = 1f - boomChargePhase // 0 -> 1 as charge completes
            val inset = dp(10f) * (1f - progress)
            val chargeHue = ((t * 540f) % 360f)
            val chargeCol = Color.HSVToColor(floatArrayOf(chargeHue, 0.95f, 1f))
            body(edge, inset, inset * 0.5f, w - inset, h - inset * 0.5f, max(dp(4f), rad * (1f - progress * 0.45f)))
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2f + progress * 3.5f)
            p.color = Color.argb((120 + progress * 135).toInt(), Color.red(chargeCol), Color.green(chargeCol), Color.blue(chargeCol))
            c.drawPath(edge, p)
            p.style = Paint.Style.FILL
            p.color = Color.argb((progress * 90f).toInt(), 255, 255, 255)
            c.drawPath(edge, p)
        }

        // Quick App Dock (4 one-tap app slots on double-tap)
        if (quickDockOpen && cfg.quickDockEnabled) {
            applyTextShadow(true)
            val rawLbls = cfg.dockLabelsRaw.split("|")
            val labels = List(4) { i -> rawLbls.getOrNull(i)?.takeIf { it.isNotBlank() }?.take(6)?.uppercase() ?: listOf("CAM", "MUSIC", "WEB", "GEAR")[i] }
            val slotW = (w - dp(24f)) / 4f
            for (idx in 0 until 4) {
                val sx = dp(12f) + idx * slotW
                val pillL = sx + dp(3f)
                val pillR = sx + slotW - dp(3f)
                val pillT = (h - dp(22f)) / 2f
                p.style = Paint.Style.FILL
                p.color = Color.argb(46, 255, 255, 255)
                c.drawRoundRect(pillL, pillT, pillR, pillT + dp(22f), dp(11f), dp(11f), p)
                p.typeface = boldTypeface; p.textSize = dp(10f); p.color = if (idx == 0) acc else Color.WHITE
                p.textAlign = Paint.Align.CENTER
                drawShadowedText(c, labels[idx], (pillL + pillR) / 2f, h / 2f + dp(3.6f), p)
            }
            p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // Swipe Volume HUD Pill
        if (volumeHudLevel >= 0) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(10.5f); p.color = acc
            drawShadowedText(c, "VOL", dp(14f), h / 2f + dp(3.8f), p)
            val barL = dp(44f)
            val barR = w - dp(44f)
            val barY = h / 2f
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(4f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(65, 255, 255, 255)
            c.drawLine(barL, barY, barR, barY, p)
            p.color = acc
            c.drawLine(barL, barY, barL + (barR - barL) * (volumeHudLevel / 100f), barY, p)
            p.style = Paint.Style.FILL
            p.typeface = boldTypeface; p.textSize = dp(10.5f); p.color = Color.WHITE
            p.textAlign = Paint.Align.RIGHT
            drawShadowedText(c, "$volumeHudLevel%", w - dp(12f), h / 2f + dp(3.8f), p)
            p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // Pomodoro Focus Countdown Pill
        if (pomodoroEndMs > System.currentTimeMillis() && !playing && !demo && !notifActive && !callActive && kc < 0.35f) {
            val rem = max(0L, pomodoroEndMs - System.currentTimeMillis())
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(10.5f); p.color = acc
            drawShadowedText(c, "FOCUS", dp(14f), h / 2f + dp(3.8f), p)
            p.typeface = boldTypeface; p.textSize = dp(12f); p.color = Color.WHITE
            p.textAlign = Paint.Align.RIGHT
            drawShadowedText(c, fmt(rem), w - dp(14f), h / 2f + dp(4f), p)
            p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
            c.restore(); c.restore()
            postInvalidateOnAnimation()
            return
        }

        // Screen Recording & Cast Live Pill (compact idle indicator)
        if ((screenRecActive || castActive) && cfg.screenRecCast && !playing && !demo && !notifActive && !callActive && !otpCode.isNotEmpty() && kc < 0.35f) {
            applyTextShadow(true)
            if (screenRecActive) {
                val pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * 5.2f))
                p.style = Paint.Style.FILL
                p.color = Color.argb((pulse * 255).toInt(), 255, 69, 96)
                c.drawCircle(dp(16f), h / 2f, dp(4.5f), p)

                val elapsed = max(0L, (System.currentTimeMillis() - screenRecStartMs) / 1000L)
                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.rgb(255, 95, 118)
                drawShadowedText(c, "REC", dp(26f), h / 2f + dp(4f), p)

                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.WHITE
                p.textAlign = Paint.Align.RIGHT
                drawShadowedText(c, fmt(elapsed * 1000L), w - dp(14f), h / 2f + dp(4f), p)
                p.textAlign = Paint.Align.LEFT
            } else {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = acc
                c.drawRoundRect(dp(12f), h / 2f - dp(5f), dp(24f), h / 2f + dp(5f), dp(2f), dp(2f), p)
                p.style = Paint.Style.FILL
                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.WHITE
                val lbl = if (castTargetName.isNotEmpty()) "CAST - $castTargetName" else "CASTING"
                drawShadowedText(c, fitText(lbl, max(0f, w - dp(42f))), dp(30f), h / 2f + dp(4f), p)
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            postInvalidateOnAnimation()
            return
        }

        // Live Delivery / Ride / Score Pill (when idle in compact mode)
        if (liveActivityTitle.isNotEmpty() && !playing && !demo && !notifActive && !callActive && kc < 0.35f) {
            applyTextShadow(true)
            var rightReserve = dp(14f)
            if (liveActivityBadge.isNotEmpty()) {
                p.typeface = boldTypeface; p.textSize = dp(10.5f)
                val bw = p.measureText(liveActivityBadge) + dp(12f)
                val bx = w - dp(12f) - bw
                val by = (h - dp(18f)) / 2f
                p.style = Paint.Style.FILL
                p.color = Color.argb(60, Color.red(acc), Color.green(acc), Color.blue(acc))
                c.drawRoundRect(bx, by, bx + bw, by + dp(18f), dp(9f), dp(9f), p)
                p.color = acc; p.textAlign = Paint.Align.CENTER
                drawShadowedText(c, liveActivityBadge, bx + bw / 2f, h / 2f + dp(3.6f), p)
                p.textAlign = Paint.Align.LEFT
                rightReserve = bw + dp(18f)
            }
            p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.WHITE
            val txt = if (liveActivitySub.isNotEmpty()) "$liveActivityTitle - $liveActivitySub" else liveActivityTitle
            drawShadowedText(c, fitText(txt, max(0f, w - dp(14f) - rightReserve)), dp(14f), h / 2f + dp(4f), p)
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // Drag-to-Position alignment badge
        if (cfg.dragMode) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.WHITE
            p.textAlign = Paint.Align.CENTER
            drawShadowedText(c, "DRAG - PINCH (${(cfg.scale * 100).roundToInt()}%)", w / 2f, h / 2f + dp(4f), p)
            p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // ---- FLASHLIGHT BEAM PILL & EXPANDED SLIDER CARD (WITH STACKED TIMER CARD) ------------
        if (torchActive && cfg.flashlightPill && !notifActive && !callActive) {
            val pctInt = (torchFrac.coerceIn(0f, 1f) * 100f).roundToInt()
            if (kc < 0.25f) {
                val s = dp(20f)
                val ax = dp(12f)
                val ay = (hc - s) / 2f
                p.color = Color.argb(64, 255, 212, 59)
                c.drawCircle(ax + s / 2f, ay + s / 2f, s / 2f, p)
                p.color = Color.rgb(255, 212, 59)
                c.drawCircle(ax + s / 2f, ay + s / 2f, s * 0.25f, p)

                applyTextShadow(true)
                p.typeface = boldTypeface
                p.textSize = dp(13f)
                p.color = Color.WHITE
                drawShadowedText(c, "Flashlight", ax + s + dp(8f), hc * 0.64f, p)

                val badge = if (torchMaxLevel > 1) "$pctInt%" else "On"
                p.textAlign = Paint.Align.RIGHT
                p.color = Color.rgb(255, 212, 59)
                drawShadowedText(c, badge, w - dp(14f), hc * 0.64f, p)
                p.textAlign = Paint.Align.LEFT
                applyTextShadow(false)
            } else {
                val contentA = ((kc - 0.15f) / 0.85f).coerceIn(0f, 1f)
                val alphaInt = (255f * contentA).toInt().coerceIn(0, 255)
                val stacked = isStackedTimerTorch()
                val stackOffset = if (stacked) dp(80f) else 0f

                if (stacked) {
                    val cardL = dp(10f)
                    val cardR = w - dp(10f)
                    val cardT = o + dp(8f)
                    val cardB = o + dp(74f)
                    p.style = Paint.Style.FILL
                    p.color = Color.argb((44f * contentA).toInt(), 255, 255, 255)
                    c.drawRoundRect(cardL, cardT, cardR, cardB, dp(22f), dp(22f), p)

                    val ringCx = dp(34f)
                    val ringCy = (cardT + cardB) * 0.5f
                    val ringR = dp(15f)
                    val prog = when {
                        timerMode != 0 -> getTimerProgress()
                        localStopwatchRunning || localStopwatchAccumMs > 0L -> ((localStopwatchMs() % 60_000L).toFloat() / 60_000f).coerceIn(0f, 1f)
                        else -> 0.72f
                    }
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dp(2.8f)
                    p.color = Color.argb((55f * contentA).toInt(), 255, 255, 255)
                    c.drawCircle(ringCx, ringCy, ringR, p)
                    p.color = Color.argb(alphaInt, 251, 146, 60)
                    c.drawArc(ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR, -90f, 360f * prog, false, p)
                    p.style = Paint.Style.FILL

                    val timeStr = when {
                        timerMode != 0 -> formatTimerText()
                        hasActiveTimer -> timerDisplay()
                        else -> fmt(localStopwatchMs())
                    }
                    val subTag = when {
                        timerMode == 1 -> "Timer"
                        timerMode == 2 -> "Stopwatch"
                        hasActiveTimer -> timerLabel
                        else -> "Focus Stopwatch"
                    }
                    applyTextShadow(true)
                    p.typeface = boldTypeface
                    p.textSize = dp(20f)
                    p.color = Color.argb(alphaInt, 251, 146, 60)
                    drawShadowedText(c, timeStr, dp(58f), ringCy + dp(3f), p)

                    p.typeface = baseTypeface
                    p.textSize = dp(10.5f)
                    p.color = Color.argb((210f * contentA).toInt(), 255, 255, 255)
                    drawShadowedText(c, subTag, dp(58f), ringCy + dp(17f), p)
                    applyTextShadow(false)

                    val bR = dp(15f)
                    val pauseCx = w - dp(72f)
                    val closeCx = w - dp(34f)
                    val isRunningNow = when {
                        timerMode != 0 -> timerRunning
                        hasActiveTimer -> true
                        else -> localStopwatchRunning
                    }
                    p.color = Color.argb((68f * contentA).toInt(), 251, 146, 60)
                    c.drawCircle(pauseCx, ringCy, bR, p)
                    p.color = Color.argb(alphaInt, 251, 146, 60)
                    if (isRunningNow) {
                        c.drawRoundRect(pauseCx - dp(4.5f), ringCy - dp(5.5f), pauseCx - dp(1.5f), ringCy + dp(5.5f), dp(1.2f), dp(1.2f), p)
                        c.drawRoundRect(pauseCx + dp(1.5f), ringCy - dp(5.5f), pauseCx + dp(4.5f), ringCy + dp(5.5f), dp(1.2f), dp(1.2f), p)
                    } else {
                        tri(c, pauseCx + dp(1.2f), ringCy, dp(6f), 1)
                    }

                    p.color = Color.argb((46f * contentA).toInt(), 255, 255, 255)
                    c.drawCircle(closeCx, ringCy, bR, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dp(1.8f)
                    p.color = Color.argb(alphaInt, 255, 255, 255)
                    c.drawLine(closeCx - dp(4.5f), ringCy - dp(4.5f), closeCx + dp(4.5f), ringCy + dp(4.5f), p)
                    c.drawLine(closeCx + dp(4.5f), ringCy - dp(4.5f), closeCx - dp(4.5f), ringCy + dp(4.5f), p)
                    p.style = Paint.Style.FILL

                    p.color = Color.argb((34f * contentA).toInt(), 255, 255, 255)
                    c.drawRoundRect(cardL, o + stackOffset, cardR, h - dp(8f), dp(22f), dp(22f), p)
                }

                if (!stacked) {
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
                p.shader = null

                p.color = Color.argb((68f * contentA).toInt(), 255, 212, 59)
                c.drawCircle(emitterCx, emitterCy, emitterR, p)
                p.color = Color.argb(alphaInt, 255, 218, 85)
                c.drawCircle(emitterCx, emitterCy, emitterR * 0.44f, p)

                val tx = dp(58f)
                applyTextShadow(true)
                p.typeface = boldTypeface
                p.textSize = dp(14.5f)
                p.color = Color.argb(alphaInt, 255, 255, 255)
                drawShadowedText(c, "Flashlight", tx, o + stackOffset + dp(27f), p)

                p.typeface = baseTypeface
                p.textSize = dp(12f)
                p.color = Color.argb(alphaInt, 255, 212, 59)
                val subLabel = if (torchMaxLevel > 1) {
                    "Intensity $pctInt%  •  Level $torchLevel/$torchMaxLevel"
                } else {
                    "Hardware: On/Off only  •  Slide left to turn off"
                }
                drawShadowedText(c, subLabel, tx, o + stackOffset + dp(44f), p)
                applyTextShadow(false)

                val btnR = dp(16f)
                val btnCx = w - dp(30f)
                val btnCy = o + stackOffset + dp(30f)
                p.color = Color.argb((54f * contentA).toInt(), 255, 212, 59)
                c.drawCircle(btnCx, btnCy, btnR, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1.8f)
                p.color = Color.argb(alphaInt, 255, 224, 115)
                c.drawArc(
                    btnCx - dp(6.5f), btnCy - dp(6.5f), btnCx + dp(6.5f), btnCy + dp(6.5f),
                    -55f, 290f, false, p
                )
                c.drawLine(btnCx, btnCy - dp(8.5f), btnCx, btnCy - dp(1.5f), p)
                p.style = Paint.Style.FILL

                val trackL = dp(16f)
                val trackR = w - dp(16f)
                val trackT = o + stackOffset + dp(60f)
                val trackB = h - dp(14f)
                val trackRad = dp(18f)
                val midY = (trackT + trackB) * 0.5f

                // Dark glass capsule housing the flashlight + expanding cone beam
                p.color = Color.argb((190f * contentA).toInt(), 14, 17, 24)
                c.drawRoundRect(trackL, trackT, trackR, trackB, trackRad, trackRad, p)

                c.save()
                val beamClip = android.graphics.Path().apply {
                    addRoundRect(trackL, trackT, trackR, trackB, trackRad, trackRad, android.graphics.Path.Direction.CW)
                }
                c.clipPath(beamClip)

                // Flashlight silhouette on the left
                val bodyL = trackL + dp(14f)
                val bodyW = dp(24f)
                val bodyH = dp(12f)
                p.color = Color.argb(alphaInt, 240, 244, 250)
                c.drawRoundRect(bodyL, midY - bodyH * 0.5f, bodyL + bodyW, midY + bodyH * 0.5f, dp(3f), dp(3f), p)
                val headL = bodyL + bodyW - dp(2f)
                val headPath = android.graphics.Path().apply {
                    moveTo(headL, midY - bodyH * 0.5f)
                    lineTo(headL + dp(9f), midY - bodyH * 0.85f)
                    lineTo(headL + dp(9f), midY + bodyH * 0.85f)
                    lineTo(headL, midY + bodyH * 0.5f)
                    close()
                }
                c.drawPath(headPath, p)

                // Expanding light cone + curved wavefront arc matching drag intensity
                val coneStartX = headL + dp(10f)
                val maxConeW = (trackR - coneStartX - dp(10f)).coerceAtLeast(dp(24f))
                val coneLen = maxConeW * torchFrac.coerceIn(0.08f, 1f)
                val coneEndX = coneStartX + coneLen
                val spreadY = dp(9f) + (trackB - trackT) * 0.34f * torchFrac.coerceIn(0.1f, 1f)
                val conePath = android.graphics.Path().apply {
                    moveTo(coneStartX, midY - dp(8f))
                    lineTo(coneEndX, midY - spreadY)
                    lineTo(coneEndX, midY + spreadY)
                    lineTo(coneStartX, midY + dp(8f))
                    close()
                }
                p.shader = LinearGradient(
                    coneStartX, midY, coneEndX, midY,
                    intArrayOf(
                        Color.argb((235f * contentA).toInt(), 255, 248, 220),
                        Color.argb((145f * contentA).toInt(), 255, 226, 140),
                        Color.argb(0, 255, 212, 59)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                c.drawPath(conePath, p)
                p.shader = null

                // Crisp curved wavefront arc at beam tip
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2.2f)
                p.strokeCap = Paint.Cap.ROUND
                p.color = Color.argb((210f * contentA).toInt(), 255, 250, 230)
                c.drawArc(
                    coneEndX - dp(12f), midY - spreadY * 0.82f,
                    coneEndX + dp(4f), midY + spreadY * 0.82f,
                    -58f, 116f, false, p
                )
                p.style = Paint.Style.FILL
                c.restore()

                // Subtle rim around capsule
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(1f)
                p.color = Color.argb((52f * contentA).toInt(), 255, 255, 255)
                c.drawRoundRect(trackL, trackT, trackR, trackB, trackRad, trackRad, p)
                p.style = Paint.Style.FILL
            }
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam || timerRunning || hasActiveTimer || localStopwatchRunning) postInvalidateOnAnimation()
            return
        }

        // ---- ACTIVE / INCOMING CALL PILL ----------------------------------------------------
        if (callActive) {
            val s = lerp(dp(22f), dp(46f), kc)
            val ax = dp(14f)
            val ay = lerp((hc - s) / 2f, o + dp(18f), kc)
            c.save()
            edge.reset(); edge.addCircle(ax + s / 2f, ay + s / 2f, s / 2f, Path.Direction.CW); c.clipPath(edge)
            artLayer(c, callIcon, ax, ay, s, acc, 255)
            c.restore()

            val tx = ax + s + dp(10f)
            val maxW = max(0f, w - tx - dp(16f))
            applyTextShadow(true)
            val elapsedSec = max(0L, (System.currentTimeMillis() - callStartWallMs) / 1000L)
            val timerTag = if (callStartWallMs > 0L) fmt(elapsedSec * 1000L) else "CALL"
            p.typeface = boldTypeface; p.textSize = dp(11f); p.color = acc
            p.textAlign = Paint.Align.RIGHT
            drawShadowedText(c, timerTag, w - dp(16f), ay + dp(16f), p)
            val tagW = p.measureText(timerTag) + dp(8f)
            p.textAlign = Paint.Align.LEFT

            p.typeface = boldTypeface; p.textSize = dp(14.5f); p.color = Color.WHITE
            drawShadowedText(c, fitText(callName, max(0f, maxW - tagW)), tx, ay + dp(20f), p)

            if (kc > 0.35f) {
                p.typeface = baseTypeface; p.textSize = dp(12.5f); p.color = Color.argb(215, 255, 255, 255)
                drawShadowedText(c, fitText(callSub.ifEmpty { "Voice Call" }, maxW), tx, ay + dp(38f), p)
            }

            if (notifActions.isNotEmpty() && kc > 0.45f) {
                val actAlpha = (((kc - 0.45f) / 0.55f) * 255).toInt().coerceIn(0, 255)
                val btnTop = o + dp(90f)
                val btnH = dp(30f)
                val padX = dp(14f)
                val gapX = dp(8f)
                val count = notifActions.size
                val btnW = (w - padX * 2 - gapX * (count - 1)) / count
                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.textAlign = Paint.Align.CENTER
                for (i in 0 until count) {
                    val bl = padX + i * (btnW + gapX)
                    val labelLower = notifActions[i].lowercase()
                    p.color = when {
                        labelLower.contains("decline") || labelLower.contains("hang") || labelLower.contains("end") ->
                            Color.argb((actAlpha * 0.45f).toInt(), 255, 75, 95)
                        labelLower.contains("answer") || labelLower.contains("accept") ->
                            Color.argb((actAlpha * 0.45f).toInt(), 61, 220, 151)
                        else -> Color.argb((actAlpha * 0.18f).toInt(), 255, 255, 255)
                    }
                    c.drawRoundRect(bl, btnTop, bl + btnW, btnTop + btnH, dp(15f), dp(15f), p)
                    p.color = Color.argb(actAlpha, 255, 255, 255)
                    drawShadowedText(c, fitText(notifActions[i], btnW - dp(12f)), bl + btnW / 2f, btnTop + dp(19f), p)
                }
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            postInvalidateOnAnimation()
            return
        }

        // ---- TURN-BY-TURN NAVIGATION PILL (standalone when no media playing) -----------------
        if (navActive && !isStackedMediaNav() && !notifActive && !sysAlertActive) {
            val s = lerp(dp(22f), dp(44f), kc)
            val ax = dp(14f)
            val ay = lerp((hc - s) / 2f, o + (h - o - s) / 2f, kc)
            p.color = Color.argb(54, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawCircle(ax + s / 2f, ay + s / 2f, s / 2f, p)
            p.color = acc
            drawNavArrow(c, ax + s / 2f, ay + s / 2f, s * 0.32f, navDir)

            val tx = ax + s + dp(10f)
            val maxW = max(0f, w - tx - dp(16f))
            applyTextShadow(true)
            if (kc < 0.35f) {
                p.typeface = boldTypeface; p.textSize = dp(12.5f); p.color = Color.WHITE
                val compactTxt = if (navDistance.isNotEmpty()) "$navDistance - $navStreet" else navStreet
                drawShadowedText(c, fitText(compactTxt, maxW), tx, h / 2f + dp(4.5f), p)
            } else {
                p.typeface = boldTypeface; p.textSize = dp(16f); p.color = acc
                drawShadowedText(c, fitText(navDistance.ifEmpty { "Navigation" }, maxW), tx, ay + dp(18f), p)
                p.typeface = baseTypeface; p.textSize = dp(13f); p.color = Color.WHITE
                drawShadowedText(c, fitText(navStreet, maxW), tx, ay + dp(37f), p)
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- SYSTEM HARDWARE ALERT PILL (CHARGING / RINGER / BATTERY) ------------------------
        if (sysAlertActive) {
            val s = lerp(dp(22f), dp(42f), kc)
            val ax = dp(16f)
            val ay = lerp((hc - s) / 2f, o + (h - o - s) / 2f, kc)
            p.color = Color.argb(52, Color.red(sysColor), Color.green(sysColor), Color.blue(sysColor))
            c.drawCircle(ax + s / 2f, ay + s / 2f, s / 2f, p)
            p.color = sysColor
            val cx = ax + s / 2f; val cy = ay + s / 2f; val r = s * 0.28f
            when (sysIconKind) {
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
            }

            val tx = ax + s + dp(12f)
            val maxW = max(0f, w - tx - dp(16f))
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(15f); p.color = Color.WHITE
            drawShadowedText(c, fitText(sysTitle, maxW), tx, cy - dp(2f), p)
            p.typeface = boldTypeface; p.textSize = dp(12.5f); p.color = sysColor
            drawShadowedText(c, fitText(sysSub, maxW), tx, cy + dp(15f), p)
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- NOTIFICATION BANNER MODE (2-line wrapped body + custom contact tag + actions) ---
        if (notifActive) {
            val s = lerp(dp(22f), dp(48f), kc)
            val ax = dp(14f)
            val ay = lerp((hc - s) / 2f, o + dp(18f), kc)
            c.save()
            edge.reset(); edge.addRoundRect(ax, ay, ax + s, ay + s, dp(12f), dp(12f), Path.Direction.CW); c.clipPath(edge)
            artLayer(c, notifIcon, ax, ay, s, acc, 255)
            c.restore()

            val tx = ax + s + dp(10f)
            val maxW = max(0f, w - tx - dp(16f))
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(10.5f)
            p.color = acc
            val topHeader = if (notifCustomTag.isNotEmpty()) "${notifApp.uppercase()} - $notifCustomTag" else notifApp.uppercase()
            drawShadowedText(c, fitText(topHeader, maxW), tx, ay + dp(11f), p)

            p.typeface = boldTypeface; p.textSize = dp(14.5f)
            p.color = Color.WHITE
            drawShadowedText(c, fitText(notifTitle, maxW), tx, ay + dp(28f), p)

            if (notifText.isNotBlank() && maxW > dp(12f)) {
                p.typeface = baseTypeface; p.textSize = dp(12.5f)
                p.color = Color.argb(220, 255, 255, 255)
                val cleanBody = notifText.replace('\n', ' ')
                var brk1 = p.breakText(cleanBody, true, maxW, null)
                if (brk1 < cleanBody.length) {
                    val lastSpace = cleanBody.lastIndexOf(' ', brk1)
                    if (lastSpace > brk1 / 2) brk1 = lastSpace + 1
                }
                val line1 = cleanBody.substring(0, brk1).trimEnd()
                drawShadowedText(c, line1, tx, ay + dp(45f), p)

                if (brk1 < cleanBody.length) {
                    val rest = cleanBody.substring(brk1).trimStart()
                    if (rest.isNotEmpty()) {
                        drawShadowedText(c, fitText(rest, maxW), tx, ay + dp(61f), p)
                    }
                }
            }

            if (notifActions.isNotEmpty() && kc > 0.45f) {
                val actAlpha = (((kc - 0.45f) / 0.55f) * 255).toInt().coerceIn(0, 255)
                val btnTop = o + dp(106f)
                val btnH = dp(30f)
                val padX = dp(14f)
                val gapX = dp(8f)
                val count = notifActions.size
                val btnW = (w - padX * 2 - gapX * (count - 1)) / count
                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.textAlign = Paint.Align.CENTER
                for (i in 0 until count) {
                    val bl = padX + i * (btnW + gapX)
                    val isReply = notifReplyFlags.getOrNull(i) == true
                    p.color = if (isReply) {
                        Color.argb((actAlpha * 0.28f).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
                    } else {
                        Color.argb((actAlpha * 0.16f).toInt(), 255, 255, 255)
                    }
                    c.drawRoundRect(bl, btnTop, bl + btnW, btnTop + btnH, dp(15f), dp(15f), p)
                    p.color = Color.argb(actAlpha, 255, 255, 255)
                    drawShadowedText(c, fitText(notifActions[i], btnW - dp(12f)), bl + btnW / 2f, btnTop + dp(19f), p)
                }
                p.textAlign = Paint.Align.LEFT
            }

            applyTextShadow(false)
            c.restore() // end clip
            updateAndDrawParticles(c, dt)
            c.restore()
            if (particles.isNotEmpty() || boomFlash > 0.01f || cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- LIVE ACTIVITY HUB CAROUSEL CARD (1-tap direct launch in compact mode) ----------
        val hubCard = if (kc < 0.35f) LiveActivityHub.getCardAtPillPage(playing || demo, activePillPage) else null
        if (hubCard != null) {
            val cardCol = try { Color.parseColor(hubCard.accentHex) } catch (_: Throwable) { acc }
            val slideX = carouselDragX + carouselAnimX
            c.save()
            c.translate(slideX, dismissDragY + dismissAnimY)
            applyTextShadow(true)

            val badgeTxt = if (hubCard.targetTimeMs > 0L) LiveActivityHub.formatLiveTime(hubCard) else hubCard.badge
            var rightReserve = dp(14f)
            if (badgeTxt.isNotEmpty()) {
                p.typeface = boldTypeface; p.textSize = dp(10.5f)
                val bwChip = p.measureText(badgeTxt) + dp(12f)
                val bxChip = w - dp(12f) - bwChip
                val byChip = (h - dp(18f)) / 2f
                p.style = Paint.Style.FILL
                p.color = Color.argb(68, Color.red(cardCol), Color.green(cardCol), Color.blue(cardCol))
                c.drawRoundRect(bxChip, byChip, bxChip + bwChip, byChip + dp(18f), dp(9f), dp(9f), p)
                p.color = cardCol; p.textAlign = Paint.Align.CENTER
                drawShadowedText(c, badgeTxt, bxChip + bwChip / 2f, h / 2f + dp(3.6f), p)
                p.textAlign = Paint.Align.LEFT
                rightReserve = bwChip + dp(18f)
            }

            p.style = Paint.Style.FILL
            p.color = cardCol
            c.drawCircle(dp(15f), h / 2f, dp(3.5f), p)

            p.typeface = boldTypeface; p.textSize = dp(11.8f); p.color = Color.WHITE
            val lineTxt = if (hubCard.subtitle.isNotEmpty() && hubCard.subtitle != hubCard.title) {
                "${hubCard.title} • ${hubCard.subtitle}"
            } else {
                hubCard.title
            }
            drawShadowedText(c, fitText(lineTxt, max(0f, w - dp(24f) - rightReserve)), dp(23f), h / 2f + dp(4f), p)

            applyTextShadow(false)
            c.restore()
            c.restore(); c.restore()
            if (hubCard.targetTimeMs > 0L || cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- LIVE DOWNLOAD PROGRESS RING PILL (when idle in compact mode) --------------------
        val dlMode = hasDownloadProgress && !playing && !demo && kc < 0.35f
        if (dlMode) {
            val ca = dp(if (hasGap()) 22f else 24f)
            val axC = if (hasGap()) (wc - gp) / 4 - ca / 2 else dp(6f)
            val ayC = (hc - ca) / 2f
            val cx = axC + ca / 2f
            val cy = ayC + ca / 2f

            val pad = dp(3f)
            c.save()
            edge.reset(); edge.addCircle(cx, cy, ca / 2f - pad, Path.Direction.CW); c.clipPath(edge)
            artLayer(c, dlIcon, axC + pad, ayC + pad, ca - pad * 2, acc, 255)
            c.restore()

            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.2f)
            p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(65, 255, 255, 255)
            c.drawCircle(cx, cy, ca / 2f - dp(1f), p)
            p.color = acc
            val rRing = ca / 2f - dp(1f)
            c.drawArc(RectF(cx - rRing, cy - rRing, cx + rRing, cy + rRing), -90f, 360f * (dlPct / 100f), false, p)
            p.style = Paint.Style.FILL

            applyTextShadow(true)
            val pctStr = "$dlPct%"
            p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = acc
            p.textAlign = Paint.Align.RIGHT
            drawShadowedText(c, pctStr, w - dp(12f), h / 2f + dp(4f), p)
            val pctW = p.measureText(pctStr)
            p.textAlign = Paint.Align.LEFT

            val tx0 = axC + ca + dp(9f)
            val maxDlW = max(0f, w - tx0 - pctW - dp(18f))
            if (maxDlW > dp(12f)) {
                p.typeface = boldTypeface; p.textSize = dp(12f); p.color = Color.WHITE
                drawShadowedText(c, fitText(dlTitle, maxDlW), tx0, h / 2f + dp(4.2f), p)
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- SWAPPED SPLIT-BUBBLE PRIMARY SLOT (Timer/Stopwatch/Download in main pill) ------
        if ((hasSplitBubble() || LiveActivityHub.getSwipeableCards().size > 1) && kc < 0.25f) {
            val brA = ((1f - kc / 0.25f) * 145f).toInt().coerceIn(0, 145)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1.5f)
            p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(brA, 220, 232, 248)
            val brH = h * 0.42f
            val brTop = (h - brH) * 0.5f
            c.drawArc(dp(2.5f), brTop, dp(8.5f), brTop + brH, 125f, 110f, false, p)
            c.drawArc(w - dp(8.5f), brTop, w - dp(2.5f), brTop + brH, -55f, 110f, false, p)
            p.style = Paint.Style.FILL
        }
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

        // ---- ALBUM ART (TURN ON / OFF ABLE) -------------------------------------------------
        val ca = dp(if (hasGap()) 22f else 24f)
        val axC = if (hasGap()) (wc - gp) / 4 - ca / 2 else dp(6f)
        val s = lerp(ca, dp(64f), kc); val ax = lerp(axC, dp(16f), kc); val ay = lerp((hc - ca) / 2, o + dp(16f), kc)
        if (cfg.showAlbumArt) {
            val ar = if (cfg.spinArt) s / 2f else lerp(s / 2, dp(14f), kc)
            c.save(); edge.reset(); edge.addRoundRect(ax, ay, ax + s, ay + s, ar, ar, Path.Direction.CW); c.clipPath(edge)
            if (cfg.spinArt && artAngle != 0f) c.rotate(artAngle, ax + s / 2f, ay + s / 2f)
            val pa = prevArt
            if (artT < 1f && pa != null) { artLayer(c, pa, ax, ay, s, acc, 255); artLayer(c, art, ax, ay, s, acc, (artT * 255).toInt()) }
            else artLayer(c, art, ax, ay, s, acc, 255)
            c.restore()
        }

        val contentStartX = if (cfg.showAlbumArt) {
            ax + s + dp(10f)
        } else {
            lerp(if (hasGap()) (wc - gp) / 4 - dp(10f) else dp(14f), dp(18f), kc)
        }

        // ---- BUILT-IN FOCUS STOPWATCH PILL (when idle & enabled) ----------------------------
        val stopwatchMode = !playing && !demo && title.isEmpty() && cfg.builtInTimer && (localStopwatchRunning || localStopwatchAccumMs > 0L) && kc < 0.35f
        if (stopwatchMode) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(13f)
            p.color = acc
            val swStr = fmt(localStopwatchMs())
            drawShadowedText(c, swStr, contentStartX, h / 2f + dp(4.5f), p)

            p.typeface = baseTypeface; p.textSize = dp(11f); p.color = Color.argb(210, 255, 255, 255)
            p.textAlign = Paint.Align.RIGHT
            drawShadowedText(c, if (localStopwatchRunning) "Focus - Tap pause" else "Paused - Swipe reset", w - dp(12f), h / 2f + dp(4f), p)
            p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
            c.restore(); c.restore()
            if (localStopwatchRunning || cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- ACTIVE TIMER PILL (when no music is actively playing) --------------------------
        val timerMode = hasActiveTimer && !playing && !demo && kc < 0.35f
        if (timerMode) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(13f)
            p.color = acc
            val tStr = timerDisplay()
            drawShadowedText(c, tStr, contentStartX, h / 2f + dp(4.5f), p)
            val tw0 = p.measureText(tStr)

            p.typeface = baseTypeface; p.textSize = dp(11.5f)
            p.color = Color.argb(215, 255, 255, 255)
            val rightKeep = if (((cfg.showFpsPill && !expanded && !playing) && !playing)) dp(48f) else dp(12f)
            val availLbl = max(0f, w - (contentStartX + tw0 + dp(10f)) - rightKeep)
            if (availLbl > dp(16f)) {
                p.textAlign = Paint.Align.RIGHT
                drawShadowedText(c, fitText(timerLabel, availLbl), w - rightKeep, h / 2f + dp(4.2f), p)
                p.textAlign = Paint.Align.LEFT
            }
            if (((cfg.showFpsPill && !expanded && !playing) && !playing)) {
                p.typeface = boldTypeface; p.textSize = dp(10.5f)
                p.color = Color.rgb(80, 235, 160)
                p.textAlign = Paint.Align.RIGHT
                drawShadowedText(c, "${currentFps}fps", w - dp(12f), h / 2f + dp(3.8f), p)
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            postInvalidateOnAnimation()
            return
        }

        // ---- PERSISTENT CHARGING TELEMETRY PILL (when plugged in & idle) --------------------
        if (cfg.persistentChargingPill && charging && !playing && !demo && title.isEmpty() && !notifActive && !callActive && !navActive && !torchActive && kc < 0.35f) {
            applyTextShadow(true)
            p.color = Color.rgb(52, 211, 153)
            drawBoltIcon(c, contentStartX + dp(4f), h / 2f, dp(6.5f))
            p.typeface = boldTypeface; p.textSize = dp(12f)
            drawShadowedText(c, "$batteryPct%", contentStartX + dp(14f), h / 2f + dp(4.2f), p)
            if (batteryTempC > 0f) {
                p.typeface = baseTypeface; p.textSize = dp(11f); p.color = Color.argb(210, 226, 232, 240)
                p.textAlign = Paint.Align.RIGHT
                drawShadowedText(c, String.format("%.1f°C", batteryTempC), w - dp(12f), h / 2f + dp(4f), p)
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- COMPACT TELEMETRY PILL (FPS / NET SPEED when idle) -----------------------------
        val idleTelemetryMode = (((cfg.showFpsPill && !expanded && !playing) && !playing) || (cfg.showNetSpeed && !playing)) && !playing && !demo && title.isEmpty() && kc < 0.35f
        if (idleTelemetryMode) {
            applyTextShadow(true)
            var curX = contentStartX
            if (((cfg.showFpsPill && !expanded && !playing) && !playing)) {
                p.typeface = boldTypeface; p.textSize = dp(12f)
                p.color = if (currentFps >= 55) Color.rgb(80, 235, 160) else Color.rgb(255, 180, 70)
                val fpsStr = "$currentFps FPS"
                drawShadowedText(c, fpsStr, curX, h / 2f + dp(4.3f), p)
                curX += p.measureText(fpsStr) + dp(10f)
            }
            if ((cfg.showNetSpeed && !playing)) {
                p.typeface = boldTypeface; p.textSize = dp(11.5f)
                p.color = Color.rgb(77, 171, 247)
                drawShadowedText(c, "↓$netSpeedLabel", curX, h / 2f + dp(4.2f), p)
                curX += p.measureText("↓$netSpeedLabel") + dp(10f)
            }

            p.typeface = baseTypeface; p.textSize = dp(11f)
            p.color = Color.argb(210, 255, 255, 255)
            val availDev = max(0f, w - curX - dp(14f))
            if (availDev > dp(18f)) {
                p.textAlign = Paint.Align.RIGHT
                drawShadowedText(c, fitText(deviceName, availDev), w - dp(14f), h / 2f + dp(4f), p)
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            if (cfg.movingGradient || cfg.borderBeam) postInvalidateOnAnimation()
            return
        }

        // ---- TITLE (MARQUEE) + ARTIST + DEVICE/CODEC/L-R-BUDS/FPS/NET BADGE -----------------
        val tx = contentStartX
        applyTextShadow(true)

        var compactTagW = 0f
        val compactTag = buildString {
            if (title.isEmpty() && !playing && !demo && kc < 0.35f) {
                if (cfg.showNetSpeed) append("↓$netSpeedLabel ")
                if (cfg.showFpsPill && !expanded) append("${currentFps}fps")
            }
        }.trim()
        if (compactTag.isNotEmpty() && kc < 0.35f) {
            p.typeface = boldTypeface; p.textSize = dp(10f)
            compactTagW = p.measureText(compactTag) + dp(12f)
        }

        val hasPlayerBadge = kc > 0.45f && (playerAppIcon != null || playerAppName.isNotEmpty())
        val playerBadgeReserve = if (hasPlayerBadge) (if (playerCount > 1) dp(42f) else dp(28f)) else 0f
        val lyricsBtnReserve = if (kc > 0.45f && o == 0f) dp(28f) else 0f
        val vizSpace = (if (!cfg.showVizCompact && kc < 0.25f) dp(14f) else lerp(dp(42f), dp(48f), kc)) + compactTagW + playerBadgeReserve + lyricsBtnReserve
        val maxW = max(0f, w - tx - vizSpace)
        val displayTitle = title.ifEmpty { if (cfg.builtInTimer) "Tap to Focus" else "SettleIsland" }
        val ta = if (sh.text) 255 else (ss(.3f, .8f, kc) * 255).toInt()
        var marqueeActive = false

        if (ta > 4 && maxW > dp(12f)) {
            p.color = Color.argb(ta, 255, 255, 255); p.typeface = boldTypeface; p.textSize = lerp(dp(12.5f), dp(16.5f), kc)
            val ty = lerp(h / 2 + dp(4.5f), ay + dp(22f), kc)
            val tw = p.measureText(displayTitle)
            if (tw <= maxW) {
                drawShadowedText(c, displayTitle, tx, ty, p)
            } else {
                marqueeActive = true
                val gapW = dp(32f)
                val span = tw + gapW
                val shift = (t * dp(28f)) % span
                val fm = p.fontMetrics
                c.save()
                c.clipRect(tx, ty + fm.ascent - dp(4f), tx + maxW, ty + fm.descent + dp(4f))
                drawShadowedText(c, displayTitle, tx - shift, ty, p)
                drawShadowedText(c, displayTitle, tx - shift + span, ty, p)
                c.restore()
            }
        }

        if (compactTag.isNotEmpty() && kc < 0.35f) {
            val fa = ((1f - kc / 0.35f) * 255).toInt()
            p.typeface = boldTypeface; p.textSize = dp(10f)
            p.color = Color.argb(fa, 80, 235, 160)
            p.textAlign = Paint.Align.RIGHT
            val rightAnchor = if (cfg.showVizCompact) w - dp(42f) else w - dp(14f)
            drawShadowedText(c, compactTag, rightAnchor, hc / 2f + dp(3.8f), p)
            p.textAlign = Paint.Align.LEFT
        }

        val aa = ss(.25f, .7f, kc)
        if (aa > .01f && maxW > dp(12f)) {
            val pIcon = playerAppIcon
            val chipH = dp(22f)
            val playerChipW = if ((pIcon != null || playerAppName.isNotEmpty()) && o == 0f) {
                if (playerCount > 1) dp(38f) else dp(22f)
            } else 0f

            if (o == 0f) {
                val lChipW = dp(22f)
                val lx0 = w - dp(14f) - playerChipW - (if (playerChipW > 0f) dp(5f) else 0f) - lChipW
                val ly0 = ay
                p.color = if (lyricsDrawerOpen) {
                    Color.argb((aa * 165).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
                } else {
                    Color.argb((aa * 38).toInt(), 255, 255, 255)
                }
                c.drawRoundRect(lx0, ly0, lx0 + lChipW, ly0 + chipH, chipH / 2f, chipH / 2f, p)
                p.typeface = boldTypeface; p.textSize = dp(11f)
                p.color = Color.argb((aa * 240).toInt(), 255, 255, 255)
                p.textAlign = Paint.Align.CENTER
                drawShadowedText(c, "≡", lx0 + lChipW / 2f, ly0 + dp(14.5f), p)
                p.textAlign = Paint.Align.LEFT
            }

            if (playerChipW > 0f) {
                val cx0 = w - dp(14f) - playerChipW
                val cy0 = ay
                p.color = Color.argb((aa * 38).toInt(), 255, 255, 255)
                c.drawRoundRect(cx0, cy0, cx0 + playerChipW, cy0 + chipH, chipH / 2f, chipH / 2f, p)
                if (pIcon != null) {
                    val ps = dp(15f)
                    val px = cx0 + dp(3.5f)
                    val py = cy0 + (chipH - ps) / 2f
                    p.alpha = (aa * 240).toInt()
                    c.drawBitmap(pIcon, null, RectF(px, py, px + ps, py + ps), p)
                    p.alpha = 255
                }
                if (playerCount > 1) {
                    p.typeface = boldTypeface; p.textSize = dp(9.5f)
                    p.color = Color.argb((aa * 235).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
                    p.textAlign = Paint.Align.RIGHT
                    drawShadowedText(c, "⇄", cx0 + playerChipW - dp(5f), cy0 + dp(14.5f), p)
                    p.textAlign = Paint.Align.LEFT
                }
            }

            p.typeface = baseTypeface; p.textSize = dp(13.5f); p.color = Color.argb((aa * 200).toInt(), 255, 255, 255)
            val showArtist = if (hasActiveTimer) "${timerLabel}: ${timerDisplay()}" else artist.ifEmpty { "Ready" }
            drawShadowedText(c, fitText(showArtist, maxW), tx, ay + dp(40f), p)

            if (cfg.showDeviceBadge || ((cfg.showFpsPill && !expanded && !playing) && !playing) || cfg.showBattery || (cfg.showNetSpeed && !playing)) {
                val badgeY = ay + dp(58f)
                val rightLimit = w - dp(16f)
                p.typeface = boldTypeface; p.textSize = dp(10.5f)

                val batTxt = if (cfg.showBattery) "$batteryPct%" else ""
                val boltW = if (cfg.showBattery && charging) dp(8f) else 0f
                val batW = if (batTxt.isNotEmpty()) boltW + p.measureText(batTxt) + dp(8f) else 0f

                val showIdleTel = title.isEmpty() && !playing && !demo
                val fpsTxt = if (showIdleTel && cfg.showFpsPill && !expanded) "$currentFps FPS" else ""
                val fpsW = if (fpsTxt.isNotEmpty()) p.measureText(fpsTxt) + dp(8f) else 0f

                val netTxt = if (showIdleTel && cfg.showNetSpeed) "↓$netSpeedLabel" else ""
                val netW = if (netTxt.isNotEmpty()) p.measureText(netTxt) + dp(8f) else 0f

                var bx = tx
                if (cfg.showDeviceBadge) {
                    val codecPart = if (deviceKind == "bt" && deviceCodec.isNotEmpty()) " - $deviceCodec" else ""
                    val btBatStr = if (deviceKind == "bt") formatBtBatteryText() else ""
                    val btBatPart = if (btBatStr.isNotEmpty()) " - $btBatStr" else ""
                    val volSuffix = "$codecPart$btBatPart - $volumePct%"
                    val fixedDevW = dp(13f) + p.measureText(volSuffix) + dp(8f)
                    val availForName = max(0f, rightLimit - bx - batW - fpsW - netW - fixedDevW)
                    p.color = Color.argb((aa * 240).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
                    drawDeviceIcon(c, bx + dp(5f), badgeY - dp(3.5f), dp(4.5f), deviceKind)
                    bx += dp(13f)
                    val fittedDev = if (availForName > dp(12f)) fitText(deviceName, availForName) else ""
                    val devLabel = if (fittedDev.isNotEmpty()) "$fittedDev$volSuffix" else volSuffix.trimStart(' ', '-')
                    drawShadowedText(c, devLabel, bx, badgeY, p)
                    bx += p.measureText(devLabel) + dp(8f)
                }
                if (netTxt.isNotEmpty() && bx + netW - dp(8f) <= rightLimit) {
                    p.color = Color.argb((aa * 230).toInt(), 77, 171, 247)
                    drawShadowedText(c, netTxt, bx, badgeY, p)
                    bx += netW
                }
                if (fpsTxt.isNotEmpty() && bx + fpsW - dp(8f) <= rightLimit) {
                    p.color = Color.argb((aa * 230).toInt(), 80, 235, 160)
                    drawShadowedText(c, fpsTxt, bx, badgeY, p)
                    bx += fpsW
                }
                if (cfg.showBattery && bx + batW - dp(8f) <= rightLimit) {
                    if (charging) {
                        p.color = Color.argb((aa * 235).toInt(), 61, 220, 151)
                        drawBoltIcon(c, bx + dp(3f), badgeY - dp(3.5f), dp(4f))
                        bx += boltW
                    }
                    p.color = Color.argb((aa * 185).toInt(), 255, 255, 255)
                    drawShadowedText(c, batTxt, bx, badgeY, p)
                }
            }
        }
        applyTextShadow(false)

        // ---- VISUALIZER ---------------------------------------------------------------------
        val vw = dp(26f)
        val vxC = if (hasGap()) w - (wc - gp) / 4 else w - dp(14f) - vw / 2
        val vizAlpha = if (cfg.showVizCompact) 255 else (ss(.15f, .65f, kc) * 255).toInt()
        drawViz(c, lerp(vxC, w - dp(16f) - vw / 2, kc), lerp(hc / 2, if (o > 0) o / 2 else dp(44f), kc), lerp(dp(18f), dp(26f), kc), t, acc, vizAlpha)

        // ---- PRIVACY DOTS (GREEN CAMERA / ORANGE MIC) ---------------------------------------
        if (cfg.privacyDots && (camInUse || micInUse)) {
            p.style = Paint.Style.FILL
            p.color = if (camInUse) Color.rgb(61, 220, 151) else Color.rgb(255, 159, 67)
            c.drawCircle(w - dp(8f), dp(8f), dp(3.2f), p)
        }

        // ---- LYRICS / TRACK INFO DRAWER OR PROGRESS BAR -------------------------------------
        val pg = ss(.35f, .8f, kc)
        if (pg > .01f) {
            val al = (pg * 255).toInt()
            val bx0 = dp(20f); val bx1 = w - dp(20f); val py = o + dp(96f)
            if (lyricsDrawerOpen) {
                p.style = Paint.Style.FILL
                p.color = Color.argb((al * 0.14f).toInt(), 255, 255, 255)
                c.drawRoundRect(bx0, py - dp(14f), bx1, py + dp(20f), dp(12f), dp(12f), p)
                applyTextShadow(true)
                val infoLine = when {
                    liveLyricLine.isNotBlank() -> liveLyricLine
                    albumName.isNotBlank() -> "Album: $albumName - ${playerAppName.ifEmpty { "Media" }}"
                    else -> "Playing on ${playerAppName.ifEmpty { "Media Player" }} - ${fmt(pos())} / ${fmt(duration)}"
                }
                p.color = Color.argb(al, Color.red(acc), Color.green(acc), Color.blue(acc))
                drawMusicNoteIcon(c, bx0 + dp(14f), py + dp(2f), dp(5.5f))
                p.typeface = boldTypeface; p.textSize = dp(11.5f); p.color = Color.argb(al, 255, 255, 255)
                drawShadowedText(c, fitText(infoLine, bx1 - bx0 - dp(32f)), bx0 + dp(24f), py + dp(6f), p)
                applyTextShadow(false)
            } else {
                val ps = if (scrub >= 0f) (scrub * duration).toLong() else pos()
                val frac = if (scrub >= 0f) scrub else if (duration > 0) ps.toFloat() / duration else 0f
                val kx = bx0 + (bx1 - bx0) * frac
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(if (scrub >= 0f) 7f else 3.8f); p.strokeCap = Paint.Cap.ROUND
                p.color = Color.argb(al / 4, 255, 255, 255)
                c.drawLine(kx, py, bx1, py, p)
                p.color = Color.argb(al, Color.red(acc), Color.green(acc), Color.blue(acc))
                if (cfg.waveProgress && playing && scrub < 0f && kx > bx0 + dp(6f)) {
                    edge.reset()
                    val step = dp(3f)
                    val amp = dp(2.6f)
                    var wx = bx0
                    edge.moveTo(wx, py)
                    while (wx < kx) {
                        val wy = py + sin((wx / dp(9f)) - t * 6.5f) * amp
                        edge.lineTo(wx, wy)
                        wx += step
                    }
                    edge.lineTo(kx, py)
                    c.drawPath(edge, p)
                } else {
                    c.drawLine(bx0, py, kx, py, p)
                }
                p.style = Paint.Style.FILL; p.color = Color.argb(al, 255, 255, 255); c.drawCircle(kx, py, dp(if (scrub >= 0f) 9f else 5f), p)

                if (scrub >= 0f) {
                    val tip = fmt(ps)
                    p.typeface = boldTypeface; p.textSize = dp(11f)
                    val tw = p.measureText(tip) + dp(14f)
                    val th = dp(20f)
                    val txTip = (kx - tw / 2f).coerceIn(bx0, bx1 - tw)
                    val tyTip = py - dp(28f)
                    p.color = Color.argb(235, 20, 22, 30)
                    c.drawRoundRect(txTip, tyTip, txTip + tw, tyTip + th, dp(10f), dp(10f), p)
                    p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
                    drawShadowedText(c, tip, txTip + tw / 2f, tyTip + dp(14f), p)
                    p.textAlign = Paint.Align.LEFT
                }

                applyTextShadow(true)
                p.typeface = baseTypeface; p.textSize = dp(10.5f); p.color = Color.argb(al * 3 / 4, 255, 255, 255)
                drawShadowedText(c, fmt(ps), bx0, py + dp(18f), p)
                val rightLabel = if (cfg.remainingTime && duration > 0) fmt(-(duration - ps)) else fmt(duration)
                p.textAlign = Paint.Align.RIGHT; drawShadowedText(c, rightLabel, bx1, py + dp(18f), p); p.textAlign = Paint.Align.LEFT
                applyTextShadow(false)
            }
        }

        // ---- TRANSPORT CONTROLS -------------------------------------------------------------
        val cg = ss(.5f, 1f, kc)
        if (cg > .01f) {
            val al = (cg * 255).toInt()
            val cy = o + dp(150f) + (1f - cg) * dp(12f); val cx = w / 2; val q = dp(8f)

            p.style = Paint.Style.FILL
            p.color = Color.argb((al * 0.14f).toInt(), 255, 255, 255)
            c.drawCircle(cx - dp(72f), cy, dp(19f), p)
            c.drawCircle(cx + dp(72f), cy, dp(19f), p)

            p.color = Color.argb(al, 255, 255, 255)
            tri(c, cx - dp(72f) + dp(4f), cy, dp(7f), -1); c.drawRect(cx - dp(72f) - dp(8f), cy - dp(8f), cx - dp(72f) - dp(5f), cy + dp(8f), p)
            tri(c, cx + dp(72f) - dp(4f), cy, dp(7f), 1); c.drawRect(cx + dp(72f) + dp(5f), cy - dp(8f), cx + dp(72f) + dp(8f), cy + dp(8f), p)

            c.save(); val bs = (.82f + .18f * pop) * (1f - .06f * press); c.scale(bs, bs, cx, cy)
            p.color = Color.argb(al, 255, 255, 255)
            c.drawCircle(cx, cy, dp(23f), p)
            p.color = Color.argb(al, 12, 14, 18)
            if (playing) {
                c.drawRoundRect(cx - q * .8f, cy - q, cx - q * .2f, cy + q, 2f, 2f, p)
                c.drawRoundRect(cx + q * .2f, cy - q, cx + q * .8f, cy + q, 2f, 2f, p)
            } else tri(c, cx + dp(1.5f), cy, q * .9f, 1)
            c.restore()

            if (!wave2DrawnThisFrame) {
                wave2DrawnThisFrame = true
                drawWave2InteractiveTimerCard(c, w, h, o, kc, acc)
                drawWave2OtpOverlay(c, w, h, kc)
                drawWave3GameModeHud(c, w, h, kc)
                drawWave3HardwarePopIn(c, w, h, kc)
            }
            drawLiveDownloadOverlay(c, w, h, kc)
            drawLiveNavigationOverlay(c, w, h, kc)
            drawActiveCallOverlay(c, w, h, o, kc)
        }

        // ---- DOUBLE-TAP +/-10s RIPPLE FEEDBACK ----------------------------------------------
        if (rippleAlpha > 0.01f && kc > 0.4f) {
            val rcx = if (rippleSide < 0) w * 0.24f else w * 0.76f
            val rcy = o + dp(96f)
            val radR = dp(34f) + (1f - rippleAlpha) * dp(26f)
            p.style = Paint.Style.FILL
            p.color = Color.argb((rippleAlpha * 68).toInt(), 255, 255, 255)
            c.drawCircle(rcx, rcy, radR, p)
            p.typeface = boldTypeface; p.textSize = dp(13f)
            p.color = Color.argb((rippleAlpha * 255).toInt(), 255, 255, 255)
            p.textAlign = Paint.Align.CENTER
            drawShadowedText(c, if (rippleSide < 0) "-10s" else "+10s", rcx, rcy + dp(4.5f), p)
            p.textAlign = Paint.Align.LEFT
        }

        // ---- VERTICAL VOLUME DRAG OVERLAY ---------------------------------------------------
        if (volDrag && kc > 0.4f) {
            val vx = w - dp(15f)
            val vy0 = o + dp(24f)
            val vy1 = o + dp(116f)
            val vFillY = vy1 - (vy1 - vy0) * (volumePct / 100f)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(5f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(75, 255, 255, 255)
            c.drawLine(vx, vy0, vx, vy1, p)
            p.color = acc
            c.drawLine(vx, vFillY, vx, vy1, p)
            p.style = Paint.Style.FILL
            p.color = Color.argb(235, 20, 22, 30)
            val bW = dp(38f); val bH = dp(20f)
            val bx = vx - bW - dp(8f); val by = (vFillY - bH / 2f).coerceIn(vy0, vy1 - bH)
            c.drawRoundRect(bx, by, bx + bW, by + bH, dp(10f), dp(10f), p)
            p.typeface = boldTypeface; p.textSize = dp(10.5f); p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
            drawShadowedText(c, "$volumePct%", bx + bW / 2f, by + dp(13.5f), p)
            p.textAlign = Paint.Align.LEFT
        }

        // ---- STACKED MEDIA + NAVIGATION BOTTOM CARD -----------------------------------------
        if (isStackedMediaNav() && kc > 0.35f) {
            val na = ((kc - 0.35f) / 0.65f).coerceIn(0f, 1f)
            val nAlpha = (255f * na).toInt().coerceIn(0, 255)
            val cardL = dp(12f)
            val cardR = w - dp(12f)
            val cardT = h - dp(86f)
            val cardB = h - dp(10f)
            p.style = Paint.Style.FILL
            p.color = Color.argb((150f * na).toInt(), 12, 15, 24)
            c.drawRoundRect(cardL, cardT, cardR, cardB, dp(20f), dp(20f), p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1f)
            p.color = Color.argb((54f * na).toInt(), 255, 255, 255)
            c.drawRoundRect(cardL, cardT, cardR, cardB, dp(20f), dp(20f), p)
            p.style = Paint.Style.FILL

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

        // ---- STACKED MEDIA + TIMER TOP SUB-CARD STRIP ---------------------------------------
        if (isStackedMediaTimer() && kc > 0.35f) {
            val sa = ((kc - 0.35f) / 0.65f).coerceIn(0f, 1f)
            val sAlpha = (255f * sa).toInt().coerceIn(0, 255)
            val stripL = dp(12f)
            val stripR = w - dp(12f)
            val stripT = baseO + dp(8f)
            val stripB = baseO + dp(40f)
            p.style = Paint.Style.FILL
            p.color = Color.argb((150f * sa).toInt(), 12, 15, 24)
            c.drawRoundRect(stripL, stripT, stripR, stripB, dp(16f), dp(16f), p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1f)
            p.color = Color.argb((54f * sa).toInt(), 255, 255, 255)
            c.drawRoundRect(stripL, stripT, stripR, stripB, dp(16f), dp(16f), p)
            p.style = Paint.Style.FILL

            val rCx = dp(28f)
            val rCy = (stripT + stripB) * 0.5f
            val rRad = dp(9f)
            val prog = when {
                IslandView.timerMode != 0 -> getTimerProgress()
                localStopwatchRunning || localStopwatchAccumMs > 0L -> ((localStopwatchMs() % 60_000L).toFloat() / 60_000f).coerceIn(0f, 1f)
                else -> 0.72f
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2.2f)
            p.color = Color.argb((55f * sa).toInt(), 255, 255, 255)
            c.drawCircle(rCx, rCy, rRad, p)
            p.color = Color.argb(sAlpha, 251, 146, 60)
            c.drawArc(rCx - rRad, rCy - rRad, rCx + rRad, rCy + rRad, -90f, 360f * prog, false, p)
            p.style = Paint.Style.FILL

            val timeStr = when {
                IslandView.timerMode != 0 -> formatTimerText()
                hasActiveTimer -> timerDisplay()
                else -> fmt(localStopwatchMs())
            }
            val labelStr = when {
                IslandView.timerMode == 1 -> "TIMER"
                IslandView.timerMode == 2 -> "STOPWATCH"
                hasActiveTimer -> timerLabel.uppercase()
                else -> "FOCUS"
            }
            applyTextShadow(true)
            p.typeface = boldTypeface
            p.textSize = dp(13f)
            p.color = Color.argb(sAlpha, 251, 146, 60)
            drawShadowedText(c, timeStr, dp(44f), rCy + dp(4.5f), p)
            val tW = p.measureText(timeStr)

            p.typeface = baseTypeface
            p.textSize = dp(10.5f)
            p.color = Color.argb((210f * sa).toInt(), 255, 255, 255)
            drawShadowedText(c, labelStr, dp(52f) + tW, rCy + dp(3.8f), p)
            applyTextShadow(false)

            val bR = dp(11f)
            val pauseCx = w - dp(66f)
            val closeCx = w - dp(32f)
            val isRun = when {
                IslandView.timerMode != 0 -> timerRunning
                hasActiveTimer -> true
                else -> localStopwatchRunning
            }
            p.color = Color.argb((72f * sa).toInt(), 251, 146, 60)
            c.drawCircle(pauseCx, rCy, bR, p)
            p.color = Color.argb(sAlpha, 251, 146, 60)
            if (isRun) {
                c.drawRoundRect(pauseCx - dp(3.5f), rCy - dp(4f), pauseCx - dp(1f), rCy + dp(4f), dp(1f), dp(1f), p)
                c.drawRoundRect(pauseCx + dp(1f), rCy - dp(4f), pauseCx + dp(3.5f), rCy + dp(4f), dp(1f), dp(1f), p)
            } else {
                tri(c, pauseCx + dp(1f), rCy, dp(4.5f), 1)
            }

            p.color = Color.argb((48f * sa).toInt(), 255, 255, 255)
            c.drawCircle(closeCx, rCy, bR, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(1.6f)
            p.color = Color.argb(sAlpha, 255, 255, 255)
            c.drawLine(closeCx - dp(3.5f), rCy - dp(3.5f), closeCx + dp(3.5f), rCy + dp(3.5f), p)
            c.drawLine(closeCx + dp(3.5f), rCy - dp(3.5f), closeCx - dp(3.5f), rCy + dp(3.5f), p)
            p.style = Paint.Style.FILL
        }

        c.restore() // end main pill body
        drawSplitSecondaryBubble(c, acc, dim)
        updateAndDrawParticles(c, dt)
        drawExpandedLyricStrip(c, w, o, kc, acc)
        drawDragAlignmentHud(c, w, h)
        c.restore() // end burn-in translate
        val isVis = isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE
        val hasActiveAnim = particles.isNotEmpty() ||
            boomFlash > 0.01f ||
            (!deviceLocked && (playing || marqueeActive || bars.any { it > .08f })) ||
            hasActiveTimer ||
            localStopwatchRunning
        val hasAmbientShader = !deviceLocked &&
            (cfg.movingGradient || cfg.borderBeam) &&
            (expanded || notifActive || callActive || navActive || torchActive || sysAlertActive)
        if (isVis && (hasActiveAnim || hasAmbientShader)) postInvalidateOnAnimation()
    

        // Unified 120Hz animation loop & post-settle WindowManager resize (prevents mid-morph clipping)
        val isMorphing = (kotlin.math.abs(pageSlideOffset) > 0.4f)
        if (isMorphing) {
            wasAnimatingSlide = true
            postInvalidateOnAnimation()
        } else if (wasAnimatingSlide) {
            wasAnimatingSlide = false
        }
}
}
