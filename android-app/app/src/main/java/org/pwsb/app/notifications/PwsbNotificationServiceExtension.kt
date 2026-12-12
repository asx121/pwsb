package org.pwsb.app.notifications

import androidx.annotation.Keep
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.model.IndiaRegions

@Keep
class PwsbNotificationServiceExtension : INotificationServiceExtension {

    private fun extractCleanOrigin(raw: String): String {
        val noPrefix = raw
            .replaceFirst(Regex("^Origin:\\s*", RegexOption.IGNORE_CASE), "")
            .replaceFirst(Regex("^Target:\\s*", RegexOption.IGNORE_CASE), "")
            .replaceFirst(Regex("^Area:\\s*", RegexOption.IGNORE_CASE), "")
        val beforeArrow = noPrefix.substringBefore("→").substringBefore("->")
        val noTag = beforeArrow.replace(
            Regex("\\s*\\((?:SACHET NDMA CAP|SACHET NDMA|IMD|NCS|PWSB|\\d+(?:\\.\\d+)?\\s*km radius)\\)\\s*$", RegexOption.IGNORE_CASE),
            ""
        )
        return noTag.trim()
    }

    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val context = event.context
        val notification = event.notification
        val data = notification.additionalData
        val prefs = PrefsManager(context)

        val action = data?.optString("action", "issue_alert") ?: "issue_alert"
        val alertId = data?.optString("alert_id", "pwsb_${System.currentTimeMillis()}")
            ?: "pwsb_${System.currentTimeMillis()}"

        if (action.equals("cancel_alert", ignoreCase = true) || action.equals("revoke_alert", ignoreCase = true)) {
            event.preventDefault()
            NotificationHelper.revokeAlert(context, alertId)
            return
        }

        val title = notification.title ?: "PWSB - Public Warning System Bharat"
        val rawBody = notification.body ?: "Disaster alert received."

        val rawFullScreen = data?.optBoolean("full_screen", false) ?: false
        val disasterType = data?.optString("disaster_type", "General Crisis") ?: "General Crisis"
        val severity = data?.optString("severity", "Severe") ?: "Severe"
        val rawLocation = data?.optString("location", "")?.trim() ?: ""
        val rawOrigin = data?.optString("origin_location", "")?.trim() ?: ""
        val affectedAreas = data?.optString("affected_areas", rawLocation)?.trim() ?: rawLocation
        val cleanOrigin = extractCleanOrigin(rawOrigin.ifBlank { rawLocation })

        val targetMode = data?.optString("target_mode", "all")?.lowercase() ?: "all"
        val targetState = data?.optString("target_state", "")?.trim() ?: ""
        val targetCity = data?.optString("target_city", "")?.trim()
            ?.ifBlank { data.optString("target_value", "").trim() } ?: ""
        val magnitude = data?.optString("magnitude", "") ?: ""
        val soundType = data?.optString("sound_type", "auto") ?: "auto"

        val coveredCities = mutableListOf<String>()
        val citiesJson = data?.optJSONArray("covered_cities")
        if (citiesJson != null) {
            for (i in 0 until citiesJson.length()) {
                val c = citiesJson.optString(i, "")
                if (c.isNotBlank()) coveredCities.add(c)
            }
        }

        val targetLat = data?.optDouble("target_lat", 0.0) ?: 0.0
        val targetLon = data?.optDouble("target_lon", 0.0) ?: 0.0
        val radiusKm = data?.optDouble("radius_km", 0.0) ?: 0.0
        val nowMs = System.currentTimeMillis()
        val issuedAtMs = data?.optLong("issued_at_ms", nowMs)?.let {
            if (it > 0L) it else nowMs
        } ?: nowMs
        val isEqPush = disasterType.equals("Earthquake", ignoreCase = true) || alertId.startsWith("usgs_eq_")
        val defaultExpiry = if (isEqPush) issuedAtMs + FeedRepository.ONE_DAY_MS else nowMs + 6L * 60L * 60L * 1000L
        val rawExp = data?.optLong("expires_at_ms", 0L) ?: 0L
        val expiresAtMs = when {
            isEqPush && rawExp > 0L -> minOf(rawExp, issuedAtMs + FeedRepository.ONE_DAY_MS)
            isEqPush -> issuedAtMs + FeedRepository.ONE_DAY_MS
            rawExp > nowMs -> rawExp
            else -> defaultExpiry
        }

        // Works for BOTH GPS-enabled Mobile Phones AND No-GPS Smart TVs (using subscribed State/City)
        val isMatch = IndiaRegions.matchesAlertForUser(
            targetMode = targetMode,
            targetState = targetState,
            targetCity = targetCity,
            coveredCities = coveredCities,
            affectedAreas = "$affectedAreas $targetState $targetCity",
            targetLat = targetLat,
            targetLon = targetLon,
            radiusKm = radiusKm,
            userState = prefs.subscribedState,
            userCity = prefs.subscribedCity,
            hasUserCoords = prefs.hasUserCoords,
            userLat = prefs.lastLat,
            userLon = prefs.lastLon,
            distanceKmFn = { lat1, lon1, lat2, lon2 -> FeedRepository.haversineKm(lat1, lon1, lat2, lon2) }
        )

        if (!isMatch) {
            event.preventDefault()
            return
        }

        val cleanBody = rawBody.replace(
            Regex("^${Regex.escape(disasterType)} from .+? spreading up to \\d+(?:\\.\\d+)? km \\(Reaches: .+?\\)\\.\\s*", RegexOption.IGNORE_CASE),
            ""
        ).ifBlank { rawBody }

        val originOnlyLabel = if (cleanOrigin.isNotBlank()) "Origin: $cleanOrigin" else "Origin: India"

        prefs.markServerAlertIdSeen(alertId)
        event.preventDefault()

        val isUsgsQuake = alertId.startsWith("usgs_eq_")
        val isRedOrExtreme = severity.equals("Extreme", ignoreCase = true) ||
            title.contains("red warning", ignoreCase = true) ||
            title.contains("red alert", ignoreCase = true) ||
            rawBody.contains("red warning", ignoreCase = true) ||
            rawBody.contains("red alert", ignoreCase = true) ||
            rawBody.contains("extremely heavy", ignoreCase = true)
        val shouldFlash = rawFullScreen || isRedOrExtreme || isUsgsQuake

        var finalTitle = title
        var finalBody = cleanBody
        var finalSeverity = severity
        var finalMag = magnitude
        if (disasterType.equals("Earthquake", ignoreCase = true) && !title.contains("test", ignoreCase = true)) {
            val magVal = org.pwsb.app.model.DisasterCatalog.extractMagnitude(magnitude, title, cleanBody)
            if (magVal != null) {
                val eqCopy = org.pwsb.app.model.DisasterCatalog.earthquakeCopy(magVal)
                finalMag = eqCopy.magFormatted
                if (isUsgsQuake || finalTitle.isBlank()) {
                    finalTitle = eqCopy.title
                    finalBody = eqCopy.fullMessage
                    finalSeverity = eqCopy.severity
                }
            }
        }

        NotificationHelper.dispatchAlert(
            context = context,
            title = finalTitle,
            message = finalBody,
            disasterType = disasterType,
            severity = finalSeverity,
            location = originOnlyLabel,
            magnitude = finalMag,
            soundType = soundType,
            fullScreen = shouldFlash,
            launchActivityDirectly = shouldFlash,
            lat = targetLat,
            lon = targetLon,
            radiusKm = radiusKm,
            alertId = alertId,
            expiresAtMs = expiresAtMs,
            issuedAtMs = issuedAtMs
        )
    }
}
