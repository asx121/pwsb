package org.pwsb.app.service

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import org.pwsb.app.data.PrefsManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON") {
            val prefs = PrefsManager(context)
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val isTv = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                context.packageManager.hasSystemFeature("android.software.leanback")
            if (isTv && prefs.tvBackgroundWatchEnabled) {
                TvAlertMonitorService.start(context)
            }
        }
    }
}
