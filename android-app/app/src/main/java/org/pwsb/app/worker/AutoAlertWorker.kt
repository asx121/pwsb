package org.pwsb.app.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.notifications.NotificationHelper

class AutoAlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = PrefsManager(applicationContext)
        if (!prefs.autoMonitorEnabled) return Result.success()

        val seen = prefs.getSeenAutoIds()
        val city = prefs.subscribedCity.lowercase()
        val state = prefs.subscribedState.lowercase()

        // 1) Check IMD CAP RSS for subscribed city/state & auto-clear removed IMD alerts
        FeedRepository.fetchSachetRss(prefs.sachetRssUrl).onSuccess { list ->
            val activeIds = list.map { it.id }.toSet()
            val activeTitles = list.map {
                it.title.replaceFirst(Regex("^IMD Weather Alert:\\s*", RegexOption.IGNORE_CASE), "").trim().lowercase()
            }.toSet()
            prefs.reconcileImdAlerts(activeIds, activeTitles)
            NotificationHelper.notifyUiAlertsChanged(applicationContext)
            for (item in list.take(10)) {
                if (seen.contains(item.id)) continue
                val hay = "${item.title} ${item.description} ${item.location}".lowercase()
                val matchesZone = (city.isBlank() && (state.isBlank() || state == "all india")) ||
                    (city.isNotBlank() && hay.contains(city)) ||
                    (state.isNotBlank() && state != "all india" && hay.contains(state))

                if (matchesZone) {
                    prefs.markAutoIdSeen(item.id)
                    val shouldFlash = item.shouldFlashFullScreen()
                    NotificationHelper.dispatchAlert(
                        context = applicationContext,
                        title = item.title,
                        message = item.description,
                        disasterType = item.disasterType,
                        severity = item.severity,
                        location = item.location,
                        fullScreen = shouldFlash,
                        launchActivityDirectly = false
                    )
                    break
                }
            }
        }

        // 2) Check Live USGS Earthquakes (Domestic + Cross-Border Felt Radius) ONLY for specific GPS / Subscribed City / Subscribed State
        val isFirstSeed = seen.isEmpty()
        val hasSpecificState = state.isNotBlank() && state != "all india" && state != "gps only"
        val hasSpecificCity = city.isNotBlank()
        val zoneCoords = if (prefs.hasUserCoords) {
            prefs.lastLat to prefs.lastLon
        } else if (hasSpecificCity || hasSpecificState) {
            org.pwsb.app.model.IndiaRegions.guessCoordinates(city.ifBlank { state })
        } else null

        val nowMs = System.currentTimeMillis()
        FeedRepository.fetchIndiaEarthquakes().onSuccess { quakes ->
            if (isFirstSeed) {
                quakes.take(25).forEach { prefs.markAutoIdSeen(it.id) }
                return@onSuccess
            }
            for (q in quakes.take(10)) {
                if (seen.contains(q.id)) continue
                prefs.markAutoIdSeen(q.id)
                if ((nowMs - q.issuedAtMs) > 30L * 60L * 1000L) continue
                if (zoneCoords == null || q.lat == 0.0 || q.lon == 0.0) continue

                val feltRadius = if (q.radiusKm > 0.0) q.radiusKm else 220.0
                val dist = FeedRepository.haversineKm(zoneCoords.first, zoneCoords.second, q.lat, q.lon)
                if (dist <= feltRadius) {
                    val magVal = org.pwsb.app.model.DisasterCatalog.extractMagnitude(q.magnitude, q.title, q.description)
                    val eqCopy = if (magVal != null) org.pwsb.app.model.DisasterCatalog.earthquakeCopy(magVal) else null
                    NotificationHelper.dispatchAlert(
                        context = applicationContext,
                        title = eqCopy?.title ?: "Earthquake Warning",
                        message = eqCopy?.fullMessage ?: q.description,
                        disasterType = "Earthquake",
                        severity = eqCopy?.severity ?: q.severity,
                        location = "Origin: ${q.location}",
                        magnitude = eqCopy?.magFormatted ?: q.magnitude,
                        soundType = "siren_earthquake",
                        fullScreen = true,
                        launchActivityDirectly = true,
                        lat = q.lat,
                        lon = q.lon,
                        radiusKm = feltRadius,
                        alertId = q.id,
                        expiresAtMs = q.issuedAtMs + FeedRepository.ONE_DAY_MS,
                        issuedAtMs = q.issuedAtMs
                    )
                    break
                }
            }
        }

        return Result.success()
    }
}
