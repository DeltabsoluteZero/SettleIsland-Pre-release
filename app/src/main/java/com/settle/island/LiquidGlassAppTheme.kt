package com.settle.island

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.WindowCompat

object LiquidGlassAppTheme {

    private const val PREFS_NAME = "settle_island_prefs"
    private const val KEY_ENABLED = "app_liquid_glass_theme"
    private const val TAG_STYLED = 0x53494C47
    private const val TAG_ORIG_BG = 0x53494C48
    private const val TAG_ORIG_ELEV = 0x53494C49
    private const val TAG_TOGGLE_ROW = "si_liquid_glass_toggle_row"
    private const val TAG_BLUR_LAYER = "si_liquid_glass_blur_layer"

    fun isEnabled(ctx: Context): Boolean {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun apply(activity: Activity) {
        val enabled = isEnabled(activity)
        configureWindow(activity, enabled)

        val decor = activity.window?.decorView as? ViewGroup ?: return
        decor.post {
            injectToggleBannerIfNeeded(activity, decor)
            styleViewTree(activity, decor, enabled, depth = 0)
        }
    }

    private fun configureWindow(activity: Activity, enabled: Boolean) {
        val w = activity.window ?: return
        try {
            WindowCompat.setDecorFitsSystemWindows(w, false)
            w.statusBarColor = Color.TRANSPARENT
            w.navigationBarColor = Color.TRANSPARENT
        } catch (_: Throwable) {}

        if (enabled) {
            try {
                // Required so SurfaceFlinger actually renders behind-window wallpaper blur
                w.setFormat(PixelFormat.TRANSLUCENT)
                if (Build.VERSION.SDK_INT >= 30) {
                    activity.setTranslucent(true)
                }
                w.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                if (Build.VERSION.SDK_INT >= 31) {
                    w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    w.attributes = w.attributes.apply {
                        blurBehindRadius = 64
                    }
                    w.setBackgroundBlurRadius(88)
                }
            } catch (_: Throwable) {}
            w.setBackgroundDrawable(LiquidBackdropDrawable())
        } else {
            try {
                w.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                if (Build.VERSION.SDK_INT >= 31) {
                    w.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    w.attributes = w.attributes.apply {
                        blurBehindRadius = 0
                    }
                    w.setBackgroundBlurRadius(0)
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    activity.setTranslucent(false)
                }
                w.setFormat(PixelFormat.OPAQUE)
            } catch (_: Throwable) {}
            w.setBackgroundDrawable(ColorDrawable(Color.rgb(11, 14, 20)))
        }
    }

    private fun injectToggleBannerIfNeeded(activity: Activity, root: ViewGroup) {
        val existing = root.findViewWithTag<ViewGroup>(TAG_TOGGLE_ROW)
        if (existing != null) {
            updateBannerAppearance(activity, existing, isEnabled(activity))
            return
        }

        val scroll = findFirstScrollView(root) ?: return
        val host = scroll.getChildAt(0) as? ViewGroup ?: return

        val row = LinearLayout(activity).apply {
            tag = TAG_TOGGLE_ROW
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12))
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                val m = dp(activity, 12)
                setMargins(m, dp(activity, 8), m, dp(activity, 8))
            }
        }

        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val title = TextView(activity).apply {
            text = "Liquid Glass App Theme"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        val sub = TextView(activity).apply {
            text = "Translucent wallpaper blur, frosted glass cards & specular rims"
            setTextColor(Color.argb(195, 226, 236, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        }

        textCol.addView(title)
        textCol.addView(sub)

        val toggle = Switch(activity).apply {
            isChecked = isEnabled(activity)
            setOnCheckedChangeListener { _, checked ->
                setEnabled(activity, checked)
                configureWindow(activity, checked)
                updateBannerAppearance(activity, row, checked)
                styleViewTree(activity, root, checked, depth = 0)
            }
        }

        row.addView(textCol)
        row.addView(toggle)
        updateBannerAppearance(activity, row, isEnabled(activity))
        host.addView(row, 0)
    }

    private fun updateBannerAppearance(ctx: Context, row: ViewGroup, enabled: Boolean) {
        if (enabled) {
            row.background = LiquidGlassCardDrawable(
                cornerRadiusPx = dpF(ctx, 20f),
                tintColor = Color.argb(46, 130, 195, 255),
                rimAlpha = 145
            )
            applyCardBlurEffect(row, true)
        } else {
            row.background = GradientDrawable().apply {
                setColor(Color.rgb(24, 29, 40))
                cornerRadius = dpF(ctx, 18f)
                setStroke(dp(ctx, 1), Color.argb(42, 255, 255, 255))
            }
            applyCardBlurEffect(row, false)
        }
    }

    private fun findFirstScrollView(vg: ViewGroup): ScrollView? {
        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i)
            if (child is ScrollView) return child
            if (child is ViewGroup) {
                val found = findFirstScrollView(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun styleViewTree(ctx: Context, view: View, enabled: Boolean, depth: Int) {
        if (view.tag == TAG_TOGGLE_ROW || view.tag == TAG_BLUR_LAYER) return

        val bg = view.background
        val isStyled = (view.getTag(TAG_STYLED) as? Boolean) == true

        if (enabled) {
            if (!isStyled) {
                if (bg is ColorDrawable && depth in 1..4 && Color.alpha(bg.color) > 160) {
                    saveOriginalState(view)
                    view.setBackgroundColor(Color.TRANSPARENT)
                    view.setTag(TAG_STYLED, true)
                } else if (bg is GradientDrawable && view !is Button) {
                    saveOriginalState(view)
                    val isPill = view.height in 1..dp(ctx, 48)
                    val radius = if (isPill) dpF(ctx, 999f) else dpF(ctx, 22f)
                    view.background = LiquidGlassCardDrawable(
                        cornerRadiusPx = radius,
                        tintColor = if (isPill) Color.argb(44, 255, 255, 255) else Color.argb(34, 215, 236, 255),
                        rimAlpha = if (isPill) 135 else 118
                    )
                    if (Build.VERSION.SDK_INT >= 21) view.elevation = 0f
                    applyCardBlurEffect(view, !isPill)
                    view.setTag(TAG_STYLED, true)
                } else if (view is ViewGroup && bg == null && depth in 3..6 && view.childCount >= 2 && view.paddingLeft >= dp(ctx, 10)) {
                    saveOriginalState(view)
                    view.background = LiquidGlassCardDrawable(
                        cornerRadiusPx = dpF(ctx, 22f),
                        tintColor = Color.argb(32, 210, 232, 255),
                        rimAlpha = 112
                    )
                    if (Build.VERSION.SDK_INT >= 21) view.elevation = 0f
                    applyCardBlurEffect(view, true)
                    view.setTag(TAG_STYLED, true)
                }
            }
        } else if (isStyled) {
            restoreOriginalState(view)
            applyCardBlurEffect(view, false)
            view.setTag(TAG_STYLED, false)
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                styleViewTree(ctx, view.getChildAt(i), enabled, depth + 1)
            }
        }
    }

    private fun saveOriginalState(view: View) {
        view.setTag(TAG_ORIG_BG, view.background)
        if (Build.VERSION.SDK_INT >= 21) {
            view.setTag(TAG_ORIG_ELEV, view.elevation)
        }
    }

    private fun restoreOriginalState(view: View) {
        val origBg = view.getTag(TAG_ORIG_BG) as? Drawable
        view.background = origBg
        view.setTag(TAG_ORIG_BG, null)
        if (Build.VERSION.SDK_INT >= 21) {
            val origElev = view.getTag(TAG_ORIG_ELEV) as? Float
            if (origElev != null) view.elevation = origElev
            view.setTag(TAG_ORIG_ELEV, null)
        }
    }

    private fun applyCardBlurEffect(view: View, enable: Boolean) {
        if (Build.VERSION.SDK_INT < 31 || view !is ViewGroup) return
        val existingBlur = view.findViewWithTag<View>(TAG_BLUR_LAYER)
        if (!enable) {
            if (existingBlur != null) {
                existingBlur.setRenderEffect(null)
                view.removeView(existingBlur)
            }
            return
        }
        if (view is FrameLayout && existingBlur == null) {
            val frostLayer = View(view.context).apply {
                tag = TAG_BLUR_LAYER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                background = LiquidGlassCardDrawable(
                    cornerRadiusPx = dpF(view.context, 22f),
                    tintColor = Color.argb(36, 220, 240, 255),
                    rimAlpha = 110
                )
                setRenderEffect(RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.CLAMP))
            }
            view.addView(frostLayer, 0)
        }
    }

    private fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    private fun dpF(ctx: Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    private class LiquidBackdropDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            paint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.argb(128, 10, 15, 28),
                    Color.argb(145, 16, 24, 44),
                    Color.argb(162, 9, 13, 24)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(bounds, paint)

            paint.shader = RadialGradient(
                w * 0.22f, h * 0.14f, maxOf(w, h) * 0.55f,
                intArrayOf(
                    Color.argb(72, 72, 185, 255),
                    Color.argb(28, 125, 110, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(bounds, paint)

            paint.shader = RadialGradient(
                w * 0.82f, h * 0.62f, maxOf(w, h) * 0.50f,
                intArrayOf(
                    Color.argb(56, 150, 105, 255),
                    Color.argb(20, 56, 189, 248),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(bounds, paint)
            paint.shader = null
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    class LiquidGlassCardDrawable(
        private val cornerRadiusPx: Float,
        private val tintColor: Int = Color.argb(34, 220, 238, 255),
        private val rimAlpha: Int = 120
    ) : Drawable() {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return

            val inset = 1.2f
            rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
            val r = minOf(cornerRadiusPx, minOf(rect.width(), rect.height()) * 0.5f)

            fillPaint.color = tintColor
            canvas.drawRoundRect(rect, r, r, fillPaint)

            sheenPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(
                    Color.argb(48, 255, 255, 255),
                    Color.argb(12, 255, 255, 255),
                    Color.argb(26, 120, 195, 255)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, sheenPaint)
            sheenPaint.shader = null

            rimPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(
                    Color.argb(rimAlpha, 255, 255, 255),
                    Color.argb((rimAlpha * 0.38f).toInt(), 165, 215, 255),
                    Color.argb((rimAlpha * 0.18f).toInt(), 255, 255, 255),
                    Color.argb((rimAlpha * 0.62f).toInt(), 190, 225, 255)
                ),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, rimPaint)
            rimPaint.shader = null
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            sheenPaint.alpha = alpha
            rimPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            sheenPaint.colorFilter = colorFilter
            rimPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
