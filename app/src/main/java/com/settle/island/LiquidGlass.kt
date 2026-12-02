package com.settle.island

import android.graphics.*
import kotlin.math.*

/**
 * Liquid Glass renderer (iOS 26 style): dense optical frosted diffusion, dual-scale micro-grain,
 * drifting caustic colour blobs, chromatic refraction rim, rotating specular highlights and glass "lens" buttons.
 * Works identically on devices without hardware SurfaceFlinger cross-window blur.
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
        if (hsv[1] > 0.10f) hsv[1] = max(hsv[1], 0.65f)
        hsv[2] = max(hsv[2], 0.90f)
        return Color.HSVToColor(hsv)
    }

    // ---- procedural frosted glass grain (fine + coarse dispersion) ---------------------------
    private var fineGrainShader: BitmapShader? = null
    private var coarseGrainShader: BitmapShader? = null

    private fun fineGrain(): BitmapShader {
        fineGrainShader?.let { return it }
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        var seed = 9187
        val px = IntArray(size * size)
        for (i in px.indices) {
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            val hi = ((seed shr 14) and 1) == 1
            val a = ((seed shr 22) and 0x2F) + 22
            px[i] = if (hi) Color.argb(a, 245, 250, 255) else Color.argb((a * 0.78f).toInt(), 165, 192, 226)
        }
        bmp.setPixels(px, 0, size, 0, 0, size, size)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { fineGrainShader = it }
    }

    private fun coarseGrain(): BitmapShader {
        coarseGrainShader?.let { return it }
        val size = 48
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        var seed = 4219
        val px = IntArray(size * size)
        for (i in px.indices) {
            seed = (seed * 1664525 + 1013904223) and 0x7fffffff
            val hi = ((seed shr 16) and 1) == 1
            val a = ((seed shr 23) and 0x24) + 16
            px[i] = if (hi) Color.argb(a, 230, 242, 255) else Color.argb((a * 0.85f).toInt(), 28, 38, 58)
        }
        bmp.setPixels(px, 0, size, 0, 0, size, size)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { coarseGrainShader = it }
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
            intArrayOf(argb(alpha.toFloat(), color), argb(alpha * 0.45f, color), CLEAR),
            floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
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
            intArrayOf(CLEAR, Color.argb(175, 195, 238, 255), CLEAR, CLEAR, Color.WHITE, Color.argb(145, 255, 255, 255), CLEAR, CLEAR),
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

        // 0. Dense optical frosted substrate (masks background clutter into a soft milky-slate diffusion)
        p.color = argb((88f + op * 115f) * dim, Color.rgb(16, 21, 32))
        c.drawRect(0f, 0f, w, h, p)

        // Dual-scale frosted crystal grain + subtle horizontal glass-streak stretch
        val fg = fineGrain()
        m.setScale(1.15f, 0.92f)
        fg.setLocalMatrix(m)
        p.shader = fg
        p.alpha = ((76f + op * 105f) * dim).toInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, w, h, p)

        val cg = coarseGrain()
        m.setScale(2.6f * d.coerceAtLeast(1f) * 0.5f, 1.35f)
        cg.setLocalMatrix(m)
        p.shader = cg
        p.alpha = ((58f + op * 82f) * dim).toInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        p.alpha = 255

        // 1. Frosted vertical depth gradient: luminous icy top, smoky core, tinted bottom
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                argb((34f + op * 68f) * dim, Color.rgb(236, 245, 255)),
                argb((54f + op * 78f) * dim, Color.rgb(12, 16, 26)),
                argb((26f + op * 56f) * dim, Color.rgb(Color.red(vb) / 3, Color.green(vb) / 3, Color.blue(vb) / 2))
            ),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // 2. Drifting caustic colour blobs, blended with SCREEN so they glow like refracted light inside frosted glass
        val r = max(w * 0.60f, 50f * d)
        val aBlob = (74f + op * 72f) * dim
        p.xfermode = screen
        m.setTranslate(w * (0.20f + 0.14f * sin(t * 0.65f)), h * (0.60f + 0.30f * cos(t * 0.85f)))
        val sa = blob(0, va, aBlob.toInt(), r); sa.setLocalMatrix(m); p.shader = sa
        c.drawRect(0f, 0f, w, h, p)
        m.setTranslate(w * (0.82f + 0.12f * cos(t * 0.55f)), h * (0.42f + 0.32f * sin(t * 0.78f)))
        val sb = blob(1, vb, (aBlob * 0.92f).toInt(), r); sb.setLocalMatrix(m); p.shader = sb
        c.drawRect(0f, 0f, w, h, p)
        m.setTranslate(w * (0.50f + 0.30f * sin(t * 0.42f + 1.3f)), h * (0.18f + 0.10f * cos(t * 0.60f)))
        val sc = blob(2, Color.rgb(210, 238, 255), (46f * dim + op * 32f).toInt(), r * 0.75f); sc.setLocalMatrix(m); p.shader = sc
        c.drawRect(0f, 0f, w, h, p)
        p.xfermode = null
        p.shader = null

        // 3. Calm frosted pocket in the middle so white text stays high-contrast
        p.shader = RadialGradient(
            w * 0.5f, h * 0.52f, max(w * 0.62f, 36f * d),
            intArrayOf(argb(36f + op * 48f, Color.rgb(6, 10, 18)), CLEAR),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // 4. Inner refraction bevel: thick frosty glow at the edge, fading inwards
        p.style = Paint.Style.STROKE
        var sw = 16f * d
        var al = 18f
        for (i in 0 until 4) {
            p.strokeWidth = sw
            p.color = argb(al * dim, Color.WHITE)
            c.drawPath(body, p)
            sw *= 0.56f
            al += 22f
        }

        // 5. Chromatic dispersion fringe (light splits slightly at the curved glass edge)
        p.strokeWidth = 2.8f * d
        c.save(); c.translate(-0.95f * d, -0.95f * d)
        p.color = argb(82f * dim, Color.rgb(255, 110, 210)); c.drawPath(body, p)
        c.restore()
        c.save(); c.translate(0.95f * d, 0.95f * d)
        p.color = argb(90f * dim, Color.rgb(70, 225, 255)); c.drawPath(body, p)
        c.restore()

        // 6. Rotating specular highlights along the rim
        val sg = sweepShader(w, h)
        m.setRotate((t * 26f) % 360f, w / 2f, h / 2f)
        sg.setLocalMatrix(m)
        p.shader = sg
        p.strokeWidth = 3.8f * d
        p.alpha = ((165f + 70f * press + 90f * g) * dim).toInt().coerceIn(0, 255)
        c.drawPath(body, p)
        p.shader = null
        p.alpha = 255

        // 7. Top gloss, bottom caustic, and morph shine sweep
        p.style = Paint.Style.FILL
        val gh = min(h * 0.52f, 19f * d)
        p.shader = LinearGradient(
            0f, 0f, 0f, gh,
            intArrayOf(argb(92f * dim, Color.WHITE), argb(24f * dim, Color.rgb(235, 248, 255)), CLEAR),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, gh, p)
        val bh = min(h * 0.42f, 13f * d)
        p.shader = LinearGradient(
            0f, h - bh, 0f, h, CLEAR,
            argb(72f * dim, Color.rgb(Color.red(vb) / 2, Color.green(vb) / 2, Color.blue(vb) / 2)),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, h - bh, w, h, p)
        val gl = 0.14f + g * 0.86f
        val bx = (-0.25f + 1.5f * ((t * 0.30f) % 1f)) * w
        p.shader = LinearGradient(
            bx - w * 0.16f, 0f, bx + w * 0.16f, h * 0.7f,
            intArrayOf(CLEAR, argb(135f * gl * dim, Color.WHITE), CLEAR),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        c.restore()

        // 8. Crisp outer hairline
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.1f * d
        p.color = argb((92f + 60f * press) * dim, Color.WHITE)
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
            argb(56f * a, Color.WHITE), argb(16f * a, Color.WHITE), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(rectF, rad, rad, p)
        val va = vivid(acc)
        val cx = l + (r - l) * (0.5f + 0.32f * sin(time * 0.8f))
        p.shader = RadialGradient(
            cx, (top + bottom) / 2f, (r - l) * 0.45f,
            intArrayOf(argb(48f * a, va), CLEAR), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRoundRect(rectF, rad, rad, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f * d
        p.color = argb(105f * a, Color.WHITE)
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
            intArrayOf(argb(165f * a, Color.WHITE), argb(78f * a, va), argb(46f * a, Color.rgb(Color.red(va) / 2, Color.green(va) / 2, Color.blue(va) / 2))),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        rectF.set(cx - r + 2f * d, cy - r + 2f * d, cx + r - 2f * d, cy + r - 2f * d)
        p.strokeWidth = 2.2f * d; p.color = argb(220f * a, Color.WHITE)
        c.drawArc(rectF, 200f, 75f, false, p)
        p.strokeWidth = 1.6f * d; p.color = argb(135f * a, Color.rgb(150, 230, 255))
        c.drawArc(rectF, 20f, 55f, false, p)
        p.strokeWidth = 1f * d; p.color = argb(165f * a, Color.WHITE)
        c.drawCircle(cx, cy, r - 0.5f * d, p)
        p.style = Paint.Style.FILL
        p.strokeCap = oldCap
    }

    /**
     * Fast separable 1D-pass 2D Gaussian blur on a downscaled bitmap so it stays smooth on mobile.
     * Returns a newly blurred Bitmap, or null if input is invalid.
     */
    fun gaussianBlurBitmap(src: Bitmap?, blurRadiusDp: Float, density: Float): Bitmap? {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
        val rPx = (blurRadiusDp * density).coerceIn(2f, 48f)
        val scale = (1f / (1f + rPx * 0.14f)).coerceIn(0.12f, 0.5f)
        val sw = max(8, (src.width * scale).toInt())
        val sh = max(8, (src.height * scale).toInt())
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)

        val sigma = max(1.0, (rPx * scale).toDouble())
        val rad = max(1, min(8, kotlin.math.ceil(sigma * 2.0).toInt()))
        val kernel = FloatArray(rad * 2 + 1)
        var sum = 0.0
        for (i in -rad..rad) {
            val w = kotlin.math.exp(-(i * i) / (2.0 * sigma * sigma))
            kernel[i + rad] = w.toFloat()
            sum += w
        }
        for (i in kernel.indices) kernel[i] = (kernel[i] / sum).toFloat()

        val n = sw * sh
        val inPix = IntArray(n)
        val tmpPix = IntArray(n)
        val outPix = IntArray(n)
        small.getPixels(inPix, 0, sw, 0, 0, sw, sh)

        // Horizontal Gaussian pass
        for (y in 0 until sh) {
            val row = y * sw
            for (x in 0 until sw) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in -rad..rad) {
                    val sx = (x + k).coerceIn(0, sw - 1)
                    val c = inPix[row + sx]
                    val kw = kernel[k + rad]
                    a += ((c ushr 24) and 0xFF) * kw
                    r += ((c ushr 16) and 0xFF) * kw
                    g += ((c ushr 8) and 0xFF) * kw
                    b += (c and 0xFF) * kw
                }
                tmpPix[row + x] = (a.toInt().coerceIn(0, 255) shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }

        // Vertical Gaussian pass
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in -rad..rad) {
                    val sy = (y + k).coerceIn(0, sh - 1)
                    val c = tmpPix[sy * sw + x]
                    val kw = kernel[k + rad]
                    a += ((c ushr 24) and 0xFF) * kw
                    r += ((c ushr 16) and 0xFF) * kw
                    g += ((c ushr 8) and 0xFF) * kw
                    b += (c and 0xFF) * kw
                }
                outPix[y * sw + x] = (a.toInt().coerceIn(0, 255) shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }

        val blurredSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        blurredSmall.setPixels(outPix, 0, sw, 0, 0, sw, sh)
        if (small !== src && !small.isRecycled) small.recycle()
        return Bitmap.createScaledBitmap(blurredSmall, src.width.coerceAtMost(256), src.height.coerceAtMost(256), true).also {
            if (!blurredSmall.isRecycled) blurredSmall.recycle()
        }
    }
}
