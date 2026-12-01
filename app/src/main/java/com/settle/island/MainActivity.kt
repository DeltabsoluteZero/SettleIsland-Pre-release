package com.settle.island

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var st: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK)
            setPadding((24 * d).toInt(), (72 * d).toInt(), (24 * d).toInt(), (24 * d).toInt())
        }
        fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
        col.addView(TextView(this).apply { text = "SettleIsland"; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.START })
        st = TextView(this).apply { textSize = 16f; setTextColor(Color.LTGRAY); setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt()) }
        col.addView(st)
        col.addView(btn("1. Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(btn("2. Allow notification access") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
        col.addView(btn("3. Allow audio visualizer (optional)") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        val ov = Settings.canDrawOverlays(this)
        val nl = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
        val au = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        fun m(x: Boolean) = if (x) "✓" else "✗"
        st.text = "Overlay ${m(ov)}\nNotification access ${m(nl)}\nVisualizer ${m(au)}\n\nGrant 1 and 2, then play music in any app."
    }
}
