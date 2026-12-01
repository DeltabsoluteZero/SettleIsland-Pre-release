package com.settle.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.*

/** The island: one custom View that morphs between a compact shape and an expanded player. */
class IslandView(ctx: Context) : View(ctx) {
    var onAction: (String) -> Unit = {}
    var onSeek: (Long) -> Unit = {}
    var cfg: Prefs.Cfg = Prefs.read(ctx)
        set(v) { field = v; requestLayout(); invalidate() }

    private val d: Float get() = resources.displayMetrics.density * cfg.scale
    private fun dp(v: Float) = v * d
    private fun hasGap() = cfg.shape.gap > 0f
    private fun off() = if (hasGap()) dp(30f) else 0f
    private fun wC() = dp(if (hasGap()) cfg.gap + (cfg.shape.cw - cfg.shape.gap) else cfg.shape.cw)
    private fun hC() = dp(cfg.shape.ch)
    private fun wE() = min(dp(360f), resources.displayMetrics.widthPixels - 24 * resources.displayMetrics.density)
    private fun hE() = dp(172f) + off()

    private var title = ""; private var artist = ""; private var art: Bitmap? = null
    private var artAccent = Color.rgb(124, 92, 255)
    private var playing = false; private var duration = 0L; private var demo = false
    private var basePos = 0L; private var baseTime = 0L; private var speed = 1f
    private var k = 0f; private var expanded = false; private var anim: ValueAnimator? = null
    @Volatile private var ext: FloatArray? = null
    private val bars = FloatArray(4); private var bass = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val clip = Path(); private val edge = Path(); private val icon = Path()
    private val collapse = Runnable { setExpanded(false) }
    private var x0 = 0f; private var y0 = 0f; private var longFired = false
    private val longPress = Runnable { longFired = true; buzz(); onAction("open") }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun fmt(ms: Long) = "${ms / 60000}:${((ms / 1000) % 60).toString().padStart(2, '0')}"
    private fun buzz() { if (cfg.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    private fun accent(): Int = when (cfg.accent) {
        "violet" -> 0xFF7C5CFF.toInt(); "mint" -> 0xFF3DDC97.toInt(); "coral" -> 0xFFFF6B6B.toInt()
        "sky" -> 0xFF4DABF7.toInt(); "white" -> Color.WHITE; else -> artAccent
    }
    private fun pos(): Long {
        val now = SystemClock.elapsedRealtime()
        if (demo) return (now - baseTime) % duration
        val v = if (playing) basePos + ((now - baseTime) * speed).toLong() else basePos
        return if (duration > 0) v.coerceIn(0, duration) else max(v, 0)
    }

    fun setTrack(t: String, a: String, bmp: Bitmap?, dur: Long) {
        demo = false
        val changed = t != title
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
        playing = s.state == PlaybackState.STATE_PLAYING
        basePos = s.position; speed = s.playbackSpeed
        baseTime = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else SystemClock.elapsedRealtime()
        invalidate()
    }

    /** Demo mode so the island can be lined up with the camera without playing music. */
    fun setDemo(on: Boolean) {
        demo = on
        if (on) {
            title = "Preview Song"; artist = "SettleIsland"; art = null; playing = true
            duration = 215000; baseTime = SystemClock.elapsedRealtime(); speed = 1f
            peek()
        }
        invalidate()
    }

    /** FFT bytes from android.media.audiofx.Visualizer -> 4 bands (bass .. treble). */
    fun feed(f: ByteArray) {
        val n = f.size / 2
        val bands = arrayOf(1..2, 3..6, 7..14, 15..40)
        ext = FloatArray(4) { b ->
            var s = 0f; var c = 0
            for (i in bands[b]) if (i < n) { s += hypot(f[2 * i].toFloat(), f[2 * i + 1].toFloat()); c++ }
            if (c == 0) 0f else (s / c / 60f).coerceIn(0f, 1f)
        }
    }

    private fun setExpanded(e: Boolean) {
        if (expanded == e) return
        expanded = e; anim?.cancel()
        anim = ValueAnimator.ofFloat(k, if (e) 1f else 0f).apply {
            duration = 450; interpolator = OvershootInterpolator(1.15f)
            addUpdateListener { k = it.animatedValue as Float; requestLayout(); invalidate() }
            start()
        }
    }

    private fun peek() { setExpanded(true); removeCallbacks(collapse); postDelayed(collapse, cfg.collapse * 1000L) }
    private fun scheduleCollapse() { removeCallbacks(collapse); if (expanded) postDelayed(collapse, cfg.collapse * 1000L) }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(lerp(wC(), wE(), k).roundToInt(), lerp(hC(), hE(), k).roundToInt())

    // ---- gestures: tap, swipe, long-press -------------------------------------------------
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; longFired = false; removeCallbacks(collapse); postDelayed(longPress, 550) }
            MotionEvent.ACTION_MOVE -> if (hypot(e.x - x0, e.y - y0) > dp(12f)) removeCallbacks(longPress)
            MotionEvent.ACTION_UP -> { removeCallbacks(longPress); if (!longFired) released(e); scheduleCollapse() }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); scheduleCollapse() }
        }
        return true
    }

    private fun released(e: MotionEvent) {
        val dx = e.x - x0; val dy = e.y - y0
        when {
            abs(dx) > dp(48f) && abs(dx) > abs(dy) -> { buzz(); onAction(if (dx < 0) "next" else "prev") }
            dy > dp(36f) && !expanded -> setExpanded(true)
            dy < -dp(36f) && expanded -> setExpanded(false)
            !expanded -> setExpanded(true)
            else -> tapExpanded(e.x, e.y)
        }
    }

    private fun tapExpanded(x: Float, y: Float) {
        val o = off(); val cx = width / 2f
        when {
            abs(y - (o + dp(142f))) < dp(26f) -> when {
                abs(x - cx) < dp(26f) -> onAction("toggle")
                abs(x - (cx - dp(70f))) < dp(26f) -> onAction("prev")
                abs(x - (cx + dp(70f))) < dp(26f) -> onAction("next")
                else -> setExpanded(false)
            }
            abs(y - (o + dp(98f))) < dp(16f) && duration > 0 ->
                onSeek(((x - dp(20f)) / (width - dp(40f))).coerceIn(0f, 1f).times(duration).toLong())
            else -> setExpanded(false)
        }
    }

    // ---- drawing --------------------------------------------------------------------------
    private fun fit(s: String, w: Float): String {
        if (w <= 0) return ""
        val n = p.breakText(s, true, w, null)
        return if (n >= s.length) s else s.take(max(0, n - 1)) + "…"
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

    private fun drawViz(c: Canvas, cx: Float, cy: Float, mh: Float, t: Float, acc: Int) {
        val vw = dp(26f)
        p.color = acc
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
            else -> {
                val bw = dp(3.5f); val g = dp(2.5f); val x0 = cx - (4 * bw + 3 * g) / 2
                for (i in 0..3) {
                    val bh = max(dp(3f), bars[i] * mh); val x = x0 + i * (bw + g)
                    c.drawRoundRect(x, cy - bh / 2, x + bw, cy + bh / 2, bw / 2, bw / 2, p)
                }
            }
        }
    }

    override fun onDraw(c: Canvas) {
        val sh = cfg.shape; val w = width.toFloat(); val h = height.toFloat(); val kc = k.coerceIn(0f, 1f); val acc = accent()
        val o = off(); val wc = wC(); val hc = hC(); val gp = dp(cfg.gap)
        val rad = lerp(dp(sh.cr), dp(36f), kc).coerceAtMost(min(w, h) / 2)
        val t = SystemClock.elapsedRealtime() / 1000f
        for (i in 0..3) {
            val target = ext?.get(i) ?: if (playing) .3f + .3f * (.5f + .5f * sin(t * (3f + i * 1.7f) + i * 2f)) else .06f
            bars[i] += (target - bars[i]) * .25f
        }
        bass += ((bars[0] + bars[1]) / 2 - bass) * .3f

        // body + glow ring
        body(clip, 0f, 0f, w, h, rad)
        p.style = Paint.Style.FILL
        p.color = if (cfg.bg == "tint") Color.rgb((Color.red(acc) * .2f).toInt(), (Color.green(acc) * .2f).toInt(), (Color.blue(acc) * .2f).toInt()) else Color.BLACK
        c.drawPath(clip, p)
        body(edge, dp(.75f), dp(.75f), w - dp(.75f), h - dp(.75f), rad)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f)
        p.color = Color.argb((50 + bass * 205).toInt().coerceIn(0, 255), Color.red(acc), Color.green(acc), Color.blue(acc))
        c.drawPath(edge, p)
        p.style = Paint.Style.FILL
        c.save(); c.clipPath(clip)

        // album art
        val ca = dp(if (hasGap()) 22f else 24f)
        val axC = if (hasGap()) (wc - gp) / 4 - ca / 2 else dp(6f)
        val s = lerp(ca, dp(64f), kc); val ax = lerp(axC, dp(16f), kc); val ay = lerp((hc - ca) / 2, o + dp(16f), kc)
        val ar = lerp(s / 2, dp(14f), kc)
        c.save(); body(edge, ax, ay, ax + s, ay + s, ar); edge.reset(); edge.addRoundRect(ax, ay, ax + s, ay + s, ar, ar, Path.Direction.CW); c.clipPath(edge)
        val b = art
        if (b != null) c.drawBitmap(b, null, RectF(ax, ay, ax + s, ay + s), p) else { p.color = acc; c.drawRect(ax, ay, ax + s, ay + s, p) }
        c.restore()

        // title + artist (compact title only on the floating pill; the others keep the camera area clear)
        val tx = ax + s + dp(10f); val maxW = w - tx - lerp(dp(40f), dp(48f), kc)
        val ta = if (sh.text) 255 else (kc * kc * 255).toInt()
        if (ta > 4) {
            p.color = Color.argb(ta, 255, 255, 255); p.typeface = Typeface.DEFAULT_BOLD; p.textSize = lerp(dp(12.5f), dp(17f), kc)
            c.drawText(fit(title.ifEmpty { "Nothing playing" }, maxW), tx, lerp(h / 2 + dp(4.5f), ay + dp(26f), kc), p)
        }
        if (kc > .02f) {
            p.typeface = Typeface.DEFAULT; p.textSize = dp(14f); p.color = Color.argb((kc * 190).toInt(), 255, 255, 255)
            c.drawText(fit(artist, maxW), tx, ay + dp(46f), p)
        }

        // visualizer
        val vw = dp(26f)
        val vxC = if (hasGap()) w - (wc - gp) / 4 else w - dp(14f) - vw / 2
        val vcy = lerp(hc / 2, if (o > 0) o / 2 else dp(32f), kc)
        drawViz(c, lerp(vxC, w - dp(16f) - vw / 2, kc), vcy, lerp(dp(18f), dp(30f), kc), t, acc)

        // progress + controls
        if (kc > .02f) {
            val al = (kc * kc * 255).toInt()
            val x0 = dp(20f); val x1 = w - dp(20f); val py = o + dp(98f); val ps = pos()
            val kx = x0 + (x1 - x0) * (if (duration > 0) ps.toFloat() / duration else 0f)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(4f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(al / 4, 255, 255, 255); c.drawLine(x0, py, x1, py, p)
            p.color = Color.argb(al, Color.red(acc), Color.green(acc), Color.blue(acc)); c.drawLine(x0, py, kx, py, p)
            p.style = Paint.Style.FILL; p.color = Color.argb(al, 255, 255, 255); c.drawCircle(kx, py, dp(5f), p)
            p.textSize = dp(10.5f); p.color = Color.argb(al * 2 / 3, 255, 255, 255)
            c.drawText(fmt(ps), x0, py + dp(18f), p)
            p.textAlign = Paint.Align.RIGHT; c.drawText(fmt(duration), x1, py + dp(18f), p); p.textAlign = Paint.Align.LEFT

            val cy = o + dp(142f); val cx = w / 2; val q = dp(8f)
            p.color = Color.argb(al, 255, 255, 255)
            c.drawCircle(cx, cy, dp(22f), p)
            tri(c, cx - dp(70f) + dp(4f), cy, dp(7f), -1); c.drawRect(cx - dp(70f) - dp(8f), cy - dp(8f), cx - dp(70f) - dp(5f), cy + dp(8f), p)
            tri(c, cx + dp(70f) - dp(4f), cy, dp(7f), 1); c.drawRect(cx + dp(70f) + dp(5f), cy - dp(8f), cx + dp(70f) + dp(8f), cy + dp(8f), p)
            p.color = Color.argb(al, 0, 0, 0)
            if (playing) {
                c.drawRoundRect(cx - q * .8f, cy - q, cx - q * .2f, cy + q, 2f, 2f, p)
                c.drawRoundRect(cx + q * .2f, cy - q, cx + q * .8f, cy + q, 2f, 2f, p)
            } else tri(c, cx + dp(1.5f), cy, q * .9f, 1)
        }
        c.restore()
        if (playing || demo || bars.any { it > .08f }) postInvalidateOnAnimation()
    }
}
