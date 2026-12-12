package org.pwsb.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.pwsb.app.config.AppConfig
import org.pwsb.app.model.AlertItem

class PrefsManager(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("pwsb_prefs", Context.MODE_PRIVATE)

    var language: String
        get() = sp.getString("language", "en") ?: "en"
        set(value) = sp.edit().putString("language", value).apply()

    var subscribedCity: String
        get() = sp.getString("subscribed_city", "") ?: ""
        set(value) = sp.edit().putString("subscribed_city", value).apply()

    var subscribedState: String
        get() = sp.getString("subscribed_state", "") ?: ""
        set(value) = sp.edit().putString("subscribed_state", value).apply()

    var lastLat: Double
        get() = sp.getString("last_lat", "26.8467")?.toDoubleOrNull() ?: 26.8467
        set(value) = sp.edit().putString("last_lat", value.toString()).apply()

    var lastLon: Double
        get() = sp.getString("last_lon", "80.9462")?.toDoubleOrNull() ?: 80.9462
        set(value) = sp.edit().putString("last_lon", value.toString()).apply()

    var hasUserCoords: Boolean
        get() = sp.getBoolean("has_user_coords", false)
        set(value) = sp.edit().putBoolean("has_user_coords", value).apply()

    var sachetRssUrl: String
        get() {
            val saved = sp.getString("sachet_rss_url", null)
            return if (saved.isNullOrBlank()) AppConfig.DEFAULT_RSS_FEED_URL else saved
        }
        set(value) = sp.edit().putString("sachet_rss_url", value).apply()

    var autoMonitorEnabled: Boolean
        get() = sp.getBoolean("auto_monitor_enabled", true)
        set(value) = sp.edit().putBoolean("auto_monitor_enabled", value).apply()

    var tvBackgroundWatchEnabled: Boolean
        get() = sp.getBoolean("tv_background_watch_enabled", true)
        set(value) = sp.edit().putBoolean("tv_background_watch_enabled", value).apply()

    var adminSyncUrl: String
        get() = sp.getString("admin_sync_url", AppConfig.DEFAULT_ADMIN_SYNC_URL)
            ?: AppConfig.DEFAULT_ADMIN_SYNC_URL
        set(value) = sp.edit().putString("admin_sync_url", value).apply()

    fun addEmergencyContact(name: String, phone: String) {
        val arr = try {
            JSONArray(sp.getString("emergency_contacts", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        val obj = JSONObject().apply {
            put("name", name)
            put("phone", phone)
        }
        arr.put(obj)
        sp.edit().putString("emergency_contacts", arr.toString()).apply()
    }

    fun getEmergencyContacts(): List<Pair<String, String>> {
        return try {
            val arr = JSONArray(sp.getString("emergency_contacts", "[]"))
            val out = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("name", "")
                val p = o.optString("phone", "")
                if (n.isNotBlank() && p.isNotBlank()) out.add(n to p)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun alertToJson(a: AlertItem): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("title", a.title)
        put("description", a.description)
        put("disasterType", a.disasterType)
        put("severity", a.severity)
        put("location", a.location)
        put("timestamp", a.timestamp)
        put("source", a.source)
        put("link", a.link)
        put("lat", a.lat)
        put("lon", a.lon)
        put("radiusKm", a.radiusKm)
        put("issuedAtMs", a.issuedAtMs)
        put("expiresAtMs", a.expiresAtMs)
        put("originLocation", a.originLocation)
    }

    private fun jsonToAlert(o: JSONObject, fallbackId: String): AlertItem = AlertItem(
        id = o.optString("id", fallbackId),
        title = o.optString("title", ""),
        description = o.optString("description", ""),
        disasterType = o.optString("disasterType", "General Crisis"),
        severity = o.optString("severity", "Moderate"),
        location = o.optString("location", "India"),
        timestamp = o.optString("timestamp", "Live"),
        source = o.optString("source", "PWSB"),
        link = o.optString("link", ""),
        lat = o.optDouble("lat", 0.0),
        lon = o.optDouble("lon", 0.0),
        radiusKm = o.optDouble("radiusKm", 0.0),
        issuedAtMs = o.optLong("issuedAtMs", 0L),
        expiresAtMs = o.optLong("expiresAtMs", 0L),
        originLocation = o.optString("originLocation", "")
    )

    fun isEarthquakeAlert(a: AlertItem): Boolean {
        return a.disasterType.equals("Earthquake", ignoreCase = true) ||
            a.id.startsWith("eq_") ||
            a.id.startsWith("usgs_eq_") ||
            a.id.startsWith("eq_push_")
    }

    private fun isAlertFreshForApp(a: AlertItem, nowMs: Long): Boolean {
        if (isEarthquakeAlert(a)) {
            if (a.issuedAtMs > 0L && (nowMs - a.issuedAtMs) > FeedRepository.ONE_DAY_MS) {
                return false
            }
            if (a.expiresAtMs > 0L && a.expiresAtMs <= nowMs) {
                return false
            }
            if (a.issuedAtMs <= 0L && a.expiresAtMs <= 0L) {
                return false
            }
            return true
        }
        if (a.expiresAtMs > 0L && a.expiresAtMs <= nowMs) {
            return false
        }
        if (a.expiresAtMs <= 0L && a.issuedAtMs > 0L && (nowMs - a.issuedAtMs) > FeedRepository.ONE_DAY_MS) {
            return false
        }
        return true
    }

    fun addLocalAlert(item: AlertItem) {
        val now = System.currentTimeMillis()
        val baseIssued = if (item.issuedAtMs > 0L) item.issuedAtMs else now
        val cappedExp = if (isEarthquakeAlert(item)) {
            val maxExp = baseIssued + FeedRepository.ONE_DAY_MS
            if (item.expiresAtMs > 0L) minOf(item.expiresAtMs, maxExp) else maxExp
        } else item.expiresAtMs
        val normalized = item.copy(issuedAtMs = baseIssued, expiresAtMs = cappedExp)
        if (!isAlertFreshForApp(normalized, now)) return
        val current = getLocalAlerts().filter { it.id != normalized.id }.toMutableList()
        current.add(0, normalized)
        val arr = JSONArray()
        current.take(30).forEach { arr.put(alertToJson(it)) }
        sp.edit().putString("local_alerts", arr.toString()).apply()
    }

    fun getLocalAlerts(): List<AlertItem> {
        val now = System.currentTimeMillis()
        return try {
            val arr = JSONArray(sp.getString("local_alerts", "[]"))
            val out = mutableListOf<AlertItem>()
            val kept = JSONArray()
            var changed = false
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val item = jsonToAlert(o, "local_$i")
                if (isAlertFreshForApp(item, now)) {
                    kept.put(o)
                    out.add(item)
                } else {
                    changed = true
                }
            }
            if (changed) {
                sp.edit().putString("local_alerts", kept.toString()).apply()
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun removeLocalAlertsMatching(predicate: (AlertItem) -> Boolean) {
        val current = getLocalAlerts().filterNot(predicate)
        val arr = JSONArray()
        current.forEach { arr.put(alertToJson(it)) }
        sp.edit().putString("local_alerts", arr.toString()).apply()
    }

    fun removeActiveBannersMatching(predicate: (AlertItem) -> Boolean) {
        val current = getActiveBanners().filterNot(predicate)
        val arr = JSONArray()
        current.forEach { arr.put(alertToJson(it)) }
        sp.edit().putString("active_banners", arr.toString()).apply()
    }

    fun isImdFeedAlert(a: AlertItem): Boolean {
        val id = a.id
        if (id.startsWith("imd_push_") || id.startsWith("imd_wx_") || id.startsWith("pwsb_")) return false
        return id.startsWith("sachet_") || id.startsWith("imd_auto_") || id.startsWith("imd_") ||
            a.source.contains("IMD", ignoreCase = true)
    }

    fun reconcileImdAlerts(activeImdIds: Set<String>, activeImdTitles: Set<String>) {
        val keepImd: (AlertItem) -> Boolean = { a ->
            if (!isImdFeedAlert(a)) {
                true
            } else {
                val cleanTitle = a.title.replaceFirst(Regex("^IMD Weather Alert:\\s*", RegexOption.IGNORE_CASE), "").trim().lowercase()
                activeImdIds.contains(a.id) || activeImdTitles.contains(cleanTitle)
            }
        }
        removeActiveBannersMatching { !keepImd(it) }
        removeLocalAlertsMatching { !keepImd(it) }
    }

    fun getActiveBanners(): List<AlertItem> {
        val now = System.currentTimeMillis()
        return try {
            val arr = JSONArray(sp.getString("active_banners", "[]"))
            val valid = mutableListOf<AlertItem>()
            val kept = JSONArray()
            var changed = false
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val item = jsonToAlert(o, "banner_$i")
                if (item.expiresAtMs > now && isAlertFreshForApp(item, now)) {
                    kept.put(o)
                    valid.add(item)
                } else {
                    changed = true
                }
            }
            if (changed) {
                sp.edit().putString("active_banners", kept.toString()).apply()
            }
            valid
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun upsertActiveBanner(item: AlertItem) {
        val now = System.currentTimeMillis()
        val baseIssued = if (item.issuedAtMs > 0L) item.issuedAtMs else now
        val effectiveExp = if (isEarthquakeAlert(item)) {
            val maxExp = baseIssued + FeedRepository.ONE_DAY_MS
            if (item.expiresAtMs > 0L) minOf(item.expiresAtMs, maxExp) else maxExp
        } else item.expiresAtMs
        val normalized = item.copy(issuedAtMs = baseIssued, expiresAtMs = effectiveExp)
        if (normalized.expiresAtMs <= now || !isAlertFreshForApp(normalized, now)) return
        val current = getActiveBanners().filter { it.id != normalized.id }.toMutableList()
        current.add(0, normalized)
        val arr = JSONArray()
        current.take(20).forEach { arr.put(alertToJson(it)) }
        sp.edit().putString("active_banners", arr.toString()).apply()
    }

    fun removeActiveBanner(alertId: String) {
        val current = getActiveBanners().filter { it.id != alertId }
        val arr = JSONArray()
        current.forEach { arr.put(alertToJson(it)) }
        sp.edit().putString("active_banners", arr.toString()).apply()
    }

    fun clearAllActiveBanners() {
        sp.edit().putString("active_banners", "[]").apply()
    }

    fun getSeenAutoIds(): Set<String> {
        return sp.getStringSet("seen_auto_ids", emptySet())?.toSet() ?: emptySet()
    }

    fun markAutoIdSeen(id: String) {
        val current = sp.getStringSet("seen_auto_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(id)
        sp.edit().putStringSet("seen_auto_ids", current.toList().takeLast(200).toSet()).apply()
    }

    fun getSeenServerAlertIds(): Set<String> {
        return sp.getStringSet("seen_server_alert_ids", emptySet())?.toSet() ?: emptySet()
    }

    fun markServerAlertIdSeen(id: String) {
        val current = sp.getStringSet("seen_server_alert_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(id)
        sp.edit().putStringSet("seen_server_alert_ids", current.toList().takeLast(250).toSet()).apply()
    }
}
