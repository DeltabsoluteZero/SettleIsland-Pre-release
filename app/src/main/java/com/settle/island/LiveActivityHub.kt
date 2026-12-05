package com.settle.island

import android.app.KeyguardManager
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.provider.Settings
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import kotlin.math.abs

object LiveActivityHub {

    enum class ActivityKind {
        NONE,
        TIMER,
        STOPWATCH,
        NOTIFICATION,
        NAVIGATION,
        CALL,
        SYSTEM_ALERT
    }

    data class LiveItem(
        val kind: ActivityKind,
        val title: String,
        val subtitle: String,
        val badge: String,
        val accentHex: String,
        val targetTimeMs: Long = 0L,
        val isCountdown: Boolean = false,
        val pkg: String = "",
        val contentIntent: PendingIntent? = null,
        val sbnKey: String? = null
    )

    @Volatile var notificationItem: LiveItem? = null
    @Volatile var notificationUntilMs: Long = 0L
    private val notificationHistory = java.util.concurrent.CopyOnWriteArrayList<LiveItem>()
    @Volatile var timerItem: LiveItem? = null
    @Volatile var navItem: LiveItem? = null
    @Volatile var callItem: LiveItem? = null
    @Volatile var systemAlertItem: LiveItem? = null
    @Volatile var systemAlertUntilMs: Long = 0L

    @Volatile var activeSessions: List<MediaController> = emptyList()
    @Volatile var selectedSessionIndex: Int = 0
    @Volatile var isCallMuted: Boolean = false
    @Volatile var currentOutputLabel: String = "Speaker"

    private var lastChargingState: Boolean? = null
    private var lastLowBatteryWarnPct: Int = 100

    private val clockPackages = setOf(
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.miui.clock",
        "com.oneplus.deskclock",
        "com.coloros.alarmclock",
        "com.oplus.alarmclock"
    )

    private val mapsPackages = setOf(
        "com.google.android.apps.maps",
        "com.waze"
    )


    fun getSwipeableCards(): List<LiveItem> {
        val now = SystemClock.uptimeMillis()
        if (systemAlertItem != null && now >= systemAlertUntilMs) {
            systemAlertItem = null
        }
        if (notificationItem != null && now >= notificationUntilMs) {
            notificationItem = null
        }
        val list = ArrayList<LiveItem>(10)
        systemAlertItem?.let { list.add(it) }
        callItem?.let { list.add(it) }
        if (notificationHistory.isNotEmpty()) {
            list.addAll(notificationHistory)
        } else {
            notificationItem?.let { list.add(it) }
        }
        timerItem?.let { list.add(it) }
        navItem?.let { list.add(it) }
        if (NearbyDeviceScanner.hasActiveBanner()) {
            val topDev = NearbyDeviceScanner.devices.firstOrNull()
            if (topDev != null) {
                val bat = if (topDev.battery >= 0) " • ${topDev.battery}%" else ""
                list.add(
                    LiveItem(
                        kind = ActivityKind.SYSTEM_ALERT,
                        title = "${topDev.name}$bat",
                        subtitle = if (topDev.connected) "Connected (${topDev.kind})" else "Nearby • ${topDev.rssi} dBm",
                        badge = if (topDev.connected) "CONNECTED" else "RADAR",
                        accentHex = if (topDev.connected) "#34D399" else "#38BDF8"
                    )
                )
            }
        }
        return list
    }

    fun dismissCard(item: LiveItem?) {
        when (item?.kind) {
            ActivityKind.SYSTEM_ALERT -> {
                systemAlertItem = null
                systemAlertUntilMs = 0L
                NearbyDeviceScanner.dismissBanner()
            }
            ActivityKind.NOTIFICATION -> {
                if (item.sbnKey != null) {
                    notificationHistory.removeAll { it.sbnKey == item.sbnKey }
                } else {
                    notificationHistory.remove(item)
                }
                notificationItem = notificationHistory.firstOrNull()
                if (notificationItem == null) notificationUntilMs = 0L
            }
            ActivityKind.TIMER, ActivityKind.STOPWATCH -> {
                timerItem = null
            }
            ActivityKind.NAVIGATION -> {
                navItem = null
            }
            ActivityKind.CALL -> {
                callItem = null
            }
            else -> {
                notificationItem = null
                systemAlertItem = null
            }
        }
        SettleIslandService.instance?.refresh()
    }

