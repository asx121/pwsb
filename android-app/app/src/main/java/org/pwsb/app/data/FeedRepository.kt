package org.pwsb.app.data

import android.util.Xml
import org.pwsb.app.config.AppConfig
import org.pwsb.app.model.AlertItem
import org.pwsb.app.model.DailyWeather
import org.pwsb.app.model.DisasterCatalog
import org.pwsb.app.model.HourlyWeather
import org.pwsb.app.model.IndiaRegions
import org.pwsb.app.model.WeatherReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object FeedRepository {

    const val ONE_DAY_MS = 24L * 60L * 60L * 1000L

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    suspend fun fetchSachetRss(feedUrl: String): Result<List<AlertItem>> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "PWSB-India-AlertApp/3.0")
            }
            if (conn.responseCode !in 200..299) {
                return@withContext Result.failure(Exception("HTTP ${conn.responseCode}"))
            }
            conn.inputStream.use { stream ->
                Result.success(parseRssStream(stream))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseRssStream(stream: InputStream): List<AlertItem> {
        val items = mutableListOf<AlertItem>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(stream, null)

        var eventType = parser.eventType
        var insideItem = false
        var title = ""
        var desc = ""
        var pubDate = ""
        var link = ""
        var area = ""

        while (eventType != XmlPullParser.END_DOCUMENT) {
            val tagName = parser.name?.lowercase() ?: ""
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    if (tagName == "item" || tagName == "entry") {
                        insideItem = true
                        title = ""; desc = ""; pubDate = ""; link = ""; area = ""
                    } else if (insideItem) {
                        when (tagName) {
                            "title" -> title = safeNextText(parser)
                            "description", "summary" -> desc = stripHtml(safeNextText(parser))
                            "pubdate", "updated", "published" -> pubDate = safeNextText(parser)
                            "link" -> {
                                val href = parser.getAttributeValue(null, "href")
                                link = href ?: safeNextText(parser)
                            }
                            "category", "cap:areadesc", "areadesc" -> {
                                val t = safeNextText(parser)
                                if (t.isNotBlank()) area = t
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if ((tagName == "item" || tagName == "entry") && insideItem) {
                        insideItem = false
                        val combined = "$title $desc $area"
                        val type = DisasterCatalog.detectCategory(combined)
                        val severity = when {
                            combined.lowercase().contains("red") || combined.lowercase().contains("extreme") -> "Extreme"
                            combined.lowercase().contains("orange") || combined.lowercase().contains("severe") -> "Severe"
                            combined.lowercase().contains("yellow") -> "Moderate"
                            else -> "Advisory"
                        }
                        if (title.isNotBlank()) {
                            val guessed = IndiaRegions.guessCoordinates(combined)
                            items.add(
                                AlertItem(
                                    id = "sachet_${title.hashCode()}_${pubDate.hashCode()}",
                                    title = title.trim(),
                                    description = desc.ifBlank { title }.trim(),
                                    disasterType = type,
                                    severity = severity,
                                    location = area.ifBlank { "India (IMD)" },
                                    timestamp = pubDate.ifBlank { "Live Feed" },
                                    source = "IMD Weather RSS",
                                    link = link,
                                    lat = guessed?.first ?: 0.0,
                                    lon = guessed?.second ?: 0.0,
                                    radiusKm = if (guessed != null) 75.0 else 0.0,
                                    fullScreen = severity == "Extreme" || combined.lowercase().contains("red warning") || combined.lowercase().contains("red alert")
                                )
                            )
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return items
    }

    private fun safeNextText(parser: XmlPullParser): String {
        return try { parser.nextText() ?: "" } catch (_: Exception) { "" }
    }

    private fun stripHtml(input: String): String {
        return input.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private val FOREIGN_COUNTRIES = listOf(
        "afghanistan", "tajikistan", "china", "xizang", "tibet", "myanmar", "burma",
        "pakistan", "nepal", "bhutan", "bangladesh", "sri lanka", "kyrgyzstan",
        "uzbekistan", "turkmenistan", "iran", "oman", "thailand", "laos",
        "indonesia", "maldives", "kazakhstan"
    )

    private val INDIA_KEYWORDS = listOf(
        "india", "andaman", "nicobar", "lakshadweep", "jammu", "kashmir", "ladakh",
        "himachal", "uttarakhand", "punjab", "haryana", "delhi", "rajasthan",
        "uttar pradesh", "bihar", "jharkhand", "west bengal", "sikkim", "assam",
        "arunachal", "nagaland", "manipur", "mizoram", "tripura", "meghalaya",
        "gujarat", "maharashtra", "goa", "madhya pradesh", "chhattisgarh",
        "odisha", "telangana", "andhra pradesh", "karnataka", "kerala", "tamil nadu",
        "puducherry", "chandigarh", "mumbai", "kolkata", "chennai", "lucknow",
        "guwahati", "shillong", "imphal", "aizawl", "kohima", "gangtok", "mangan",
        "port blair", "srinagar", "leh", "shimla", "dehradun", "bhuj", "kutch"
    )

    fun isStrictlyIndia(place: String, lat: Double, lon: Double): Boolean {
        val p = place.lowercase()
        if (FOREIGN_COUNTRIES.any { p.contains(it) }) return false
        if (p.endsWith(", india") || p.contains(" india")) return true
        if (INDIA_KEYWORDS.any { p.contains(it) }) return true
        return lat in 8.0..32.0 && lon in 70.0..88.5
    }

    fun estimatedFeltRadiusKm(mag: Double): Double = when {
        mag >= 7.0 -> 950.0
        mag >= 6.0 -> 620.0
        mag >= 5.0 -> 380.0
        mag >= 4.2 -> 210.0
        mag >= 3.5 -> 120.0
        else -> 70.0
    }

    suspend fun fetchIndiaEarthquakes(): Result<List<AlertItem>> = withContext(Dispatchers.IO) {
        try {
            val nowMs = System.currentTimeMillis()
            val isoUtcFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val startIso = isoUtcFmt.format(Date(nowMs - ONE_DAY_MS))
            val urlStr = if (AppConfig.INDIA_EARTHQUAKES_JSON_URL.contains("starttime=")) {
                AppConfig.INDIA_EARTHQUAKES_JSON_URL
            } else {
                "${AppConfig.INDIA_EARTHQUAKES_JSON_URL}&starttime=$startIso"
            }
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                requestMethod = "GET"
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val features = json.optJSONArray("features") ?: return@withContext Result.success(emptyList())
            val fmt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
            val result = mutableListOf<AlertItem>()

            for (i in 0 until features.length()) {
                val f = features.getJSONObject(i)
                val props = f.getJSONObject("properties")
                val geom = f.optJSONObject("geometry")
                val coords = geom?.optJSONArray("coordinates")
                val lon = coords?.optDouble(0, 0.0) ?: 0.0
                val lat = coords?.optDouble(1, 0.0) ?: 0.0
                val mag = props.optDouble("mag", 0.0)
                val place = props.optString("place", "")

                val inIndia = isStrictlyIndia(place, lat, lon)
                // Include India earthquakes (M >= 2.8) AND neighboring border earthquakes (M >= 4.2, e.g. Nepal, Tibet, Afghanistan, Myanmar, Pakistan, Bhutan)
                // whose seismic felt radius can impact Indian states/cities (such as Lucknow, Delhi NCR, UP, Bihar, Uttarakhand, North-East, J&K)
                if (!inIndia && mag < 4.2) continue
                if (inIndia && mag < 2.8) continue

                val timeMs = props.optLong("time", nowMs)
                // App rule: strictly show only recent USGS earthquakes from last 1 day (24 hours)
                if ((nowMs - timeMs) > ONE_DAY_MS) continue
                val url = props.optString("url", AppConfig.NCS_PORTAL_URL)
                val eqCopy = DisasterCatalog.earthquakeCopy(mag)
                val feltRadius = estimatedFeltRadiusKm(mag)
                result.add(
                    AlertItem(
                        id = "eq_${f.optString("id", i.toString())}",
                        title = eqCopy.title,
                        description = eqCopy.fullMessage,
                        disasterType = "Earthquake",
                        severity = eqCopy.severity,
                        location = place,
                        timestamp = fmt.format(Date(timeMs)),
                        source = if (inIndia) "USGS Earthquake API" else "USGS Cross-Border Impact",
                        link = url,
                        lat = lat,
                        lon = lon,
                        radiusKm = feltRadius,
                        issuedAtMs = timeMs,
                        expiresAtMs = timeMs + ONE_DAY_MS,
                        originLocation = place,
                        fullScreen = true,
                        magnitude = eqCopy.magFormatted
                    )
                )
            }
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class IndiaHub(val name: String, val lat: Double, val lon: Double)

    private val INDIA_WEATHER_HUBS = listOf(
        IndiaHub("New Delhi, Delhi", 28.6139, 77.2090),
        IndiaHub("Lucknow, Uttar Pradesh", 26.8467, 80.9462),
        IndiaHub("Mumbai, Maharashtra", 19.0760, 72.8777),
        IndiaHub("Kolkata, West Bengal", 22.5726, 88.3639),
        IndiaHub("Chennai, Tamil Nadu", 13.0827, 80.2707),
        IndiaHub("Bengaluru, Karnataka", 12.9716, 77.5946),
        IndiaHub("Hyderabad, Telangana", 17.3850, 78.4867),
        IndiaHub("Ahmedabad, Gujarat", 23.0225, 72.5714),
        IndiaHub("Jaipur, Rajasthan", 26.9124, 75.7873),
        IndiaHub("Patna, Bihar", 25.5941, 85.1376),
        IndiaHub("Bhopal, Madhya Pradesh", 23.2599, 77.4126),
        IndiaHub("Bhubaneswar, Odisha", 20.2961, 85.8245),
        IndiaHub("Guwahati, Assam", 26.1445, 91.7362),
        IndiaHub("Srinagar, Jammu & Kashmir", 34.0837, 74.7973),
        IndiaHub("Leh, Ladakh", 34.1526, 77.5771),
        IndiaHub("Shimla, Himachal Pradesh", 31.1048, 77.1734),
        IndiaHub("Dehradun, Uttarakhand", 30.3165, 78.0322),
        IndiaHub("Gangtok, Sikkim", 27.3389, 88.6065),
        IndiaHub("Thiruvananthapuram, Kerala", 8.5241, 76.9366),
        IndiaHub("Visakhapatnam, Andhra Pradesh", 17.6868, 83.2185),
        IndiaHub("Chandigarh", 30.7333, 76.7794),
        IndiaHub("Ranchi, Jharkhand", 23.3441, 85.3096),
        IndiaHub("Raipur, Chhattisgarh", 21.2514, 81.6296),
        IndiaHub("Port Blair, Andaman & Nicobar", 11.6234, 92.7265)
    )

    // Batched 1-request Live Weather & Crisis scan across all 24 Indian hubs (Zero API Key)
    suspend fun fetchIndiaWeatherHazards(): Result<List<AlertItem>> = withContext(Dispatchers.IO) {
        try {
            val lats = INDIA_WEATHER_HUBS.joinToString(",") { it.lat.toString() }
            val lons = INDIA_WEATHER_HUBS.joinToString(",") { it.lon.toString() }
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lats&longitude=$lons" +
                "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,precipitation&timezone=auto"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                requestMethod = "GET"
            }
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(raw)
            val nowStr = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date())
            val alerts = mutableListOf<AlertItem>()

            for (i in 0 until minOf(arr.length(), INDIA_WEATHER_HUBS.size)) {
                val hub = INDIA_WEATHER_HUBS[i]
                val cur = arr.getJSONObject(i).optJSONObject("current") ?: continue
                val temp = cur.optDouble("temperature_2m", 25.0)
                val wind = cur.optDouble("wind_speed_10m", 0.0)
                val hum = cur.optInt("relative_humidity_2m", 50)
                val precip = cur.optDouble("precipitation", 0.0)
                val code = cur.optInt("weather_code", 0)
                val cond = weatherCodeText(code)

                val (type, severity, title, desc) = when {
                    code >= 95 -> Quad("Thunderstorm", "Extreme", "Thunderstorm & Lightning Warning", "Active thunderstorm (${temp.toInt()}°C, Wind ${wind.toInt()} km/h).")
                    wind >= 45.0 -> Quad("Strong Wind", "Severe", "High Wind / Storm Warning", "Strong winds of ${wind.toInt()} km/h detected (${temp.toInt()}°C).")
                    code in listOf(71, 73, 75, 77, 85, 86) -> Quad("Snowfall", "Severe", "Snowfall Warning", "Active snowfall conditions (${temp.toInt()}°C, Humidity $hum%).")
                    code in listOf(63, 65, 81, 82) || precip >= 4.0 -> Quad("Heavy Rain", "Severe", "Heavy Rainfall Warning", "Rain active (${precip} mm, ${temp.toInt()}°C, Wind ${wind.toInt()} km/h).")
                    code in listOf(51, 53, 55, 61, 80) || precip > 0.2 -> Quad("Weather Rain", "Moderate", "Rain / Showers (${temp.toInt()}°C)", "$cond active (${temp.toInt()}°C, Humidity $hum%).")
                    temp >= 40.0 -> Quad("Heat Wave", "Severe", "Heat Wave Warning (${temp.toInt()}°C)", "Extreme heat (${temp.toInt()}°C). Avoid afternoon sun & stay hydrated.")
                    temp <= 6.0 -> Quad("Cold Wave", "Severe", "Cold Wave Warning (${temp.toInt()}°C)", "Severe cold wave conditions (${temp.toInt()}°C, Wind ${wind.toInt()} km/h).")
                    code == 45 || code == 48 -> Quad("Weather Fog Cold", "Moderate", "Dense Fog / Cold (${temp.toInt()}°C)", "Fog conditions (${temp.toInt()}°C, Humidity $hum%).")
                    temp <= 11.0 -> Quad("Weather Fog Cold", "Normal", "Cool / Cold Weather (${temp.toInt()}°C)", "Temp ${temp.toInt()}°C • $cond • Humidity $hum%")
                    code in listOf(1, 2, 3) -> Quad("Weather Partly Cloudy", "Normal", "Partly Cloudy (${temp.toInt()}°C)", "Temp ${temp.toInt()}°C • $cond • Wind ${wind.toInt()} km/h")
                    temp >= 30.0 -> Quad("Weather Sunny", "Normal", "Sunny & Warm (${temp.toInt()}°C)", "Temp ${temp.toInt()}°C • $cond • Humidity $hum%")
                    else -> Quad("Weather Clear Sun", "Normal", "Clear Sky (${temp.toInt()}°C)", "Temp ${temp.toInt()}°C • $cond • Wind ${wind.toInt()} km/h")
                }

                alerts.add(
                    AlertItem(
                        id = "wx_${hub.name.hashCode()}",
                        title = "$title — ${hub.name}",
                        description = desc,
                        disasterType = type,
                        severity = severity,
                        location = hub.name,
                        timestamp = nowStr,
                        source = "India Live Weather",
                        lat = hub.lat,
                        lon = hub.lon,
                        radiusKm = if (severity == "Extreme" || severity == "Severe") 65.0 else 0.0
                    )
                )
            }
            Result.success(alerts)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String)

    suspend fun fetchWeatherForecast(lat: Double, lon: Double): Result<WeatherReport> = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,surface_pressure" +
                "&hourly=temperature_2m,precipitation_probability,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max,uv_index_max,sunrise,sunset" +
                "&timezone=auto&forecast_days=7"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                requestMethod = "GET"
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val cur = json.getJSONObject("current")
            val hourlyJson = json.optJSONObject("hourly")
            val daily = json.getJSONObject("daily")

            val temp = cur.optDouble("temperature_2m", 0.0)
            val feels = cur.optDouble("apparent_temperature", temp)
            val wind = cur.optDouble("wind_speed_10m", 0.0)
            val hum = cur.optInt("relative_humidity_2m", 0)
            val pressure = cur.optDouble("surface_pressure", 1013.0)
            val codeNow = cur.optInt("weather_code", 0)
            val conditionNow = weatherCodeText(codeNow)

            // Parse next 24 hours
            val hourlyList = mutableListOf<HourlyWeather>()
            var rainNow = 0
            if (hourlyJson != null) {
                val hTimes = hourlyJson.optJSONArray("time")
                val hTemps = hourlyJson.optJSONArray("temperature_2m")
                val hRain = hourlyJson.optJSONArray("precipitation_probability")
                val hCodes = hourlyJson.optJSONArray("weather_code")
                val curTimeStr = cur.optString("time", "").take(13) // "YYYY-MM-DDTHH"
                var startIdx = 0
                if (hTimes != null && curTimeStr.isNotBlank()) {
                    for (i in 0 until hTimes.length()) {
                        if (hTimes.getString(i).startsWith(curTimeStr)) {
                            startIdx = i
                            break
                        }
                    }
                }
                if (hTimes != null && hTemps != null && hRain != null && hCodes != null) {
                    if (startIdx < hRain.length()) rainNow = hRain.optInt(startIdx, 0)
                    val endIdx = minOf(hTimes.length(), startIdx + 24)
                    for (i in startIdx until endIdx) {
                        val rawTime = hTimes.getString(i)
                        val hh = rawTime.substringAfter("T", rawTime).take(5)
                        hourlyList.add(
                            HourlyWeather(
                                timeLabel = hh,
                                tempC = hTemps.optDouble(i, temp),
                                rainChancePct = hRain.optInt(i, 0),
                                condition = weatherCodeText(hCodes.optInt(i, 0))
                            )
                        )
                    }
                }
            }

            // Parse 7-day forecast
            val dates = daily.getJSONArray("time")
            val dCodes = daily.optJSONArray("weather_code")
            val tmax = daily.getJSONArray("temperature_2m_max")
            val tmin = daily.getJSONArray("temperature_2m_min")
            val rain = daily.getJSONArray("precipitation_probability_max")
            val dWind = daily.optJSONArray("wind_speed_10m_max")
            val dUv = daily.optJSONArray("uv_index_max")
            val sunrises = daily.optJSONArray("sunrise")
            val sunsets = daily.optJSONArray("sunset")

            val dailyList = mutableListOf<DailyWeather>()
            val summaryLines = mutableListOf<String>()
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())

            for (i in 0 until minOf(7, dates.length())) {
                val rawDate = dates.getString(i)
                val prettyDate = try {
                    if (i == 0) "Today" else if (i == 1) "Tomorrow" else outFmt.format(inFmt.parse(rawDate)!!)
                } catch (_: Exception) { rawDate }

                val sr = sunrises?.optString(i, "")?.substringAfter("T", "")?.take(5) ?: "--:--"
                val ss = sunsets?.optString(i, "")?.substringAfter("T", "")?.take(5) ?: "--:--"
                val cond = weatherCodeText(dCodes?.optInt(i, 0) ?: 0)
                val minVal = tmin.optDouble(i, 0.0)
                val maxVal = tmax.optDouble(i, 0.0)
                val rainVal = rain.optInt(i, 0)
                val windVal = dWind?.optDouble(i, 0.0) ?: 0.0
                val uvVal = dUv?.optDouble(i, 0.0) ?: 0.0

                dailyList.add(
                    DailyWeather(
                        dateLabel = prettyDate,
                        minC = minVal,
                        maxC = maxVal,
                        rainChancePct = rainVal,
                        windMaxKmh = windVal,
                        uvMax = uvVal,
                        condition = cond,
                        sunrise = sr,
                        sunset = ss
                    )
                )
                if (i < 3) {
                    summaryLines.add("$prettyDate: ${minVal.toInt()}°–${maxVal.toInt()}°C • $cond (Rain $rainVal%)")
                }
            }

            val todayDaily = dailyList.firstOrNull()
            val uvToday = todayDaily?.uvMax ?: 0.0
            val srToday = todayDaily?.sunrise ?: "--:--"
            val ssToday = todayDaily?.sunset ?: "--:--"

            // Smart Weather Risk Advisory
            val (advisory, isRisk) = when {
                codeNow >= 95 -> "Thunderstorm & Lightning Risk — Stay indoors." to true
                wind >= 45.0 -> "High Wind / Storm Risk (${wind.toInt()} km/h) — Secure loose items." to true
                temp >= 40.0 || (todayDaily != null && todayDaily.maxC >= 41.0) -> "Heat Wave Risk — Avoid afternoon sun & stay hydrated." to true
                temp <= 8.0 || (todayDaily != null && todayDaily.minC <= 6.0) -> "Cold Wave Risk — Wear warm layers." to true
                codeNow == 45 || codeNow == 48 -> "Dense Fog / Low Visibility — Use fog lights while driving." to true
                rainNow >= 70 || (todayDaily != null && todayDaily.rainChancePct >= 75) -> "Heavy Rain Likelihood — Avoid waterlogged roads." to true
                else -> "Normal Weather Conditions — No severe local weather hazard detected." to false
            }

            Result.success(
                WeatherReport(
                    tempC = temp,
                    feelsLikeC = feels,
                    windKmh = wind,
                    humidityPct = hum,
                    pressureHpa = pressure,
                    uvIndex = uvToday,
                    rainChanceNowPct = rainNow,
                    condition = conditionNow,
                    advisoryText = advisory,
                    isAdvisoryAlert = isRisk,
                    sunrise = srToday,
                    sunset = ssToday,
                    forecastSummary = summaryLines.joinToString("\n"),
                    hourly = hourlyList,
                    daily = dailyList
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun weatherCodeText(code: Int): String = when (code) {
        0 -> "Clear Sky"
        1, 2, 3 -> "Partly Cloudy"
        45, 48 -> "Fog / Mist"
        51, 53, 55 -> "Light Drizzle"
        61, 63, 65 -> "Rain"
        71, 73, 75 -> "Snowfall"
        80, 81, 82 -> "Rain Showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Weather Active"
    }

    suspend fun fetchAdminActiveAlerts(baseUrl: String): Result<List<AlertItem>> = withContext(Dispatchers.IO) {
        try {
            val clean = baseUrl.trim().trimEnd('/')
            if (!clean.startsWith("http")) return@withContext Result.success(emptyList())
            val conn = (URL("$clean/api/active-alerts").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return@withContext Result.failure(Exception("HTTP ${conn.responseCode}"))
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(text)
            val list = mutableListOf<AlertItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val citiesArr = o.optJSONArray("covered_cities")
                val citiesList = mutableListOf<String>()
                if (citiesArr != null) {
                    for (j in 0 until citiesArr.length()) {
                        val c = citiesArr.optString(j, "")
                        if (c.isNotBlank()) citiesList.add(c)
                    }
                }
                list.add(
                    AlertItem(
                        id = o.optString("alert_id", "srv_$i"),
                        title = o.optString("title", "PWSB Alert"),
                        description = o.optString("message", ""),
                        disasterType = o.optString("disaster_type", "General Crisis"),
                        severity = o.optString("severity", "Severe"),
                        location = o.optString("location", "India"),
                        timestamp = o.optString("issued_label", "Live"),
                        source = "PWSB Admin Live",
                        lat = o.optDouble("target_lat", 0.0),
                        lon = o.optDouble("target_lon", 0.0),
                        radiusKm = o.optDouble("radius_km", 0.0),
                        issuedAtMs = o.optLong("issued_at_ms", System.currentTimeMillis()),
                        expiresAtMs = o.optLong("expires_at_ms", 0L),
                        originLocation = o.optString("origin_location", ""),
                        targetMode = o.optString("target_mode", "all"),
                        targetState = o.optString("target_state", ""),
                        targetCity = o.optString("target_city", ""),
                        coveredCities = citiesList,
                        fullScreen = o.optBoolean("full_screen", o.optString("severity", "").equals("Extreme", ignoreCase = true)),
                        magnitude = o.optString("magnitude", "")
                    )
                )
            }
            Result.success(list)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchServerImdAlerts(baseUrl: String = AppConfig.DEFAULT_ADMIN_SYNC_URL): Result<List<AlertItem>> = withContext(Dispatchers.IO) {
        try {
            val clean = baseUrl.trim().trimEnd('/')
            if (!clean.startsWith("http")) return@withContext Result.failure(Exception("Invalid URL"))
            val conn = (URL("$clean/api/imd-alerts").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode !in 200..299) return@withContext Result.failure(Exception("HTTP ${conn.responseCode}"))
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = org.json.JSONArray(text)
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
                        radiusKm = o.optDouble("radius_km", 140.0),
                        targetState = o.optString("target_state", ""),
                        fullScreen = o.optBoolean("full_screen", o.optString("severity", "").equals("Extreme", ignoreCase = true))
                    )
                )
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
