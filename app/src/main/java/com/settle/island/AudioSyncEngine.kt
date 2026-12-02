package com.settle.island

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.ln

object AudioSyncEngine {
    @Volatile var levels: FloatArray = FloatArray(16) { 0.14f }
    @Volatile var isRealFftActive: Boolean = false
    @Volatile var lastFftTimeMs: Long = 0L

    private var visualizer: Visualizer? = null
    private var lastStartAttemptMs = 0L
    private var consecutiveFailures = 0

    fun hasMicPermission(ctx: Context): Boolean {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun ensureRunning(ctx: Context) {
        val now = SystemClock.uptimeMillis()
        if (visualizer != null) {
            if (isRealFftActive && now - lastFftTimeMs > 3500L) {
                isRealFftActive = false
            }
            return
        }
        val backoffMs = (2000L shl consecutiveFailures.coerceAtMost(3))
        if (now - lastStartAttemptMs < backoffMs) return
        lastStartAttemptMs = now

        if (!hasMicPermission(ctx)) {
            isRealFftActive = false
            return
        }

        try {
            val v = Visualizer(0).apply {
                enabled = false
                val range = Visualizer.getCaptureSizeRange()
                captureSize = 256.coerceIn(range[0], range[1])
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            vis: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int
                        ) {}

                        override fun onFftDataCapture(
                            vis: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (fft == null || fft.size < 8) return
                            val bins = levels.size
                            val usable = (fft.size / 2).coerceAtLeast(bins + 2)
                            val updated = FloatArray(bins)
                            for (b in 0 until bins) {
                                // Logarithmic bin mapping so bass, mids, and treble all show clearly
                                val frac0 = b.toDouble() / bins
                                val frac1 = (b + 1).toDouble() / bins
                                val idx0 = (1 + (usable - 2) * (frac0 * frac0)).toInt().coerceIn(1, usable - 1)
                                val idx1 = (1 + (usable - 2) * (frac1 * frac1)).toInt().coerceIn(idx0 + 1, usable)
                                var peak = 0.0
                                for (k in idx0 until idx1) {
                                    val re = fft[k * 2].toDouble()
                                    val im = if (k * 2 + 1 < fft.size) fft[k * 2 + 1].toDouble() else 0.0
                                    val mag = hypot(re, im)
                                    if (mag > peak) peak = mag
                                }
                                val dbNorm = (ln(1.0 + peak) / 4.6).toFloat().coerceIn(0.06f, 1.35f)
                                val prev = levels[b]
                                updated[b] = prev * 0.42f + dbNorm * 0.58f
                            }
                            levels = updated
                            isRealFftActive = true
                            lastFftTimeMs = SystemClock.uptimeMillis()
                        }
                    },
                    Visualizer.getMaxCaptureRate() / 2,
                    false,
                    true
                )
                enabled = true
            }
            visualizer = v
            consecutiveFailures = 0
        } catch (_: Throwable) {
            consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
            isRealFftActive = false
            stop()
        }
    }

    fun stop() {
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (_: Throwable) {}
        visualizer = null
        isRealFftActive = false
    }
}