    fun getCardAtPillPage(hasMediaPlaying: Boolean, activePillPage: Int): LiveItem? {
        val cards = getSwipeableCards()
        if (cards.isEmpty()) return null
        return if (hasMediaPlaying) {
            if (activePillPage <= 0) null else cards[(activePillPage - 1) % cards.size]
        } else {
            cards[activePillPage.coerceAtLeast(0) % cards.size]
        }
    }

    fun launchCard(ctx: Context, item: LiveItem?): Boolean {
        if (item == null) return false
        var launched = false

        val pi = item.contentIntent
        if (pi != null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    pi.send(ctx, 0, null, null, null, null, opts.toBundle())
                } else {
                    pi.send()
                }
                launched = true
            } catch (_: Throwable) {}
        }

        if (!launched && item.pkg.isNotBlank()) {
            try {
                val launchIntent = ctx.packageManager.getLaunchIntentForPackage(item.pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                if (launchIntent != null) {
                    ctx.startActivity(launchIntent)
                    launched = true
                }
            } catch (_: Throwable) {}
        }

        if (!launched && item.kind == ActivityKind.SYSTEM_ALERT) {
            try {
                val settingsIntent = when {
                    item.badge.startsWith("BT") || item.badge == "CONNECTED" || item.badge == "RADAR" ->
                        Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    item.title.contains("Battery", ignoreCase = true) || item.title.contains("Charging", ignoreCase = true) ->
                        Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                    else -> null
                }?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                if (settingsIntent != null) {
                    ctx.startActivity(settingsIntent)
                    launched = true
                }
            } catch (_: Throwable) {}
        }

        if (item.kind == ActivityKind.NOTIFICATION) {
            item.sbnKey?.let { key ->
                SettleIslandService.instance?.cancelNotificationByKey(key)
                notificationHistory.removeAll { it.sbnKey == key }
            }
            notificationItem = notificationHistory.firstOrNull()
            if (notificationItem == null) notificationUntilMs = 0L
            SettleIslandService.instance?.refresh()
        } else if (item.kind == ActivityKind.SYSTEM_ALERT) {
            systemAlertItem = null
            systemAlertUntilMs = 0L
            NearbyDeviceScanner.dismissBanner()
            SettleIslandService.instance?.refresh()
        }

        return launched
    }

    fun getPrimaryLiveActivity(): LiveItem? {
        val now = SystemClock.uptimeMillis()
        if (systemAlertItem != null && now < systemAlertUntilMs) {
            return systemAlertItem
        } else if (systemAlertItem != null && now >= systemAlertUntilMs) {
            systemAlertItem = null
        }
        callItem?.let { return it }
        timerItem?.let { return it }
        navItem?.let { return it }
        return null
    }

    fun formatLiveTime(item: LiveItem): String {
        if (item.targetTimeMs <= 0L) return item.badge
        val nowWall = System.currentTimeMillis()
        val diffMs = if (item.isCountdown) (item.targetTimeMs - nowWall) else (nowWall - item.targetTimeMs)
        val totalSec = (abs(diffMs) / 1000L).toInt()
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        val prefix = if (item.isCountdown && diffMs < 0L) "-" else ""
        return if (h > 0) {
            String.format("%s%d:%02d:%02d", prefix, h, m, s)
        } else {
            String.format("%s%02d:%02d", prefix, m, s)
        }
    }

    // ---------------------------------------------------------------------
    // 1. Notification Parser: Clock Timers/Stopwatches, Maps Nav, Calls
    // ---------------------------------------------------------------------
    fun onNotificationPosted(ctx: Context, sbn: StatusBarNotification?) {
        val n = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val combined = "$title $text $sub".lowercase()

        // A. System Clock Timer & Stopwatch Sync
        val isClockPkg = pkg in clockPackages || pkg.contains("deskclock")
        val usesChrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val isCountdown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ex.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        } else {
            combined.contains("timer") || combined.contains("remaining")
        }

        if (isClockPkg && (usesChrono || n.`when` > 0L || combined.contains("timer") || combined.contains("stopwatch"))) {
            if (combined.contains("alarm") && !combined.contains("timer") && !usesChrono) return
            val kind = if (isCountdown) ActivityKind.TIMER else ActivityKind.STOPWATCH
            val label = title.ifEmpty { if (isCountdown) "Timer" else "Stopwatch" }
            val targetMs = if (n.`when` > 0L) n.`when` else System.currentTimeMillis()
            timerItem = LiveItem(
                kind = kind,
                title = label,
                subtitle = text.ifEmpty { if (isCountdown) "Countdown active" else "Stopwatch running" },
                badge = if (isCountdown) "TIMER" else "SW",
                accentHex = "#FBBF24",
                targetTimeMs = targetMs,
                isCountdown = isCountdown,
                pkg = pkg,
                contentIntent = n.contentIntent,
                sbnKey = sbn.key
            )
            SettleIslandService.instance?.refresh()
            return
        }

        // B. Google Maps / Waze Turn-by-Turn Navigation
        if (pkg in mapsPackages && sbn.isOngoing) {
            val navTitle = title.ifEmpty { "Navigation" }
            val navSub = text.ifEmpty { sub.ifEmpty { "En route" } }
            val arrow = when {
                combined.contains("left") -> "↰"
                combined.contains("right") -> "↱"
                combined.contains("u-turn") || combined.contains("uturn") -> "↶"
                combined.contains("roundabout") -> "↻"
                else -> "↑"
            }
            navItem = LiveItem(
                kind = ActivityKind.NAVIGATION,
                title = "$arrow $navTitle",
                subtitle = navSub,
                badge = "NAV",
                accentHex = "#34D399",
                pkg = pkg,
                contentIntent = n.contentIntent,
                sbnKey = sbn.key
            )
            SettleIslandService.instance?.refresh()
            return
        }

        // C. Active Ongoing Voice/Video Call
        val isCall = (n.category == Notification.CATEGORY_CALL) ||
            (sbn.isOngoing && (pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("incallui")))
        if (isCall) {
            val caller = title.ifEmpty { "Active Call" }
            val startMs = if (n.`when` > 0L) n.`when` else System.currentTimeMillis()
            callItem = LiveItem(
                kind = ActivityKind.CALL,
                title = caller,
                subtitle = text.ifEmpty { "Tap to mute mic" },
                badge = "CALL",
                accentHex = "#34D399",
                targetTimeMs = startMs,
                isCountdown = false,
                pkg = pkg,
                contentIntent = n.contentIntent,
                sbnKey = sbn.key
            )
            SettleIslandService.instance?.refresh()
        }

        // D. General Notification Card for Swipeable Island Carousel (skip self & media transport)
        val isMediaStyle = n.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
        if (pkg != ctx.packageName && !isMediaStyle && !sbn.isOngoing && (title.isNotEmpty() || text.isNotEmpty())) {
            val appName = try {
                val pm = ctx.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Throwable) {
                "NOTIF"
            }
            val newCard = LiveItem(
                kind = ActivityKind.NOTIFICATION,
                title = title.ifEmpty { appName },
                subtitle = text.ifEmpty { sub.ifEmpty { appName } },
                badge = appName.take(10).uppercase(),
                accentHex = "#C084FC",
                pkg = pkg,
                contentIntent = n.contentIntent,
                sbnKey = sbn.key
            )
            notificationHistory.removeAll { it.sbnKey == sbn.key || (it.pkg == pkg && it.title == newCard.title) }
            notificationHistory.add(0, newCard)
            while (notificationHistory.size > 6) notificationHistory.removeAt(notificationHistory.lastIndex)
            notificationItem = newCard
            notificationUntilMs = SystemClock.uptimeMillis() + 18_000L
            SettleIslandService.instance?.refresh()
        }
    }

    fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        var changed = false
        if (timerItem?.sbnKey == key) { timerItem = null; changed = true }
        if (navItem?.sbnKey == key) { navItem = null; changed = true }
        if (callItem?.sbnKey == key) { callItem = null; changed = true }
        if (notificationHistory.removeAll { it.sbnKey == key }) changed = true
        if (notificationItem?.sbnKey == key) { notificationItem = notificationHistory.firstOrNull(); changed = true }
        if (changed) SettleIslandService.instance?.refresh()
    }

    // ---------------------------------------------------------------------
    // 2. System Alerts: Charging, Low Battery (<15%), Bluetooth Connect
    // ---------------------------------------------------------------------
    fun triggerSystemAlert(title: String, subtitle: String, badge: String, accentHex: String, durationMs: Long = 5500L) {
        systemAlertItem = LiveItem(
            kind = ActivityKind.SYSTEM_ALERT,
            title = title,
            subtitle = subtitle,
            badge = badge,
            accentHex = accentHex
        )
        systemAlertUntilMs = SystemClock.uptimeMillis() + durationMs
        SettleIslandService.instance?.refresh()
    }

    fun onBatteryChanged(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        if (lastChargingState != null && isCharging && lastChargingState == false) {
            triggerSystemAlert(
                title = "Charging • $pct%",
                subtitle = if (pct >= 99) "Battery fully charged" else "Power connected",
                badge = "⚡ $pct%",
                accentHex = "#34D399",
                durationMs = 4800L
            )
        } else if (!isCharging && pct in 1..15 && pct < lastLowBatteryWarnPct) {
            lastLowBatteryWarnPct = pct
            triggerSystemAlert(
                title = "Low Battery • $pct%",
                subtitle = "Connect charger soon",
                badge = "LOW $pct%",
                accentHex = "#FB7185",
                durationMs = 6000L
            )
        }
        if (isCharging) lastLowBatteryWarnPct = 100
        lastChargingState = isCharging
    }

    fun onBluetoothConnected(ctx: Context, device: BluetoothDevice?) {
        if (device == null) return
        val name = try { device.name?.takeIf { it.isNotBlank() } } catch (_: Throwable) { null } ?: "Bluetooth Device"
        val bat = try {
            val m = device.javaClass.getMethod("getBatteryLevel")
            (m.invoke(device) as? Int)?.takeIf { it in 0..100 } ?: -1
        } catch (_: Throwable) { -1 }
        val batText = if (bat >= 0) " • $bat% Battery" else "Connected"
        refreshOutputLabel(ctx)
        triggerSystemAlert(
            title = name,
            subtitle = "Audio output switched$batText",
            badge = if (bat >= 0) "BT $bat%" else "BT",
            accentHex = "#38BDF8",
            durationMs = 6000L
        )
    }

    // ---------------------------------------------------------------------
    // 3. Multi-Session Media Switcher & Audio Output Switcher
    // ---------------------------------------------------------------------
    fun refreshMediaSessions(ctx: Context): MediaController? {
        try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
            val cn = ComponentName(ctx, SettleIslandService::class.java)
            val list = msm.getActiveSessions(cn).filter { ctrl ->
                val st = ctrl.playbackState?.state
                st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING
            }
            activeSessions = list
            if (list.isEmpty()) {
                selectedSessionIndex = 0
                return null
            }
            if (selectedSessionIndex >= list.size) selectedSessionIndex = 0
            return list[selectedSessionIndex]
        } catch (_: Throwable) {
            return null
        }
    }

    fun cycleMediaSession(ctx: Context, delta: Int = 1): MediaController? {
        val list = activeSessions
        if (list.isEmpty()) return refreshMediaSessions(ctx)
        selectedSessionIndex = (selectedSessionIndex + delta + list.size) % list.size
        val active = list[selectedSessionIndex]
        SettleIslandService.instance?.refresh()
        return active
    }

    fun getActiveSessionTitle(ctx: Context): String {
        val list = activeSessions
        if (list.size <= 1) return ""
        val ctrl = list.getOrNull(selectedSessionIndex) ?: return ""
        val appLabel = try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(ctrl.packageName, 0)).toString()
        } catch (_: Throwable) {
            ctrl.packageName.substringAfterLast('.')
        }
        return "${selectedSessionIndex + 1}/${list.size} • $appLabel"
    }

    fun refreshOutputLabel(ctx: Context): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return currentOutputLabel
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val bt = outs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            if (bt != null) {
                currentOutputLabel = bt.productName?.toString()?.takeIf { it.isNotBlank() }?.take(12) ?: "Bluetooth"
                return currentOutputLabel
            }
            val wired = outs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (wired != null) {
                currentOutputLabel = "Headset"
                return currentOutputLabel
            }
        }
        currentOutputLabel = if (am.isSpeakerphoneOn) "Speaker" else "Phone"
        return currentOutputLabel
    }

    fun cycleAudioOutput(ctx: Context): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return currentOutputLabel
        try {
            // Open Android System Media Output panel on Android 11+; fall back to speaker toggle otherwise
            var openedPanel = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val panelIntent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                    setPackage("com.android.systemui")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (ctx.packageManager.resolveActivity(panelIntent, 0) != null) {
                    ctx.startActivity(panelIntent)
                    openedPanel = true
                }
            }
            if (!openedPanel) {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = !am.isSpeakerphoneOn
            }
        } catch (_: Throwable) {}
        return refreshOutputLabel(ctx)
    }

    fun toggleCallMute(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return isCallMuted
        isCallMuted = !am.isMicrophoneMute
        am.isMicrophoneMute = isCallMuted
        callItem = callItem?.copy(
            subtitle = if (isCallMuted) "Microphone Muted • Tap to unmute" else "Mic Live • Tap to mute"
        )
        SettleIslandService.instance?.refresh()
        return isCallMuted
    }

    // ---------------------------------------------------------------------
    // 4. Lockscreen, Fullscreen Landscape & Blacklisted App Visibility Guard
    // ---------------------------------------------------------------------
    @Volatile private var cachedFgPkg: String? = null
    @Volatile private var cachedFgAtMs: Long = 0L

    private fun resolveForegroundPackage(ctx: Context): String? {
        val elapsed = SystemClock.uptimeMillis()
        if (elapsed - cachedFgAtMs < 400L) return cachedFgPkg
        cachedFgAtMs = elapsed
        return try {
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return cachedFgPkg
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 12_000L, now)
            val ev = android.app.usage.UsageEvents.Event()
            var latestPkg: String? = null
            var latestTs = 0L
            val resumedType = if (Build.VERSION.SDK_INT >= 29) android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED
            else @Suppress("DEPRECATION") android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                if (ev.eventType == resumedType && ev.timeStamp >= latestTs) {
                    latestTs = ev.timeStamp
                    latestPkg = ev.packageName
                }
            }
            if (latestPkg != null) {
                cachedFgPkg = latestPkg
            } else {
                val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 15_000L, now)
                cachedFgPkg = stats?.maxByOrNull { it.lastTimeUsed }?.packageName ?: cachedFgPkg
            }
            cachedFgPkg
        } catch (_: Throwable) {
            cachedFgPkg
        }
    }

    fun isCompactOnlyApp(ctx: Context, cfg: Prefs.Cfg): Boolean {
        if (cfg.compactOnlyApps.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return false
        val topPkg = resolveForegroundPackage(ctx)
        return topPkg != null && topPkg in cfg.compactOnlyApps
    }

    fun shouldHideIsland(ctx: Context, cfg: Prefs.Cfg): Boolean {
        // A. Hide on Lockscreen if enabled
        if (cfg.hideLockscreen) {
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) return true
        }

        // B. Hide in Fullscreen Landscape apps (games / full-screen video) if enabled
        if (cfg.hideLandscape) {
            val orient = ctx.resources.configuration.orientation
            if (orient == Configuration.ORIENTATION_LANDSCAPE) return true
        }

        // C. Foreground Blacklisted App check (via UsageEvents ACTIVITY_RESUMED with 400ms cache)
        if (cfg.blockedApps.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            val topPkg = resolveForegroundPackage(ctx)
            if (topPkg != null && topPkg in cfg.blockedApps) return true
        }
        return false
    }
}
