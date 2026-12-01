package com.settle.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.io.File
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
 * The island. Handles Media playback, Listening Device status, Real-Time FPS tracking,
 * Live Timers, System Hardware alerts, and Incoming Notification banners.
 */
class IslandView(ctx: Context) : View(ctx) {
    var onAction: (String) -> Unit = {}
    var onSeek: (Long) -> Unit = {}
    var onNotifTap: () -> Unit = {}
    var onNotifAction: (Int) -> Unit = {}
    var cfg: Prefs.Cfg = Prefs.read(ctx)
        set(v) {
            field = v
            syncFont()
            updateFpsLoop()
            requestLayout()
            invalidate()
        }

    private companion object {
        const val Z_BODY = 0
        const val Z_BAR = 1
        const val Z_CTRL = 2
        const val Z_ART = 3

        val DEMO_TRACKS = listOf(
            Triple("Preview Song — SettleIsland", "Interactive Demo", 215_000L),
            Triple("Midnight Synthwave", "Demo Track 2", 168_000L),
            Triple("Neon Horizon (Extended Mix)", "Demo Track 3", 252_000L)
        )
    }

    private val d: Float get() = resources.displayMetrics.density * cfg.scale
    private fun dp(v: Float) = v * d
    private fun hasGap() = cfg.shape.gap > 0f
    private fun off() = if (hasGap()) dp(30f) else 0f
    private fun wC(): Float {
        val fpsExtra = if (cfg.showFpsPill && !hasGap()) 34f else 0f
        val base = if (hasGap()) cfg.gap + (cfg.shape.cw - cfg.shape.gap) else cfg.shape.cw + fpsExtra
        return min(dp(base), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    }
    private fun hC() = dp(cfg.shape.ch)
    private fun wE() = min(dp(364f), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    private fun hE(): Float = when {
        notifActive -> (if (notifActions.isNotEmpty()) dp(152f) else dp(118f)) + off()
        sysAlertActive -> dp(86f) + off()
        else -> dp(196f) + off()
    }
    private fun bodyW() = min(lerp(wC(), wE(), k), width.toFloat())
    private fun bodyH() = min(lerp(hC(), hE(), k), height.toFloat())
    private fun bodyLeft() = (width - bodyW()) / 2f

    // Media state
    private var title = ""; private var artist = ""
    private var art: Bitmap? = null; private var prevArt: Bitmap? = null; private var artT = 1f
    private var artAccent = Color.rgb(124, 92, 255)
    private var playerAppName = ""; private var playerAppIcon: Bitmap? = null
    private var playing = false; private var optimisticUntil = 0L; private var seekLockUntil = 0L
    private var duration = 0L; private var demo = false; private var demoIdx = 0
    private var basePos = 0L; private var baseTime = 0L; private var speed = 1f

    // Device & FPS telemetry
    private var deviceName = "Speaker"; private var deviceKind = "speaker"; private var volumePct = 80
    private var batteryPct = 100; private var charging = false
    private var currentFps = 60
    private var fpsFrames = 0; private var fpsWindowStart = 0L; private var fpsRunning = false

    // System hardware alert state (charging, ringer, battery low)
    var sysAlertActive = false; private set
    private var sysTitle = ""; private var sysSub = ""
    private var sysColor = Color.rgb(61, 220, 151); private var sysIconKind = "bolt"
    private val clearSysAlert = Runnable {
        sysAlertActive = false
        if (!notifActive && !demo) setExpanded(false)
        requestLayout()
        invalidate()
    }

    // External chronometer / timer state
    var hasActiveTimer = false; private set
    private var timerLabel = "Timer"
    private var timerTargetMs = 0L
    private var timerCountDown = true

    // Notification alert state
    var notifActive = false; private set
    private var notifApp = ""; private var notifTitle = ""; private var notifText = ""
    private var notifIcon: Bitmap? = null
    private var notifActions: List<String> = emptyList()
    private val clearNotif = Runnable {
        notifActive = false
        setExpanded(false)
        requestLayout()
        invalidate()
    }

    // Custom font cache
    private var loadedFontKey = ""
    private var baseTypeface: Typeface = Typeface.DEFAULT
    private var boldTypeface: Typeface = Typeface.DEFAULT_BOLD

    // Animation & touch state
    private var k = 0f; private var expanded = false; private var big = false
    private var press = 0f; private var pop = 1f; private var scrub = -1f
    private var artAngle = 0f; private var lastFrameMs = 0L
    private var anim: ValueAnimator? = null; private var pressAnim: ValueAnimator? = null
    private var artAnim: ValueAnimator? = null; private var popAnim: ValueAnimator? = null
    @Volatile private var ext: FloatArray? = null
    @Volatile private var extTime = 0L
    private val agcPeak = FloatArray(4) { 28f }
    private val bars = FloatArray(4); private var bass = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val clip = Path(); private val edge = Path(); private val icon = Path()
    private val collapse = Runnable { if (!demo && !notifActive && !sysAlertActive) setExpanded(false) }
    private var x0 = 0f; private var y0 = 0f; private var longFired = false; private var zone = Z_BODY
    private val longPress = Runnable { longFired = true; buzz(); onAction("open") }

    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!fpsRunning) return
            if (fpsWindowStart == 0L) fpsWindowStart = frameTimeNanos
            fpsFrames++
            val elapsed = frameTimeNanos - fpsWindowStart
            if (elapsed >= 500_000_000L) {
                currentFps = ((fpsFrames * 1_000_000_000.0) / elapsed).roundToInt().coerceIn(1, 240)
                fpsFrames = 0
                fpsWindowStart = frameTimeNanos
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        syncFont()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateFpsLoop()
    }

    override fun onDetachedFromWindow() {
        fpsRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCb)
        super.onDetachedFromWindow()
    }

