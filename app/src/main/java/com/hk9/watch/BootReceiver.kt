package com.hk9.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Reconnects to the watch after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = Prefs(context)
        if (!prefs.startOnBoot || prefs.deviceAddress == null) return
        try {
            WatchService.start(context, WatchService.ACTION_AUTO)
        } catch (e: Exception) {
            android.util.Log.w("HK9", "Could not start after boot: ${e.message}")
        }
    }
}
