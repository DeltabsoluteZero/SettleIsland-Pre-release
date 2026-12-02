package com.settle.island

import android.graphics.*
import kotlin.math.*

/**
 * Liquid Glass renderer (iOS 26 style): frosted translucent body, drifting caustic colour blobs,
 * chromatic refraction rim, rotating specular highlights and glass "lens" buttons.
 * Everything is clipped to the island body, so nothing leaks outside the pill.
 */
object LiquidGlass {
    private const val CLEAR = Color.TRANSPARENT
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val m = Matrix()
    private val rectF = RectF()

    private fun argb(a: Float, c: Int): Int =
        Color.argb(a.toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    /** Push a colour towards a vivid, luminous version (glass looks best with saturated light). */
    private fun vivid(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        if (hsv[1] > 0.10f) hsv[1] = max(hsv[1], 0.62f)
        hsv[2] = max(hsv[2], 0.88f)
        return Color.HSVToColor(hsv)
    }

    // ---- cached shaders (re-used every frame; only their local matrix changes) ----------------
    private val blobKey = LongArray(3)
    private val blobSh = arrayOfNulls<RadialGradient>(3)

    private fun blob(i: Int, color: Int, alpha: Int, r: Float): RadialGradient {
        val key = (color.toLong() and 0xFFFFFFFFL) * 1_000_003L + alpha * 7919L + r.toBits().toLong()
        val old = blobSh[i]
        if (old != null && blobKey[i] == key) return old
        val g = RadialGradient(
            0f, 0f, r,
            intArrayOf(argb(alpha.toFloat(), color), argb(alpha * 0.42f, color), CLEAR),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        blobSh[i] = g; blobKey[i] = key
        return g
    }

    private var sweep: SweepGradient? = null
    private var sweepW = -1f
    private var sweepH = -1f

    private fun sweepShader(w: Float, h: Float): SweepGradient {
        val s = sweep
        if (s != null && sweepW == w && sweepH == h) return s
        val g = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(CLEAR, Color.argb(150, 190, 235, 255), CLEAR, CLEAR, Color.WHITE, Color.argb(120, 255, 255, 255), CLEAR, CLEAR),
            floatArrayOf(0f, 0.10f, 0.20f, 0.52f, 0.615f, 0.66f, 0.74f, 1f)
        )
        sweep = g; sweepW = w; sweepH = h
        return g
    }

    /**
     * Draws the whole glass body. [body] must already hold the island outline path.
     * [glint] (0..1) is how fast the island is morphing right now: it makes a shine sweep across the glass.
     */
    fun drawBody(
        c: Canvas, p: Paint, body: Path, w: Float, h: Float, d: Float,
        acc: Int, acc2: Int, t: Float, dim: Float,
        opacityPct: Int, glint: Float, press: Float
    ) {
        val op = opacityPct.coerceIn(4, 90) / 100f
        val va = vivid(acc)
        val vb = vivid(acc2)
        val g = glint.coerceIn(0f, 1f)
        val oldCap = p.strokeCap

        c.save()
        c.clipPath(body)
        p.style = Paint.Style.FILL
        p.maskFilter = null

        // 1. frosted base: light on top, smoky in the middle, tinted at the bottom
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                argb((14f + op * 58f) * dim, Color.rgb(236, 244, 255)),
                argb((30f + op * 66f) * dim, Color.rgb(10, 13, 22)),
                argb((12f + op * 42f) * dim, Color.rgb(Color.red(vb) / 4, Color.green(vb) / 4, Color.blue(vb) / 3))
            ),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // 2. drifting caustic colour blobs, blended with SCREEN so they glow like light through glass
        val r = max(w * 0.56f, 46f * d)
        val aBlob = (58f + op * 64f) * dim
        p.xfermode = screen
        m.setTranslate(w * (0.20f + 0.14f * sin(t * 0.65f)), h * (0.60f + 0.30f * cos(t * 0.85f)))
        val sa = blob(0, va, aBlob.toInt(), r); sa.setLocalMatrix(m); p.shader = sa
        c.drawRect(0f, 0f, w, h, p)
        m.setTranslate(w * (0.82f + 0.12f * cos(t * 0.55f)), h * (0.42f + 0.32f * sin(t * 0.78f)))
        val sb = blob(1, vb, (aBlob * 0.9f).toInt(), r); sb.setLocalMatrix(m); p.shader = sb
        c.drawRect(0f, 0f, w, h, p)
        m.setTranslate(w * (0.50f + 0.30f * sin(t * 0.42f + 1.3f)), h * (0.18f + 0.10f * cos(t * 0.60f)))
        val sc = blob(2, Color.rgb(200, 232, 255), (34f * dim + op * 24f).toInt(), r * 0.7f); sc.setLocalMatrix(m); p.shader = sc
        c.drawRect(0f, 0f, w, h, p)
        p.xfermode = null
        p.shader = null

        // 3. calm pocket in the middle so white text stays crisp
        p.shader = RadialGradient(
            w * 0.5f, h * 0.52f, max(w * 0.6f, 34f * d),
            intArrayOf(argb(20f + op * 40f, Color.rgb(4, 8, 16)), CLEAR),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // 4. inner refraction glow: thick at the very edge, fading inwards
        p.style = Paint.Style.STROKE
        var sw = 14f * d
        var al = 14f
        for (i in 0 until 4) {
            p.strokeWidth = sw
            p.color = argb(al * dim, Color.WHITE)
            c.drawPath(body, p)
            sw *= 0.56f
            al += 20f
        }

        // 5. chromatic fringe (light splits slightly at the glass edge)
        p.strokeWidth = 2.6f * d
        c.save(); c.translate(-0.9f * d, -0.9f * d)
        p.color = argb(70f * dim, Color.rgb(255, 110, 210)); c.drawPath(body, p)
        c.restore()
        c.save(); c.translate(0.9f * d, 0.9f * d)
        p.color = argb(78f * dim, Color.rgb(70, 225, 255)); c.drawPath(body, p)
        c.restore()

        // 6. rotating specular highlights along the rim
        val sg = sweepShader(w, h)
        m.setRotate((t * 26f) % 360f, w / 2f, h / 2f)
        sg.setLocalMatrix(m)
        p.shader = sg
        p.strokeWidth = 3.6f * d
        p.alpha = ((150f + 70f * press + 90f * g) * dim).toInt().coerceIn(0, 255)
        c.drawPath(body, p)
        p.shader = null
        p.alpha = 255

        // 7. top gloss, bottom caustic and the morph shine
        p.style = Paint.Style.FILL
        val gh = min(h * 0.5f, 18f * d)
        p.shader = LinearGradient(
            0f, 0f, 0f, gh,
            intArrayOf(argb(78f * dim, Color.WHITE), argb(18f * dim, Color.rgb(235, 248, 255)), CLEAR),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, gh, p)
        val bh = min(h * 0.4f, 12f * d)
        p.shader = LinearGradient(
            0f, h - bh, 0f, h, CLEAR,
            argb(60f * dim, Color.rgb(Color.red(vb) / 2, Color.green(vb) / 2, Color.blue(vb) / 2)),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, h - bh, w, h, p)
        val gl = 0.10f + g * 0.90f
        val bx = (-0.25f + 1.5f * ((t * 0.30f) % 1f)) * w
        p.shader = LinearGradient(
            bx - w * 0.16f, 0f, bx + w * 0.16f, h * 0.7f,
            intArrayOf(CLEAR, argb(120f * gl * dim, Color.WHITE), CLEAR),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        c.restore()

        // 8. crisp outer hairline
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f * d
        p.color = argb((78f + 60f * press) * dim, Color.WHITE)
        c.drawPath(body, p)
        p.style = Paint.Style.FILL
        p.strokeCap = oldCap
    }

    /** A glass capsule that sits behind the transport controls (like the selected tab in iOS 26). */
    fun drawCapsule(c: Canvas, p: Paint, l: Float, top: Float, r: Float, bottom: Float, d: Float, acc: Int, time: Float, alpha: Int) {
        val a = alpha / 255f
        val rad = (bottom - top) / 2f
        rectF.set(l, top, r, bottom)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, top, 0f, bottom,
            argb(46f * a, Color.WHITE), argb(12f * a, Color.WHITE), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(rectF, rad, rad, p)
        val va = vivid(acc)
        val cx = l + (r - l) * (0.5f + 0.32f * sin(time * 0.8f))
        p.shader = RadialGradient(
            cx, (top + bottom) / 2f, (r - l) * 0.45f,
            intArrayOf(argb(40f * a, va), CLEAR), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(rectF, rad, rad, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f * d
        p.color = argb(90f * a, Color.WHITE)
        rectF.inset(0.5f * d, 0.5f * d)
        c.drawRoundRect(rectF, rad, rad, p)
        p.style = Paint.Style.FILL
    }

    /** The glass lens used for the play / pause button. */
    fun drawLens(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float, d: Float, acc: Int, time: Float, alpha: Int) {
        val a = alpha / 255f
        val va = vivid(acc)
        val oldCap = p.strokeCap
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(
            cx - r * 0.25f, cy - r * 0.35f, r * 1.4f,
            intArrayOf(argb(150f * a, Color.WHITE), argb(70f * a, va), argb(40f * a, Color.rgb(Color.red(va) / 2, Color.green(va) / 2, Color.blue(va) / 2))),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        rectF.set(cx - r + 2f * d, cy - r + 2f * d, cx + r - 2f * d, cy + r - 2f * d)
        p.strokeWidth = 2.2f * d; p.color = argb(210f * a, Color.WHITE)
        c.drawArc(rectF, 200f, 75f, false, p)
        p.strokeWidth = 1.6f * d; p.color = argb(120f * a, Color.rgb(150, 230, 255))
        c.drawArc(rectF, 20f, 55f, false, p)
        p.strokeWidth = 1f * d; p.color = argb(150f * a, Color.WHITE)
        c.drawCircle(cx, cy, r - 0.5f * d, p)
        p.style = Paint.Style.FILL
        p.strokeCap = oldCap
    }
}
