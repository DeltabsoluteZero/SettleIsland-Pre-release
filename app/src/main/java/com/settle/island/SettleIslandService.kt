package com.settle.island

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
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
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP

class SettleIslandService : NotificationListenerService() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var msm: MediaSessionManager
    private lateinit var am: AudioManager
    private lateinit var cn: ComponentName
    private lateinit var lp: LP
    private lateinit var cfg: Prefs.Cfg
    private var island: IslandView? = null
    private var ctl: MediaController? = null
    private var viz: Visualizer? = null
    private var vizSessionId = -1
    private var lastVizAttemptMs = 0L
    private var pausedHide = false
    private var lastNotifIntent: PendingIntent? = null
    private var lastNotifActions: List<PendingIntent> = emptyList()
    private var activeTimerKey: String? = null
    private var lastRingerMode = -1

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = meta(m)
        override fun onPlaybackStateChanged(s: PlaybackState?) = state(s)
        override fun onSessionDestroyed() = pick()
    }
    private val sessionsCb = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }
    private val spl = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applyCfg() }
    private val hideRun = Runnable { pausedHide = true; refresh() }

    private val audioCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            pushTelemetry()
            rebindViz()
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            pushTelemetry()
            rebindViz()
        }
    }

    private val playbackCb = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val sid = extractMediaSessionId(configs)
            if (sid > 0 && sid != vizSessionId) {
                rebindViz(sid)
            } else if (viz == null && configs?.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA } == true) {
                ensureViz(sid)
            }
        }
    }

    private val sysReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pushTelemetry()
            if (!::cfg.isInitialized || !cfg.enabled || !cfg.systemPills) return
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    island?.showSystemAlert("Charging", "$pct% Battery", Color.rgb(61, 220, 151), "bolt")
                    refresh()
                }
                Intent.ACTION_BATTERY_LOW -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    island?.showSystemAlert("Low Battery", "$pct% Remaining", Color.rgb(255, 92, 92), "bolt")
                    refresh()
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val mode = am.ringerMode
                    if (lastRingerMode != -1 && mode != lastRingerMode) {
                        val (title, sub, col) = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> Triple("Silent Mode", "Calls & alerts muted", Color.rgb(255, 107, 107))
                            AudioManager.RINGER_MODE_VIBRATE -> Triple("Vibrate Mode", "Ring muted • Vibrate on", Color.rgb(255, 212, 59))
                            else -> Triple("Ring Mode", "Sound alerts active", Color.rgb(77, 171, 247))
                        }
                        island?.showSystemAlert(title, sub, col, "bell", 2400L)
                        refresh()
                    }
                    lastRingerMode = mode
                }
            }
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            start()
            ensureViz()
            pushTelemetry()
            refresh()
            h.postDelayed(this, 2500)
        }
    }

    override fun onListenerConnected() { h.removeCallbacks(loop); loop.run() }
    override fun onListenerDisconnected() = cleanup()
    override fun onDestroy() { cleanup(); super.onDestroy() }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null && sbn.key == activeTimerKey) {
            activeTimerKey = null
            h.post {
                island?.clearExternalTimer()
                refresh()
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !::cfg.isInitialized || !cfg.enabled) return
        if (sbn.packageName == packageName || sbn.packageName == "android" || sbn.packageName == "com.android.systemui") return
        val n = sbn.notification ?: return
        val extras = n.extras ?: return

        val appName = try {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            sbn.packageName.substringAfterLast('.')
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""

        // Live Chronometer / Timer pill support
        if (cfg.chronometerPill && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 && extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) {
            val targetMs = n.`when`
            if (targetMs > 0L) {
                val countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, true)
                activeTimerKey = sbn.key
                h.post {
                    island?.setExternalTimer(title.ifEmpty { appName }, targetMs, countDown)
                    refresh()
                }
            }
            return
        }

        if (!cfg.notifEnabled) return
        if (cfg.blockedApps.contains(sbn.packageName)) return
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val text = (if (!bigText.isNullOrEmpty()) bigText else extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()) ?: ""
        if (title.isEmpty() && text.isEmpty()) return

        val appIcon = try {
            drawableToBitmap(packageManager.getApplicationIcon(sbn.packageName))
        } catch (_: Exception) {
            null
        }

        val validActions = n.actions?.filter { !it.title.isNullOrBlank() && it.actionIntent != null }?.take(3) ?: emptyList()
        val actionTitles = validActions.map { it.title.toString() }
        lastNotifActions = validActions.map { it.actionIntent }
        lastNotifIntent = n.contentIntent

        h.post {
            island?.showNotification(appName, title, text, appIcon, actionTitles)
            refresh()
        }
    }

    private fun drawableToBitmap(d: Drawable): Bitmap {
        val w = 72; val h = 72
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, w, h)
        d.draw(c)
        return bmp
    }

    private fun sendExplicitKey(c: MediaController?, code: Int) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0)
        if (c != null) {
            try {
                c.dispatchMediaButtonEvent(down)
                c.dispatchMediaButtonEvent(up)
                return
            } catch (_: Exception) {}
        }
        try {
            am.dispatchMediaKeyEvent(down)
            am.dispatchMediaKeyEvent(up)
        } catch (_: Exception) {}
    }

    private fun start() {
        if (island != null || !Settings.canDrawOverlays(this)) return
        wm = getSystemService(WindowManager::class.java)
        msm = getSystemService(MediaSessionManager::class.java)
        am = getSystemService(AudioManager::class.java)
        cn = ComponentName(this, SettleIslandService::class.java)
        cfg = Prefs.read(this)
        lastRingerMode = am.ringerMode
        val v = IslandView(this).apply {
            visibility = View.GONE
            onNotifTap = {
                try {
                    lastNotifIntent?.send()
                } catch (_: Exception) {}
                refresh()
            }
            onNotifAction = { idx ->
                try {
                    lastNotifActions.getOrNull(idx)?.send()
                } catch (_: Exception) {}
                refresh()
            }
            onAction = { a ->
                if (ctl == null) pick()
                val c = ctl
                if (a == "open") {
                    try {
                        val pi = c?.sessionActivity
                        if (pi != null) pi.send()
                        else packageManager.getLaunchIntentForPackage(c?.packageName ?: packageName)
                            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                            ?.let { startActivity(it) }
                    } catch (_: Exception) {}
                } else {
                    val t = c?.transportControls
                    val isPlaying = c?.playbackState?.state == PlaybackState.STATE_PLAYING ||
                        c?.playbackState?.state == PlaybackState.STATE_BUFFERING
                    when (a) {
                        "prev" -> if (t != null) {
                            try { t.skipToPrevious() } catch (_: Exception) { sendExplicitKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                        } else {
                            sendExplicitKey(null, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                        }
                        "next" -> if (t != null) {
                            try { t.skipToNext() } catch (_: Exception) { sendExplicitKey(c, KeyEvent.KEYCODE_MEDIA_NEXT) }
                        } else {
                            sendExplicitKey(null, KeyEvent.KEYCODE_MEDIA_NEXT)
                        }
                        else -> if (isPlaying) {
                            if (t != null) {
                                try { t.pause() } catch (_: Exception) {}
                            }
                            sendExplicitKey(c, KeyEvent.KEYCODE_MEDIA_PAUSE)
                        } else {
                            if (t != null) {
                                try { t.play() } catch (_: Exception) {}
                            }
                            sendExplicitKey(c, KeyEvent.KEYCODE_MEDIA_PLAY)
                        }
                    }
                }
            }
            onSeek = { pos -> if (ctl == null) pick();
                try { ctl?.transportControls?.seekTo(pos) } catch (_: Exception) {}
            }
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
        am.registerAudioDeviceCallback(audioCb, h)
        am.registerAudioPlaybackCallback(playbackCb, h)
        try {
            registerReceiver(sysReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction("android.media.VOLUME_CHANGED_ACTION")
            })
        } catch (_: Exception) {}
        pick(msm.getActiveSessions(cn))
        pushTelemetry()
        refresh()
        if (cfg.preview) v.setDemo(true)
    }

    private fun pushTelemetry() {
        val v = island ?: return
        if (!::am.isInitialized) return
        v.setDeviceTelemetry(DeviceTelemetry.currentRoute(this), DeviceTelemetry.batteryInfo(this))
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
        val hasMedia = ctl != null && !pausedHide && (playing || cfg.showPaused)
        val show = cfg.enabled && allowedOrientation && (cfg.preview || v.notifActive || v.sysAlertActive || v.hasActiveTimer || cfg.showFpsPill || hasMedia)
        v.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun pick(l: List<MediaController>? = null) {
        if (island == null) return
        val s = l ?: msm.getActiveSessions(cn)
        val n = s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: s.firstOrNull { it.sessionToken == ctl?.sessionToken && !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty() }
            ?: s.firstOrNull { !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty() }
            ?: s.firstOrNull()
        if (n?.sessionToken == ctl?.sessionToken) return
        ctl?.unregisterCallback(cb)
        ctl = n
        pausedHide = false
        if (n == null) {
            island?.setPlayerMeta("", null)
            releaseViz()
            refresh()
            return
        }
        val pName = try {
            val ai = packageManager.getApplicationInfo(n.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            n.packageName.substringAfterLast('.')
        }
        val pIcon = try {
            drawableToBitmap(packageManager.getApplicationIcon(n.packageName))
        } catch (_: Exception) {
            null
        }
        island?.setPlayerMeta(pName, pIcon)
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
        if (s?.state == PlaybackState.STATE_PLAYING || s?.state == PlaybackState.STATE_BUFFERING) {
            pausedHide = false
            ensureViz()
        } else {
            releaseViz()
            if (cfg.hideAfter > 0) {
                h.postDelayed(hideRun, cfg.hideAfter * 1000L)
            }
        }
        refresh()
    }

    private fun extractMediaSessionId(configs: List<AudioPlaybackConfiguration>? = null): Int {
        if (!::am.isInitialized) return -1
        val list = configs ?: try { am.activePlaybackConfigurations } catch (_: Exception) { null } ?: return -1
        val mediaCfg = list.firstOrNull {
            it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA || it.audioAttributes.usage == AudioAttributes.USAGE_GAME
        } ?: list.firstOrNull() ?: return -1
        return try {
            (mediaCfg.javaClass.getMethod("getAudioSessionId").invoke(mediaCfg) as? Int) ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun rebindViz(preferredSession: Int = -1) {
        releaseViz()
        lastVizAttemptMs = 0L
        ensureViz(preferredSession)
    }

    private fun releaseViz() {
        try { viz?.enabled = false } catch (_: Exception) {}
        try { viz?.release() } catch (_: Exception) {}
        viz = null
        vizSessionId = -1
    }

    private fun ensureViz(preferredSession: Int = -1) {
        if (island == null || !::am.isInitialized) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return

        val isPlaying = ctl?.playbackState?.state == PlaybackState.STATE_PLAYING ||
            ctl?.playbackState?.state == PlaybackState.STATE_BUFFERING ||
            am.isMusicActive
        if (!isPlaying) {
            if (viz != null) releaseViz()
            return
        }

        if (viz != null) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVizAttemptMs < 1500L) return
        lastVizAttemptMs = now

        val detectedSession = if (preferredSession > 0) preferredSession else extractMediaSessionId()
        val candidates = if (detectedSession > 0) intArrayOf(detectedSession, 0) else intArrayOf(0)

        for (sid in candidates) {
            try {
                val v = Visualizer(sid).apply {
                    val range = Visualizer.getCaptureSizeRange()
                    captureSize = 512.coerceIn(range[0], range[1])
                    try {
                        scalingMode = Visualizer.SCALING_MODE_NORMALIZED
                    } catch (_: Exception) {}
                    setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, r: Int) {}
                        override fun onFftDataCapture(v: Visualizer?, f: ByteArray?, r: Int) {
                            f?.let { island?.feed(it) }
                        }
                    }, Visualizer.getMaxCaptureRate(), false, true)
                    enabled = true
                }
                viz = v
                vizSessionId = sid
                return
            } catch (_: Exception) {}
        }
    }

    private fun cleanup() {
        h.removeCallbacks(loop); h.removeCallbacks(hideRun)
        releaseViz()
        ctl?.unregisterCallback(cb); ctl = null
        if (island != null) {
            try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(spl) } catch (_: Exception) {}
            try { msm.removeOnActiveSessionsChangedListener(sessionsCb) } catch (_: Exception) {}
            try { am.unregisterAudioDeviceCallback(audioCb) } catch (_: Exception) {}
            try { am.unregisterAudioPlaybackCallback(playbackCb) } catch (_: Exception) {}
            try { unregisterReceiver(sysReceiver) } catch (_: Exception) {}
            try { wm.removeView(island) } catch (_: Exception) {}
            island = null
        }
    }
}
