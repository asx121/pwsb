package org.pwsb.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.pwsb.app.R
import org.pwsb.app.TvDashboardActivity
import org.pwsb.app.config.AppConfig
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.model.IndiaRegions
import org.pwsb.app.notifications.NotificationHelper

class TvAlertMonitorService : Service() {

    companion object {
        private const val CHANNEL_MONITOR = "pwsb_tv_monitor_service_v1"
        private const val NOTIF_ID = 9091

        fun start(context: Context) {
            val intent = Intent(context, TvAlertMonitorService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, TvAlertMonitorService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var imdTickCount = 0

    override fun onCreate() {
        super.onCreate()
        startForegroundMonitorNotification()
        startFastPollLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundMonitorNotification()
        if (pollJob == null || pollJob?.isActive != true) {
            startFastPollLoop()
        }
        return START_STICKY
    }

    private fun startForegroundMonitorNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_MONITOR,
                "PWSB 24/7 TV Emergency Watcher",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Monitors live IMD weather & NCS earthquake alerts every 10 seconds on TV"
                setShowBadge(false)
            }
            manager.createNotificationChannel(ch)
        }

        val openIntent = Intent(this, TvDashboardActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_pwsb_notify)
            .setContentTitle("PWSB TV Emergency Monitor Active")
            .setContentText("Red/Extreme = Full-Screen Flash • Moderate/Severe = Push Alert")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startFastPollLoop() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            while (isActive) {
                try {
                    checkServerAndDispatch()
                    if (imdTickCount % 3 == 0) {
                        checkUsgsQuakesForTv()
                    }
                    if (imdTickCount % 6 == 0) {
                        checkImdFeedForTv()
                    }
                    imdTickCount++
                } catch (_: Exception) {
                }
                delay(10_000L)
            }
        }
    }

    private suspend fun checkServerAndDispatch() {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.tvBackgroundWatchEnabled) return

        val url = prefs.adminSyncUrl.ifBlank { AppConfig.DEFAULT_ADMIN_SYNC_URL }
        FeedRepository.fetchAdminActiveAlerts(url).onSuccess { serverActive ->
            val matched = serverActive.filter { item ->
                IndiaRegions.matchesAlertForUser(
                    targetMode = item.targetMode,
                    targetState = item.targetState,
                    targetCity = item.targetCity,
                    coveredCities = item.coveredCities,
                    affectedAreas = "${item.location} ${item.targetState} ${item.targetCity}",
                    targetLat = item.lat,
                    targetLon = item.lon,
                    radiusKm = item.radiusKm,
                    userState = prefs.subscribedState,
                    userCity = prefs.subscribedCity,
                    hasUserCoords = prefs.hasUserCoords,
                    userLat = prefs.lastLat,
                    userLon = prefs.lastLon,
                    distanceKmFn = { lat1, lon1, lat2, lon2 -> FeedRepository.haversineKm(lat1, lon1, lat2, lon2) }
                )
            }

            val serverIdsNow = matched.map { it.id }.toSet()
            val isServerManaged: (org.pwsb.app.model.AlertItem) -> Boolean = { a ->
                a.id.startsWith("pwsb_") || a.id.startsWith("eq_push_") || a.id.startsWith("imd_push_") ||
                    a.id.startsWith("imd_auto_") || a.id.startsWith("usgs_eq_") || a.id.startsWith("srv_")
            }
            prefs.removeActiveBannersMatching { isServerManaged(it) && !serverIdsNow.contains(it.id) }
            prefs.removeLocalAlertsMatching { isServerManaged(it) && !serverIdsNow.contains(it.id) }
            matched.forEach { prefs.upsertActiveBanner(it) }
            NotificationHelper.notifyUiAlertsChanged(applicationContext)

            val seenIds = prefs.getSeenServerAlertIds()
            val brandNew = matched.firstOrNull { !seenIds.contains(it.id) }
            matched.forEach { prefs.markServerAlertIdSeen(it.id) }

            if (brandNew != null) {
                // Rule: Red Warning / Extreme -> Full-Screen Flash; Moderate / Severe -> Standard Push Notification only
                val shouldFlash = brandNew.shouldFlashFullScreen()
                val originText = if (brandNew.originLocation.isNotBlank()) {
                    "Origin: ${brandNew.originLocation}"
                } else {
                    brandNew.location
                }
                val isQuake = brandNew.disasterType.equals("Earthquake", true) ||
                    brandNew.disasterType.equals("Tsunami", true)
                NotificationHelper.dispatchAlert(
                    context = applicationContext,
                    title = brandNew.title,
                    message = brandNew.description.ifBlank { "Weather/Disaster alert active for your TV zone." },
                    disasterType = brandNew.disasterType,
                    severity = brandNew.severity,
                    location = originText,
                    magnitude = brandNew.magnitude,
                    soundType = if (isQuake) "siren_earthquake" else "alert_weather",
                    fullScreen = shouldFlash,
                    launchActivityDirectly = shouldFlash,
                    lat = brandNew.lat,
                    lon = brandNew.lon,
                    radiusKm = brandNew.radiusKm,
                    alertId = brandNew.id,
                    expiresAtMs = if (brandNew.expiresAtMs > System.currentTimeMillis()) {
                        brandNew.expiresAtMs
                    } else {
                        System.currentTimeMillis() + 6L * 3600L * 1000L
                    }
                )
            }
        }
    }

    private suspend fun checkUsgsQuakesForTv() {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.tvBackgroundWatchEnabled) return

        val uStateRaw = prefs.subscribedState.trim()
        val uCityRaw = prefs.subscribedCity.trim()
        val uState = uStateRaw.lowercase()
        val uCity = uCityRaw.lowercase()
        val seen = prefs.getSeenAutoIds()
        val isFirstSeed = seen.isEmpty()
        val nowMs = System.currentTimeMillis()

        val hasSpecificState = uState.isNotBlank() && uState != "all india" && uState != "gps only"
        val hasSpecificCity = uCity.isNotBlank()

        FeedRepository.fetchIndiaEarthquakes().onSuccess { quakes ->
            val freshMatched = if (!prefs.hasUserCoords && !hasSpecificState && !hasSpecificCity) {
                emptyList()
            } else {
                quakes.take(20).filter { q ->
                    if ((nowMs - q.issuedAtMs) > 30L * 60L * 1000L) return@filter false
                    val hay = "${q.title} ${q.location}".lowercase()
                    if (hasSpecificCity && hay.contains(uCity)) return@filter true
                    if (hasSpecificState && hay.contains(uState)) return@filter true
                    if (q.lat != 0.0 && q.lon != 0.0) {
                        val feltRadius = if (q.radiusKm > 0.0) q.radiusKm else 220.0
                        val pts = mutableListOf<Pair<Double, Double>>()
                        if (prefs.hasUserCoords) pts.add(prefs.lastLat to prefs.lastLon)
                        if (hasSpecificCity) IndiaRegions.guessCoordinates(uCityRaw)?.let { pts.add(it) }
                        if (hasSpecificState) {
                            IndiaRegions.guessCoordinates(uStateRaw)?.let { pts.add(it) }
                            IndiaRegions.STATE_CITIES_MAP[uStateRaw]?.take(12)?.forEach { cName ->
                                IndiaRegions.guessCoordinates(cName)?.let { pts.add(it) }
                            }
                        }
                        pts.any { (lat, lon) -> FeedRepository.haversineKm(lat, lon, q.lat, q.lon) <= feltRadius }
                    } else false
                }
            }

            val candidate = freshMatched.firstOrNull { !seen.contains(it.id) }
            quakes.take(30).forEach { prefs.markAutoIdSeen(it.id) }

            if (candidate != null && !isFirstSeed && prefs.autoMonitorEnabled) {
                val magVal = org.pwsb.app.model.DisasterCatalog.extractMagnitude(candidate.magnitude, candidate.title, candidate.description)
                val eqCopy = if (magVal != null) org.pwsb.app.model.DisasterCatalog.earthquakeCopy(magVal) else null
                NotificationHelper.dispatchAlert(
                    context = applicationContext,
                    title = eqCopy?.title ?: "Earthquake Warning",
                    message = eqCopy?.fullMessage ?: candidate.description,
                    disasterType = "Earthquake",
                    severity = eqCopy?.severity ?: candidate.severity,
                    location = "Origin: ${candidate.location}",
                    magnitude = eqCopy?.magFormatted ?: candidate.magnitude,
                    soundType = "siren_earthquake",
                    fullScreen = true,
                    launchActivityDirectly = true,
                    lat = candidate.lat,
                    lon = candidate.lon,
                    radiusKm = candidate.radiusKm,
                    alertId = candidate.id,
                    expiresAtMs = candidate.issuedAtMs + FeedRepository.ONE_DAY_MS,
                    issuedAtMs = candidate.issuedAtMs
                )
            }
        }
    }

    private suspend fun checkImdFeedForTv() {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.tvBackgroundWatchEnabled) return

        val uState = prefs.subscribedState.trim().lowercase()
        val uCity = prefs.subscribedCity.trim().lowercase()
        val seen = prefs.getSeenAutoIds()
        val isFirstSeed = seen.isEmpty()
        val nowMs = System.currentTimeMillis()

        FeedRepository.fetchSachetRss(AppConfig.IMD_CAP_RSS_URL).onSuccess { list ->
            // Follow IMD API strictly: clear any IMD alerts/banners removed by IMD
            val activeIds = list.map { it.id }.toSet()
            val activeTitles = list.map {
                it.title.replaceFirst(Regex("^IMD Weather Alert:\\s*", RegexOption.IGNORE_CASE), "").trim().lowercase()
            }.toSet()
            prefs.reconcileImdAlerts(activeIds, activeTitles)

            val zoneMatched = list.take(25).filter { item ->
                val hay = "${item.title} ${item.description} ${item.location}".lowercase()
                uState == "all india" ||
                    (uCity.isNotBlank() && hay.contains(uCity)) ||
                    (uState.isNotBlank() && uState != "gps only" && hay.contains(uState))
            }

            // Pin matched IMD warnings to TV Active Banner
            zoneMatched.take(5).forEach { item ->
                prefs.upsertActiveBanner(item.copy(expiresAtMs = nowMs + 6L * 3600L * 1000L))
            }
            NotificationHelper.notifyUiAlertsChanged(applicationContext)

            val candidate = zoneMatched.firstOrNull { !seen.contains(it.id) }
            list.take(30).forEach { prefs.markAutoIdSeen(it.id) }

            if (candidate != null && !isFirstSeed && prefs.autoMonitorEnabled) {
                // Yellow / Orange -> Normal Push Notification + TV Active Banner
                // Red Warning / Extreme -> Push Notification + Full-Screen Flash + TV Active Banner
                val shouldFlash = candidate.shouldFlashFullScreen()
                NotificationHelper.dispatchAlert(
                    context = applicationContext,
                    title = candidate.title,
                    message = candidate.description.ifBlank { "IMD Weather update for ${candidate.location}" },
                    disasterType = candidate.disasterType,
                    severity = candidate.severity,
                    location = candidate.location,
                    soundType = "alert_weather",
                    fullScreen = shouldFlash,
                    launchActivityDirectly = shouldFlash,
                    lat = candidate.lat,
                    lon = candidate.lon,
                    radiusKm = candidate.radiusKm,
                    alertId = candidate.id,
                    expiresAtMs = nowMs + 4L * 3600L * 1000L
                )
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
