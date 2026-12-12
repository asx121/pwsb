package org.pwsb.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.onesignal.OneSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.pwsb.app.config.AppConfig
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.databinding.ActivityTvDashboardBinding
import org.pwsb.app.model.AlertItem
import org.pwsb.app.model.IndiaRegions
import org.pwsb.app.notifications.NotificationHelper
import org.pwsb.app.service.TvAlertMonitorService
import org.pwsb.app.ui.AlertAdapter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TvDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTvDashboardBinding
    private lateinit var prefs: PrefsManager
    private lateinit var tvAdapter: AlertAdapter

    private var imdList: List<AlertItem> = emptyList()
    private var quakeList: List<AlertItem> = emptyList()
    private var slowTickCounter = 0

    private val tvClockHandler = Handler(Looper.getMainLooper())
    private val tvClockRunnable = object : Runnable {
        override fun run() {
            updateTvClock()
            tvClockHandler.postDelayed(this, 1_000L)
        }
    }

    private val fastRefreshHandler = Handler(Looper.getMainLooper())
    private val fastRefreshRunnable = object : Runnable {
        override fun run() {
            pruneExpiredTvData()
            syncServerBannersAndFlash()
            slowTickCounter++
            if (slowTickCounter % 6 == 0) {
                loadTvWeather()
                loadImdAlerts()
                loadQuakes()
            }
            fastRefreshHandler.postDelayed(this, 10_000L)
        }
    }

    private fun updateTvClock() {
        val now = Date()
        val timeFmt = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
        val tzShort = java.util.TimeZone.getDefault().getDisplayName(false, java.util.TimeZone.SHORT)
        binding.tvTvClockTime.text = timeFmt.format(now)
        binding.tvTvClockDate.text = "${dateFmt.format(now)} • $tzShort"
    }

    private fun pruneExpiredTvData() {
        val nowMs = System.currentTimeMillis()
        val freshQuakes = quakeList.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        if (freshQuakes.size != quakeList.size) {
            quakeList = freshQuakes
        }
        renderActiveBanner()
        refreshFeedList()
    }

    private val alertsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderActiveBanner()
            refreshFeedList()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updateOverlayButtonUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTvDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        NotificationHelper.createNotificationChannels(this)

        if (prefs.subscribedState.isBlank()) {
            prefs.subscribedState = "All India"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Start 24/7 10-second background watcher so alerts flash over YouTube / Live TV too
        if (prefs.tvBackgroundWatchEnabled) {
            TvAlertMonitorService.start(this)
        }

        setupLocationSpinners()
        setupRecyclerView()
        setupButtons()
        updateTvClock()
        updateOverlayButtonUi()
        updateActiveZoneHeader()
        renderActiveBanner()
        syncAllFeeds()
    }

    override fun onResume() {
        super.onResume()
        updateOverlayButtonUi()
        renderActiveBanner()
        updateTvClock()
        tvClockHandler.removeCallbacks(tvClockRunnable)
        tvClockHandler.postDelayed(tvClockRunnable, 1_000L)
        fastRefreshHandler.removeCallbacks(fastRefreshRunnable)
        fastRefreshHandler.postDelayed(fastRefreshRunnable, 10_000L)
        try {
            val filter = IntentFilter(NotificationHelper.ACTION_ACTIVE_ALERTS_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(alertsChangedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(alertsChangedReceiver, filter)
            }
        } catch (_: Exception) {}
    }

    override fun onPause() {
        tvClockHandler.removeCallbacks(tvClockRunnable)
        fastRefreshHandler.removeCallbacks(fastRefreshRunnable)
        try { unregisterReceiver(alertsChangedReceiver) } catch (_: Exception) {}
        super.onPause()
    }

    private fun canDrawOverlaysSafe(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else true
    }

    private fun updateOverlayButtonUi() {
        val granted = canDrawOverlaysSafe()
        if (granted) {
            binding.btnTvOverlayPerm.text = "Pop-Over Apps: ON ✓"
            binding.btnTvOverlayPerm.setTextColor(Color.parseColor("#86EFAC"))
        } else {
            binding.btnTvOverlayPerm.text = "Allow Pop-Over Apps"
            binding.btnTvOverlayPerm.setTextColor(Color.parseColor("#FBBF24"))
        }
    }

    private fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Enable 'Display over other apps' for PWSB so alerts pop up over YouTube / Live TV",
                    Toast.LENGTH_LONG
                ).show()
                return
            } catch (_: Exception) {
            }
        }
        try {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            startActivity(fallback)
        } catch (_: Exception) {
            Toast.makeText(this, "Open TV Settings -> Apps -> Special app access -> Display over other apps -> PWSB", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupLocationSpinners() {
        val states = IndiaRegions.STATES_AND_UTS
        val stateAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, states)
        binding.spinnerTvState.adapter = stateAdapter

        val stIdx = states.indexOfFirst { it.equals(prefs.subscribedState, true) }
        if (stIdx >= 0) binding.spinnerTvState.setSelection(stIdx)

        binding.spinnerTvState.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedState = states[position]
                updateCitySpinnerForState(selectedState)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        updateCitySpinnerForState(prefs.subscribedState)
    }

    private fun updateCitySpinnerForState(stateName: String) {
        val stateCities = IndiaRegions.STATE_CITIES_MAP[stateName] ?: emptyList()
        val options = listOf("All Cities in $stateName") + stateCities
        val cityAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
        binding.spinnerTvCity.adapter = cityAdapter

        val savedCity = prefs.subscribedCity.trim()
        if (savedCity.isNotBlank()) {
            val idx = options.indexOfFirst { it.equals(savedCity, true) }
            if (idx >= 0) binding.spinnerTvCity.setSelection(idx)
        }
    }

    private fun setupRecyclerView() {
        tvAdapter = AlertAdapter { item ->
            Toast.makeText(this, "${item.title}\n${item.description}", Toast.LENGTH_LONG).show()
        }
        binding.rvTvAlerts.layoutManager = LinearLayoutManager(this)
        binding.rvTvAlerts.adapter = tvAdapter
    }

    private fun setupButtons() {
        binding.btnTvOverlayPerm.setOnClickListener {
            openOverlayPermissionSettings()
        }

        binding.btnTvSaveLocation.setOnClickListener {
            val st = binding.spinnerTvState.selectedItem?.toString() ?: "All India"
            val rawCity = binding.spinnerTvCity.selectedItem?.toString() ?: ""
            val city = if (rawCity.startsWith("All Cities", true)) "" else rawCity

            prefs.subscribedState = st
            prefs.subscribedCity = city

            val lookupKey = (city.ifBlank { st }).lowercase()
            val guessed = IndiaRegions.guessCoordinates(lookupKey)
            if (guessed != null) {
                prefs.lastLat = guessed.first
                prefs.lastLon = guessed.second
            } else {
                geocodeTvPlace(city, st)
            }

            try {
                OneSignal.User.addTag("city", city.lowercase().ifBlank { "all_cities" })
                OneSignal.User.addTag("state", st.lowercase().ifBlank { "all_india" })
                OneSignal.User.addTag("device_type", "android_tv")
                OneSignal.User.addTag("app", "pwsb")
            } catch (_: Exception) {}

            updateActiveZoneHeader()
            syncAllFeeds()
            Toast.makeText(this, "TV Subscribed to ${city.ifBlank { st }}", Toast.LENGTH_SHORT).show()
        }

        binding.btnTvSync.setOnClickListener {
            syncAllFeeds()
            Toast.makeText(this, "Syncing IMD & PWSB alerts...", Toast.LENGTH_SHORT).show()
        }

        binding.btnTvDemoQuake.setOnClickListener {
            val loc = prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "India TV Zone" } }
            val eqDemo = org.pwsb.app.model.DisasterCatalog.earthquakeCopy(6.2)
            NotificationHelper.dispatchAlert(
                context = this,
                title = "DEMO EARTHQUAKE WARNING",
                message = eqDemo.fullMessage,
                disasterType = "Earthquake",
                severity = eqDemo.severity,
                location = "Origin: $loc",
                magnitude = eqDemo.magFormatted,
                soundType = "siren_earthquake",
                fullScreen = true,
                launchActivityDirectly = true,
                lat = prefs.lastLat,
                lon = prefs.lastLon,
                radiusKm = 100.0,
                alertId = "pwsb_tv_demo_${System.currentTimeMillis()}",
                expiresAtMs = System.currentTimeMillis() + 5L * 60L * 1000L
            )
            renderActiveBanner()
            refreshFeedList()
        }

        binding.btnTvFullForecast.setOnClickListener {
            val intent = Intent(this, WeatherForecastActivity::class.java).apply {
                putExtra("lat", prefs.lastLat)
                putExtra("lon", prefs.lastLon)
                putExtra("label", prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "All India" } })
            }
            startActivity(intent)
        }

        if (!canDrawOverlaysSafe()) {
            binding.btnTvOverlayPerm.requestFocus()
        } else {
            binding.btnTvSync.requestFocus()
        }
    }

    private fun geocodeTvPlace(city: String, state: String) {
        val query = listOf(city, state, "India")
            .filter { it.isNotBlank() && !it.equals("All India", true) }
            .joinToString(", ")
        if (query.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(this@TvDashboardActivity, Locale.getDefault())
                @Suppress("DEPRECATION")
                val list = geocoder.getFromLocationName(query, 1)
                if (!list.isNullOrEmpty()) {
                    prefs.lastLat = list[0].latitude
                    prefs.lastLon = list[0].longitude
                    withContext(Dispatchers.Main) { loadTvWeather() }
                }
            } catch (_: Exception) {}
        }
    }

    private fun updateActiveZoneHeader() {
        val st = prefs.subscribedState.ifBlank { "All India" }
        val ct = prefs.subscribedCity.trim()
        val label = if (ct.isNotBlank()) "$ct, $st" else if (st == "All India") "All India (Nationwide)" else "$st (All Cities)"
        binding.tvTvActiveZone.text = "Active Zone: $label"
    }

    private fun syncAllFeeds() {
        loadTvWeather()
        syncServerBannersAndFlash()
        loadImdAlerts()
        loadQuakes()
    }

    private fun resolveTvWeatherIconRes(condition: String, tempC: Double): Int {
        val c = condition.lowercase()
        return when {
            c.contains("thunder") || c.contains("rain") || c.contains("drizzle") || c.contains("shower") -> R.drawable.ic_wx_rain
            c.contains("fog") || c.contains("mist") || c.contains("snow") || tempC <= 11.0 -> R.drawable.ic_wx_fog_cold
            c.contains("cloud") || c.contains("overcast") -> R.drawable.ic_wx_partly_cloudy
            else -> R.drawable.ic_wx_sun
        }
    }

    private fun loadTvWeather() {
        lifecycleScope.launch {
            FeedRepository.fetchWeatherForecast(prefs.lastLat, prefs.lastLon)
                .onSuccess { w ->
                    binding.ivTvWeatherIcon.setImageResource(resolveTvWeatherIconRes(w.condition, w.tempC))
                    binding.tvTvWeatherTemp.text = "${w.tempC.toInt()}°C • ${w.condition}"
                    binding.tvTvWeatherDetails.text =
                        "Feels like ${w.feelsLikeC.toInt()}°C  •  Wind ${w.windKmh.toInt()} km/h  •  Humidity ${w.humidityPct}%\n${w.forecastSummary}"
                    binding.tvTvWeatherAdvisory.text = "IMD Advisory: ${w.advisoryText}"
                }
                .onFailure {
                    binding.tvTvWeatherTemp.text = "Weather Offline"
                }
        }
    }

    private fun syncServerBannersAndFlash() {
        val fmt = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        binding.tvTvStatusLine.text = "Live 10s Watcher: ${fmt.format(Date())} • IMD Weather + NCS Earthquakes"
        lifecycleScope.launch {
            FeedRepository.fetchAdminActiveAlerts(AppConfig.DEFAULT_ADMIN_SYNC_URL).onSuccess { serverActive ->
                val filtered = serverActive.filter { item ->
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
                val serverIdsNow = filtered.map { it.id }.toSet()
                val isServerManaged: (AlertItem) -> Boolean = { a ->
                    a.id.startsWith("pwsb_") || a.id.startsWith("eq_push_") || a.id.startsWith("imd_push_") ||
                        a.id.startsWith("imd_auto_") || a.id.startsWith("usgs_eq_") || a.id.startsWith("srv_")
                }
                prefs.removeActiveBannersMatching { isServerManaged(it) && !serverIdsNow.contains(it.id) }
                prefs.removeLocalAlertsMatching { isServerManaged(it) && !serverIdsNow.contains(it.id) }
                filtered.forEach { prefs.upsertActiveBanner(it) }

                val seenIds = prefs.getSeenServerAlertIds()
                val brandNew = filtered.firstOrNull { !seenIds.contains(it.id) }
                filtered.forEach { prefs.markServerAlertIdSeen(it.id) }

                if (brandNew != null) {
                    val shouldFlash = brandNew.shouldFlashFullScreen()
                    val originText = if (brandNew.originLocation.isNotBlank()) {
                        "Origin: ${brandNew.originLocation}"
                    } else {
                        brandNew.location
                    }
                    val isQuake = brandNew.disasterType.equals("Earthquake", true) ||
                        brandNew.disasterType.equals("Tsunami", true)
                    NotificationHelper.dispatchAlert(
                        context = this@TvDashboardActivity,
                        title = brandNew.title,
                        message = brandNew.description.ifBlank { "Weather/Disaster advisory active for your TV zone." },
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

                renderActiveBanner()
                refreshFeedList()
            }
        }
    }

    private fun renderActiveBanner() {
        val active = prefs.getActiveBanners()
        if (active.isEmpty()) {
            binding.cardTvBanner.setBackgroundColor(Color.parseColor("#14532D"))
            binding.tvTvBannerBadge.text = "● ALL CLEAR — NO ACTIVE EMERGENCY"
            binding.tvTvBannerBadge.setTextColor(Color.parseColor("#86EFAC"))
            binding.tvTvBannerTitle.text = "Monitoring IMD Weather & NCS Earthquakes 24/7"
            binding.tvTvBannerBody.text = "Severe statewide, city-wise, or cross-border alerts automatically trigger full-screen siren on this TV within 10s."
            return
        }

        val top = active.first()
        val bgHex = when (top.severity.lowercase()) {
            "extreme" -> "#991B1B"
            "severe" -> "#C2410C"
            "moderate" -> "#B45309"
            else -> "#1D4ED8"
        }
        binding.cardTvBanner.setBackgroundColor(Color.parseColor(bgHex))
        binding.tvTvBannerBadge.text = "● LIVE EMERGENCY • ${top.severity.uppercase()} ${top.disasterType.uppercase()}"
        binding.tvTvBannerBadge.setTextColor(Color.parseColor("#FEF08A"))
        binding.tvTvBannerTitle.text = top.title
        val originPart = if (top.originLocation.isNotBlank()) " • Origin: ${top.originLocation}" else ""
        binding.tvTvBannerBody.text = "${top.description}\n${top.location}$originPart"
    }

    private fun loadImdAlerts() {
        lifecycleScope.launch {
            val rssRes = FeedRepository.fetchSachetRss(AppConfig.IMD_CAP_RSS_URL)
            val srvRes = FeedRepository.fetchServerImdAlerts(AppConfig.DEFAULT_ADMIN_SYNC_URL)
            val syncedOk = rssRes.isSuccess || srvRes.isSuccess
            val rss = rssRes.getOrDefault(emptyList())
            val srv = srvRes.getOrDefault(emptyList())
            val merged = (srv + rss).distinctBy { "${it.title}_${it.location}" }
            if (syncedOk) {
                imdList = merged
                val activeIds = merged.map { it.id }.toSet()
                val activeTitles = merged.map {
                    it.title.replaceFirst(Regex("^IMD Weather Alert:\\s*", RegexOption.IGNORE_CASE), "").trim().lowercase()
                }.toSet()
                prefs.reconcileImdAlerts(activeIds, activeTitles)
                renderActiveBanner()
            }
            refreshFeedList()
        }
    }

    private suspend fun fetchServerImd(): List<AlertItem> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(AppConfig.SERVER_IMD_ALERTS_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            if (conn.responseCode != 200) return@withContext emptyList()
            val arr = JSONArray(conn.inputStream.bufferedReader().readText())
            val out = mutableListOf<AlertItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    AlertItem(
                        id = o.optString("id", "imd_tv_$i"),
                        title = o.optString("title", "IMD Weather Alert"),
                        description = o.optString("description", ""),
                        disasterType = o.optString("disaster_type", "Weather Advisory"),
                        severity = o.optString("severity", "Moderate"),
                        location = o.optString("area", "India"),
                        timestamp = o.optString("pubDate", "Live"),
                        source = "IMD Weather",
                        lat = o.optDouble("lat", 0.0),
                        lon = o.optDouble("lon", 0.0),
                        radiusKm = o.optDouble("radius_km", 140.0)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadQuakes() {
        lifecycleScope.launch {
            FeedRepository.fetchIndiaEarthquakes().onSuccess { list ->
                val nowMs = System.currentTimeMillis()
                val fresh = list.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
                val freshIds = fresh.map { it.id }.toSet()
                prefs.removeActiveBannersMatching { a ->
                    (a.id.startsWith("eq_") || a.id.startsWith("usgs_eq_")) &&
                        ((nowMs - a.issuedAtMs) > FeedRepository.ONE_DAY_MS || (a.id.startsWith("eq_") && !freshIds.contains(a.id)))
                }
                quakeList = fresh
                // Pin recent (24h) zone-matched earthquake to TV Live Alert Banner (auto-deletes after 1 day)
                val uState = prefs.subscribedState.trim().lowercase()
                val uCity = prefs.subscribedCity.trim().lowercase()
                fresh.filter { q ->
                    val hay = "${q.title} ${q.location}".lowercase()
                    uState == "all india" || q.severity.equals("Extreme", true) ||
                        (uCity.isNotBlank() && hay.contains(uCity)) ||
                        (uState.isNotBlank() && uState != "gps only" && hay.contains(uState))
                }.take(2).forEach { q ->
                    val eqExp = q.issuedAtMs + FeedRepository.ONE_DAY_MS
                    if (eqExp > nowMs) {
                        prefs.upsertActiveBanner(q.copy(expiresAtMs = eqExp))
                    }
                }
                renderActiveBanner()
                refreshFeedList()
            }
        }
    }

    private fun refreshFeedList() {
        val nowMs = System.currentTimeMillis()
        val freshQuakes = quakeList.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        val combined = (prefs.getActiveBanners() + prefs.getLocalAlerts() + imdList + freshQuakes)
            .distinctBy { it.id }
            .distinctBy { "${it.title.trim().lowercase()}_${it.location.trim().lowercase()}" }
            .take(25)
        tvAdapter.submitList(combined)
    }
}
