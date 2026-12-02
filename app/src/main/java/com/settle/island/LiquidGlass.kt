package com.settle.island

import android.graphics.*
import kotlin.math.*

object LiquidGlass {
    private const val CLEAR = Color.TRANSPARENT
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val m = Matrix()

    private fun argb(a: Float, c: Int): Int =
        Color.argb(a.toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    private fun vivid(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        if (hsv[1] > 0.10f) hsv[1] = max(hsv[1], 0.58f)
        hsv[2] = max(hsv[2], 0.86f)
        return Color.HSVToColor(hsv)
    }

    private val blobKey = LongArray(3)
    private val blobSh = arrayOfNulls<RadialGradient>(3)

    private fun blob(i: Int, color: Int, alpha: Int, r: Float): RadialGradient {
        val key = (color.toLong() and 0xFFFFFFFFL) * 1_000_003L + alpha * 7919L + r.toBits().toLong()
        val old = blobSh[i]
        if (old != null && blobKey[i] == key) return old
        val g = RadialGradient(
            0f, 0f, r,
            intArrayOf(argb(alpha.toFloat(), color), argb(alpha * 0.38f, color), CLEAR),
            floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
        )
        blobSh[i] = g; blobKey[i] = key
        return g
    }

    fun drawBody(
        c: Canvas, p: Paint, body: Path, w: Float, h: Float, d: Float,
        acc: Int, acc2: Int, t: Float, dim: Float,
        opacityPct: Int, glint: Float, press: Float
    ) {
        val op = opacityPct.coerceIn(6, 90) / 100f
        val va = vivid(acc)
        val vb = vivid(acc2)
        val g = glint.coerceIn(0f, 1f)
        val oldCap = p.strokeCap

        c.save()
        c.clipPath(body)
        p.style = Paint.Style.FILL
        p.maskFilter = null

        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                argb((26f + op * 76f) * dim, Color.rgb(24, 30, 44)),
                argb((38f + op * 92f) * dim, Color.rgb(10, 13, 20)),
                argb((28f + op * 80f) * dim, Color.rgb(16, 20, 32))
            ),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        val r = max(w * 0.54f, 44f * d)
        val aBlob = (34f + op * 42f) * dim
        p.xfermode = screen
        m.setTranslate(w * (0.22f + 0.14f * sin(t * 0.65f)), h * (0.58f + 0.26f * cos(t * 0.85f)))
        val sa = blob(0, va, aBlob.toInt(), r); sa.setLocalMatrix(m); p.shader = sa
        c.drawRect(0f, 0f, w, h, p)
        m.setTranslate(w * (0.80f + 0.12f * cos(t * 0.55f)), h * (0.44f + 0.28f * sin(t * 0.78f)))
        val sb = blob(1, vb, (aBlob * 0.85f).toInt(), r); sb.setLocalMatrix(m); p.shader = sb
        c.drawRect(0f, 0f, w, h, p)
        p.xfermode = null
        p.shader = null

        val gh = min(h * 0.42f, 16f * d)
        p.shader = LinearGradient(
            0f, 0f, 0f, gh,
            intArrayOf(argb(46f * dim, Color.WHITE), CLEAR),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, gh, p)

        if (g > 0.02f) {
            val bx = (-0.25f + 1.5f * ((t * 0.30f) % 1f)) * w
            p.shader = LinearGradient(
                bx - w * 0.16f, 0f, bx + w * 0.16f, h * 0.7f,
                intArrayOf(CLEAR, argb(72f * g * dim, Color.WHITE), CLEAR),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            c.drawRect(0f, 0f, w, h, p)
        }
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.0f * d
        c.save(); c.translate(-0.55f * d, -0.55f * d)
        p.color = argb(34f * dim, Color.rgb(255, 130, 215)); c.drawPath(body, p)
        c.restore()
        c.save(); c.translate(0.55f * d, 0.55f * d)
        p.color = argb(38f * dim, Color.rgb(95, 225, 255)); c.drawPath(body, p)
        c.restore()
        c.restore()

        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.0f * d
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                argb((118f + 45f * press) * dim, Color.WHITE),
                argb(34f * dim, Color.WHITE),
                argb(68f * dim, Color.rgb(210, 235, 255))
            ),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawPath(body, p)
        p.shader = null
        p.style = Paint.Style.FILL
        p.strokeCap = oldCap
    }

    fun drawCapsule(c: Canvas, p: Paint, l: Float, top: Float, r: Float, bottom: Float, d: Float, acc: Int, time: Float, alpha: Int) {}

    fun drawLens(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float, d: Float, acc: Int, time: Float, alpha: Int) {
        val a = alpha / 255f
        p.style = Paint.Style.FILL
        p.color = argb(245f * a, Color.WHITE)
        c.drawCircle(cx, cy, r, p)
    }
}
