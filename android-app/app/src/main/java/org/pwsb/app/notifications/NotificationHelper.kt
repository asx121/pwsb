package org.pwsb.app.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import org.pwsb.app.FullScreenAlertActivity
import org.pwsb.app.MainActivity
import org.pwsb.app.R
import org.pwsb.app.config.AppConfig
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.model.AlertItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NotificationHelper {

    const val ACTION_ACTIVE_ALERTS_CHANGED = "org.pwsb.app.ACTIVE_ALERTS_CHANGED"

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val eqAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val eqChannel = NotificationChannel(
            AppConfig.CHANNEL_EARTHQUAKE_SIREN,
            "Earthquake Emergency Siren",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Critical earthquake & tsunami full-screen alerts with siren"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 250, 600, 250, 800)
            setSound(rawUri(context, R.raw.siren_earthquake), eqAttrs)
            setBypassDnd(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val weatherChannel = NotificationChannel(
            AppConfig.CHANNEL_WEATHER_ALERT,
            "Weather & Cyclone Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Heavy rain, cyclone, flood, heat wave, snowfall, cold wave & fog alerts"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 200, 350)
            setSound(rawUri(context, R.raw.alert_weather), notifAttrs)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val generalChannel = NotificationChannel(
            AppConfig.CHANNEL_GENERAL_ALERT,
            "General Disaster & Advisories",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Landslides, crisis alerts & NDMA advisories"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 150, 300)
            setSound(rawUri(context, R.raw.alert_general), notifAttrs)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        manager.createNotificationChannels(listOf(eqChannel, weatherChannel, generalChannel))
    }

    fun rawUri(context: Context, resId: Int): Uri {
        return Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$resId")
    }

    fun resolveChannelAndSound(disasterType: String, soundType: String): Pair<String, Int> {
        val s = soundType.lowercase()
        val d = disasterType.lowercase()
        return when {
            s.contains("siren") || s.contains("earthquake") || d.contains("earthquake") || d.contains("tsunami") ->
                AppConfig.CHANNEL_EARTHQUAKE_SIREN to R.raw.siren_earthquake
            s.contains("weather") || d.contains("rain") || d.contains("cyclone") || d.contains("flood") ||
                d.contains("heat") || d.contains("snow") || d.contains("cold") || d.contains("fog") ||
                d.contains("thunder") ->
                AppConfig.CHANNEL_WEATHER_ALERT to R.raw.alert_weather
            else ->
                AppConfig.CHANNEL_GENERAL_ALERT to R.raw.alert_general
        }
    }

    fun notifyUiAlertsChanged(context: Context) {
        val i = Intent(ACTION_ACTIVE_ALERTS_CHANGED).setPackage(context.packageName)
        context.sendBroadcast(i)
    }

    fun revokeAlert(context: Context, alertId: String) {
        val prefs = PrefsManager(context)
        if (alertId == "ALL") {
            prefs.clearAllActiveBanners()
            prefs.removeLocalAlertsMatching { true }
        } else {
            prefs.removeActiveBanner(alertId)
            prefs.removeLocalAlertsMatching { it.id == alertId }
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            if (alertId == "ALL") {
                manager.cancelAll()
            } else {
                manager.cancel(alertId.hashCode())
            }
        } catch (_: Exception) {
        }
        notifyUiAlertsChanged(context)
    }

    fun dispatchAlert(
        context: Context,
        title: String,
        message: String,
        disasterType: String,
        severity: String = "Extreme",
        location: String = "India",
        magnitude: String = "",
        soundType: String = "auto",
        fullScreen: Boolean = false,
        launchActivityDirectly: Boolean = false,
        lat: Double = 0.0,
        lon: Double = 0.0,
        radiusKm: Double = 0.0,
        alertId: String = "pwsb_${System.currentTimeMillis()}",
        expiresAtMs: Long = System.currentTimeMillis() + 6L * 60L * 60L * 1000L,
        issuedAtMs: Long = System.currentTimeMillis()
    ) {
        createNotificationChannels(context)
        val (channelId, soundResId) = resolveChannelAndSound(disasterType, soundType)
        val nowMs = System.currentTimeMillis()
        val baseIssuedMs = if (issuedAtMs > 0L) issuedAtMs else nowMs
        val isEarthquake = disasterType.equals("Earthquake", ignoreCase = true) ||
            alertId.startsWith("eq_") || alertId.startsWith("usgs_eq_")
        val oneDayMs = 24L * 60L * 60L * 1000L
        val effectiveExpiresAtMs = if (isEarthquake) {
            minOf(expiresAtMs, baseIssuedMs + oneDayMs)
        } else {
            expiresAtMs
        }
        val nowStr = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(baseIssuedMs))

        val alertItem = AlertItem(
            id = alertId,
            title = title,
            description = message,
            disasterType = disasterType,
            severity = severity,
            location = if (magnitude.isNotBlank()) "$location • M $magnitude" else location,
            timestamp = nowStr,
            source = "PWSB Live Alert",
            lat = lat,
            lon = lon,
            radiusKm = radiusKm,
            issuedAtMs = baseIssuedMs,
            expiresAtMs = effectiveExpiresAtMs
        )
        val prefsMgr = PrefsManager(context)
        prefsMgr.addLocalAlert(alertItem)
        if (effectiveExpiresAtMs > nowMs) {
            prefsMgr.upsertActiveBanner(alertItem)
        }
        notifyUiAlertsChanged(context)

        val notificationId = alertId.hashCode()
        val fullScreenIntent = Intent(context, FullScreenAlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(FullScreenAlertActivity.EXTRA_TITLE, title)
            putExtra(FullScreenAlertActivity.EXTRA_MESSAGE, message)
            putExtra(FullScreenAlertActivity.EXTRA_DISASTER_TYPE, disasterType)
            putExtra(FullScreenAlertActivity.EXTRA_SEVERITY, severity)
            putExtra(FullScreenAlertActivity.EXTRA_LOCATION, location)
            putExtra(FullScreenAlertActivity.EXTRA_MAGNITUDE, magnitude)
            putExtra(FullScreenAlertActivity.EXTRA_SOUND_RES, soundResId)
            putExtra(FullScreenAlertActivity.EXTRA_TIME, nowStr)
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val tapIntent = if (fullScreen) fullScreenIntent else Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tapPendingIntent = PendingIntent.getActivity(
            context,
            notificationId + 1,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_pwsb_notify)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(if (fullScreen) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setSound(rawUri(context, soundResId))
            .setContentIntent(tapPendingIntent)

        if (fullScreen) {
            builder.setFullScreenIntent(fullScreenPendingIntent, true)
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            manager.notify(notificationId, builder.build())
        } catch (_: SecurityException) {
        }

        if (fullScreen && launchActivityDirectly) {
            try {
                context.startActivity(fullScreenIntent)
            } catch (_: Exception) {
            }
        }
    }
}