    private fun updateFpsLoop() {
        val want = isAttachedToWindow && (cfg.showFpsPill || expanded)
        if (want && !fpsRunning) {
            fpsRunning = true
            fpsFrames = 0
            fpsWindowStart = 0L
            Choreographer.getInstance().postFrameCallback(frameCb)
        } else if (!want && fpsRunning) {
            fpsRunning = false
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
    private fun accent(): Int = when (cfg.accent) {
        "violet" -> 0xFF7C5CFF.toInt()
        "mint" -> 0xFF3DDC97.toInt()
        "coral" -> 0xFFFF6B6B.toInt()
        "sky" -> 0xFF4DABF7.toInt()
        "gold" -> 0xFFFFD43B.toInt()
        "crimson" -> 0xFFFF4D6D.toInt()
        "white" -> Color.WHITE
        else -> artAccent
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

    // ---- public updates from service --------------------------------------------------------
    fun setDeviceTelemetry(route: DeviceTelemetry.AudioRoute, bat: Pair<Int, Boolean>) {
        deviceName = route.name
        deviceKind = route.kind
        volumePct = route.volumePct
        batteryPct = bat.first
        charging = bat.second
        invalidate()
    }

    fun setPlayerMeta(appName: String, appIcon: Bitmap?) {
        playerAppName = appName
        playerAppIcon = appIcon
        invalidate()
    }

    fun showSystemAlert(t: String, sub: String, color: Int, iconType: String = "bolt", durationMs: Long = 3200L) {
        if (notifActive || demo) return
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

    fun showNotification(app: String, t: String, text: String, iconBmp: Bitmap?, actions: List<String> = emptyList()) {
        notifApp = app
        notifTitle = t.ifBlank { app }
        notifText = text
        notifIcon = iconBmp
        notifActions = actions.take(3)
        sysAlertActive = false
        notifActive = true
        removeCallbacks(collapse)
        removeCallbacks(clearSysAlert)
        removeCallbacks(clearNotif)
        requestLayout()
        setExpanded(true)
        postDelayed(clearNotif, cfg.notifDuration.coerceIn(2, 12) * 1000L)
        invalidate()
    }

    fun setTrack(t: String, a: String, bmp: Bitmap?, dur: Long) {
        demo = false
        val changed = t != title
        if (changed || bmp !== art) {
            prevArt = art
            artAnim?.cancel(); artT = 0f
            artAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380; addUpdateListener { artT = it.animatedValue as Float; invalidate() }; start()
            }
        }
        title = t; artist = a; art = bmp; duration = dur
        bmp?.let {
            val hsv = FloatArray(3)
            Color.colorToHSV(Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0), hsv)
            hsv[1] = max(hsv[1], .5f); hsv[2] = max(hsv[2], .8f)
            artAccent = Color.HSVToColor(hsv)
        }
        if (changed && cfg.peek && !notifActive && !sysAlertActive) peek()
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
            if (was != playing) popButton()
        }
        if (now >= seekLockUntil) {
            basePos = s.position
            baseTime = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else now
        }
        speed = if (s.playbackSpeed > 0f) s.playbackSpeed else 1f
        invalidate()
    }

    /** Interactive demo mode so the island can be lined up and all controls tested without music playing. */
    fun setDemo(on: Boolean) {
        demo = on
        if (on) {
            notifActive = false
            sysAlertActive = false
            removeCallbacks(clearNotif)
            removeCallbacks(clearSysAlert)
            demoIdx = 0
            loadDemoTrack(0)
            removeCallbacks(collapse)
            setExpanded(true)
        } else {
            removeCallbacks(collapse)
        }
        invalidate()
    }

    private fun loadDemoTrack(idx: Int) {
        val (t, a, dur) = DEMO_TRACKS[idx]
        title = t; artist = a; art = null; duration = dur
        playing = true; basePos = 0L; baseTime = SystemClock.elapsedRealtime(); speed = 1f
        val demoAccents = intArrayOf(Color.rgb(124, 92, 255), Color.rgb(61, 220, 151), Color.rgb(77, 171, 247))
        artAccent = demoAccents[idx % demoAccents.size]
        popButton()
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
            if (raw > 1.2f) anySignal = true
            agcPeak[b] = max(raw, max(16f, agcPeak[b] * 0.992f))
            val norm = ((raw / agcPeak[b]) * cfg.vizGain).coerceIn(0f, 1f)
            out[b] = norm.pow(0.78f)
        }
        if (anySignal) {
            ext = out
            extTime = SystemClock.elapsedRealtime()
            postInvalidateOnAnimation()
        }
    }

