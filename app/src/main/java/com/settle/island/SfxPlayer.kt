package com.settle.island

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileInputStream

/**
 * Plays the user's custom notification sound.
 * - opens the file through a FileDescriptor (no dependence on the file extension),
 * - prepares asynchronously (never blocks the UI),
 * - tells you WHY it did not play instead of failing silently.
 */
object SfxPlayer {
    private const val TAG = "SettleSfx"
    @Volatile private var active: MediaPlayer? = null
    @Volatile private var lastPlayedAt = 0L
    @Volatile var lastError: String = ""

    private fun release(mp: MediaPlayer?) {
        if (mp == null) return
        try { mp.setOnPreparedListener(null); mp.setOnCompletionListener(null); mp.setOnErrorListener(null) } catch (_: Throwable) {}
        try { mp.stop() } catch (_: Throwable) {}
        try { mp.release() } catch (_: Throwable) {}
        if (active === mp) active = null
    }

    /** Returns null when playback started, otherwise a short human readable reason. */
    fun play(ctx: Context, preview: Boolean): String? {
        val app = ctx.applicationContext
        return try {
            val cfg = Prefs.read(app)
            if (!preview && !cfg.customNotifSfxEnabled) return "Custom SFX is switched off"
            val f = File(app.filesDir, "custom_notif_sfx.audio")
            if (!f.exists() || f.length() <= 0L) return "Pick an audio file first"

            val ignoreSilent = Prefs.sp(app).getBoolean("customNotifSfxWhenSilent", false)
            if (!preview && !ignoreSilent) {
                val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return "Phone is on silent/vibrate (turn on \"Play in silent mode\")"
            }

            val now = SystemClock.elapsedRealtime()
            if (!preview && now - lastPlayedAt < 650L) return "Skipped (too soon after the last sound)"
            lastPlayedAt = now

            release(active)
            val vol = cfg.customNotifSfxVol.coerceIn(5, 100) / 100f
            val mp = MediaPlayer()
            active = mp
            val useMedia = preview || ignoreSilent
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (useMedia) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(if (useMedia) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            FileInputStream(f).use { mp.setDataSource(it.fd) }
            mp.setVolume(vol, vol)
            mp.setOnPreparedListener { p -> try { p.start() } catch (t: Throwable) { lastError = "start failed: ${t.message}"; release(p) } }
            mp.setOnCompletionListener { p -> release(p) }
            mp.setOnErrorListener { p, what, extra ->
                lastError = "MediaPlayer error $what/$extra (is the file a valid audio file?)"
                Log.e(TAG, lastError)
                release(p)
                true
            }
            mp.prepareAsync()
            lastError = ""
            null
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(TAG, "play failed", t)
            "Could not play: $lastError"
        }
    }
}
