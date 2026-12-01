package com.settle.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.*

/** The island: one custom View that morphs between a compact pill and an expanded player. */
class IslandView(ctx: Context) : View(ctx) {
    var onAction: (String) -> Unit = {}
    var onSeek: (Long) -> Unit = {}

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private val wC get() = dp(200f)
    private val hC get() = dp(36f)
    private val wE get() = min(dp(360f), resources.displayMetrics.widthPixels - dp(24f))
    private val hE get() = dp(172f)

    private var title = ""; private var artist = ""; private var art: Bitmap? = null
    private var accent = Color.rgb(124, 92, 255)
    private var playing = false; private var duration = 0L
    private var basePos = 0L; private var baseTime = 0L; private var speed = 1f
    private var k = 0f; private var expanded = false; private var anim: ValueAnimator? = null
    @Volatile private var ext: FloatArray? = null
    private val bars = FloatArray(4); private var bass = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val clip = Path(); private val icon = Path()
    private val collapse = Runnable { setExpanded(false) }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun fmt(ms: Long) = "${ms / 60000}:${((ms / 1000) % 60).toString().padStart(2, '0')}"
    private fun pos(): Long {
        val v = if (playing) basePos + ((SystemClock.elapsedRealtime() - baseTime) * speed).toLong() else basePos
        return if (duration > 0) v.coerceIn(0, duration) else max(v, 0)
    }

