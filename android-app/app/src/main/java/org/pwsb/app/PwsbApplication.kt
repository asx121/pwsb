package org.pwsb.app

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel
import org.pwsb.app.config.AppConfig
import org.pwsb.app.notifications.NotificationHelper
import org.pwsb.app.worker.AutoAlertWorker
import java.util.concurrent.TimeUnit

class PwsbApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createNotificationChannels(this)

        val appId = AppConfig.ONESIGNAL_APP_ID.trim()
        if (appId.isNotEmpty() && appId != "YOUR_ONESIGNAL_APP_ID_HERE") {
            OneSignal.Debug.logLevel = LogLevel.WARN
            OneSignal.initWithContext(this, appId)
        }

        scheduleAutoAlertWorker()
    }

    private fun scheduleAutoAlertWorker() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<AutoAlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "pwsb_auto_alert_monitor",
            ExistingPeriodicWorkPolicy.KEEP,
            req
        )
    }
}
