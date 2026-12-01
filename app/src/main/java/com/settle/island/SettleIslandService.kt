package com.settle.island

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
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
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP

class SettleIslandService : NotificationListenerService() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var msm: MediaSessionManager
    private lateinit var cn: ComponentName
    private lateinit var lp: LP
    private lateinit var cfg: Prefs.Cfg
    private var island: IslandView? = null
    private var ctl: MediaController? = null
    private var viz: Visualizer? = null
    private var vizTried = false
    private var pausedHide = false

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = meta(m)
        override fun onPlaybackStateChanged(s: PlaybackState?) = state(s)
        override fun onSessionDestroyed() = pick()
    }
    private val sessionsCb = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }
    private val spl = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applyCfg() }
    private val hideRun = Runnable { pausedHide = true; refresh() }
    private val loop = object : Runnable {
        override fun run() { start(); startViz(); h.postDelayed(this, 3000) }
    }

    override fun onListenerConnected() { h.removeCallbacks(loop); loop.run() }
    override fun onListenerDisconnected() = cleanup()
    override fun onDestroy() { cleanup(); super.onDestroy() }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh()
    }

    private fun sendMediaKey(c: MediaController, code: Int) {
        val now = SystemClock.uptimeMillis()
        c.dispatchMediaButtonEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        c.dispatchMediaButtonEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    private fun start() {
        if (island != null || !Settings.canDrawOverlays(this)) return
        wm = getSystemService(WindowManager::class.java)
        msm = getSystemService(MediaSessionManager::class.java)
        cn = ComponentName(this, SettleIslandService::class.java)
        cfg = Prefs.read(this)
        val v = IslandView(this).apply {
            visibility = View.GONE
            onWindowResize = {
                try { if (isAttachedToWindow) wm.updateViewLayout(this, lp) } catch (_: Exception) {}
            }
            onAction = { a ->
                val c = ctl
                if (a == "open") {
                    try {
                        val pi = c?.sessionActivity
                        if (pi != null) pi.send()
                        else packageManager.getLaunchIntentForPackage(c?.packageName ?: packageName)
                            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            ?.let { startActivity(it) }
                    } catch (_: Exception) {}
                } else if (c != null) {
                    val t = c.transportControls
                    val actions = c.playbackState?.actions ?: 0L
                    val isPlaying = c.playbackState?.state == PlaybackState.STATE_PLAYING ||
                        c.playbackState?.state == PlaybackState.STATE_BUFFERING
                    when (a) {
                        "prev" -> if ((actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L) t.skipToPrevious()
                                  else sendMediaKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                        "next" -> if ((actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L) t.skipToNext()
                                  else sendMediaKey(c, KeyEvent.KEYCODE_MEDIA_NEXT)
                        else -> if (isPlaying) {
                            if ((actions and PlaybackState.ACTION_PAUSE) != 0L) t.pause()
                            else sendMediaKey(c, KeyEvent.KEYCODE_MEDIA_PAUSE)
                        } else {
                            if ((actions and PlaybackState.ACTION_PLAY) != 0L) t.play()
                            else sendMediaKey(c, KeyEvent.KEYCODE_MEDIA_PLAY)
                        }
                    }
                }
            }
            onSeek = { ctl?.transportControls?.seekTo(it) }
        }
        lp = LP(
            LP.WRAP_CONTENT, LP.WRAP_CONTENT, LP.TYPE_APPLICATION_OVERLAY,
            LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_WATCH_OUTSIDE_TOUCH or LP.FLAG_LAYOUT_IN_SCREEN or LP.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        place()
        wm.addView(v, lp)
        island = v
        v.cfg = cfg
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(spl)
        msm.addOnActiveSessionsChangedListener(sessionsCb, cn)
        pick(msm.getActiveSessions(cn))
        refresh()
        if (cfg.preview) v.setDemo(true)
    }

    private fun place() {
        val d = resources.displayMetrics.density
        lp.x = (cfg.x * d).toInt()
        lp.y = if (cfg.shape.attached) 0 else (cfg.y * d).toInt()
    }

    private fun applyCfg() {
        val v = island ?: return
        val old = cfg
        cfg = Prefs.read(this)
        v.cfg = cfg
        place()
        refresh()
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
        if (cfg.preview != old.preview) {
            if (cfg.preview) v.setDemo(true) else { v.setDemo(false); meta(ctl?.metadata); state(ctl?.playbackState) }
        }
    }

    private fun refresh() {
        val v = island ?: return
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val playing = ctl?.playbackState?.state == PlaybackState.STATE_PLAYING ||
            ctl?.playbackState?.state == PlaybackState.STATE_BUFFERING
        val allowedOrientation = !cfg.hideLandscape || !isLandscape || cfg.preview
        val show = cfg.enabled && allowedOrientation && (cfg.preview || (ctl != null && !pausedHide && (playing || cfg.showPaused)))
        v.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun pick(l: List<MediaController>? = null) {
        if (island == null) return
        val s = l ?: msm.getActiveSessions(cn)
        val n = s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: s.firstOrNull { !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty() }
            ?: s.firstOrNull()
        if (n?.sessionToken == ctl?.sessionToken) return
        ctl?.unregisterCallback(cb)
        ctl = n
        pausedHide = false
        if (n == null) { refresh(); return }
        n.registerCallback(cb)
        meta(n.metadata); state(n.playbackState)
        refresh()
    }

    private fun meta(m: MediaMetadata?) {
        if (cfg.preview) return
        val art: Bitmap? = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        island?.setTrack(
            m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "",
            art, m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        )
    }

    private fun state(s: PlaybackState?) {
        if (!cfg.preview) island?.setPlayback(s)
        h.removeCallbacks(hideRun)
        if (s?.state == PlaybackState.STATE_PLAYING || s?.state == PlaybackState.STATE_BUFFERING) pausedHide = false
        else {
            if (cfg.hideAfter > 0) h.postDelayed(hideRun, cfg.hideAfter * 1000L)
            pick()
        }
        refresh()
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
        } catch (_: Exception) { /* falls back to the built-in animated visuals */ }
    }

    private fun cleanup() {
        h.removeCallbacks(loop); h.removeCallbacks(hideRun)
        try { viz?.release() } catch (_: Exception) {}
        viz = null; vizTried = false
        ctl?.unregisterCallback(cb); ctl = null
        if (island != null) {
            try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(spl) } catch (_: Exception) {}
            try { msm.removeOnActiveSessionsChangedListener(sessionsCb) } catch (_: Exception) {}
            try { wm.removeView(island) } catch (_: Exception) {}
            island = null
        }
    }
}