    fun setTrack(t: String, a: String, bmp: Bitmap?, dur: Long) {
        val changed = t != title
        title = t; artist = a; art = bmp; duration = dur
        bmp?.let {
            val hsv = FloatArray(3)
            Color.colorToHSV(Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0), hsv)
            hsv[1] = max(hsv[1], .5f); hsv[2] = max(hsv[2], .8f)
            accent = Color.HSVToColor(hsv)
        }
        if (changed) peek()
        invalidate()
    }

    fun setPlayback(s: PlaybackState?) {
        if (s == null) return
        playing = s.state == PlaybackState.STATE_PLAYING
        basePos = s.position; speed = s.playbackSpeed
        baseTime = if (s.lastPositionUpdateTime > 0) s.lastPositionUpdateTime else SystemClock.elapsedRealtime()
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

    private fun peek() { setExpanded(true); removeCallbacks(collapse); postDelayed(collapse, 3500) }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(lerp(wC, wE, k).roundToInt(), lerp(hC, hE, k).roundToInt())

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> removeCallbacks(collapse)
            MotionEvent.ACTION_UP -> {
                var stay = true
                if (!expanded) setExpanded(true) else {
                    val x = e.x; val y = e.y; val cx = width / 2f
                    if (abs(y - dp(142f)) < dp(26f)) {
                        when {
                            abs(x - cx) < dp(26f) -> onAction("toggle")
                            abs(x - (cx - dp(70f))) < dp(26f) -> onAction("prev")
                            abs(x - (cx + dp(70f))) < dp(26f) -> onAction("next")
                            else -> stay = false
                        }
                    } else if (abs(y - dp(98f)) < dp(16f) && duration > 0) {
                        onSeek(((x - dp(20f)) / (width - dp(40f))).coerceIn(0f, 1f).times(duration).toLong())
                    } else stay = false
                }
                if (stay) postDelayed(collapse, 6000) else setExpanded(false)
            }
            MotionEvent.ACTION_CANCEL -> postDelayed(collapse, 3000)
        }
        return true
    }

    private fun fit(s: String, w: Float): String {
        if (w <= 0) return ""
        val n = p.breakText(s, true, w, null)
        return if (n >= s.length) s else s.take(max(0, n - 1)) + "…"
    }

    private fun tri(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int) {
        icon.reset(); icon.moveTo(cx + dir * s, cy); icon.lineTo(cx - dir * s, cy - s * 1.15f); icon.lineTo(cx - dir * s, cy + s * 1.15f)
        icon.close(); c.drawPath(icon, p)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val kc = k.coerceIn(0f, 1f)
        val r = min(h / 2, lerp(h / 2, dp(36f), kc))
        val t = SystemClock.elapsedRealtime() / 1000f
        for (i in 0..3) {
            val target = ext?.get(i) ?: if (playing) .3f + .3f * (.5f + .5f * sin(t * (3f + i * 1.7f) + i * 2f)) else .06f
            bars[i] += (target - bars[i]) * .25f
        }
        bass += ((bars[0] + bars[1]) / 2 - bass) * .3f

        p.style = Paint.Style.FILL; p.color = Color.BLACK
        c.drawRoundRect(0f, 0f, w, h, r, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f)
        p.color = Color.argb((50 + bass * 205).toInt().coerceIn(0, 255), Color.red(accent), Color.green(accent), Color.blue(accent))
        c.drawRoundRect(dp(.75f), dp(.75f), w - dp(.75f), h - dp(.75f), r, r, p)

        clip.reset(); clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        p.style = Paint.Style.FILL

        // album art
        val s = lerp(dp(24f), dp(64f), kc); val ax = lerp(dp(6f), dp(16f), kc); val ay = lerp((hC - dp(24f)) / 2, dp(16f), kc)
        val ar = lerp(s / 2, dp(14f), kc)
        c.save(); clip.reset(); clip.addRoundRect(ax, ay, ax + s, ay + s, ar, ar, Path.Direction.CW); c.clipPath(clip)
        val b = art
        if (b != null) c.drawBitmap(b, null, RectF(ax, ay, ax + s, ay + s), p) else { p.color = accent; c.drawRect(ax, ay, ax + s, ay + s, p) }
        c.restore()

        // title + artist
        val tx = ax + s + dp(10f); val maxW = w - tx - lerp(dp(40f), dp(48f), kc)
        p.color = Color.WHITE; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = lerp(dp(12.5f), dp(17f), kc)
        c.drawText(fit(title.ifEmpty { "Nothing playing" }, maxW), tx, lerp(h / 2 + dp(4.5f), ay + dp(26f), kc), p)
        if (kc > .02f) {
            p.typeface = Typeface.DEFAULT; p.textSize = dp(14f); p.color = Color.argb((kc * 190).toInt(), 255, 255, 255)
            c.drawText(fit(artist, maxW), tx, ay + dp(46f), p)
        }

        // beat bars
        val bw = dp(3.5f); val gap = dp(2.5f); val bx = w - dp(14f) - (4 * bw + 3 * gap)
        val by = lerp(h / 2, dp(32f), kc); val mh = lerp(dp(18f), dp(30f), kc)
        p.color = accent
        for (i in 0..3) {
            val bh = max(dp(3f), bars[i] * mh); val x = bx + i * (bw + gap)
            c.drawRoundRect(x, by - bh / 2, x + bw, by + bh / 2, bw / 2, bw / 2, p)
        }

        // progress + controls
        if (kc > .02f) {
            val al = (kc * kc * 255).toInt()
            val x0 = dp(20f); val x1 = w - dp(20f); val py = dp(98f); val ps = pos()
            val kx = x0 + (x1 - x0) * (if (duration > 0) ps.toFloat() / duration else 0f)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(4f); p.strokeCap = Paint.Cap.ROUND
            p.color = Color.argb(al / 4, 255, 255, 255); c.drawLine(x0, py, x1, py, p)
            p.color = Color.argb(al, Color.red(accent), Color.green(accent), Color.blue(accent)); c.drawLine(x0, py, kx, py, p)
            p.style = Paint.Style.FILL; p.color = Color.argb(al, 255, 255, 255); c.drawCircle(kx, py, dp(5f), p)
            p.textSize = dp(10.5f); p.color = Color.argb(al * 2 / 3, 255, 255, 255)
            c.drawText(fmt(ps), x0, py + dp(18f), p)
            p.textAlign = Paint.Align.RIGHT; c.drawText(fmt(duration), x1, py + dp(18f), p); p.textAlign = Paint.Align.LEFT

            val cy = dp(142f); val cx = w / 2; val q = dp(8f)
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
        if (playing || bars.any { it > .08f }) postInvalidateOnAnimation()
    }
}
