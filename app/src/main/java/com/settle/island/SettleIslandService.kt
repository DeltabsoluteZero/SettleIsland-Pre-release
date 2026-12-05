package com.settle.island

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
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
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadata
import android.media.audiofx.Visualizer
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as LP
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class SettleIslandService : NotificationListenerService() {
    companion object {
        @Volatile var isOverlayActive: Boolean = false
        @Volatile var instance: SettleIslandService? = null

        @Volatile private var activeSfxPlayer: android.media.MediaPlayer? = null
        @Volatile private var lastSfxPlayedAtMs: Long = 0L

        /** null = playing, otherwise the reason it did not play. */
        fun playCustomNotifSfx(ctx: android.content.Context, forcePreview: Boolean = false): String? =
            SfxPlayer.play(ctx, forcePreview)

        fun sendMediaKey(ctx: android.content.Context, keyCode: Int) {
            try {
                val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
                val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
                val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode)
                am.dispatchMediaKeyEvent(down)
                am.dispatchMediaKeyEvent(up)
            } catch (_: Throwable) {}
        }

        fun togglePlayPause(ctx: android.content.Context, hintWasPlaying: Boolean? = null) {
            var wantPlay = (hintWasPlaying != true)
            try {
                val msm = ctx.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                val cn = ComponentName(ctx, SettleIslandService::class.java)
                val sessions = msm?.getActiveSessions(cn).orEmpty()
                val playingCtrl = sessions.firstOrNull {
                    it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING ||
                        it.playbackState?.state == android.media.session.PlaybackState.STATE_BUFFERING
                }
                val targetCtrl = playingCtrl
                    ?: instance?.ctl
                    ?: sessions.firstOrNull {
                        !it.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty()
                    }
                    ?: sessions.firstOrNull()

                if (targetCtrl != null) {
                    val st = targetCtrl.playbackState?.state
                    val isPlayingNow = playingCtrl != null ||
                        st == android.media.session.PlaybackState.STATE_PLAYING ||
                        st == android.media.session.PlaybackState.STATE_BUFFERING ||
                        (st == null && hintWasPlaying == true)
                    wantPlay = !isPlayingNow
                    if (isPlayingNow) {
                        targetCtrl.transportControls.pause()
                    } else {
                        targetCtrl.transportControls.play()
                    }
                }
            } catch (_: Throwable) {}

            val appCtx = ctx.applicationContext
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try {
                    val msm = appCtx.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                    val cn = ComponentName(appCtx, SettleIslandService::class.java)
                    val nowPlaying = msm?.getActiveSessions(cn).orEmpty().any {
                        it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING ||
                            it.playbackState?.state == android.media.session.PlaybackState.STATE_BUFFERING
                    }
                    if (wantPlay != nowPlaying) {
                        sendMediaKey(
                            appCtx,
                            if (wantPlay) android.view.KeyEvent.KEYCODE_MEDIA_PLAY else android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                        )
                    }
                } catch (_: Throwable) {}
            }, 180L)
        }

        fun skipPrev(ctx: android.content.Context) {
            instance?.let {
                it.mediaPrev()
                return
            }
            var handled = false
            try {
                val msm = ctx.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                val sessions = msm?.getActiveSessions(ComponentName(ctx, SettleIslandService::class.java)).orEmpty()
                val ctrl = sessions.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
                if (ctrl != null) {
                    ctrl.transportControls.skipToPrevious()
                    handled = true
                }
            } catch (_: Throwable) {}
            if (!handled) sendMediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }

        fun skipNext(ctx: android.content.Context) {
            instance?.let {
                it.mediaNext()
                return
            }
            var handled = false
            try {
                val msm = ctx.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                val sessions = msm?.getActiveSessions(ComponentName(ctx, SettleIslandService::class.java)).orEmpty()
                val ctrl = sessions.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
                if (ctrl != null) {
                    ctrl.transportControls.skipToNext()
                    handled = true
                }
            } catch (_: Throwable) {}
            if (!handled) sendMediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
        }

        fun seekFraction(ctx: android.content.Context, frac: Float) {
            instance?.let {
                it.seekToFraction(frac)
                return
            }
            try {
                val msm = ctx.getSystemService(android.content.Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                val sessions = msm?.getActiveSessions(ComponentName(ctx, SettleIslandService::class.java)).orEmpty()
                val ctrl = sessions.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull() ?: return
                val dur = ctrl.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                if (dur > 0L) ctrl.transportControls.seekTo((dur * frac.coerceIn(0f, 1f)).toLong())
            } catch (_: Throwable) {}
        }

    }

    private data class NotifActionItem(
        val title: String,
        val intent: PendingIntent,
        val remoteInput: RemoteInput?
    )

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var msm: MediaSessionManager
    private lateinit var am: AudioManager
    private var cm: CameraManager? = null
    private lateinit var cn: ComponentName
    private lateinit var lp: LP
    private lateinit var cfg: Prefs.Cfg
    private var rootView: FrameLayout? = null
    private var island: IslandView? = null
    private var touchProxyView: View? = null
    private lateinit var touchLp: LP
    private var lastTouchSig: Int = Int.MIN_VALUE
    private var replyBar: LinearLayout? = null
    private var replyInput: EditText? = null
    private var pendingReplyItem: NotifActionItem? = null

    private var ctl: MediaController? = null
    private var viz: Visualizer? = null
    private var vizSessionId = -1
    private var lastVizAttemptMs = 0L
    private var pausedHide = false
    private var pinnedToken: android.media.session.MediaSession.Token? = null
    private var pinnedUntilMs = 0L
    private var lastLpSig = Int.MIN_VALUE
    private var lastNotifIntent: PendingIntent? = null
    private var lastNotifActions: List<NotifActionItem> = emptyList()
    private var activeTimerKey: String? = null
    private var activeProgressKey: String? = null
    private var activeNavKey: String? = null
    private var activeCallKey: String? = null
    private var lastRingerMode = -1
    private var lastAirplaneModeState = -1
    private var torchCameraId: String? = null
    private var torchLevel: Int = 1



    private fun resolveBestTorchCameraId(manager: CameraManager?): String? {
        if (manager == null) return null
        return try {
            var bestId: String? = null
            var bestScore = -1
            for (cid in manager.cameraIdList) {
                val chars = manager.getCameraCharacteristics(cid)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                val maxLvl = if (Build.VERSION.SDK_INT >= 33) {
                    chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                } else 1
                val score = (if (facing == CameraCharacteristics.LENS_FACING_BACK) 1000 else 0) + maxLvl
                if (score > bestScore) {
                    bestScore = score
                    bestId = cid
                }
            }
            bestId ?: manager.cameraIdList.firstOrNull()
        } catch (_: Throwable) {
            manager.cameraIdList.firstOrNull()
        }
    }

    private fun resolveTorchMaxLevel(manager: CameraManager?, id: String?): Int {
        if (manager == null || id == null || Build.VERSION.SDK_INT < 33) return 1
        return try {
            val maxLvl = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
            maxLvl.coerceAtLeast(1)
        } catch (_: Throwable) {
            1
        }
    }
    private var activeCameras = HashSet<String>()
    private var micActive = false
    private var lastTrafficBytes = 0L
    private var lastTrafficMs = 0L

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

    private val recordingCb = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            micActive = !configs.isNullOrEmpty()
            island?.setPrivacyIndicators(micActive, activeCameras.isNotEmpty())
        }
    }

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (enabled) torchCameraId = cameraId
            val maxLvl = resolveTorchMaxLevel(cm, cameraId)
            val curLvl = if (enabled) torchLevel.coerceIn(1, maxLvl) else 0
            if (!enabled) torchLevel = 1
            island?.setTorchState(enabled, curLvl, maxLvl)
            refresh()
        }

        override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
            torchCameraId = cameraId
            torchLevel = newStrengthLevel.coerceAtLeast(1)
            val maxLvl = resolveTorchMaxLevel(cm, cameraId)
            island?.setTorchState(true, torchLevel.coerceIn(1, maxLvl), maxLvl)
            refresh()
        }
    }

    private val camAvailCb = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            activeCameras.add(cameraId)
            island?.setPrivacyIndicators(micActive, activeCameras.isNotEmpty())
        }
        override fun onCameraAvailable(cameraId: String) {
            activeCameras.remove(cameraId)
            island?.setPrivacyIndicators(micActive, activeCameras.isNotEmpty())
        }
    }

    private val sysReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pushTelemetry()
            if (!::cfg.isInitialized) return
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> LiveActivityHub.onBatteryChanged(intent)
                android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    @Suppress("DEPRECATION")
                    val dev = intent.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
                    LiveActivityHub.onBluetoothConnected(this@SettleIslandService, dev)
                }
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT -> {
                    refresh()
                    return
                }
            }
            if (!cfg.enabled || !cfg.systemPills) return
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    val watts = DeviceTelemetry.chargingWatts(this@SettleIslandService)
                    val titleTxt = if (watts > 0) "${watts}W" else "Charging"
                    island?.showSystemAlert(titleTxt, "$pct%", Color.rgb(52, 211, 153), "bolt", 3200L)
                    refresh()
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val enabled = intent.getBooleanExtra("state", false)
                    val stateInt = if (enabled) 1 else 0
                    if (lastAirplaneModeState != stateInt) {
                        lastAirplaneModeState = stateInt
                        island?.showSystemAlert(
                            "Airplane Mode",
                            if (enabled) "On" else "Off",
                            if (enabled) Color.rgb(251, 146, 60) else Color.rgb(148, 163, 184),
                            "airplane",
                            2400L
                        )
                        refresh()
                    }
                }
                Intent.ACTION_BATTERY_LOW -> {
                    val (pct, _) = DeviceTelemetry.batteryInfo(this@SettleIslandService)
                    island?.showSystemAlert("Low Battery", "$pct% Remaining", Color.rgb(255, 92, 92), "bolt")
                    refresh()
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val mode = am.ringerMode
                    if (lastRingerMode != -1 && mode != lastRingerMode) {
                        val (title, sub, col, icon) = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> listOf("Silent", "Muted", Color.rgb(255, 107, 107), "silent")
                            AudioManager.RINGER_MODE_VIBRATE -> listOf("Vibrate", "Haptic", Color.rgb(255, 212, 59), "vibrate")
                            else -> listOf("Ring", "Sound", Color.rgb(77, 171, 247), "bell")
                        }
                        island?.showSystemAlert(title as String, sub as String, col as Int, icon as String, 2400L)
                        refresh()
                    }
                    lastRingerMode = mode
                }
            }
        }
    }

    private fun isScreenInteractive(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        return pm?.isInteractive ?: true
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!isScreenInteractive()) {
                releaseViz()
                stopAudioFftVisualizer()
                AudioSyncEngine.stop()
                h.postDelayed(this, 10_000L)
                return
            }
            start()
            ensureViz()
            pushTelemetry()
            updateNetSpeed()
            resyncMedia()
            refresh()
            val nextDelay = if (
                ctl?.playbackState?.state == PlaybackState.STATE_PLAYING ||
                island?.hasActiveTimer == true ||
                island?.localStopwatchRunning == true ||
                island?.hasDownloadProgress == true
            ) 2500L else 6000L
            h.postDelayed(this, nextDelay)
        }
    }

    override fun onListenerConnected() {
        startWave5Systems()
        registerWave3HardwareReceiver()
        h.removeCallbacks(loop)
        loop.run()
    }
    override fun onListenerDisconnected() = cleanup()
    override fun onDestroy() {
        instance = null
        cleanup()
        super.onDestroy()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        try {
            val isLand = (newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            IslandView.isLandscapeMode = isLand
            val rv = rootView
            if (rv != null && ::wm.isInitialized && ::lp.isInitialized) {
                val targetX = if (isLand) -(resources.displayMetrics.widthPixels / 4) else 0
                lp.x = targetX
                wm.updateViewLayout(rv, lp)
                val pv = touchProxyView
                if (pv != null && ::touchLp.isInitialized && pv.isAttachedToWindow) {
                    touchLp.x = targetX
                    wm.updateViewLayout(pv, touchLp)
                }
            }
        } catch (_: Throwable) {}
        super.onConfigurationChanged(newConfig)
        refresh()
    }

    private fun updateNetSpeed() {
        val v = island ?: return
        val now = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return
        val total = rx + tx
        if (lastTrafficMs > 0L && now > lastTrafficMs && total >= lastTrafficBytes) {
            val dtSec = (now - lastTrafficMs) / 1000.0
            val bps = ((total - lastTrafficBytes) / dtSec).toLong()
            val formatted = when {
                bps >= 1_048_576L -> String.format(Locale.US, "%.1fMB/s", bps / 1_048_576.0)
                bps >= 1024L -> "${bps / 1024L}KB/s"
                else -> "${bps}B/s"
            }
            v.setNetworkSpeed(formatted)
        }
        lastTrafficBytes = total
        lastTrafficMs = now
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.notification?.category == android.app.Notification.CATEGORY_CALL) IslandView.clearActiveCall()
        LiveActivityHub.onNotificationRemoved(sbn)
        if (sbn == null) return
        if (sbn.key == activeTimerKey) {
            activeTimerKey = null
            h.post { island?.clearExternalTimer(); refresh() }
        }
        if (sbn.key == activeProgressKey) {
            activeProgressKey = null
            h.post { island?.clearDownloadProgress(); refresh() }
        }
        if (sbn.key == activeNavKey) {
            activeNavKey = null
            h.post { island?.clearNavigation(); refresh() }
        }
        if (sbn.key == activeCallKey) {
            activeCallKey = null
            h.post { island?.clearCall(); refresh() }
        }
    }


    private fun scanNotificationForOtp(sbn: android.service.notification.StatusBarNotification?) {
        try {
            if (sbn == null || sbn.packageName == packageName) return
            val extras = sbn.notification?.extras ?: return
            val titleTxt = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
            val bodyTxt = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
            val bigTxt = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            val combined = "$titleTxt $bodyTxt $bigTxt".trim()
            if (combined.isEmpty()) return

            val keywordRegex = Regex(
                """\b(otp|code|verif(?:y|ication)|passcode|pin|2fa|auth|login|security|token|รหัส|ยืนยัน)\b""",
                RegexOption.IGNORE_CASE
            )
            if (!keywordRegex.containsMatchIn(combined)) return

            val codeRegex = Regex("""(?<!\d)(\d{4,8}|\d{3}[\s-]\d{3})(?!\d)""")
            val match = codeRegex.find(combined) ?: return
            val cleanDigits = match.groupValues[1].replace(Regex("""[\s-]"""), "")
            if (cleanDigits.length !in 4..8) return

            val appName = try {
                val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
                packageManager.getApplicationLabel(ai).toString()
            } catch (_: Throwable) {
                titleTxt.ifEmpty { "Verification" }
            }
            IslandView.publishOtpCode(cleanDigits, appName)
        } catch (_: Throwable) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        parseActiveCallNotification(sbn)
        parseLiveActivityNotification(sbn)
        scanNotificationForOtp(sbn)
        LiveActivityHub.onNotificationPosted(this, sbn)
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

        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim() ?: ""
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val title = rawTitle
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val text = (if (!bigText.isNullOrEmpty()) bigText else extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()) ?: ""

        // Active / Incoming Call Pill
        if (cfg.navAndCallPills && n.category == Notification.CATEGORY_CALL) {
            val appIcon = try { drawableToBitmap(packageManager.getApplicationIcon(sbn.packageName)) } catch (_: Exception) { null }
            val validActions = n.actions
                ?.filter { !it.title.isNullOrBlank() && it.actionIntent != null }
                ?.take(3)
                ?.map { NotifActionItem(it.title.toString(), it.actionIntent, null) } ?: emptyList()
            lastNotifActions = validActions
            lastNotifIntent = n.contentIntent
            activeCallKey = sbn.key
            val startMs = if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) && n.`when` > 0L) n.`when` else 0L
            h.post {
                island?.setCall(title.ifEmpty { appName }, text.ifEmpty { "Incoming Call" }, startMs, appIcon, validActions.map { it.title })
                refresh()
            }
            return
        }

        // Turn-by-Turn Navigation Pill (Google Maps / Waze)
        if (cfg.navAndCallPills && (n.category == Notification.CATEGORY_NAVIGATION || sbn.packageName == "com.google.android.apps.maps" || sbn.packageName == "com.waze") && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            if (title.isNotEmpty() || text.isNotEmpty()) {
                val combined = "$title $text".lowercase()
                val dir = when {
                    combined.contains("left") -> "left"
                    combined.contains("right") -> "right"
                    else -> "straight"
                }
                activeNavKey = sbn.key
                h.post {
                    island?.setNavigation(title, text.ifEmpty { appName }, dir)
                    refresh()
                }
                return
            }
        }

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

        // Live Download Progress Ring support
        val progMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progIndet = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        if (progMax > 0 && !progIndet) {
            val progCur = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val pct = ((progCur * 100f) / progMax).toInt().coerceIn(0, 100)
            val appIcon = try {
                drawableToBitmap(packageManager.getApplicationIcon(sbn.packageName))
            } catch (_: Exception) {
                null
            }
            if (pct >= 100) {
                activeProgressKey = null
                h.post {
                    island?.clearDownloadProgress()
                    refresh()
                }
            } else {
                activeProgressKey = sbn.key
                h.post {
                    island?.setDownloadProgress(appName, title.ifEmpty { appName }, pct, appIcon)
                    refresh()
                }
            }
            return
        }

        // Live lyric line extraction if current media player posts ongoing lyric text
        if (sbn.packageName == ctl?.packageName && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            val lyric = text.ifEmpty { title }
            val md = ctl?.metadata
            val known = listOf(
                MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM,
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE
            ).mapNotNull { md?.getString(it) } + appName
            if (lyric.isNotEmpty() && known.none { it.equals(lyric, ignoreCase = true) }) {
                h.post { island?.setLyricLine(lyric) }
            }
            return
        }

        if (!cfg.notifEnabled) return
        if (cfg.blockedApps.contains(sbn.packageName)) return
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return
        if (title.isEmpty() && text.isEmpty()) return

        // Match custom per-person contact rule (checks sender title & conversation title)
        val haystack = "$title $convTitle".lowercase()
        val matchedRule = cfg.contactRules.firstOrNull { rule ->
            haystack.contains(rule.senderMatch.lowercase())
        }

        val appIcon = try {
            drawableToBitmap(packageManager.getApplicationIcon(sbn.packageName))
        } catch (_: Exception) {
            null
        }

        val validActions = n.actions
            ?.filter { !it.title.isNullOrBlank() && it.actionIntent != null }
            ?.take(3)
            ?.map { act ->
                val ri = act.remoteInputs?.firstOrNull()
                NotifActionItem(act.title.toString(), act.actionIntent, ri)
            } ?: emptyList()

        lastNotifActions = validActions
        lastNotifIntent = n.contentIntent

        h.post {
            closeInlineReply(dismissNotif = false)
            island?.showNotification(
                appName,
                title,
                text,
                appIcon,
                validActions.map { it.title },
                validActions.map { it.remoteInput != null },
                customTag = matchedRule?.customTag ?: "",
                overrideColorKey = matchedRule?.colorKey
            )
            playCustomNotifSfx(this@SettleIslandService, forcePreview = false)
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

    private fun supportsAction(c: MediaController?, action: Long): Boolean {
        val acts = c?.playbackState?.actions ?: return false
        return acts == 0L || (acts and action) != 0L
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

    private fun openInlineReply(item: NotifActionItem) {
        val rv = rootView ?: return
        val bar = replyBar ?: return
        val input = replyInput ?: return
        pendingReplyItem = item
        input.setText("")
        input.hint = "Reply..."
        bar.visibility = View.VISIBLE
        island?.setReplyInputOpen(true)

        lp.flags = (lp.flags and LP.FLAG_NOT_FOCUSABLE.inv()) and LP.FLAG_NOT_TOUCHABLE.inv()
        lp.softInputMode = LP.SOFT_INPUT_STATE_VISIBLE
        try { wm.updateViewLayout(rv, lp) } catch (_: Exception) {}

        h.postDelayed({
            input.requestFocus()
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 60L)
    }

    private fun submitInlineReply() {
        val item = pendingReplyItem
        val msg = replyInput?.text?.toString()?.trim().orEmpty()
        if (item != null && item.remoteInput != null && msg.isNotEmpty()) {
            try {
                val results = Bundle().apply {
                    putCharSequence(item.remoteInput.resultKey, msg)
                }
                val fill = Intent().also {
                    RemoteInput.addResultsToIntent(arrayOf(item.remoteInput), it, results)
                }
                item.intent.send(this, 0, fill)
            } catch (_: Exception) {}
        }
        closeInlineReply(dismissNotif = true)
    }

    private fun closeInlineReply(dismissNotif: Boolean) {
        val rv = rootView ?: return
        val bar = replyBar ?: return
        val input = replyInput
        pendingReplyItem = null
        if (input != null) {
            try {
                val imm = getSystemService(InputMethodManager::class.java)
                imm?.hideSoftInputFromWindow(input.windowToken, 0)
            } catch (_: Exception) {}
        }
        bar.visibility = View.GONE
        lp.flags = lp.flags or LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(rv, lp) } catch (_: Exception) {}
        if (dismissNotif) {
            island?.dismissNotification()
        } else {
            island?.setReplyInputOpen(false)
        }
        refresh()
    }

    private fun buildReplyBar(density: Float): LinearLayout {
        fun dpI(v: Float) = (v * density).toInt()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(12f), dpI(4f), dpI(8f), dpI(4f))
            background = GradientDrawable().apply {
                setColor(Color.argb(235, 28, 30, 38))
                cornerRadius = 18f * density
                setStroke(dpI(1f), Color.argb(65, 255, 255, 255))
            }
            visibility = View.GONE
        }
        val edit = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(150, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitInlineReply()
                    true
                } else false
            }
        }
        val sendBtn = TextView(this).apply {
            text = "Send"
            setTextColor(Color.rgb(124, 92, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dpI(10f), dpI(6f), dpI(8f), dpI(6f))
            setOnClickListener { submitInlineReply() }
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.argb(190, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dpI(6f), dpI(6f), dpI(6f), dpI(6f))
            setOnClickListener { closeInlineReply(dismissNotif = false) }
        }
        bar.addView(edit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(sendBtn)
        bar.addView(closeBtn)
        replyInput = edit
        return bar
    }

    private fun start() {
        instance = this
        if (island != null) return
        if (!Prefs.sp(this).getBoolean("enabled", true)) return
        if (!Settings.canDrawOverlays(this)) return
        wm = getSystemService(WindowManager::class.java)
        msm = getSystemService(MediaSessionManager::class.java)
        am = getSystemService(AudioManager::class.java)
        cm = getSystemService(CameraManager::class.java)
        cn = ComponentName(this, SettleIslandService::class.java)
        cfg = Prefs.read(this)
        lastRingerMode = am.ringerMode
        val density = resources.displayMetrics.density

        val v = IslandView(this).apply {
            onToggleTorchOff = {
                try {
                    val manager = cm
                    val id = torchCameraId ?: resolveBestTorchCameraId(manager)
                    if (manager != null && id != null) {
                        manager.setTorchMode(id, false)
                    }
                } catch (_: Exception) {}
                torchLevel = 1
                setTorchState(false, 0, resolveTorchMaxLevel(cm, torchCameraId))
                refresh()
            }
            onSetTorchLevel = { level ->
                try {
                    val manager = cm
                    val id = torchCameraId ?: resolveBestTorchCameraId(manager)
                    if (manager != null && id != null) {
                        torchCameraId = id
                        val maxLvl = resolveTorchMaxLevel(manager, id)
                        if (level <= 0) {
                            manager.setTorchMode(id, false)
                            torchLevel = 1
                            setTorchState(false, 0, maxLvl)
                            refresh()
                        } else if (Build.VERSION.SDK_INT >= 33 && maxLvl > 1) {
                            val clamped = level.coerceIn(1, maxLvl)
                            torchLevel = clamped
                            manager.turnOnTorchWithStrengthLevel(id, clamped)
                            setTorchState(true, clamped, maxLvl)
                        } else {
                            torchLevel = 1
                            manager.setTorchMode(id, true)
                            setTorchState(true, 1, 1)
                        }
                    }
                } catch (_: Exception) {}
            }
            onDragPosition = { nx, ny ->
                Prefs.sp(this@SettleIslandService).edit().putFloat("x", nx).putFloat("y", ny).apply()
            }
            onPinchScale = { nextPct ->
                Prefs.sp(this@SettleIslandService).edit().putFloat("size", nextPct).apply()
            }
            onNotifTap = {
                try {
                    lastNotifIntent?.send()
                } catch (_: Exception) {}
                refresh()
            }
            onNotifAction = { idx ->
                try {
                    lastNotifActions.getOrNull(idx)?.intent?.send()
                } catch (_: Exception) {}
                refresh()
            }
            onNotifReply = { idx ->
                val item = lastNotifActions.getOrNull(idx)
                if (item != null && item.remoteInput != null) {
                    openInlineReply(item)
                }
            }
            onSwitchPlayer = {
                cycleSession()
            }
            onSetVolume = { pct ->
                try {
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val targetIdx = ((pct / 100f) * max).toInt().coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetIdx, 0)
                } catch (_: Exception) {}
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
                        "prev" -> if (t != null && supportsAction(c, PlaybackState.ACTION_SKIP_TO_PREVIOUS)) {
                            try { t.skipToPrevious() } catch (_: Exception) { sendExplicitKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                        } else {
                            sendExplicitKey(null, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                        }
                        "next" -> if (t != null && supportsAction(c, PlaybackState.ACTION_SKIP_TO_NEXT)) {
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
            onSeek = { pos ->
                if (ctl == null) pick()
                try { ctl?.transportControls?.seekTo(pos) } catch (_: Exception) {}
            }
        }

        val container = FrameLayout(this).apply {
            visibility = View.GONE
        }
        val bar = buildReplyBar(density)
        container.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        container.addView(
            bar,
            FrameLayout.LayoutParams((324 * density).toInt(), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = (16 * density).toInt()
            }
        )

        lp = LP(
            LP.WRAP_CONTENT, LP.WRAP_CONTENT, LP.TYPE_APPLICATION_OVERLAY,
            LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCHABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_LAYOUT_IN_SCREEN or LP.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val (initTw, initTh) = v.currentTouchBoxSize()
        touchLp = LP(
            initTw, initTh, LP.TYPE_APPLICATION_OVERLAY,
            LP.FLAG_NOT_FOCUSABLE or LP.FLAG_NOT_TOUCH_MODAL or LP.FLAG_WATCH_OUTSIDE_TOUCH or LP.FLAG_LAYOUT_IN_SCREEN or LP.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        place()
        val proxy = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { pv, ev ->
                val copy = android.view.MotionEvent.obtain(ev)
                val dx = (v.width - pv.width) * 0.5f
                copy.offsetLocation(dx, 0f)
                val handled = v.dispatchTouchEvent(copy)
                copy.recycle()
                handled
            }
        }
        wm.addView(container, lp)
        wm.addView(proxy, touchLp)
        touchProxyView = proxy
        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncTouchProxyBounds()
        }
            isOverlayActive = true
        rootView = container
        island = v
        replyBar = bar
        v.cfg = cfg

        Prefs.sp(this).registerOnSharedPreferenceChangeListener(spl)
        msm.addOnActiveSessionsChangedListener(sessionsCb, cn)
        am.registerAudioDeviceCallback(audioCb, h)
        am.registerAudioPlaybackCallback(playbackCb, h)
        am.registerAudioRecordingCallback(recordingCb, h)
        try { cm?.registerTorchCallback(torchCb, h) } catch (_: Exception) {}
        try { cm?.registerAvailabilityCallback(camAvailCb, h) } catch (_: Exception) {}
        try {
            val sysFilter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(sysReceiver, sysFilter, Context.RECEIVER_EXPORTED) else registerReceiver(sysReceiver, sysFilter)
        } catch (_: Exception) {}
        lastAirplaneModeState = try {
            android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0)
        } catch (_: Throwable) { 0 }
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

    private fun syncTouchProxyBounds() {
        val v = island ?: return
        val pv = touchProxyView ?: return
        if (!::wm.isInitialized || !::touchLp.isInitialized || !pv.isAttachedToWindow) return
        val (tw, th) = v.currentTouchBoxSize()
        val blurSig = if (Build.VERSION.SDK_INT >= 31) touchLp.blurBehindRadius else 0
        val sig = tw * 31 + th * 17 + touchLp.x * 7 + touchLp.y + blurSig * 13 + touchLp.flags
        if (sig != lastTouchSig) {
            lastTouchSig = sig
            touchLp.width = tw
            touchLp.height = th
            try { wm.updateViewLayout(pv, touchLp) } catch (_: Exception) {}
        }
    }

    private fun place() {
        val d = resources.displayMetrics.density
        lp.x = (cfg.x * d).toInt()
        lp.y = if (cfg.shape.attached) 0 else (cfg.y * d).toInt()
        if (::touchLp.isInitialized) {
            touchLp.x = lp.x
            touchLp.y = lp.y
        }
        val isGlass = (cfg.bg == "glass" || cfg.bg == "frosted" || Prefs.sp(this).getBoolean("liquidGlass", false))
        val blurPx = if (isGlass && cfg.glassBlurRadius > 0) {
            (cfg.glassBlurRadius * d * 1.45f).toInt().coerceIn(8, 180)
        } else 0
        lp.flags = lp.flags and LP.FLAG_BLUR_BEHIND.inv()
        lp.dimAmount = 0f
        if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 0
        if (::touchLp.isInitialized) {
            touchLp.flags = touchLp.flags and LP.FLAG_BLUR_BEHIND.inv()
            touchLp.dimAmount = 0f
            if (Build.VERSION.SDK_INT >= 31) touchLp.blurBehindRadius = 0
        }
    }

    private fun applyCfg() {
        val v = island ?: return
        val rv = rootView ?: return
        val old = cfg
        cfg = Prefs.read(this)
        v.cfg = cfg
        IslandView.forceReloadConfig(this)
        place()
        refresh()
        if (cfg.x != old.x || cfg.y != old.y || cfg.shape != old.shape || cfg.bg != old.bg || cfg.glassBlurRadius != old.glassBlurRadius) {
            try { wm.updateViewLayout(rv, lp) } catch (_: Exception) {}
        }
        if (cfg.dragMode != old.dragMode) {
            v.setDragAlignmentMode(cfg.dragMode)
        }
        if (cfg.preview != old.preview) {
            if (cfg.preview) v.setDemo(true) else { v.setDemo(false); meta(ctl?.metadata); state(ctl?.playbackState) }
        }
    }

    
    



    fun isViewAttached(): Boolean = (island?.isAttachedToWindow == true) || (island != null)

    fun enableOverlay() {
        try {
            instance = this
            h.removeCallbacks(loop)
            loop.run()
            isOverlayActive = (island != null)
        } catch (_: Throwable) {}
    }

    fun disableOverlay() {
        try { h.removeCallbacks(loop) } catch (_: Throwable) {}
        cleanup()
        isOverlayActive = false
    }

    fun forwardLyricLine(line: String) {
        island?.updateLyricLine(line)
    }


// sysEventsReceiver consolidated into sysReceiver

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        super.onTaskRemoved(rootIntent)
        try {
            requestRebind(ComponentName(applicationContext, SettleIslandService::class.java))
        } catch (_: Throwable) {}
    }

    fun switchMediaSession(delta: Int = 1) {
        // The swipe / "Switch Media App" button used to change a counter only; the island never rebound.
        try {
            val list = validSessions()
            if (list.size > 1) {
                val cur = list.indexOfFirst { it.sessionToken == ctl?.sessionToken }.coerceAtLeast(0)
                val next = list[((cur + delta) % list.size + list.size) % list.size]
                pinnedToken = next.sessionToken
                pinnedUntilMs = SystemClock.elapsedRealtime() + 60_000L
                bindController(next, list.size)
            }
        } catch (_: Throwable) {}
        LiveActivityHub.cycleMediaSession(this, delta)
        refresh()
    }

    fun cycleAudioOutput() {
        val label = LiveActivityHub.cycleAudioOutput(this)
        android.widget.Toast.makeText(this, "Audio Output: $label", android.widget.Toast.LENGTH_SHORT).show()
        refresh()
    }

    fun toggleCallMute() {
        LiveActivityHub.toggleCallMute(this)
        refresh()
    }


    private fun dispatchFallbackMediaKey(keyCode: Int) {
        try {
            val am = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode))
        } catch (_: Throwable) {}
    }

    

    

    


    private fun resolveActiveController(): android.media.session.MediaController? {
        val sessions = try { validSessions() } catch (_: Throwable) { emptyList() }
        val activelyPlaying = sessions.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING ||
                it.playbackState?.state == PlaybackState.STATE_BUFFERING
        }
        if (activelyPlaying != null) {
            ctl = activelyPlaying
            return activelyPlaying
        }
        ctl?.let { current ->
            if (sessions.isEmpty() || sessions.any { it.sessionToken == current.sessionToken }) {
                return current
            }
        }
        val fallback = sessions.firstOrNull() ?: LiveActivityHub.refreshMediaSessions(this)
        if (fallback != null) ctl = fallback
        return fallback
    }

    fun mediaPrev() {
        val ctrl = resolveActiveController()
        if (ctrl != null) {
            try { ctrl.transportControls.skipToPrevious() } catch (_: Throwable) {}
        } else {
            dispatchFallbackMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
        refresh()
    }

    fun mediaPlayPause() {
        val ctrl = resolveActiveController()
        if (ctrl != null) {
            try {
                val st = ctrl.playbackState?.state
                val isPlayingNow = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
                if (isPlayingNow) {
                    ctrl.transportControls.pause()
                } else {
                    ctrl.transportControls.play()
                }
            } catch (_: Throwable) {
                sendMediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            }
        } else {
            sendMediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
        refresh()
    }

    fun mediaNext() {
        val ctrl = resolveActiveController()
        if (ctrl != null) {
            try { ctrl.transportControls.skipToNext() } catch (_: Throwable) {}
        } else {
            dispatchFallbackMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
        }
        refresh()
    }

    fun seekToFraction(frac: Float) {
        val ctrl = resolveActiveController() ?: return
        try {
            val dur = ctrl.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            if (dur > 0L) {
                ctrl.transportControls.seekTo((dur * frac.coerceIn(0f, 1f)).toLong())
            }
        } catch (_: Throwable) {}
        refresh()
    }


    fun cancelNotificationByKey(key: String) {
        try {
            cancelNotification(key)
        } catch (_: Throwable) {}
    }

    fun triggerNotifAction(index: Int) {
        try {
            val item = lastNotifActions.getOrNull(index) ?: return
            if (item.remoteInput != null) {
                openInlineReply(item)
                return
            }
            item.intent?.send()
            island?.dismissNotification()
            refresh()
        } catch (_: Throwable) {}
    }

    fun openCurrentNotif() {
        try {
            // No cached SBN field; collapse cleanly
            island?.dismissNotification()
            refresh()
        } catch (_: Throwable) {
            try {
                island?.dismissNotification()
                refresh()
            } catch (_: Throwable) {}
        }
    }

    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            h.post { refresh() }
            return
        }
        updateBatteryTemperature()
        updateForegroundGameState()
        val prevCfg = if (::cfg.isInitialized) cfg else null
        cfg = Prefs.read(this); val latestCfg = cfg
        island?.let { v ->
            isOverlayActive = true
            LiveActivityHub.refreshMediaSessions(this)
            LiveActivityHub.refreshOutputLabel(this)
            val hideNow = LiveActivityHub.shouldHideIsland(this, latestCfg)
            val nextVis = if (hideNow) android.view.View.GONE else android.view.View.VISIBLE
            if (v.visibility != nextVis) v.visibility = nextVis
            if (prevCfg != latestCfg) {
                v.applyConfig(latestCfg)
            }
            try {
                val rvNow = rootView
                if (rvNow != null && ::wm.isInitialized && ::lp.isInitialized) {
                    lp.format = PixelFormat.TRANSLUCENT
                    lp.dimAmount = 0f
                    if (replyBar?.visibility != View.VISIBLE) {
                        lp.flags = lp.flags or LP.FLAG_NOT_TOUCHABLE
                    } else {
                        lp.flags = lp.flags and LP.FLAG_NOT_TOUCHABLE.inv()
                    }
                    val isGlass = (latestCfg.bg == "glass" || latestCfg.bg == "frosted" || Prefs.sp(this).getBoolean("liquidGlass", false))
                    val blurPx = if (isGlass && latestCfg.glassBlurRadius > 0) {
                        (latestCfg.glassBlurRadius * resources.displayMetrics.density * 1.45f).toInt().coerceIn(4, 180)
                    } else 0
                    lp.flags = lp.flags and LP.FLAG_BLUR_BEHIND.inv()
                    lp.dimAmount = 0f
                    if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 0
                    rvNow.background = null
                    if (::touchLp.isInitialized) {
                        touchLp.flags = touchLp.flags and LP.FLAG_BLUR_BEHIND.inv()
                        if (Build.VERSION.SDK_INT >= 31) touchLp.blurBehindRadius = 0
                    }
                    val lpSig = lp.flags * 31 + blurPx
                    if (lpSig != lastLpSig) { lastLpSig = lpSig; wm.updateViewLayout(rvNow, lp) }
                }
            } catch (_: Throwable) {}
        }

        val v = island ?: return
        val rv = rootView ?: return
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val km = getSystemService(KeyguardManager::class.java)
        val lockedHidden = cfg.hideLockscreen && (km?.isKeyguardLocked == true)
        val playing = ctl?.playbackState?.state == PlaybackState.STATE_PLAYING ||
            ctl?.playbackState?.state == PlaybackState.STATE_BUFFERING
        val allowedOrientation = !cfg.hideLandscape || !isLandscape || cfg.preview || cfg.dragMode
        val hasMedia = ctl != null && !pausedHide && (playing || cfg.showPaused)
        val hasPrivacy = cfg.privacyDots && (v.micInUse || v.camInUse)
        val hasTorch = cfg.flashlightPill && v.torchActive
        val isPlugged = cfg.persistentChargingPill && DeviceTelemetry.batteryInfo(this).second
        val show = (cfg.enabled && allowedOrientation && !lockedHidden &&
            (cfg.preview || v.notifActive || v.callActive || v.navActive || hasTorch || hasPrivacy || v.sysAlertActive || v.hasActiveTimer || v.hasDownloadProgress || v.localStopwatchRunning || cfg.showFpsPill || cfg.showNetSpeed || isPlugged || hasMedia)) || cfg.dragMode
        rv.visibility = if (show) View.VISIBLE else View.GONE
        touchProxyView?.visibility = rv.visibility
        if (show) syncTouchProxyBounds()
    }

    /** The bound session is the only one we get callbacks from, so re-check what is really playing. */
    private fun resyncMedia() {
        if (island == null || !::cfg.isInitialized || cfg.preview) return
        try {
            val st = ctl?.playbackState?.state
            val playingNow = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
            if (!playingNow) pick()
            val c = ctl ?: return
            island?.setPlayback(c.playbackState)
        } catch (_: Throwable) {}
    }

    private fun validSessions(l: List<MediaController>? = null): List<MediaController> {
        val s = l ?: msm.getActiveSessions(cn)
        return s.filter {
            it.playbackState?.state == PlaybackState.STATE_PLAYING ||
                it.playbackState?.state == PlaybackState.STATE_BUFFERING ||
                !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty()
        }.ifEmpty { s }
    }

    private fun cycleSession() {
        if (island == null) return
        val list = validSessions()
        if (list.size <= 1) return
        val curIdx = list.indexOfFirst { it.sessionToken == ctl?.sessionToken }
        val next = list[(curIdx + 1) % list.size]
        bindController(next, list.size)
    }

    private fun pick(l: List<MediaController>? = null) {
        if (island == null) return
        val s = validSessions(l)
        val pinned = if (SystemClock.elapsedRealtime() < pinnedUntilMs) s.firstOrNull { it.sessionToken == pinnedToken } else null
        val n = pinned ?: s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: s.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: s.firstOrNull { it.sessionToken == ctl?.sessionToken && !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty() }
            ?: s.firstOrNull { !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty() }
            ?: s.firstOrNull()
        if (n?.sessionToken == ctl?.sessionToken) {
            if (n != null) updatePlayerBadge(n, s.size)
            return
        }
        bindController(n, s.size)
    }

    private fun bindController(n: MediaController?, totalCount: Int) {
        ctl?.unregisterCallback(cb)
        ctl = n
        pausedHide = false
        if (n == null) {
            island?.setPlayerMeta("", "", null, 1)
            if (!cfg.preview) island?.clearMedia()
            releaseViz()
            refresh()
            return
        }
        updatePlayerBadge(n, totalCount)
        n.registerCallback(cb)
        meta(n.metadata); state(n.playbackState)
        refresh()
    }

    private fun updatePlayerBadge(n: MediaController, totalCount: Int) {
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
        island?.setPlayerMeta(pName, n.packageName, pIcon, totalCount)
    }

    private fun meta(m: MediaMetadata?) {
        if (cfg.preview) return
        val art: Bitmap? = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        island?.setTrack(
            m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "",
            art,
            m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            m?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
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
            pick()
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
                            if (f == null || f.size < 16) return
                            island?.feed(f)
                            var bassSum = 0f; var midSum = 0f; var trebSum = 0f
                            for (i in 2 until minOf(10, f.size - 1) step 2) bassSum += kotlin.math.hypot(f[i].toFloat(), f[i + 1].toFloat())
                            for (i in 10 until minOf(32, f.size - 1) step 2) midSum += kotlin.math.hypot(f[i].toFloat(), f[i + 1].toFloat())
                            for (i in 32 until minOf(64, f.size - 1) step 2) trebSum += kotlin.math.hypot(f[i].toFloat(), f[i + 1].toFloat())
                            IslandView.fftBass = (bassSum / 480f).coerceIn(0f, 1f)
                            IslandView.fftMid = (midSum / 960f).coerceIn(0f, 1f)
                            IslandView.fftTreble = (trebSum / 1200f).coerceIn(0f, 1f)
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
        h.removeCallbacks(loop)
        h.removeCallbacks(hideRun)
        stopWave5Systems()
        unregisterWave3HardwareReceiver()
        releaseViz()
        AudioSyncEngine.stop()
        NearbyDeviceScanner.stopScan()
        try { ctl?.unregisterCallback(cb) } catch (_: Throwable) {}
        ctl = null
        try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(spl) } catch (_: Throwable) {}
        try { msm.removeOnActiveSessionsChangedListener(sessionsCb) } catch (_: Throwable) {}
        try { am.unregisterAudioDeviceCallback(audioCb) } catch (_: Throwable) {}
        try { am.unregisterAudioPlaybackCallback(playbackCb) } catch (_: Throwable) {}
        try { am.unregisterAudioRecordingCallback(recordingCb) } catch (_: Throwable) {}
        try { cm?.unregisterTorchCallback(torchCb) } catch (_: Throwable) {}
        try { cm?.unregisterAvailabilityCallback(camAvailCb) } catch (_: Throwable) {}
        try { unregisterReceiver(sysReceiver) } catch (_: Throwable) {}
        // sysEventsReceiver merged into sysReceiver
        val rv = rootView
        if (rv != null) {
            try { wm.removeView(rv) } catch (_: Throwable) {}
        }
        val pv = touchProxyView
        if (pv != null) {
            try { wm.removeView(pv) } catch (_: Throwable) {}
        }
        isOverlayActive = false
        rootView = null
        touchProxyView = null
        island = null
        replyBar = null
        replyInput = null
    }

    fun testPixelBoom() {
        h.post {
            island?.spawnNotifParticles(android.graphics.Color.CYAN, android.graphics.Color.MAGENTA, vipBoost = true)
        }
    }

    fun startPomodoro(mins: Int = 25) {
        h.post { island?.startPomodoro(mins) }
    }

    fun showOtp(app: String, code: String) {
        h.post { island?.showOtpCode(app, code) }
    }

    fun clearLive() {
        h.post { island?.clearLiveActivity() }
    }

    fun updateLiveActivity(t: String, sub: String, badge: String) {
        h.post { island?.setLiveActivity(t, sub, badge) }
    }

    fun setScreenRec(active: Boolean) {
        h.post { island?.setScreenRecording(active) }
    }

    fun setCast(active: Boolean, target: String = "") {
        h.post { island?.setCastSession(active, target) }
    }


    fun postRefreshDelayed(delayMs: Long) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ refresh() }, delayMs)
    }

    private var wave3ReceiverRegistered = false
    private var lastWifiStateSeen: Int = -1
    private var lastAirplaneStateSeen: Boolean? = null
    private val wave3HardwareReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
            val act = intent?.action ?: return
            try {
                when (act) {
                    android.content.Intent.ACTION_POWER_CONNECTED,
                    android.content.Intent.ACTION_POWER_DISCONNECTED -> {
                        val bm = getSystemService(android.content.Context.BATTERY_SERVICE) as? android.os.BatteryManager
                        val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                            ?.takeIf { it in 1..100 }
                            ?: run {
                                val bi = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                                val lvl = bi?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                                val sc = bi?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                                if (lvl >= 0 && sc > 0) (lvl * 100 / sc) else 100
                            }
                        val plugged = act == android.content.Intent.ACTION_POWER_CONNECTED
                        IslandView.triggerHardwarePopIn(
                            if (plugged) "CHARGING" else "UNPLUGGED",
                            "${pct}%",
                            if (plugged) android.graphics.Color.rgb(52, 211, 153) else android.graphics.Color.rgb(251, 191, 36),
                            (pct / 100f).coerceIn(0f, 1f)
                        )
                    }
                    android.media.AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        val am = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
                        when (am?.ringerMode) {
                            android.media.AudioManager.RINGER_MODE_SILENT ->
                                IslandView.triggerHardwarePopIn("SILENT", "Muted", android.graphics.Color.rgb(248, 113, 113), -1f)
                            android.media.AudioManager.RINGER_MODE_VIBRATE ->
                                IslandView.triggerHardwarePopIn("VIBRATE", "Haptic", android.graphics.Color.rgb(192, 132, 252), -1f)
                            android.media.AudioManager.RINGER_MODE_NORMAL ->
                                IslandView.triggerHardwarePopIn("RING", "Sound On", android.graphics.Color.rgb(56, 189, 248), -1f)
                        }
                    }
                    android.content.Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                        val enabled = intent.getBooleanExtra("state", false)
                        if (lastAirplaneStateSeen != enabled) {
                            lastAirplaneStateSeen = enabled
                            IslandView.triggerHardwarePopIn(
                                if (enabled) "AIRPLANE ON" else "AIRPLANE OFF",
                                if (enabled) "Radios Off" else "Radios Active",
                                if (enabled) android.graphics.Color.rgb(251, 146, 60) else android.graphics.Color.rgb(56, 189, 248),
                                -1f
                            )
                        }
                    }
                    android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(
                            android.net.wifi.WifiManager.EXTRA_WIFI_STATE,
                            android.net.wifi.WifiManager.WIFI_STATE_UNKNOWN
                        )
                        if (lastWifiStateSeen == -1) {
                            lastWifiStateSeen = state
                        } else if (state != lastWifiStateSeen) {
                            lastWifiStateSeen = state
                            when (state) {
                                android.net.wifi.WifiManager.WIFI_STATE_ENABLED ->
                                    IslandView.triggerHardwarePopIn("WI-FI ON", "Wireless Ready", android.graphics.Color.rgb(56, 189, 248), -1f)
                                android.net.wifi.WifiManager.WIFI_STATE_DISABLED ->
                                    IslandView.triggerHardwarePopIn("WI-FI OFF", "Disconnected", android.graphics.Color.rgb(148, 163, 184), -1f)
                            }
                        }
                    }
                    android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val btState = intent.getIntExtra(
                            android.bluetooth.BluetoothAdapter.EXTRA_STATE,
                            android.bluetooth.BluetoothAdapter.ERROR
                        )
                        when (btState) {
                            android.bluetooth.BluetoothAdapter.STATE_ON ->
                                IslandView.triggerHardwarePopIn("BLUETOOTH ON", "Ready", android.graphics.Color.rgb(96, 165, 250), -1f)
                            android.bluetooth.BluetoothAdapter.STATE_OFF ->
                                IslandView.triggerHardwarePopIn("BLUETOOTH OFF", "Disabled", android.graphics.Color.rgb(148, 163, 184), -1f)
                        }
                    }
                    android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED,
                    android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val dev: android.bluetooth.BluetoothDevice? =
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                intent.getParcelableExtra(
                                    android.bluetooth.BluetoothDevice.EXTRA_DEVICE,
                                    android.bluetooth.BluetoothDevice::class.java
                                )
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
                            }
                        val devName = try {
                            dev?.name?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
                        } catch (_: SecurityException) {
                            "Bluetooth Device"
                        }
                        val connected = act == android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED
                        var subLine = devName
                        if (connected) {
                            val route = DeviceTelemetry.currentRoute(this@SettleIslandService)
                            val batParts = buildList {
                                if (route.leftBatPct >= 0) add("L ${route.leftBatPct}%")
                                if (route.rightBatPct >= 0) add("R ${route.rightBatPct}%")
                                if (route.caseBatPct >= 0) add("C ${route.caseBatPct}%")
                                if (isEmpty() && route.btBatteryPct >= 0) add("${route.btBatteryPct}%")
                            }
                            if (batParts.isNotEmpty()) subLine = "$devName • ${batParts.joinToString(" ")}"
                        }
                        IslandView.triggerHardwarePopIn(
                            if (connected) "BT CONNECTED" else "BT DISCONNECTED",
                            subLine,
                            if (connected) android.graphics.Color.rgb(96, 165, 250) else android.graphics.Color.rgb(148, 163, 184),
                            -1f
                        )
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun registerWave3HardwareReceiver() {
        if (wave3ReceiverRegistered) return
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_POWER_CONNECTED)
                addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
                addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(android.content.Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(wave3HardwareReceiver, f, android.content.Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(wave3HardwareReceiver, f)
            }
            wave3ReceiverRegistered = true
        } catch (_: Throwable) {}
    }

    private fun unregisterWave3HardwareReceiver() {
        if (!wave3ReceiverRegistered) return
        try {
            unregisterReceiver(wave3HardwareReceiver)
        } catch (_: Throwable) {}
        wave3ReceiverRegistered = false
    }

    private var lastGameCheckMs = 0L
    private fun updateForegroundGameState() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return
            val nowElapsed = SystemClock.elapsedRealtime()
            if (nowElapsed - lastGameCheckMs < 15_000L) return
            lastGameCheckMs = nowElapsed
            val usm = getSystemService(android.content.Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager ?: return
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now)
            val topPkg = stats?.maxByOrNull { it.lastTimeUsed }?.packageName ?: return
            if (topPkg == packageName) {
                IslandView.isGameForeground = false
                return
            }
            val ai = packageManager.getApplicationInfo(topPkg, 0)
            IslandView.isGameForeground = (ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) && Prefs.sp(this).getBoolean("gameHudMode", true)
        } catch (_: Throwable) {}
    }



    fun setKeepScreenOn(enabled: Boolean) {
        try {
            val rv = rootView ?: return
            val lp = rv.layoutParams as? android.view.WindowManager.LayoutParams ?: return
            if (enabled) {
                lp.flags = lp.flags or android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            } else {
                lp.flags = lp.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
            }
            if (::wm.isInitialized) wm.updateViewLayout(rv, lp)
        } catch (_: Throwable) {}
    }

    private fun parseLiveActivityNotification(sbn: android.service.notification.StatusBarNotification?) {
        try {
            if (sbn == null || sbn.packageName == packageName) return
            val n = sbn.notification ?: return
            val extras = n.extras ?: return
            val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()

            // 1. Download / Transfer Progress Notification
            val maxP = extras.getInt(android.app.Notification.EXTRA_PROGRESS_MAX, 0)
            val curP = extras.getInt(android.app.Notification.EXTRA_PROGRESS, -1)
            val indet = extras.getBoolean(android.app.Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            if (maxP > 0 && curP in 0..maxP && !indet) {
                IslandView.publishDownloadProgress(title.ifEmpty { text }, curP, maxP)
                return
            }

            // 2. Navigation / Turn-by-Turn Notification
            val pkg = sbn.packageName.lowercase()
            val isNavPkg = (n.category == android.app.Notification.CATEGORY_NAVIGATION ||
                pkg.contains("maps") || pkg.contains("waze") || pkg.contains("navi"))
            if (isNavPkg && (title.isNotEmpty() || text.isNotEmpty())) {
                val distMatch = Regex("""\b(\d+(?:\.\d+)?\s*(?:m|km|ft|mi|ม\.|กม\.))\b""", RegexOption.IGNORE_CASE)
                    .find("$title $text")
                val dist = distMatch?.groupValues?.get(1).orEmpty()
                val etaMatch = Regex("""\b(\d+\s*(?:min|hr|นาที|ชม\.))\b""", RegexOption.IGNORE_CASE)
                    .find("$title $text")
                val eta = etaMatch?.groupValues?.get(1).orEmpty()
                val maneuver = title.ifEmpty { text }.take(24)
                IslandView.publishNavigation(maneuver, dist, eta)
            }
        } catch (_: Throwable) {}
    }



    private var audioVisualizer: android.media.audiofx.Visualizer? = null
    private var clipListenerRegistered = false
    private val primaryClipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
        try {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            val item = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (item.isNotBlank()) {
                IslandView.pushClipboardStash(item)
            }
        } catch (_: Throwable) {}
    }

    private fun startWave5Systems() {
        if (!clipListenerRegistered) {
            try {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.addPrimaryClipChangedListener(primaryClipListener)
                clipListenerRegistered = true
            } catch (_: Throwable) {}
        }
        startAudioFftVisualizer()
    }

    private fun stopWave5Systems() {
        if (clipListenerRegistered) {
            try {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.removePrimaryClipChangedListener(primaryClipListener)
            } catch (_: Throwable) {}
            clipListenerRegistered = false
        }
        try {
            audioVisualizer?.enabled = false
            audioVisualizer?.release()
        } catch (_: Throwable) {}
        audioVisualizer = null
    }

    private fun startAudioFftVisualizer() {
        // Consolidated into ensureViz() so only one session-bound Visualizer runs while audio plays.
    }

    private fun stopAudioFftVisualizer() {
        try {
            audioVisualizer?.enabled = false
            audioVisualizer?.release()
        } catch (_: Throwable) {}
        audioVisualizer = null
    }

    private var lastBattTempMs = 0L
    private fun updateBatteryTemperature() {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBattTempMs < 30_000L) return
            lastBattTempMs = now
            val bi = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val tenths = bi?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (tenths > 0) {
                IslandView.batteryTempC = tenths / 10f
            }
        } catch (_: Throwable) {}
    }

    fun performShizukuQuickAction(action: String) {
        val cmd = when (action) {
            "lock" -> "input keyevent 26"
            "screenshot" -> "mkdir -p /sdcard/Pictures/Screenshots && screencap -p /sdcard/Pictures/Screenshots/SettleIsland_${System.currentTimeMillis()}.png"
            else -> return
        }
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) {
                android.widget.Toast.makeText(this, "Start Shizuku service first to use $action", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (rikka.shizuku.Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                rikka.shizuku.Shizuku.requestPermission(ShizukuGrantHelper.REQ_CODE_SHIZUKU)
                return
            }
            val newProc = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            newProc.isAccessible = true
            newProc.invoke(null, arrayOf("sh", "-c", cmd), null, null)
            IslandView.triggerHardwarePopIn("SHIZUKU", action.uppercase(), android.graphics.Color.rgb(168, 85, 247), -1f)
        } catch (_: Throwable) {
            android.widget.Toast.makeText(this, "Shizuku action failed", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun parseActiveCallNotification(sbn: android.service.notification.StatusBarNotification?) {
        try {
            if (sbn == null || sbn.packageName == packageName) return
            val n = sbn.notification ?: return
            val pkg = sbn.packageName.lowercase()
            val isCall = (n.category == android.app.Notification.CATEGORY_CALL ||
                (sbn.isOngoing && (pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("whatsapp") || pkg.contains("discord") || pkg.contains("line"))))
            if (!isCall) return

            val extras = n.extras ?: return
            val caller = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
            var mutePi: android.app.PendingIntent? = null
            var speakerPi: android.app.PendingIntent? = null
            var endPi: android.app.PendingIntent? = null

            n.actions?.forEach { act ->
                val lbl = act.title?.toString()?.lowercase().orEmpty()
                when {
                    lbl.contains("mute") || lbl.contains("ปิดไมค์") -> mutePi = act.actionIntent
                    lbl.contains("speaker") || lbl.contains("ลำโพง") -> speakerPi = act.actionIntent
                    lbl.contains("hang") || lbl.contains("end") || lbl.contains("decline") || lbl.contains("วางสาย") -> endPi = act.actionIntent
                }
            }
            val appLabel = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            } catch (_: Throwable) { "Call" }

            IslandView.publishActiveCall(caller, appLabel, 0L, mutePi, speakerPi, endPi)
        } catch (_: Throwable) {}
    }

    

}
