package com.settle.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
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
 * The island. The overlay window resizes atomically via ViewRootImpl layout traversal
 * when state changes, keeping the spring morph centered and touches accurate.
 */
class IslandView(ctx: Context) : View(ctx) {
    var onAction: (String) -> Unit = {}
    var onSeek: (Long) -> Unit = {}
    var cfg: Prefs.Cfg = Prefs.read(ctx)
        set(v) { field = v; requestLayout(); invalidate() }

    private companion object {
        const val Z_BODY = 0
        const val Z_BAR = 1
        const val Z_CTRL = 2
        const val Z_ART = 3
        const val Z_TIME = 4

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
    private fun wC() = dp(if (hasGap()) cfg.gap + (cfg.shape.cw - cfg.shape.gap) else cfg.shape.cw)
    private fun hC() = dp(cfg.shape.ch)
    private fun wE() = min(dp(360f), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    private fun hE() = dp(188f) + off()
    private fun bodyW() = min(lerp(wC(), wE(), k), width.toFloat())
    private fun bodyH() = min(lerp(hC(), hE(), k), height.toFloat())
    private fun bodyLeft() = (width - bodyW()) / 2f

    private var title = ""; private var artist = ""
    private var art: Bitmap? = null; private var prevArt: Bitmap? = null; private var artT = 1f
    private var artAccent = Color.rgb(124, 92, 255)
    private var playing = false; private var duration = 0L; private var demo = false; private var demoIdx = 0
    private var basePos = 0L; private var baseTime = 0L; private var speed = 1f
    private var k = 0f; private var expanded = false; private var big = false
    private var press = 0f; private var pop = 1f; private var scrub = -1f
    private var artAngle = 0f; private var lastFrameMs = 0L
    private var anim: ValueAnimator? = null; private var pressAnim: ValueAnimator? = null
    private var artAnim: ValueAnimator? = null; private var popAnim: ValueAnimator? = null
    @Volatile private var ext: FloatArray? = null
    @Volatile private var extTime = 0L
    private val bars = FloatArray(4); private var bass = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val clip = Path(); private val edge = Path(); private val icon = Path()
    private val collapse = Runnable { if (!demo) setExpanded(false) }
    private var x0 = 0f; private var y0 = 0f; private var longFired = false; private var zone = Z_BODY
    private val longPress = Runnable { longFired = true; buzz(); onAction("open") }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    private fun fmt(ms: Long): String {
        val neg = ms < 0
        val a = abs(ms)
        return "${if (neg) "-" else ""}${a / 60000}:${((a / 1000) % 60).toString().padStart(2, '0')}"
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

    // ---- data from the service --------------------------------------------------------------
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
        if (changed && cfg.peek) peek()
        invalidate()
    }

    fun setPlayback(s: PlaybackState?) {
        if (s == null) return
        demo = false
        val was = playing
        playing = s.state == PlaybackState.STATE_PLAYING || s.state == PlaybackState.STATE_BUFFERING
        basePos = s.position; speed = if (s.playbackSpeed > 0f) s.playbackSpeed else 1f
        baseTime = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else SystemClock.elapsedRealtime()
        if (was != playing) popButton()
        invalidate()
    }

    /** Interactive demo mode so the island can be lined up and all controls tested without music playing. */
    fun setDemo(on: Boolean) {
        demo = on
        if (on) {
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

    /** FFT bytes from android.media.audiofx.Visualizer -> 4 bands (ignores silent/blocked OEM buffers). */
    fun feed(f: ByteArray) {
        val n = f.size / 2
        val bands = arrayOf(1..2, 3..6, 7..14, 15..40)
        val out = FloatArray(4) { b ->
            var s = 0f; var c = 0
            for (i in bands[b]) if (i < n) { s += hypot(f[2 * i].toFloat(), f[2 * i + 1].toFloat()); c++ }
            if (c == 0) 0f else (s / c / 60f).coerceIn(0f, 1f)
        }
        if ((out.maxOrNull() ?: 0f) > 0.02f) {
            ext = out
            extTime = SystemClock.elapsedRealtime()
        }
    }

    // ---- animation ---------------------------------------------------------------------------
    private fun setExpanded(e: Boolean) {
        if (expanded == e) return
        expanded = e; anim?.cancel()
        if (e) {
            big = true
            requestLayout()
        }
        anim = ValueAnimator.ofFloat(k, if (e) 1f else 0f).apply {
            duration = 650; interpolator = SpringInterp()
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
        if (expanded && !demo) postDelayed(collapse, cfg.collapse * 1000L)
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
        if (!expanded) return Z_BODY
        val o = off()
        val localX = x - bodyLeft()
        return when {
            y >= o + dp(118f) -> Z_CTRL
            y in (o + dp(104f))..(o + dp(118f)) && localX > bodyW() - dp(72f) && duration > 0 -> Z_TIME
            y in (o + dp(80f))..(o + dp(118f)) && duration > 0 -> Z_BAR
            y in (o + dp(12f))..(o + dp(82f)) && localX in dp(12f)..dp(84f) -> Z_ART
            else -> Z_BODY
        }
    }
    private fun fracAt(x: Float) = ((x - bodyLeft() - dp(20f)) / (bodyW() - dp(40f))).coerceIn(0f, 1f)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> { if (expanded && !demo && cfg.outsideCollapse) setExpanded(false); return false }
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; longFired = false; removeCallbacks(collapse)
                zone = zoneAt(e.x, e.y); pressTo(1f)
                if (zone == Z_BODY) postDelayed(longPress, 650)
                if (zone == Z_BAR) { scrub = fracAt(e.x); invalidate() }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - x0, e.y - y0) > dp(12f)) removeCallbacks(longPress)
                if (zone == Z_BAR) { scrub = fracAt(e.x); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress); pressTo(0f)
                val moved = hypot(e.x - x0, e.y - y0) > dp(14f)
                when {
                    zone == Z_BAR && scrub >= 0f -> {
                        val tgt = (scrub * duration).toLong(); val now = SystemClock.elapsedRealtime()
                        onSeek(tgt); buzz()
                        basePos = tgt; baseTime = now
                        scrub = -1f; invalidate()
                    }
                    zone == Z_CTRL -> controlTap(e.x)
                    zone == Z_ART && !moved -> { buzz(); onAction("open") }
                    zone == Z_TIME && !moved -> {
                        buzz()
                        val next = !cfg.remainingTime
                        Prefs.sp(context).edit().putBoolean("remainingTime", next).apply()
                        cfg = cfg.copy(remainingTime = next)
                    }
                    !longFired -> released(e)
                }
                scheduleCollapse()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); pressTo(0f); scrub = -1f; scheduleCollapse() }
        }
        return true
    }

    private fun triggerAction(act: String) {
        if (demo) {
            val now = SystemClock.elapsedRealtime()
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
        onAction(act)
    }

    /** The control row never misses: the nearest of prev / play / next always gets the tap. */
    private fun controlTap(x: Float) {
        buzz()
        val rel = (x - bodyLeft()) - bodyW() / 2
        when {
            abs(rel) <= dp(42f) -> { triggerAction("toggle"); popButton() }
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

    // ---- drawing --------------------------------------------------------------------------------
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
                val r = dp(4f) + bass * (mh * 0.38f)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.2f)
                c.drawCircle(cx, cy, r, p)
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, dp(2.4f) + bars[2] * dp(2.2f), p)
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

    override fun onDraw(c: Canvas) {
        val sh = cfg.shape; val w = bodyW(); val h = bodyH()
        if (w <= 0f || h <= 0f) return
        val kc = k.coerceIn(0f, 1f); val acc = accent()
        val o = off(); val wc = wC(); val hc = hC(); val gp = dp(cfg.gap)
        val rad = lerp(dp(sh.cr), dp(36f), kc).coerceAtMost(min(w, h) / 2)
        val nowMs = SystemClock.elapsedRealtime()
        val dt = if (lastFrameMs == 0L) 0f else ((nowMs - lastFrameMs) / 1000f).coerceIn(0f, 0.1f)
        lastFrameMs = nowMs
        val t = nowMs / 1000f

        if (playing && cfg.spinArt) {
            artAngle = (artAngle + dt * 36f) % 360f
        } else if (!cfg.spinArt) {
            artAngle = 0f
        }

        val liveExt = if (nowMs - extTime < 400L) ext else null
        for (i in 0..3) {
            val sim = if (playing) .28f + .62f * (.5f + .5f * sin(t * (3.4f + i * 1.8f) + i * 1.9f)) * (.65f + .35f * cos(t * 2.1f - i)) else .06f
            val target = liveExt?.get(i) ?: sim
            bars[i] += (target - bars[i]) * (if (target > bars[i]) .55f else .14f)
        }
        bass += ((bars[0] + bars[1]) / 2 - bass) * .3f

        val sc = (1f - .035f * press) * (1f + bass * .012f)
        c.save(); c.scale(sc, sc, width / 2f, 0f); c.translate(bodyLeft(), 0f)

        // body background
        body(clip, 0f, 0f, w, h, rad)
        p.style = Paint.Style.FILL
        when (cfg.bg) {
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
        val glowAlpha = ((45 + bass * 210) * cfg.glow * glowBoost).toInt().coerceIn(0, 255)
        if (glowAlpha > 2) {
            body(edge, dp(.85f), dp(.85f), w - dp(.85f), h - dp(.85f), rad)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(if (cfg.bg == "neon") 2.1f else 1.5f)
            p.color = Color.argb(glowAlpha, Color.red(acc), Color.green(acc), Color.blue(acc))
            c.drawPath(edge, p)
        } else if (cfg.bg == "glass") {
            body(edge, dp(.75f), dp(.75f), w - dp(.75f), h - dp(.75f), rad)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f)
            p.color = Color.argb(55, 255, 255, 255)
            c.drawPath(edge, p)
        }

        p.style = Paint.Style.FILL
        c.save(); c.clipPath(clip)

        // album art (cross-fades + optional vinyl spin)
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

        // title (with smooth circular marquee if longer than available width) + artist
        val tx = ax + s + dp(10f)
        val vizSpace = if (!cfg.showVizCompact && kc < 0.25f) dp(14f) else lerp(dp(40f), dp(48f), kc)
        val maxW = max(0f, w - tx - vizSpace)
        val displayTitle = title.ifEmpty { "Nothing playing" }
        val ta = if (sh.text) 255 else (ss(.3f, .8f, kc) * 255).toInt()
        var marqueeActive = false
        if (ta > 4 && maxW > dp(12f)) {
            p.color = Color.argb(ta, 255, 255, 255); p.typeface = Typeface.DEFAULT_BOLD; p.textSize = lerp(dp(12.5f), dp(17f), kc)
            val ty = lerp(h / 2 + dp(4.5f), ay + dp(26f), kc)
            val tw = p.measureText(displayTitle)
            if (tw <= maxW) {
                c.drawText(displayTitle, tx, ty, p)
            } else {
                marqueeActive = true
                val gapW = dp(32f)
                val span = tw + gapW
                val shift = (t * dp(26f)) % span
                c.save()
                c.clipRect(tx, ty - dp(20f), tx + maxW, ty + dp(8f))
                c.drawText(displayTitle, tx - shift, ty, p)
                c.drawText(displayTitle, tx - shift + span, ty, p)
                c.restore()
            }
        }
        val aa = ss(.25f, .7f, kc)
        if (aa > .01f && maxW > dp(12f)) {
            p.typeface = Typeface.DEFAULT; p.textSize = dp(14f); p.color = Color.argb((aa * 190).toInt(), 255, 255, 255)
            val n = p.breakText(artist, true, maxW, null)
            val fitArtist = if (n >= artist.length) artist else artist.take(max(0, n - 1)) + "…"
            c.drawText(fitArtist, tx, ay + dp(46f), p)
        }

        // visualizer
        val vw = dp(26f)
        val vxC = if (hasGap()) w - (wc - gp) / 4 else w - dp(14f) - vw / 2
        val vizAlpha = if (cfg.showVizCompact) 255 else (ss(.15f, .65f, kc) * 255).toInt()
        drawViz(c, lerp(vxC, w - dp(16f) - vw / 2, kc), lerp(hc / 2, if (o > 0) o / 2 else dp(32f), kc), lerp(dp(18f), dp(30f), kc), t, acc, vizAlpha)

        // progress bar + timestamps
        val pg = ss(.35f, .8f, kc)
        if (pg > .01f) {
            val al = (pg * 255).toInt()
            val bx0 = dp(20f); val bx1 = w - dp(20f); val py = o + dp(98f)
            val ps = if (scrub >= 0f) (scrub * duration).toLong() else pos()
            val frac = if (scrub >= 0f) scrub else if (duration > 0) ps.toFloat() / duration else 0f
            val kx = bx0 + (bx1 - bx0) * frac
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(if (scrub >= 0f) 6f else 4f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(al / 4, 255, 255, 255); c.drawLine(bx0, py, bx1, py, p)
            p.color = Color.argb(al, Color.red(acc), Color.green(acc), Color.blue(acc)); c.drawLine(bx0, py, kx, py, p)
            p.style = Paint.Style.FILL; p.color = Color.argb(al, 255, 255, 255); c.drawCircle(kx, py, dp(if (scrub >= 0f) 8f else 5f), p)
            p.typeface = Typeface.DEFAULT; p.textSize = dp(10.5f); p.color = Color.argb(al * 2 / 3, 255, 255, 255)
            c.drawText(fmt(ps), bx0, py + dp(18f), p)
            val rightLabel = if (cfg.remainingTime && duration > 0) fmt(-(duration - ps)) else fmt(duration)
            p.textAlign = Paint.Align.RIGHT; c.drawText(rightLabel, bx1, py + dp(18f), p); p.textAlign = Paint.Align.LEFT
        }

        // transport controls
        val cg = ss(.5f, 1f, kc)
        if (cg > .01f) {
            val al = (cg * 255).toInt()
            val cy = o + dp(144f) + (1f - cg) * dp(12f); val cx = w / 2; val q = dp(8f)
            p.color = Color.argb(al, 255, 255, 255)
            tri(c, cx - dp(72f) + dp(4f), cy, dp(7f), -1); c.drawRect(cx - dp(72f) - dp(8f), cy - dp(8f), cx - dp(72f) - dp(5f), cy + dp(8f), p)
            tri(c, cx + dp(72f) - dp(4f), cy, dp(7f), 1); c.drawRect(cx + dp(72f) + dp(5f), cy - dp(8f), cx + dp(72f) + dp(8f), cy + dp(8f), p)
            c.save(); val bs = (.82f + .18f * pop) * (1f - .06f * press); c.scale(bs, bs, cx, cy)
            c.drawCircle(cx, cy, dp(22f), p)
            p.color = Color.argb(al, 0, 0, 0)
            if (playing) {
                c.drawRoundRect(cx - q * .8f, cy - q, cx - q * .2f, cy + q, 2f, 2f, p)
                c.drawRoundRect(cx + q * .2f, cy - q, cx + q * .8f, cy + q, 2f, 2f, p)
            } else tri(c, cx + dp(1.5f), cy, q * .9f, 1)
            c.restore()
        }
        c.restore(); c.restore()
        if (playing || marqueeActive || bars.any { it > .08f }) postInvalidateOnAnimation()
    }
}
