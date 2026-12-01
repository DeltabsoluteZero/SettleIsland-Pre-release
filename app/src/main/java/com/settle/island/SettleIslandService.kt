package com.settle.island

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.media.audiofx.Visualizer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP

class SettleIslandService : NotificationListenerService() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var msm: MediaSessionManager
    private lateinit var cn: ComponentName
    private var island: IslandView? = null
    private var ctl: MediaController? = null
    private var viz: Visualizer? = null
    private var vizTried = false

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = meta(m)
        override fun onPlaybackStateChanged(s: PlaybackState?) = state(s)
        override fun onSessionDestroyed() = pick()
    }
    private val sessionsCb = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }
    private val loop = object : Runnable {
        override fun run() { start(); startViz(); h.postDelayed(this, 3000) }
    }

    override fun onListenerConnected() { h.removeCallbacks(loop); loop.run() }
    override fun onListenerDisconnected() = cleanup()
    override fun onDestroy() { cleanup(); super.onDestroy() }

    private fun start() {
        if (island != null || !Settings.canDrawOverlays(this)) return
        wm = getSystemService(WindowManager::class.java)
        msm = getSystemService(MediaSessionManager::class.java)
        cn = ComponentName(this, SettleIslandService::class.java)
        val v = IslandView(this).apply {
            visibility = View.GONE
            onAction = { a ->
                val t = ctl?.transportControls
                when (a) {
                    "prev" -> t?.skipToPrevious()
                    "next" -> t?.skipToNext()
                    else -> if (ctl?.playbackState?.state == PlaybackState.STATE_PLAYING) t?.pause() else t?.play()
                }
            }
            onSeek = { ctl?.transportControls?.seekTo(it) }
        }
        val lp = LP(
            LP.WRAP_CONTENT, LP.WRAP_CONTENT, LP.TYPE_APPLICATION_OVERLAY,
            LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_LAYOUT_IN_SCREEN or LP.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (8 * resources.displayMetrics.density).toInt()
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(v, lp)
        island = v
        msm.addOnActiveSessionsChangedListener(sessionsCb, cn)
        pick(msm.getActiveSessions(cn))
    }

    private fun pick(l: List<MediaController>? = null) {
        if (island == null) return
        val s = l ?: msm.getActiveSessions(cn)
        val n = s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: s.firstOrNull()
        if (n?.sessionToken == ctl?.sessionToken) return
        ctl?.unregisterCallback(cb)
        ctl = n
        if (n == null) { island?.visibility = View.GONE; return }
        n.registerCallback(cb)
        meta(n.metadata); state(n.playbackState)
        island?.visibility = View.VISIBLE
    }

    private fun meta(m: MediaMetadata?) {
        val art: Bitmap? = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        island?.setTrack(
            m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "",
            art, m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        )
    }

    private fun state(s: PlaybackState?) {
        island?.setPlayback(s)
        if (s?.state != PlaybackState.STATE_PLAYING) pick()
    }

    private fun startViz() {
        if (viz != null || vizTried || island == null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        vizTried = true
        try {
            viz = Visualizer(0).apply {
                captureSize = Visualizer.getCaptureSizeRange()[0]
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, r: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, f: ByteArray?, r: Int) { f?.let { island?.feed(it) } }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                enabled = true
            }
        } catch (_: Exception) { /* falls back to the built-in animated bars */ }
    }

    private fun cleanup() {
        h.removeCallbacks(loop)
        try { viz?.release() } catch (_: Exception) {}
        viz = null; vizTried = false
        ctl?.unregisterCallback(cb); ctl = null
        if (island != null) {
            try { msm.removeOnActiveSessionsChangedListener(sessionsCb) } catch (_: Exception) {}
            try { wm.removeView(island) } catch (_: Exception) {}
            island = null
        }
    }
}