    // ---- animation ---------------------------------------------------------------------------
    private fun setExpanded(e: Boolean) {
        if (expanded == e) return
        expanded = e; anim?.cancel()
        updateFpsLoop()
        if (e) {
            big = true
            requestLayout()
        }
        anim = ValueAnimator.ofFloat(k, if (e) 1f else 0f).apply {
            duration = 620; interpolator = SpringInterp()
            addUpdateListener { k = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) {
                    if (!cancelled && !expanded) {
                        big = false
                        requestLayout()
                    }
                }
            })
            start()
        }
    }

    private fun peek() { setExpanded(true); removeCallbacks(collapse); postDelayed(collapse, cfg.collapse * 1000L) }
    private fun scheduleCollapse() {
        removeCallbacks(collapse)
        if (expanded && !demo && !notifActive && !sysAlertActive) postDelayed(collapse, cfg.collapse * 1000L)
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

    override fun onMeasure(w: Int, h: Int) {
        if (big) setMeasuredDimension((wE() + dp(16f)).roundToInt(), (hE() + dp(16f)).roundToInt())
        else setMeasuredDimension((wC() + dp(8f)).roundToInt(), (hC() + dp(6f)).roundToInt())
    }

    // ---- touch: zones, scrubbing, swipes, long-press -------------------------------------------
    private fun zoneAt(x: Float, y: Float): Int {
        if (!expanded || notifActive || sysAlertActive) return Z_BODY
        val o = off()
        val localX = x - bodyLeft()
        return when {
            y >= o + dp(125f) -> Z_CTRL
            y in (o + dp(76f))..(o + dp(125f)) && duration > 0 -> Z_BAR
            y in (o + dp(12f))..(o + dp(80f)) && localX in dp(12f)..dp(84f) -> Z_ART
            else -> Z_BODY
        }
    }
    private fun fracAt(x: Float) = ((x - bodyLeft() - dp(20f)) / (bodyW() - dp(40f))).coerceIn(0f, 1f)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (expanded && !demo && cfg.outsideCollapse) {
                    if (notifActive) {
                        removeCallbacks(clearNotif)
                        notifActive = false
                    }
                    if (sysAlertActive) {
                        removeCallbacks(clearSysAlert)
                        sysAlertActive = false
                    }
                    setExpanded(false)
                }
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; longFired = false; removeCallbacks(collapse)
                zone = zoneAt(e.x, e.y); pressTo(1f)
                if (zone == Z_BODY && !notifActive && !sysAlertActive) postDelayed(longPress, 650)
                if (zone == Z_BAR) { scrub = fracAt(e.x); invalidate() }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - x0, e.y - y0) > dp(12f)) removeCallbacks(longPress)
                if (zone == Z_BAR) { scrub = fracAt(e.x); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress); pressTo(0f)
                val dx = e.x - x0; val dy = e.y - y0
                val moved = hypot(dx, dy) > dp(14f)

                if (sysAlertActive) {
                    buzz()
                    removeCallbacks(clearSysAlert)
                    sysAlertActive = false
                    setExpanded(false)
                    return true
                }

                if (notifActive) {
                    val o = off()
                    val count = notifActions.size
                    if (dy < -dp(28f)) {
                        buzz()
                        removeCallbacks(clearNotif)
                        notifActive = false
                        setExpanded(false)
                    } else if (!moved && count > 0 && e.y >= o + dp(104f)) {
                        val localX = (e.x - bodyLeft() - dp(14f)).coerceAtLeast(0f)
                        val slotW = (bodyW() - dp(28f)) / count
                        val idx = (localX / slotW).toInt().coerceIn(0, count - 1)
                        buzz()
                        removeCallbacks(clearNotif)
                        notifActive = false
                        setExpanded(false)
                        onNotifAction(idx)
                    } else if (!moved) {
                        buzz()
                        removeCallbacks(clearNotif)
                        notifActive = false
                        setExpanded(false)
                        onNotifTap()
                    }
                    return true
                }

                val o = off()
                val localX = e.x - bodyLeft()
                when {
                    zone == Z_BAR && !moved && e.y >= o + dp(108f) && localX > bodyW() - dp(68f) -> {
                        buzz()
                        scrub = -1f
                        val next = !cfg.remainingTime
                        Prefs.sp(context).edit().putBoolean("remainingTime", next).apply()
                        cfg = cfg.copy(remainingTime = next)
                    }
                    zone == Z_BAR && scrub >= 0f -> {
                        val tgt = (scrub * duration).toLong(); val now = SystemClock.elapsedRealtime()
                        onSeek(tgt); buzz()
                        basePos = tgt; baseTime = now; seekLockUntil = now + 1500L
                        scrub = -1f; invalidate()
                    }
                    zone == Z_CTRL && !moved -> controlTap(e.x)
                    zone == Z_ART && !moved -> { buzz(); onAction("open") }
                    !longFired -> released(e)
                }
                scheduleCollapse()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); pressTo(0f); scrub = -1f; scheduleCollapse() }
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
                    invalidate()
                }
                "next" -> {
                    demoIdx = (demoIdx + 1) % DEMO_TRACKS.size
                    loadDemoTrack(demoIdx)
                }
                "prev" -> {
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
            invalidate()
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
            abs(dx) > dp(48f) && abs(dx) > abs(dy) -> { buzz(); triggerAction(if (dx < 0) "next" else "prev") }
            dy > dp(36f) && !expanded -> setExpanded(true)
            dy < -dp(36f) && expanded -> setExpanded(false)
            !expanded -> setExpanded(true)
            else -> setExpanded(false)
        }
    }

    // ---- drawing helpers ------------------------------------------------------------------------
    private fun fitText(s: String, maxW: Float): String {
        if (maxW <= 0f || s.isEmpty()) return ""
        val n = p.breakText(s, true, maxW, null)
        return if (n >= s.length) s else s.take(max(0, n - 1)) + "…"
    }

    private fun applyTextShadow(enable: Boolean) {
        if (enable && cfg.bg == "transparent") {
            p.setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(200, 0, 0, 0))
        } else {
            p.clearShadowLayer()
        }
    }

    private fun tri(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int) {
        icon.reset(); icon.moveTo(cx + dir * s, cy); icon.lineTo(cx - dir * s, cy - s * 1.15f); icon.lineTo(cx - dir * s, cy + s * 1.15f)
        icon.close(); c.drawPath(icon, p)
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

    private fun drawViz(c: Canvas, cx: Float, cy: Float, mh: Float, t: Float, acc: Int, alpha: Int) {
        if (alpha <= 4) return
        val vw = dp(26f)
        p.color = Color.argb(alpha, Color.red(acc), Color.green(acc), Color.blue(acc))
        when (cfg.viz) {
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

    override fun onDraw(c: Canvas) {
        val sh = cfg.shape; val w = bodyW(); val h = bodyH()
        if (w <= 0f || h <= 0f) return
        val kc = k.coerceIn(0f, 1f); val acc = if (sysAlertActive) sysColor else accent()
        val o = off(); val wc = wC(); val hc = hC(); val gp = dp(cfg.gap)
        val rad = lerp(dp(sh.cr), dp(34f), kc).coerceAtMost(min(w, h) / 2)
        val nowMs = SystemClock.elapsedRealtime()
        val dt = if (lastFrameMs == 0L) 0f else ((nowMs - lastFrameMs) / 1000f).coerceIn(0f, 0.1f)
        lastFrameMs = nowMs
        val t = (nowMs % 3_600_000L) / 1000f

        if (playing && cfg.spinArt && !notifActive && !sysAlertActive) {
            artAngle = (artAngle + dt * 36f) % 360f
        } else if (!cfg.spinArt) {
            artAngle = 0f
        }

        val liveExt = if (nowMs - extTime < 450L) ext else null
        val attack = if (liveExt != null) 0.72f else 0.55f
        val release = if (liveExt != null) 0.24f else 0.16f
        for (i in 0..3) {
            val beatPulse = (0.5f + 0.5f * sin(t * 7.8f + i * 1.15f)).pow(2.2f)
            val sim = if (playing) (0.14f + 0.76f * beatPulse * cfg.vizGain).coerceIn(0.06f, 1f) else 0.06f
            val target = liveExt?.get(i) ?: sim
            bars[i] += (target - bars[i]) * (if (target > bars[i]) attack else release)
        }
        val rawBass = max(bars[0], (bars[0] + bars[1]) * 0.55f)
        bass += (rawBass - bass) * (if (rawBass > bass) 0.65f else 0.22f)

        val sc = (1f - .035f * press) * (1f + bass * .014f)
        c.save(); c.scale(sc, sc, width / 2f, 0f); c.translate(bodyLeft(), 0f)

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
                p.color = Color.rgb((Color.red(acc) * .22f).toInt(), (Color.green(acc) * .22f).toInt(), (Color.blue(acc) * .22f).toInt())
                c.drawPath(clip, p)
            }
            "glass" -> {
                p.color = Color.argb(205, 16, 18, 24)
                c.drawPath(clip, p)
                p.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(46, 255, 255, 255), Color.argb(4, 255, 255, 255), Shader.TileMode.CLAMP)
                c.drawPath(clip, p)
                p.shader = null
            }
            "neon" -> {
                p.color = Color.rgb(6, 6, 10)
                c.drawPath(clip, p)
                p.shader = LinearGradient(0f, 0f, w, h, Color.argb(55, Color.red(acc), Color.green(acc), Color.blue(acc)), Color.argb(12, Color.red(acc), Color.green(acc), Color.blue(acc)), Shader.TileMode.CLAMP)
                c.drawPath(clip, p)
                p.shader = null
            }
            else -> {
                p.color = Color.BLACK
                c.drawPath(clip, p)
            }
        }

        // border glow ring
        val glowBoost = if (cfg.bg == "neon") 1.45f else 1f
        val glowAlpha = ((48 + bass * 207) * cfg.glow * glowBoost).toInt().coerceIn(0, 255)
        if (glowAlpha > 2) {
            body(edge, dp(.85f), dp(.85f), w - dp(.85f), h - dp(.85f), rad)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(if (cfg.bg == "neon") 2.1f else 1.5f)
            p.color = Color.argb(glowAlpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawPath(edge, p)
        } else if (cfg.bg == "glass" || cfg.bg == "transparent") {
            body(edge, dp(.75f), dp(.75f), w - dp(.75f), h - dp(.75f), rad)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.1f)
            p.color = Color.argb(90, 255, 255, 255)
            c.drawPath(edge, p)
        }

        p.style = Paint.Style.FILL
        c.save(); c.clipPath(clip)

        // ---- SYSTEM HARDWARE ALERT PILL (CHARGING / RINGER / BATTERY) ------------------------
        if (sysAlertActive) {
            val s = lerp(dp(22f), dp(42f), kc)
            val ax = dp(16f)
            val ay = lerp((hc - s) / 2f, o + (h - o - s) / 2f, kc)
            p.color = Color.argb(52, Color.red(sysColor), Color.green(sysColor), Color.blue(sysColor))
            c.drawCircle(ax + s / 2f, ay + s / 2f, s / 2f, p)
            p.color = sysColor
            val cx = ax + s / 2f; val cy = ay + s / 2f; val r = s * 0.28f
            if (sysIconKind == "bell") {
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r * 0.7f), 180f, 180f, true, p)
                c.drawRect(cx - r, cy, cx + r, cy + r * 0.6f, p)
                c.drawCircle(cx, cy + r * 0.85f, r * 0.25f, p)
            } else {
                icon.reset()
                icon.moveTo(cx + r * 0.15f, cy - r * 1.15f)
                icon.lineTo(cx - r * 0.75f, cy + r * 0.1f)
                icon.lineTo(cx - r * 0.05f, cy + r * 0.1f)
                icon.lineTo(cx - r * 0.2f, cy + r * 1.15f)
                icon.lineTo(cx + r * 0.75f, cy - r * 0.1f)
                icon.lineTo(cx + r * 0.05f, cy - r * 0.1f)
                icon.close()
                c.drawPath(icon, p)
            }

            val tx = ax + s + dp(12f)
            val maxW = max(0f, w - tx - dp(16f))
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(15f); p.color = Color.WHITE
            c.drawText(fitText(sysTitle, maxW), tx, cy - dp(2f), p)
            p.typeface = boldTypeface; p.textSize = dp(12.5f); p.color = sysColor
            c.drawText(fitText(sysSub, maxW), tx, cy + dp(15f), p)
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // ---- NOTIFICATION BANNER MODE (2-line wrapped body + action pills) ------------------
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
            c.drawText(fitText(notifApp.uppercase(), maxW), tx, ay + dp(11f), p)

            p.typeface = boldTypeface; p.textSize = dp(14.5f)
            p.color = Color.WHITE
            c.drawText(fitText(notifTitle, maxW), tx, ay + dp(28f), p)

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
                c.drawText(line1, tx, ay + dp(45f), p)

                if (brk1 < cleanBody.length) {
                    val rest = cleanBody.substring(brk1).trimStart()
                    if (rest.isNotEmpty()) {
                        c.drawText(fitText(rest, maxW), tx, ay + dp(61f), p)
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
                    p.color = Color.argb((actAlpha * 0.16f).toInt(), 255, 255, 255)
                    c.drawRoundRect(bl, btnTop, bl + btnW, btnTop + btnH, dp(15f), dp(15f), p)
                    p.color = Color.argb(actAlpha, 255, 255, 255)
                    c.drawText(fitText(notifActions[i], btnW - dp(12f)), bl + btnW / 2f, btnTop + dp(19f), p)
                }
                p.textAlign = Paint.Align.LEFT
            }

            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // ---- ALBUM ART ----------------------------------------------------------------------
        val ca = dp(if (hasGap()) 22f else 24f)
        val axC = if (hasGap()) (wc - gp) / 4 - ca / 2 else dp(6f)
        val s = lerp(ca, dp(64f), kc); val ax = lerp(axC, dp(16f), kc); val ay = lerp((hc - ca) / 2, o + dp(16f), kc)
        val ar = if (cfg.spinArt) s / 2f else lerp(s / 2, dp(14f), kc)
        c.save(); edge.reset(); edge.addRoundRect(ax, ay, ax + s, ay + s, ar, ar, Path.Direction.CW); c.clipPath(edge)
        if (cfg.spinArt && artAngle != 0f) c.rotate(artAngle, ax + s / 2f, ay + s / 2f)
        val pa = prevArt
        if (artT < 1f && pa != null) { artLayer(c, pa, ax, ay, s, acc, 255); artLayer(c, art, ax, ay, s, acc, (artT * 255).toInt()) }
        else artLayer(c, art, ax, ay, s, acc, 255)
        c.restore()

        // ---- ACTIVE TIMER PILL (when no music is actively playing) --------------------------
        val timerMode = hasActiveTimer && !playing && !demo && kc < 0.35f
        if (timerMode) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(13f)
            p.color = acc
            val tStr = timerDisplay()
            val tx0 = ax + s + dp(10f)
            c.drawText(tStr, tx0, h / 2f + dp(4.5f), p)
            val tw0 = p.measureText(tStr)

            p.typeface = baseTypeface; p.textSize = dp(11.5f)
            p.color = Color.argb(215, 255, 255, 255)
            val rightKeep = if (cfg.showFpsPill) dp(48f) else dp(12f)
            val availLbl = max(0f, w - (tx0 + tw0 + dp(10f)) - rightKeep)
            if (availLbl > dp(16f)) {
                p.textAlign = Paint.Align.RIGHT
                c.drawText(fitText(timerLabel, availLbl), w - rightKeep, h / 2f + dp(4.2f), p)
                p.textAlign = Paint.Align.LEFT
            }
            if (cfg.showFpsPill) {
                p.typeface = boldTypeface; p.textSize = dp(10.5f)
                p.color = Color.rgb(80, 235, 160)
                p.textAlign = Paint.Align.RIGHT
                c.drawText("${currentFps}fps", w - dp(12f), h / 2f + dp(3.8f), p)
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            postInvalidateOnAnimation()
            return
        }

        // ---- COMPACT FPS PILL (when enabled & no music playing) ------------------------------
        val idleFpsMode = cfg.showFpsPill && !playing && !demo && title.isEmpty() && kc < 0.35f
        if (idleFpsMode) {
            applyTextShadow(true)
            p.typeface = boldTypeface; p.textSize = dp(12.5f)
            p.color = if (currentFps >= 55) Color.rgb(80, 235, 160) else Color.rgb(255, 180, 70)
            val fpsStr = "$currentFps FPS"
            val fpsX = ax + s + dp(10f)
            c.drawText(fpsStr, fpsX, h / 2f + dp(4.5f), p)
            val fpsW = p.measureText(fpsStr)

            p.typeface = baseTypeface; p.textSize = dp(11f)
            p.color = Color.argb(210, 255, 255, 255)
            val availDev = max(0f, w - (fpsX + fpsW + dp(12f)) - dp(12f))
            if (availDev > dp(16f)) {
                p.textAlign = Paint.Align.RIGHT
                c.drawText(fitText(deviceName, availDev), w - dp(12f), h / 2f + dp(4f), p)
                p.textAlign = Paint.Align.LEFT
            }
            applyTextShadow(false)
            c.restore(); c.restore()
            return
        }

        // ---- TITLE (MARQUEE WITH FONTMETRICS) + ARTIST + DEVICE/FPS BADGE --------------------
        val tx = ax + s + dp(10f)
        applyTextShadow(true)

        var fpsTagW = 0f
        val fpsTag = "${currentFps}fps"
        if (cfg.showFpsPill && kc < 0.35f) {
            p.typeface = boldTypeface; p.textSize = dp(10.5f)
            fpsTagW = p.measureText(fpsTag) + dp(14f)
        }

        val playerBadgeReserve = if (kc > 0.45f && (playerAppIcon != null || playerAppName.isNotEmpty())) dp(26f) else 0f
        val vizSpace = (if (!cfg.showVizCompact && kc < 0.25f) dp(14f) else lerp(dp(42f), dp(48f), kc)) + fpsTagW + playerBadgeReserve
        val maxW = max(0f, w - tx - vizSpace)
        val displayTitle = title.ifEmpty { "SettleIsland" }
        val ta = if (sh.text) 255 else (ss(.3f, .8f, kc) * 255).toInt()
        var marqueeActive = false

        if (ta > 4 && maxW > dp(12f)) {
            p.color = Color.argb(ta, 255, 255, 255); p.typeface = boldTypeface; p.textSize = lerp(dp(12.5f), dp(16.5f), kc)
            val ty = lerp(h / 2 + dp(4.5f), ay + dp(22f), kc)
            val tw = p.measureText(displayTitle)
            if (tw <= maxW) {
                c.drawText(displayTitle, tx, ty, p)
            } else {
                marqueeActive = true
                val gapW = dp(32f)
                val span = tw + gapW
                val shift = (t * dp(28f)) % span
                val fm = p.fontMetrics
                c.save()
                c.clipRect(tx, ty + fm.ascent - dp(4f), tx + maxW, ty + fm.descent + dp(4f))
                c.drawText(displayTitle, tx - shift, ty, p)
                c.drawText(displayTitle, tx - shift + span, ty, p)
                c.restore()
            }
        }

        // Compact FPS tag with clean padding beside visualizer
        if (cfg.showFpsPill && kc < 0.35f) {
            val fa = ((1f - kc / 0.35f) * 255).toInt()
            p.typeface = boldTypeface; p.textSize = dp(10.5f)
            p.color = Color.argb(fa, 80, 235, 160)
            p.textAlign = Paint.Align.RIGHT
            val rightAnchor = if (cfg.showVizCompact) w - dp(42f) else w - dp(14f)
            c.drawText(fpsTag, rightAnchor, hc / 2f + dp(3.8f), p)
            p.textAlign = Paint.Align.LEFT
        }

        val aa = ss(.25f, .7f, kc)
        if (aa > .01f && maxW > dp(12f)) {
            val pIcon = playerAppIcon
            if (pIcon != null && o == 0f) {
                val ps = dp(18f)
                val px = w - dp(18f) - ps
                val py = ay + dp(2f)
                p.alpha = (aa * 235).toInt()
                c.drawBitmap(pIcon, null, RectF(px, py, px + ps, py + ps), p)
                p.alpha = 255
            }

            p.typeface = baseTypeface; p.textSize = dp(13.5f); p.color = Color.argb((aa * 200).toInt(), 255, 255, 255)
            val showArtist = if (hasActiveTimer) "${timerLabel}: ${timerDisplay()}" else artist.ifEmpty { "Ready" }
            c.drawText(fitText(showArtist, maxW), tx, ay + dp(40f), p)

            if (cfg.showDeviceBadge || cfg.showFpsPill || cfg.showBattery) {
                val badgeY = ay + dp(58f)
                val rightLimit = w - dp(16f)
                p.typeface = boldTypeface; p.textSize = dp(10.5f)

                val batTxt = if (cfg.showBattery) "${if (charging) "⚡" else ""}$batteryPct%" else ""
                val batW = if (batTxt.isNotEmpty()) p.measureText(batTxt) + dp(8f) else 0f

                val fpsTxt = if (cfg.showFpsPill) "$currentFps FPS" else ""
                val fpsW = if (fpsTxt.isNotEmpty()) p.measureText(fpsTxt) + dp(8f) else 0f

                var bx = tx
                if (cfg.showDeviceBadge) {
                    val volSuffix = " • $volumePct%"
                    val fixedDevW = dp(13f) + p.measureText(volSuffix) + dp(8f)
                    val availForName = max(0f, rightLimit - bx - batW - fpsW - fixedDevW)
                    p.color = Color.argb((aa * 240).toInt(), Color.red(acc), Color.green(acc), Color.blue(acc))
                    drawDeviceIcon(c, bx + dp(5f), badgeY - dp(3.5f), dp(4.5f), deviceKind)
                    bx += dp(13f)
                    val fittedDev = if (availForName > dp(16f)) fitText(deviceName, availForName) else deviceName.take(6)
                    val devLabel = "$fittedDev$volSuffix"
                    c.drawText(devLabel, bx, badgeY, p)
                    bx += p.measureText(devLabel) + dp(8f)
                }
                if (cfg.showFpsPill && bx + fpsW - dp(8f) <= rightLimit) {
                    p.color = Color.argb((aa * 230).toInt(), 80, 235, 160)
                    c.drawText(fpsTxt, bx, badgeY, p)
                    bx += fpsW
                }
                if (cfg.showBattery && bx + batW - dp(8f) <= rightLimit) {
                    p.color = Color.argb((aa * 185).toInt(), 255, 255, 255)
                    c.drawText(batTxt, bx, badgeY, p)
                }
            }
        }
        applyTextShadow(false)

        // ---- VISUALIZER ---------------------------------------------------------------------
        val vw = dp(26f)
        val vxC = if (hasGap()) w - (wc - gp) / 4 else w - dp(14f) - vw / 2
        val vizAlpha = if (cfg.showVizCompact) 255 else (ss(.15f, .65f, kc) * 255).toInt()
        drawViz(c, lerp(vxC, w - dp(16f) - vw / 2, kc), lerp(hc / 2, if (o > 0) o / 2 else dp(44f), kc), lerp(dp(18f), dp(26f), kc), t, acc, vizAlpha)

        // ---- PROGRESS BAR + SCRUB TOOLTIP + TIMESTAMPS --------------------------------------
        val pg = ss(.35f, .8f, kc)
        if (pg > .01f) {
            val al = (pg * 255).toInt()
            val bx0 = dp(20f); val bx1 = w - dp(20f); val py = o + dp(96f)
            val ps = if (scrub >= 0f) (scrub * duration).toLong() else pos()
            val frac = if (scrub >= 0f) scrub else if (duration > 0) ps.toFloat() / duration else 0f
            val kx = bx0 + (bx1 - bx0) * frac
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(if (scrub >= 0f) 8f else 4f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(al / 4, 255, 255, 255); c.drawLine(bx0, py, bx1, py, p)
            p.color = Color.argb(al, Color.red(acc), Color.green(acc), Color.blue(acc)); c.drawLine(bx0, py, kx, py, p)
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
                c.drawText(tip, txTip + tw / 2f, tyTip + dp(14f), p)
                p.textAlign = Paint.Align.LEFT
            }

            applyTextShadow(true)
            p.typeface = baseTypeface; p.textSize = dp(10.5f); p.color = Color.argb(al * 3 / 4, 255, 255, 255)
            c.drawText(fmt(ps), bx0, py + dp(18f), p)
            val rightLabel = if (cfg.remainingTime && duration > 0) fmt(-(duration - ps)) else fmt(duration)
            p.textAlign = Paint.Align.RIGHT; c.drawText(rightLabel, bx1, py + dp(18f), p); p.textAlign = Paint.Align.LEFT
            applyTextShadow(false)
        }

        // ---- TRANSPORT CONTROLS -------------------------------------------------------------
        val cg = ss(.5f, 1f, kc)
        if (cg > .01f) {
            val al = (cg * 255).toInt()
            val cy = o + dp(150f) + (1f - cg) * dp(12f); val cx = w / 2; val q = dp(8f)

            p.style = Paint.Style.FILL
            p.color = Color.argb((al * 0.12f).toInt(), 255, 255, 255)
            c.drawCircle(cx - dp(72f), cy, dp(18f), p)
            c.drawCircle(cx + dp(72f), cy, dp(18f), p)

            p.color = Color.argb(al, 255, 255, 255)
            tri(c, cx - dp(72f) + dp(4f), cy, dp(7f), -1); c.drawRect(cx - dp(72f) - dp(8f), cy - dp(8f), cx - dp(72f) - dp(5f), cy + dp(8f), p)
            tri(c, cx + dp(72f) - dp(4f), cy, dp(7f), 1); c.drawRect(cx + dp(72f) + dp(5f), cy - dp(8f), cx + dp(72f) + dp(8f), cy + dp(8f), p)

            c.save(); val bs = (.82f + .18f * pop) * (1f - .06f * press); c.scale(bs, bs, cx, cy)
            c.drawCircle(cx, cy, dp(23f), p)
            p.color = Color.argb(al, 0, 0, 0)
            if (playing) {
                c.drawRoundRect(cx - q * .8f, cy - q, cx - q * .2f, cy + q, 2f, 2f, p)
                c.drawRoundRect(cx + q * .2f, cy - q, cx + q * .8f, cy + q, 2f, 2f, p)
            } else tri(c, cx + dp(1.5f), cy, q * .9f, 1)
            c.restore()
        }
        c.restore(); c.restore()
        if (playing || hasActiveTimer || marqueeActive || bars.any { it > .08f }) postInvalidateOnAnimation()
    }
}
