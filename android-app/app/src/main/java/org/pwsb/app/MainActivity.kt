package org.pwsb.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.res.Configuration
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.onesignal.OneSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.pwsb.app.config.AppConfig
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.LanguagePack
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.databinding.ActivityMainBinding
import org.pwsb.app.model.AlertItem
import org.pwsb.app.model.DisasterCatalog
import org.pwsb.app.model.IndiaRegions
import org.pwsb.app.notifications.NotificationHelper
import org.pwsb.app.ui.AlertAdapter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NOTIFIED_IMD = "pwsb_notified_imd_alerts"
        private const val PREFS_NOTIFIED_QUAKES = "pwsb_notified_quakes"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private lateinit var homeAdapter: AlertAdapter
    private lateinit var imdAdapter: AlertAdapter
    private lateinit var quakeAdapter: AlertAdapter

    private var allImdAlerts: List<AlertItem> = emptyList()
    private var allQuakeAlerts: List<AlertItem> = emptyList()
    private var allWeatherHazards: List<AlertItem> = emptyList()
    private var selectedDisasterFilter: String = "All"
    private var isImdWebMode = false
    private var isNcsFeedMode = false
    private var isMapReady = false
    private var previewPlayer: MediaPlayer? = null

    private var autoRefreshTick = 0

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateDashboardClock()
            clockHandler.postDelayed(this, 1_000L)
        }
    }

    private val bannerTickerHandler = Handler(Looper.getMainLooper())
    private val bannerTickerRunnable = object : Runnable {
        override fun run() {
            pruneExpiredAppData()
            autoRefreshTick++
            if (autoRefreshTick % 6 == 0) {
                // Every 3 minutes: auto-sync IMD API, USGS 24h feed & active server alerts
                syncAdminActiveAlertsIfConfigured()
                loadImdFeed()
                loadEarthquakeFeed()
            }
            bannerTickerHandler.postDelayed(this, 30_000L)
        }
    }

    private fun updateDashboardClock() {
        val now = Date()
        val timeFmt = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
        val tzShort = java.util.TimeZone.getDefault().getDisplayName(false, java.util.TimeZone.SHORT)
        binding.tvDashboardClockTime.text = timeFmt.format(now)
        binding.tvDashboardClockDate.text = "${dateFmt.format(now)} • $tzShort"
    }

    private fun pruneExpiredAppData() {
        val nowMs = System.currentTimeMillis()
        val freshQuakes = allQuakeAlerts.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        if (freshQuakes.size != allQuakeAlerts.size) {
            allQuakeAlerts = freshQuakes
            quakeAdapter.submitList(freshQuakes)
        }
        renderLiveActiveBanners()
        refreshHomeFeedList()
        pushMarkersToMap()
    }

    private val alertsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderLiveActiveBanners()
            refreshHomeFeedList()
            pushMarkersToMap()
        }
    }

    private val multiPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updatePermissionUI()
        if (AppConfig.ONESIGNAL_APP_ID != "YOUR_ONESIGNAL_APP_ID_HERE") {
            lifecycleScope.launch {
                try { OneSignal.Notifications.requestPermission(true) } catch (_: Exception) {}
            }
        }
        detectGpsLocation()
        if (!hasFullScreenIntentPermission()) {
            openFullScreenIntentSettings()
        }
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("android.software.leanback")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isTelevisionDevice()) {
            startActivity(Intent(this, TvDashboardActivity::class.java))
            finish()
            return
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        NotificationHelper.createNotificationChannels(this)

        // Rename SACHET navigation tab to IMD without breaking layout/menu XML IDs
        binding.bottomNav.menu.findItem(R.id.nav_sachet)?.title = "IMD"

        setupStateSpinner()
        setupRecyclerViews()
        setupDisasterChips()
        setupWebViews()
        setupListeners()
        applyLanguageUI()
        updateLocationUI()
        updateEmergencyContactsUI()
        updatePermissionUI()
        updateOneSignalStatus()

        // Ensure IMD CAP RSS URL is used (clear any leftover SACHET URL)
        val savedFeed = prefs.sachetRssUrl
        if (savedFeed.isBlank() || savedFeed.contains("sachet.ndma.gov.in", ignoreCase = true)) {
            prefs.sachetRssUrl = AppConfig.IMD_CAP_RSS_URL
        }
        binding.etSachetRssUrl.setText(prefs.sachetRssUrl)
        binding.btnToggleSachetMode.text = "IMD Mausam"

        binding.switchAutoMonitor.isChecked = prefs.autoMonitorEnabled
        prefs.adminSyncUrl = AppConfig.DEFAULT_ADMIN_SYNC_URL
        binding.etAdminSyncUrl.setText(AppConfig.DEFAULT_ADMIN_SYNC_URL)
        binding.etAdminSyncUrl.visibility = View.GONE
        binding.btnSaveAdminSync.visibility = View.GONE

        updateDashboardClock()
        renderLiveActiveBanners()
        promptStartupPermissionsAndGps()

        loadWeatherForecast()
        loadImdFeed()
        loadEarthquakeFeed()
        loadIndiaWeatherHazards()
    }

    private fun promptStartupPermissionsAndGps() {
        val toRequest = mutableListOf<String>()
        if (!hasLocationPermission()) {
            toRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
            toRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (toRequest.isNotEmpty()) {
            multiPermLauncher.launch(toRequest.toTypedArray())
        } else {
            detectGpsLocation()
            if (!hasFullScreenIntentPermission()) {
                openFullScreenIntentSettings()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUI()
        updateOneSignalStatus()
        renderLiveActiveBanners()
        refreshHomeFeedList()
        syncAdminActiveAlertsIfConfigured()
        updateDashboardClock()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.postDelayed(clockRunnable, 1_000L)
        bannerTickerHandler.removeCallbacks(bannerTickerRunnable)
        bannerTickerHandler.postDelayed(bannerTickerRunnable, 30_000L)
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
        clockHandler.removeCallbacks(clockRunnable)
        bannerTickerHandler.removeCallbacks(bannerTickerRunnable)
        try { unregisterReceiver(alertsChangedReceiver) } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        previewPlayer?.release()
        previewPlayer = null
        super.onDestroy()
    }

    private fun extractCleanOrigin(raw: String): String {
        val noPrefix = raw.replaceFirst(Regex("^Origin:\\s*", RegexOption.IGNORE_CASE), "")
            .replaceFirst(Regex("^Area:\\s*", RegexOption.IGNORE_CASE), "")
        val beforeArrow = noPrefix.substringBefore("→").substringBefore("->")
        return beforeArrow.replace(
            Regex("\\s*\\((?:IMD|NCS|PWSB|\\d+(?:\\.\\d+)?\\s*km radius)\\)\\s*$", RegexOption.IGNORE_CASE),
            ""
        ).trim()
    }

    private fun setupStateSpinner() {
        val listWithAllIndia = listOf("Select State / UT", "All India", "GPS Only") + IndiaRegions.STATES_AND_UTS.filter { !it.equals("All India", true) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listWithAllIndia)
        binding.spinnerStateUt.adapter = adapter
        val idx = if (prefs.subscribedState.isBlank()) 0 else listWithAllIndia.indexOfFirst { it.equals(prefs.subscribedState, true) }
        if (idx >= 0) binding.spinnerStateUt.setSelection(idx)

        binding.spinnerStateUt.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosenState = listWithAllIndia[position]
                updateCityAutoComplete(chosenState)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        updateCityAutoComplete(prefs.subscribedState)
        binding.etCityInput.setOnClickListener {
            try { binding.etCityInput.showDropDown() } catch (_: Exception) {}
        }
        binding.etCityInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                try { binding.etCityInput.showDropDown() } catch (_: Exception) {}
            }
        }
    }

    private fun updateCityAutoComplete(stateName: String) {
        val cities = IndiaRegions.STATE_CITIES_MAP[stateName]
            ?: IndiaRegions.STATE_CITIES_MAP.values.flatten().distinct().sorted()
        val cityAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, cities)
        binding.etCityInput.setAdapter(cityAdapter)
        binding.etCityInput.hint = if (IndiaRegions.STATE_CITIES_MAP.containsKey(stateName)) {
            "City / District in $stateName (${cities.size} districts/cities)"
        } else {
            "City / District across India (${cities.size} districts/cities)"
        }
    }

    private fun setupRecyclerViews() {
        val openItem: (AlertItem) -> Unit = { item ->
            if (item.lat != 0.0 && item.lon != 0.0) {
                binding.bottomNav.selectedItemId = R.id.nav_map
                pushMarkersToMap()
                binding.webViewMap.evaluateJavascript("window.focusPoint(${item.lat}, ${item.lon});", null)
            } else if (item.link.startsWith("http")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link))) } catch (_: Exception) {}
            } else {
                Toast.makeText(this, "${item.title}\n${item.description}", Toast.LENGTH_LONG).show()
            }
        }
        homeAdapter = AlertAdapter(openItem)
        imdAdapter = AlertAdapter(openItem)
        quakeAdapter = AlertAdapter(openItem)

        binding.rvHomeAlerts.layoutManager = LinearLayoutManager(this)
        binding.rvHomeAlerts.adapter = homeAdapter

        binding.rvSachetAlerts.layoutManager = LinearLayoutManager(this)
        binding.rvSachetAlerts.adapter = imdAdapter

        binding.rvEarthquakes.layoutManager = LinearLayoutManager(this)
        binding.rvEarthquakes.adapter = quakeAdapter
    }

    private fun setupDisasterChips() {
        binding.chipGroupDisasters.removeAllViews()
        DisasterCatalog.ALL_TYPES.forEachIndexed { idx, typeName ->
            val chip = Chip(this).apply {
                text = typeName
                isCheckable = true
                isChecked = (typeName == selectedDisasterFilter) || (idx == 0 && selectedDisasterFilter == "All")
                setOnClickListener {
                    selectedDisasterFilter = typeName
                    refreshHomeFeedList()
                }
            }
            binding.chipGroupDisasters.addView(chip)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebViews() {
        binding.webViewMap.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    isMapReady = true
                    pushMarkersToMap()
                }
            }
            loadUrl("file:///android_asset/live_map.html")
        }

        binding.webViewSachet.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
        }

        binding.webViewNcs.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webViewClient = WebViewClient()
            loadUrl(AppConfig.NCS_PORTAL_URL)
        }
    }

    private fun setupListeners() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.tabHome.visibility = if (item.itemId == R.id.nav_home) View.VISIBLE else View.GONE
            binding.tabMap.visibility = if (item.itemId == R.id.nav_map) View.VISIBLE else View.GONE
            binding.tabSachet.visibility = if (item.itemId == R.id.nav_sachet) View.VISIBLE else View.GONE
            binding.tabNcs.visibility = if (item.itemId == R.id.nav_ncs) View.VISIBLE else View.GONE
            binding.tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            if (item.itemId == R.id.nav_map) pushMarkersToMap()
            true
        }

        binding.btnChangeLanguage.setOnClickListener {
            val labels = LanguagePack.ALL.map { it.label }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Select Language / भाषा चुनें")
                .setItems(labels) { _, which ->
                    prefs.language = LanguagePack.ALL[which].code
                    applyLanguageUI()
                    updatePermissionUI()
                }
                .show()
        }

        binding.btnGrantAllPerms.setOnClickListener { promptStartupPermissionsAndGps() }
        binding.btnRefreshWeather.setOnClickListener { loadWeatherForecast() }

        binding.btnOpenFullWeather.setOnClickListener {
            val intent = Intent(this, WeatherForecastActivity::class.java).apply {
                putExtra("lat", prefs.lastLat)
                putExtra("lon", prefs.lastLon)
                putExtra("label", prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "All India" } })
            }
            startActivity(intent)
        }

        binding.btnSaveCity.setOnClickListener {
            val city = binding.etCityInput.text.toString().trim()
            val rawState = binding.spinnerStateUt.selectedItem?.toString() ?: ""
            val state = if (rawState == "Select State / UT") "" else rawState
            if (city.isBlank() && state.isBlank()) {
                Toast.makeText(this, "Please select a State/UT or enter a City first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.subscribedCity = city
            prefs.subscribedState = state
            syncLocationTagsToOneSignal(city, state)
            updateLocationUI()
            applyImdFilter()
            geocodeCityForWeather(city, state)
            Toast.makeText(this, "IMD & PWSB Zone: ${city.ifBlank { state }}", Toast.LENGTH_SHORT).show()
        }

        binding.btnDetectGps.setOnClickListener { detectGpsLocation() }

        // PWSB Own Earthquake Alert Demo (Full-screen Flash + Siren)
        binding.btnEarthquakeDemo.setOnClickListener {
            val loc = prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "India Zone" } }
            val eqDemo = DisasterCatalog.earthquakeCopy(6.2)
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
                radiusKm = 80.0,
                alertId = "pwsb_demo_eq_${System.currentTimeMillis()}",
                expiresAtMs = System.currentTimeMillis() + 5L * 60L * 1000L
            )
            renderLiveActiveBanners()
            refreshHomeFeedList()
            pushMarkersToMap()
        }

        binding.btnAddContact.setOnClickListener { showAddContactDialog() }

        binding.btnSaveAdminSync.setOnClickListener {
            prefs.adminSyncUrl = AppConfig.DEFAULT_ADMIN_SYNC_URL
            syncAdminActiveAlertsIfConfigured()
        }

        binding.btnRefreshHomeFeed.setOnClickListener {
            syncAdminActiveAlertsIfConfigured()
            renderLiveActiveBanners()
            loadImdFeed()
            loadEarthquakeFeed()
            loadWeatherForecast()
        }

        binding.btnSyncMap.setOnClickListener {
            loadImdFeed()
            loadEarthquakeFeed()
            loadIndiaWeatherHazards()
            pushMarkersToMap()
            Toast.makeText(this, "Map synced (IMD Weather, NCS Quakes & PWSB Alerts)", Toast.LENGTH_SHORT).show()
        }

        binding.btnLoadSachetRss.setOnClickListener {
            val url = binding.etSachetRssUrl.text.toString().trim().ifBlank { AppConfig.IMD_CAP_RSS_URL }
            prefs.sachetRssUrl = url
            loadImdFeed()
        }
        binding.swipeSachet.setOnRefreshListener { loadImdFeed() }
        binding.cbFilterByCity.setOnCheckedChangeListener { _, _ -> applyImdFilter() }
        binding.btnToggleSachetMode.setOnClickListener {
            isImdWebMode = !isImdWebMode
            if (isImdWebMode) {
                binding.swipeSachet.visibility = View.GONE
                binding.webViewSachet.visibility = View.VISIBLE
                if (binding.webViewSachet.url == null) binding.webViewSachet.loadUrl(AppConfig.IMD_MAUSAM_URL)
                binding.btnToggleSachetMode.text = "IMD Feed"
            } else {
                binding.webViewSachet.visibility = View.GONE
                binding.swipeSachet.visibility = View.VISIBLE
                binding.btnToggleSachetMode.text = "IMD Mausam"
            }
        }

        binding.btnToggleNcsMode.setOnClickListener {
            isNcsFeedMode = !isNcsFeedMode
            if (isNcsFeedMode) {
                binding.webViewNcs.visibility = View.GONE
                binding.rvEarthquakes.visibility = View.VISIBLE
                binding.btnToggleNcsMode.text = "NCS Map"
                loadEarthquakeFeed()
            } else {
                binding.rvEarthquakes.visibility = View.GONE
                binding.webViewNcs.visibility = View.VISIBLE
                binding.webViewNcs.loadUrl(AppConfig.NCS_PORTAL_URL)
                binding.btnToggleNcsMode.text = "USGS Feed"
            }
        }

        binding.btnPermLocation.setOnClickListener {
            multiPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        binding.btnPermNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                multiPermLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            } else {
                Toast.makeText(this, "Notifications enabled on this Android version", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnPermFullScreen.setOnClickListener { openFullScreenIntentSettings() }

        binding.switchAutoMonitor.setOnCheckedChangeListener { _, isChecked -> prefs.autoMonitorEnabled = isChecked }

        binding.btnPlayEqSiren.setOnClickListener { playSoundPreview(R.raw.siren_earthquake) }
        binding.btnPlayWeatherTone.setOnClickListener { playSoundPreview(R.raw.alert_weather) }
        binding.btnPlayGeneralTone.setOnClickListener { playSoundPreview(R.raw.alert_general) }

        binding.btnCopyOneSignalId.setOnClickListener {
            val id = getOneSignalSubscriptionId()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("PWSB OneSignal ID", id))
            Toast.makeText(this, "Copied: $id", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyLanguageUI() {
        val s = LanguagePack.byCode(prefs.language)
        binding.btnChangeLanguage.text = "${s.shortCode} ▾"
        binding.tvHeaderSubtitle.text = "PWSB • IMD Weather & NCS Earthquake Alerts"
        binding.tvPermHeader.text = s.permHeader
        binding.btnGrantAllPerms.text = s.grantAll
        binding.tvWeatherHeading.text = "IMD Weather Forecast & Alerts"
        binding.tvLocLabel.text = s.locLabel
        binding.btnSaveCity.text = s.subscribeBtn
        binding.btnDetectGps.text = s.detectGps
        binding.tvDemoHeading.text = s.eqDemoHeading
        binding.btnEarthquakeDemo.text = s.eqDemoBtn
        binding.tvEmergencyTitle.text = s.emergencyTitle
        binding.tvDisasterSectionTitle.text = s.disastersTitle
        binding.tvRecentAlertsTitle.text = s.recentAlertsTitle
        binding.btnRefreshHomeFeed.text = s.refresh
        binding.tvSachetTitle.text = "IMD Weather Warnings & Advisories"
        binding.cbFilterByCity.text = s.filterCity
    }

    private fun showAddContactDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etName = EditText(this).apply { hint = "Contact Name (e.g. Family / Police)" }
        val etPhone = EditText(this).apply { hint = "Phone Number (e.g. +91 98XXXXXXXX)" }
        layout.addView(etName)
        layout.addView(etPhone)

        AlertDialog.Builder(this)
            .setTitle("Add Emergency Contact")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val name = etName.text.toString().trim()
                val phone = etPhone.text.toString().trim()
                if (name.isNotBlank() && phone.isNotBlank()) {
                    prefs.addEmergencyContact(name, phone)
                    updateEmergencyContactsUI()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateEmergencyContactsUI() {
        val list = prefs.getEmergencyContacts()
        val base = "112 (Emergency) • 1078 (NDMA) • IMD Mausam"
        binding.tvEmergencyContactsList.text = if (list.isEmpty()) {
            "$base • Tap + Add to save personal contact"
        } else {
            base + "\n" + list.joinToString(" • ") { "${it.first}: ${it.second}" }
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true

    private fun hasFullScreenIntentPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).canUseFullScreenIntent()
        } else true

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                return
            } catch (_: Exception) {}
        }
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun updatePermissionUI() {
        val locOk = hasLocationPermission()
        val notifOk = hasNotificationPermission()
        val fsOk = hasFullScreenIntentPermission()
        binding.tvPermSummary.text =
            "GPS: ${if (locOk) "OK" else "Required"}  •  Push: ${if (notifOk) "OK" else "Required"}  •  Full-Screen: ${if (fsOk) "OK" else "Required"}"
        binding.btnPermLocation.text = "1. Location GPS Permission — ${if (locOk) "Granted" else "Tap to Allow"}"
        binding.btnPermNotifications.text = "2. Push Notifications Permission — ${if (notifOk) "Granted" else "Tap to Allow"}"
        binding.btnPermFullScreen.text = "3. Full-Screen Alert Permission — ${if (fsOk) "Granted" else "Tap to Enable"}"
    }

    @SuppressLint("MissingPermission")
    private fun detectGpsLocation() {
        if (!hasLocationPermission()) {
            multiPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val lastKnown = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }
            .maxByOrNull { it.time }

        if (lastKnown != null) {
            resolveAddressFromLocation(lastKnown)
        } else {
            Toast.makeText(this, "Fetching GPS signal...", Toast.LENGTH_SHORT).show()
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    lm.removeUpdates(this)
                    resolveAddressFromLocation(location)
                }
            }
            try {
                when {
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ->
                        lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0L, 0f, listener)
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, listener)
                    else -> {
                        if (prefs.subscribedCity.isBlank() && prefs.subscribedState.isBlank()) {
                            showFirstTimeLocationDialog()
                        } else {
                            Toast.makeText(this, "Turn ON GPS / Location in phone settings", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun showFirstTimeLocationDialog() {
        val states = listOf("Select State / UT") + IndiaRegions.STATES_AND_UTS.filter { !it.equals("All India", true) }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val spinner = android.widget.Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, states)
        }
        val etCity = android.widget.AutoCompleteTextView(this).apply {
            hint = "Enter or Select City / District"
            threshold = 1
        }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val st = states[pos]
                val cities = IndiaRegions.STATE_CITIES_MAP[st] ?: emptyList()
                etCity.setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, cities))
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        layout.addView(spinner)
        layout.addView(etCity)

        AlertDialog.Builder(this)
            .setTitle("Set Your Location for Alerts")
            .setMessage("GPS is off. Select your State & City to receive accurate Earthquake & IMD alerts, or skip to leave empty.")
            .setView(layout)
            .setPositiveButton("Subscribe") { _, _ ->
                val chosenState = spinner.selectedItem?.toString() ?: ""
                val chosenCity = etCity.text.toString().trim()
                if (chosenState != "Select State / UT" && chosenState.isNotBlank()) {
                    prefs.subscribedState = chosenState
                    prefs.subscribedCity = chosenCity
                    val listWithAllIndia = listOf("Select State / UT", "All India", "GPS Only") + IndiaRegions.STATES_AND_UTS.filter { !it.equals("All India", true) }
                    val idx = listWithAllIndia.indexOfFirst { it.equals(chosenState, true) }
                    if (idx >= 0) binding.spinnerStateUt.setSelection(idx)
                    syncLocationTagsToOneSignal(chosenCity, chosenState)
                    updateLocationUI()
                    geocodeCityForWeather(chosenCity, chosenState)
                    loadEarthquakeFeed()
                    loadImdFeed()
                }
            }
            .setNegativeButton("Skip (Leave Empty)", null)
            .show()
    }

    private fun resolveAddressFromLocation(loc: Location) {
        prefs.lastLat = loc.latitude
        prefs.lastLon = loc.longitude
        prefs.hasUserCoords = true
        lifecycleScope.launch(Dispatchers.IO) {
            var detectedCity = ""
            var detectedState = ""
            try {
                val geocoder = Geocoder(this@MainActivity, Locale.getDefault())
                @Suppress("DEPRECATION")
                val list = geocoder.getFromLocation(loc.latitude, loc.longitude, 1)
                if (!list.isNullOrEmpty()) {
                    detectedCity = list[0].locality ?: list[0].subAdminArea ?: ""
                    detectedState = list[0].adminArea ?: ""
                }
            } catch (_: Exception) {}
            withContext(Dispatchers.Main) {
                if (detectedCity.isNotBlank() && prefs.subscribedCity.isBlank()) prefs.subscribedCity = detectedCity
                if (detectedState.isNotBlank() && (prefs.subscribedState.isBlank() || prefs.subscribedState.equals("GPS Only", true))) {
                    prefs.subscribedState = detectedState
                    val listWithAllIndia = listOf("Select State / UT", "All India", "GPS Only") + IndiaRegions.STATES_AND_UTS.filter { !it.equals("All India", true) }
                    val idx = listWithAllIndia.indexOfFirst { it.equals(detectedState, true) }
                    if (idx >= 0) binding.spinnerStateUt.setSelection(idx)
                }
                syncLocationTagsToOneSignal(prefs.subscribedCity, prefs.subscribedState)
                updateLocationUI()
                loadWeatherForecast()
                applyImdFilter()
                renderLiveActiveBanners()
                refreshHomeFeedList()
                pushMarkersToMap()
            }
        }
    }

    private fun geocodeCityForWeather(city: String, state: String) {
        val query = listOf(city, state, "India")
            .filter { it.isNotBlank() && !it.equals("All India", true) && !it.equals("GPS Only", true) }
            .joinToString(", ")
        if (query.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(this@MainActivity, Locale.getDefault())
                @Suppress("DEPRECATION")
                val list = geocoder.getFromLocationName(query, 1)
                if (!list.isNullOrEmpty()) {
                    prefs.lastLat = list[0].latitude
                    prefs.lastLon = list[0].longitude
                    prefs.hasUserCoords = true
                    withContext(Dispatchers.Main) {
                        loadWeatherForecast()
                        renderLiveActiveBanners()
                        pushMarkersToMap()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun resolveHomeWeatherIconRes(condition: String, tempC: Double, advisory: String): Int {
        val c = "$condition $advisory".lowercase()
        return when {
            c.contains("thunder") || c.contains("rain") || c.contains("drizzle") || c.contains("shower") -> R.drawable.ic_wx_rain
            c.contains("cold") || c.contains("fog") || c.contains("mist") || c.contains("snow") || tempC <= 11.0 -> R.drawable.ic_wx_fog_cold
            c.contains("cloud") || c.contains("overcast") -> R.drawable.ic_wx_partly_cloudy
            else -> R.drawable.ic_wx_sun
        }
    }

    private fun loadWeatherForecast() {
        binding.tvWeatherCurrent.text = "Loading IMD weather forecast..."
        lifecycleScope.launch {
            FeedRepository.fetchWeatherForecast(prefs.lastLat, prefs.lastLon)
                .onSuccess { w ->
                    val locName = prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "India" } }
                    binding.ivWeatherIconHome.setImageResource(resolveHomeWeatherIconRes(w.condition, w.tempC, w.advisoryText))
                    binding.tvWeatherCurrent.text = "IMD: ${w.tempC.toInt()}°C • ${w.condition} ($locName)"
                    binding.tvWeatherDetails.text =
                        "Feels ${w.feelsLikeC.toInt()}°C • Wind ${w.windKmh.toInt()} km/h • Humidity ${w.humidityPct}% • Rain ${w.rainChanceNowPct}%\n${w.forecastSummary}"
                    binding.tvWeatherAdvisoryHome.text = "IMD Advisory: ${w.advisoryText}"
                    if (w.isAdvisoryAlert) {
                        binding.tvWeatherAdvisoryHome.setBackgroundResource(R.drawable.bg_pill_red)
                        binding.tvWeatherAdvisoryHome.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.pwsb_red))
                        val advLow = w.advisoryText.lowercase()
                        val wxHazardType = when {
                            advLow.contains("fog") || advLow.contains("cold") -> "Cold Wave / Fog"
                            advLow.contains("heat") -> "Heat Wave"
                            advLow.contains("thunder") -> "Thunderstorm"
                            advLow.contains("wind") -> "Strong Wind"
                            else -> "Heavy Rain"
                        }
                        if (prefs.autoMonitorEnabled && (prefs.hasUserCoords || prefs.subscribedCity.isNotBlank() || prefs.subscribedState.isNotBlank())) {
                            NotificationHelper.dispatchAlert(
                                context = this@MainActivity,
                                title = "IMD Weather Warning ($locName)",
                                message = w.advisoryText,
                                disasterType = wxHazardType,
                                severity = "Severe",
                                location = "Area: $locName",
                                magnitude = "",
                                soundType = "alert_weather",
                                fullScreen = false,
                                launchActivityDirectly = false,
                                lat = prefs.lastLat,
                                lon = prefs.lastLon,
                                radiusKm = 120.0,
                                alertId = "imd_wx_${locName}_${w.advisoryText.hashCode()}",
                                expiresAtMs = System.currentTimeMillis() + 3L * 3600L * 1000L
                            )
                            renderLiveActiveBanners()
                        }
                    } else {
                        prefs.removeActiveBannersMatching { it.id.startsWith("imd_wx_") }
                        prefs.removeLocalAlertsMatching { it.id.startsWith("imd_wx_") }
                        renderLiveActiveBanners()
                        binding.tvWeatherAdvisoryHome.setBackgroundResource(R.drawable.bg_pill_slate)
                        binding.tvWeatherAdvisoryHome.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.pwsb_text_primary))
                    }
                }
                .onFailure {
                    binding.tvWeatherCurrent.text = "IMD forecast unavailable offline"
                    binding.tvWeatherDetails.text = "Connect to internet and tap Update."
                    binding.tvWeatherAdvisoryHome.text = "IMD Advisory: Offline"
                }
        }
    }

    private fun updateLocationUI() {
        val city = prefs.subscribedCity.trim()
        val state = prefs.subscribedState.trim()
        binding.etCityInput.setText(city)
        val coords = if (prefs.hasUserCoords) {
            String.format(Locale.US, " (%.3f, %.3f)", prefs.lastLat, prefs.lastLon)
        } else ""
        val zone = listOf(city, state).filter { it.isNotBlank() }.joinToString(", ")
            .ifBlank { if (prefs.hasUserCoords) "GPS Location" else "Not Set (Detect GPS or Subscribe)" }
        binding.tvCurrentGps.text = "IMD & PWSB Zone: $zone$coords"
    }

    private fun syncLocationTagsToOneSignal(city: String, state: String) {
        if (AppConfig.ONESIGNAL_APP_ID == "YOUR_ONESIGNAL_APP_ID_HERE") return
        try {
            OneSignal.User.addTag("city", city.lowercase().ifBlank { "all_india" })
            OneSignal.User.addTag("state", state.lowercase().ifBlank { "all_india" })
            OneSignal.User.addTag("app", "pwsb")
        } catch (_: Exception) {}
    }

    private fun getOneSignalSubscriptionId(): String {
        if (AppConfig.ONESIGNAL_APP_ID == "YOUR_ONESIGNAL_APP_ID_HERE") {
            return "Not configured (Set App ID in AppConfig.kt)"
        }
        return try { OneSignal.User.pushSubscription.id.ifBlank { "Pending registration..." } } catch (_: Exception) { "Not initialized" }
    }

    private fun updateOneSignalStatus() {
        binding.tvOneSignalInfo.text = "App ID: ${AppConfig.ONESIGNAL_APP_ID}\nSubscription ID: ${getOneSignalSubscriptionId()}"
    }

    private fun loadImdFeed() {
        val rssUrl = prefs.sachetRssUrl.ifBlank { AppConfig.IMD_CAP_RSS_URL }
        binding.swipeSachet.isRefreshing = true
        binding.tvHomeFeedStatus.text = "Syncing IMD weather alerts..."
        lifecycleScope.launch {
            val rssResult = FeedRepository.fetchSachetRss(rssUrl)
            val serverImdResult = FeedRepository.fetchServerImdAlerts(AppConfig.DEFAULT_ADMIN_SYNC_URL)
            binding.swipeSachet.isRefreshing = false

            val imdSyncedOk = rssResult.isSuccess || serverImdResult.isSuccess
            val rssList = rssResult.getOrDefault(emptyList()).map {
                it.copy(source = "IMD Weather Feed")
            }
            val serverImd = serverImdResult.getOrDefault(emptyList())
            val merged = (serverImd + rssList).distinctBy { "${it.title}_${it.location}" }

            if (imdSyncedOk) {
                allImdAlerts = merged
                // Follow IMD API strictly: remove any old IMD alert/banner that IMD has cleared from its live feed
                val activeIds = merged.map { it.id }.toSet()
                val activeTitles = merged.map {
                    it.title.replaceFirst(Regex("^IMD Weather Alert:\\s*", RegexOption.IGNORE_CASE), "").trim().lowercase()
                }.toSet()
                prefs.reconcileImdAlerts(activeIds, activeTitles)
            }

            binding.tvHomeFeedStatus.text = if (allImdAlerts.isEmpty()) {
                "No active IMD weather warnings right now."
            } else {
                "Synced ${allImdAlerts.size} live IMD alerts (auto-clears when IMD clears)."
            }
            notifyNewImdAlertsIfAny(allImdAlerts)
            applyImdFilter()
            refreshHomeFeedList()
            pushMarkersToMap()
        }
    }

    private suspend fun fetchServerImdAlerts(): List<AlertItem> = withContext(Dispatchers.IO) {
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
                        id = o.optString("id", "imd_$i"),
                        title = o.optString("title", "IMD Weather Alert"),
                        description = o.optString("description", ""),
                        disasterType = o.optString("disaster_type", "Weather Advisory"),
                        severity = o.optString("severity", "Moderate"),
                        location = o.optString("area", o.optString("place_label", "India")),
                        timestamp = o.optString("pubDate", "Live"),
                        source = "IMD India Meteorological Department",
                        link = o.optString("link", AppConfig.IMD_MAUSAM_URL),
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

    private fun matchesImdZone(item: AlertItem): Boolean {
        val uState = prefs.subscribedState.trim().lowercase()
        val uCity = prefs.subscribedCity.trim().lowercase()
        if (uState == "all india") return true
        if (uState.isBlank() && uCity.isBlank() && !prefs.hasUserCoords) return false
        val hay = "${item.title} ${item.description} ${item.location} ${item.targetState} ${item.targetCity}".lowercase()
        if (uCity.isNotBlank() && hay.contains(uCity)) return true
        if (uState.isNotBlank() && uState != "gps only" && hay.contains(uState)) return true
        if (prefs.hasUserCoords && item.lat != 0.0 && item.lon != 0.0) {
            val rad = if (item.radiusKm > 0.0) item.radiusKm else 150.0
            if (FeedRepository.haversineKm(prefs.lastLat, prefs.lastLon, item.lat, item.lon) <= rad) return true
        }
        return false
    }

    private fun notifyNewImdAlertsIfAny(list: List<AlertItem>) {
        if (list.isEmpty()) {
            renderLiveActiveBanners()
            return
        }
        val zoneMatched = list.filter { matchesImdZone(it) }
        val nowMs = System.currentTimeMillis()
        // Always pin active IMD warnings for user's current/subscribed city or state on Home Dashboard
        zoneMatched.take(5).forEach { item ->
            prefs.upsertActiveBanner(
                item.copy(
                    location = "Area: ${extractCleanOrigin(item.location).ifBlank { "India" }}",
                    expiresAtMs = nowMs + 4L * 3600L * 1000L
                )
            )
        }
        renderLiveActiveBanners()

        if (!prefs.autoMonitorEnabled) return
        val sp = getSharedPreferences(PREFS_NOTIFIED_IMD, Context.MODE_PRIVATE)
        val seenSet = sp.getStringSet("ids", emptySet())?.toMutableSet() ?: mutableSetOf()
        val isFirstSeed = seenSet.isEmpty()

        val candidate = zoneMatched.firstOrNull { !seenSet.contains(it.id) }
        list.forEach { seenSet.add(it.id) }
        sp.edit().putStringSet("ids", seenSet.toList().takeLast(150).toSet()).apply()

        if (candidate != null && !isFirstSeed) {
            // Yellow / Orange -> Normal Push Notification + Home Active Banner
            // Red Warning / Extreme -> Push Notification + Full-Screen Flash + Home Active Banner
            val isRedWarning = candidate.shouldFlashFullScreen()
            NotificationHelper.dispatchAlert(
                context = this,
                title = candidate.title,
                message = candidate.description.ifBlank { "IMD alert for ${candidate.location}" },
                disasterType = candidate.disasterType.ifBlank { "Heavy Rain" },
                severity = candidate.severity.ifBlank { "Severe" },
                location = "Area: ${extractCleanOrigin(candidate.location).ifBlank { "India" }}",
                magnitude = "",
                soundType = "alert_weather",
                fullScreen = isRedWarning,
                launchActivityDirectly = isRedWarning,
                lat = candidate.lat,
                lon = candidate.lon,
                radiusKm = candidate.radiusKm,
                alertId = candidate.id,
                expiresAtMs = nowMs + 4L * 3600L * 1000L
            )
            renderLiveActiveBanners()
        }
    }

    private fun applyImdFilter() {
        val filterOn = binding.cbFilterByCity.isChecked
        val city = prefs.subscribedCity.lowercase()
        val state = prefs.subscribedState.lowercase()
        val filtered = if (filterOn && (city.isNotBlank() || (state.isNotBlank() && state != "all india" && state != "gps only"))) {
            allImdAlerts.filter {
                val hay = "${it.title} ${it.description} ${it.location}".lowercase()
                (city.isNotBlank() && hay.contains(city)) || (state.isNotBlank() && state != "all india" && state != "gps only" && hay.contains(state))
            }
        } else allImdAlerts
        imdAdapter.submitList(filtered)
        binding.tvSachetCount.text = "${filtered.size} alerts"
    }

    private fun refreshHomeFeedList() {
        val nowMs = System.currentTimeMillis()
        val freshQuakes = allQuakeAlerts.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        if (freshQuakes.size != allQuakeAlerts.size) {
            allQuakeAlerts = freshQuakes
            quakeAdapter.submitList(freshQuakes)
        }
        val activeWx = allWeatherHazards.filter { !it.severity.equals("Normal", ignoreCase = true) }
        val combined = (prefs.getActiveBanners() + prefs.getLocalAlerts() + allImdAlerts + activeWx + freshQuakes)
            .distinctBy { it.id }
            .distinctBy { "${it.title.trim().lowercase()}_${it.location.trim().lowercase()}" }
        val filtered = if (selectedDisasterFilter == "All") combined else {
            combined.filter { it.disasterType.equals(selectedDisasterFilter, ignoreCase = true) }
        }
        homeAdapter.submitList(filtered.take(35))
    }

    private fun loadEarthquakeFeed() {
        lifecycleScope.launch {
            FeedRepository.fetchIndiaEarthquakes().onSuccess { list ->
                val nowMs = System.currentTimeMillis()
                val tagged = list
                    .filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
                    .map { q ->
                        if (q.source.isBlank()) q.copy(source = "USGS Earthquake API") else q
                    }
                allQuakeAlerts = tagged
                quakeAdapter.submitList(tagged)
                notifyNewEarthquakesIfAny(tagged)
                pushMarkersToMap()
                refreshHomeFeedList()
            }
        }
    }

    private fun matchesQuakeZone(q: AlertItem): Boolean {
        val uState = prefs.subscribedState.trim().lowercase()
        val uCity = prefs.subscribedCity.trim().lowercase()

        val hasSpecificState = uState.isNotBlank() && uState != "all india" && uState != "gps only"
        val hasSpecificCity = uCity.isNotBlank()
        if (!prefs.hasUserCoords && !hasSpecificState && !hasSpecificCity) return false

        val hay = "${q.title} ${q.location}".lowercase()
        if (hasSpecificCity && hay.contains(uCity)) return true
        if (hasSpecificState && hay.contains(uState)) return true

        if (q.lat != 0.0 && q.lon != 0.0) {
            val refCoords = if (prefs.hasUserCoords) {
                prefs.lastLat to prefs.lastLon
            } else {
                IndiaRegions.guessCoordinates(uCity.ifBlank { uState })
            }
            val feltRadius = if (q.radiusKm > 0.0) q.radiusKm else 180.0
            if (refCoords != null && FeedRepository.haversineKm(refCoords.first, refCoords.second, q.lat, q.lon) <= feltRadius) {
                return true
            }
        }
        return false
    }

    private fun notifyNewEarthquakesIfAny(list: List<AlertItem>) {
        val nowMs = System.currentTimeMillis()
        val freshList = list.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        val freshIds = freshList.map { it.id }.toSet()

        // Remove any old (>24h) USGS earthquake banners/local alerts immediately
        prefs.removeActiveBannersMatching { a ->
            (a.id.startsWith("eq_") || a.id.startsWith("usgs_eq_")) &&
                ((nowMs - a.issuedAtMs) > FeedRepository.ONE_DAY_MS || (a.id.startsWith("eq_") && !freshIds.contains(a.id)))
        }
        prefs.removeLocalAlertsMatching { a ->
            (a.id.startsWith("eq_") || a.id.startsWith("usgs_eq_")) &&
                ((nowMs - a.issuedAtMs) > FeedRepository.ONE_DAY_MS)
        }

        val zoneQuakes = freshList.filter { matchesQuakeZone(it) }
        renderLiveActiveBanners()

        if (!prefs.autoMonitorEnabled || zoneQuakes.isEmpty()) return
        val sp = getSharedPreferences(PREFS_NOTIFIED_QUAKES, Context.MODE_PRIVATE)
        val seenSet = sp.getStringSet("ids", emptySet())?.toMutableSet() ?: mutableSetOf()

        // Trigger real-time flash + siren + 1-day live banner when a fresh earthquake (within 30m) impacts user's city/zone
        val candidate = zoneQuakes.firstOrNull { !seenSet.contains(it.id) && (nowMs - it.issuedAtMs) <= 30L * 60L * 1000L }
        freshList.forEach { seenSet.add(it.id) }
        sp.edit().putStringSet("ids", seenSet.toList().takeLast(120).toSet()).apply()

        if (candidate != null) {
            val magVal = DisasterCatalog.extractMagnitude(candidate.magnitude, candidate.title, candidate.description)
            val eqCopy = if (magVal != null) DisasterCatalog.earthquakeCopy(magVal) else null
            NotificationHelper.dispatchAlert(
                context = this,
                title = eqCopy?.title ?: "Earthquake Warning",
                message = eqCopy?.fullMessage ?: candidate.description.ifBlank { "USGS Earthquake alert reported near ${candidate.location}." },
                disasterType = "Earthquake",
                severity = eqCopy?.severity ?: candidate.severity.ifBlank { "Severe" },
                location = "Origin: ${extractCleanOrigin(candidate.location).ifBlank { "India" }}",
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
            renderLiveActiveBanners()
        }
    }

    private fun loadIndiaWeatherHazards() {
        lifecycleScope.launch {
            FeedRepository.fetchIndiaWeatherHazards().onSuccess { list ->
                allWeatherHazards = list
                pushMarkersToMap()
                refreshHomeFeedList()
            }
        }
    }

    private fun formatRemainingTime(expiresAtMs: Long): String {
        val diff = expiresAtMs - System.currentTimeMillis()
        if (diff <= 0L) return "Expired"
        val totalMin = diff / 60_000L
        val days = totalMin / (60 * 24)
        val hours = (totalMin % (60 * 24)) / 60
        val mins = totalMin % 60
        return buildString {
            if (days > 0) append("${days}d ")
            if (hours > 0 || days > 0) append("${hours}h ")
            append("${maxOf(1L, mins)}m left")
        }
    }

    private fun renderLiveActiveBanners() {
        val active = prefs.getActiveBanners()
        if (active.isEmpty()) {
            binding.cardSafeStatusBanner.visibility = View.VISIBLE
            binding.containerLiveBanners.visibility = View.GONE
            binding.containerLiveBanners.removeAllViews()
            return
        }

        binding.cardSafeStatusBanner.visibility = View.GONE
        binding.containerLiveBanners.visibility = View.VISIBLE
        binding.containerLiveBanners.removeAllViews()

        val dp = resources.displayMetrics.density
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

        active.forEach { item ->
            val bgRes = when (item.severity.lowercase()) {
                "extreme" -> R.drawable.bg_banner_red
                "severe" -> R.drawable.bg_banner_orange
                "moderate" -> R.drawable.bg_banner_amber
                else -> R.drawable.bg_banner_blue
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(bgRes)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * dp).toInt()
                }
            }

            val badgeSource = if (item.disasterType.equals("Earthquake", true)) "PWSB / NCS" else "PWSB / IMD"
            val topBadge = TextView(this).apply {
                text = "● LIVE $badgeSource ALERT  •  ${item.severity.uppercase()} ${item.disasterType.uppercase()}"
                textSize = 10f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFFFEE2E2.toInt())
            }
            val titleTv = TextView(this).apply {
                text = item.title
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, (4 * dp).toInt(), 0, (2 * dp).toInt())
            }
            val msgTv = TextView(this).apply {
                text = item.description
                textSize = 12f
                setTextColor(0xFFFFFFFF.toInt())
                maxLines = 3
            }

            val cleanOrigin = extractCleanOrigin(item.location).ifBlank { "India" }
            val untilStr = fmt.format(Date(item.expiresAtMs))
            val remainingStr = formatRemainingTime(item.expiresAtMs)
            val metaTv = TextView(this).apply {
                text = "Area: $cleanOrigin  •  Active until: $untilStr ($remainingStr)"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFFFEF3C7.toInt())
                setPadding(0, (6 * dp).toInt(), 0, 0)
            }

            card.addView(topBadge)
            card.addView(titleTv)
            card.addView(msgTv)
            card.addView(metaTv)

            card.setOnClickListener {
                if (item.lat != 0.0 && item.lon != 0.0) {
                    binding.bottomNav.selectedItemId = R.id.nav_map
                    pushMarkersToMap()
                    binding.webViewMap.evaluateJavascript("window.focusPoint(${item.lat}, ${item.lon});", null)
                }
            }
            binding.containerLiveBanners.addView(card)
        }
    }

    private fun syncAdminActiveAlertsIfConfigured() {
        val url = prefs.adminSyncUrl
        if (url.isBlank()) return
        lifecycleScope.launch {
            FeedRepository.fetchAdminActiveAlerts(url).onSuccess { serverActive ->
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
                }.map { item ->
                    val cleanArea = extractCleanOrigin(item.location).ifBlank { "India" }
                    val originSuffix = if (item.originLocation.isNotBlank()) " • Origin: ${item.originLocation}" else ""
                    item.copy(location = "Area: $cleanArea$originSuffix")
                }
                // Keep live direct IMD RSS banners while strictly syncing server-managed active alerts (including imd_auto_ & usgs_eq_)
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
                    val isQuake = brandNew.disasterType.equals("Earthquake", true) ||
                        brandNew.disasterType.equals("Tsunami", true)
                    NotificationHelper.dispatchAlert(
                        context = this@MainActivity,
                        title = brandNew.title,
                        message = brandNew.description.ifBlank { "Emergency alert active for your area." },
                        disasterType = brandNew.disasterType,
                        severity = brandNew.severity,
                        location = brandNew.location,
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

                renderLiveActiveBanners()
                pushMarkersToMap()
            }
        }
    }

    private fun pushMarkersToMap() {
        val city = prefs.subscribedCity.trim()
        val state = prefs.subscribedState.trim()
        val subDisplay = when {
            city.isNotBlank() && state.isNotBlank() && !state.equals("All India", true) && !state.equals("GPS Only", true) -> "$city, $state"
            city.isNotBlank() -> city
            state.isNotBlank() -> state
            else -> "Not Set"
        }
        binding.tvMapSub.text = "📍 Subscribed City: $subDisplay"

        if (!isMapReady) return
        val safeSubDisplay = subDisplay.replace("'", "")
        val subCoords = IndiaRegions.guessCoordinates(city.ifBlank { state })
        if (subCoords != null) {
            binding.webViewMap.evaluateJavascript("window.setSubscribedLocation(${subCoords.first}, ${subCoords.second}, '$safeSubDisplay');", null)
        } else {
            binding.webViewMap.evaluateJavascript("window.setSubscribedLocation(0, 0, '$safeSubDisplay');", null)
        }

        if (prefs.hasUserCoords) {
            binding.webViewMap.evaluateJavascript("window.setUserLocation(${prefs.lastLat}, ${prefs.lastLon}, 'Your Location (GPS)');", null)
        } else {
            binding.webViewMap.evaluateJavascript("window.setUserLocation(0, 0, '');", null)
        }
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        val arr = JSONArray()
        val nowMs = System.currentTimeMillis()
        val freshQuakes = allQuakeAlerts.filter { (nowMs - it.issuedAtMs) <= FeedRepository.ONE_DAY_MS }
        val combined = (prefs.getActiveBanners() + allImdAlerts + freshQuakes + allWeatherHazards)
            .filter { it.lat != 0.0 && it.lon != 0.0 }
            .filter { a ->
                if (prefs.isEarthquakeAlert(a)) {
                    (nowMs - a.issuedAtMs) <= FeedRepository.ONE_DAY_MS &&
                        (a.expiresAtMs <= 0L || a.expiresAtMs > nowMs)
                } else true
            }
            .distinctBy { it.id }
            .take(80)

        combined.forEach { a ->
            val isNormalWx = a.source == "India Live Weather" && a.severity.equals("Normal", ignoreCase = true)
            val isWarning = !isNormalWx
            val o = JSONObject()
            o.put("lat", a.lat)
            o.put("lon", a.lon)
            o.put("title", a.title)
            o.put("type", a.disasterType)
            o.put("severity", a.severity)
            o.put("isWarning", isWarning)
            o.put("location", a.location)
            o.put("desc", a.description)
            o.put("source", a.source)
            o.put("time", a.timestamp)
            o.put("issuedAtMs", a.issuedAtMs)
            o.put("expiresAtMs", a.expiresAtMs)
            o.put("radiusKm", if (isWarning) a.radiusKm else 0.0)
            if (a.expiresAtMs > nowMs) {
                o.put("activeUntil", "${fmt.format(Date(a.expiresAtMs))} (${formatRemainingTime(a.expiresAtMs)})")
            }
            arr.put(o)
        }
        val safeJson = JSONObject.quote(arr.toString())
        binding.webViewMap.evaluateJavascript("window.renderAlerts($safeJson);", null)
    }

    private fun playSoundPreview(resId: Int) {
        try {
            previewPlayer?.stop()
            previewPlayer?.release()
            previewPlayer = MediaPlayer.create(this, resId)?.apply { start() }
        } catch (_: Exception) {}
    }
}
