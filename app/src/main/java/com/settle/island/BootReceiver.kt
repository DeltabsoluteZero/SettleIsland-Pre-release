package com.settle.island

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService

/** Automatically rebinds the overlay notification listener after reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(context, SettleIslandService::class.java)
                )
            } catch (_: Exception) {}
        }
    }
}
