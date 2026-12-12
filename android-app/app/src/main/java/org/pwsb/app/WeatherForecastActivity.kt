package org.pwsb.app

import android.location.Geocoder
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import org.pwsb.app.data.FeedRepository
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.databinding.ActivityWeatherForecastBinding
import org.pwsb.app.model.WeatherReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class WeatherForecastActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWeatherForecastBinding
    private lateinit var prefs: PrefsManager
    private var activeLat: Double = 26.8467
    private var activeLon: Double = 80.9462
    private var activeLabel: String = "India"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWeatherForecastBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        activeLat = intent.getDoubleExtra("lat", prefs.lastLat)
        activeLon = intent.getDoubleExtra("lon", prefs.lastLon)
        activeLabel = intent.getStringExtra("label")
            ?: prefs.subscribedCity.ifBlank { prefs.subscribedState.ifBlank { "India" } }

        binding.tvWfLocationHeader.text = "Weather Forecast • $activeLabel"

        binding.btnWeatherBack.setOnClickListener { finish() }
        binding.btnWfRefresh.setOnClickListener { loadWeather() }
        binding.btnWfSearchCity.setOnClickListener {
            val q = binding.etWfCitySearch.text.toString().trim()
            if (q.isNotBlank()) searchCityAndLoad(q)
        }

        loadWeather()
    }

    private fun searchCityAndLoad(cityName: String) {
        binding.tvWfCondition.text = "Locating $cityName..."
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(this@WeatherForecastActivity, Locale.getDefault())
                @Suppress("DEPRECATION")
                val list = geocoder.getFromLocationName("$cityName, India", 1)
                if (!list.isNullOrEmpty()) {
                    activeLat = list[0].latitude
                    activeLon = list[0].longitude
                    activeLabel = list[0].locality ?: list[0].adminArea ?: cityName
                    withContext(Dispatchers.Main) {
                        binding.tvWfLocationHeader.text = "Weather Forecast • $activeLabel"
                        loadWeather()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@WeatherForecastActivity, "City not found", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@WeatherForecastActivity, "Unable to search city right now", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadWeather() {
        binding.tvWfCondition.text = "Updating forecast..."
        lifecycleScope.launch {
            FeedRepository.fetchWeatherForecast(activeLat, activeLon)
                .onSuccess { report -> renderReport(report) }
                .onFailure {
                    binding.tvWfCondition.text = "Forecast unavailable"
                    binding.tvWfFeelsRain.text = "Please check internet connection and tap Refresh."
                }
        }
    }

    private fun renderReport(w: WeatherReport) {
        binding.tvWfTempBig.text = "${w.tempC.toInt()}°C"
        binding.tvWfCondition.text = w.condition
        binding.tvWfFeelsRain.text = "Feels like ${w.feelsLikeC.toInt()}°C  •  Rain ${w.rainChanceNowPct}%"
        binding.tvWfMetric1.text = "Humidity\n${w.humidityPct}%"
        binding.tvWfMetric2.text = "Wind\n${w.windKmh.toInt()} km/h"
        binding.tvWfMetric3.text = "UV Index\n${String.format(Locale.US, "%.1f", w.uvIndex)}"
        binding.tvWfMetric4.text = "Pressure\n${w.pressureHpa.toInt()} hPa"
        binding.tvWfSunTimes.text = "Sunrise: ${w.sunrise}   •   Sunset: ${w.sunset}"

        binding.tvWfAdvisoryBadge.text = w.advisoryText
        if (w.isAdvisoryAlert) {
            binding.tvWfAdvisoryBadge.setBackgroundResource(R.drawable.bg_pill_red)
            binding.tvWfAdvisoryBadge.setTextColor(ContextCompat.getColor(this, R.color.pwsb_red))
        } else {
            binding.tvWfAdvisoryBadge.setBackgroundResource(R.drawable.bg_pill_slate)
            binding.tvWfAdvisoryBadge.setTextColor(ContextCompat.getColor(this, R.color.pwsb_text_primary))
        }

        // Render Hourly Strip
        binding.containerHourly.removeAllViews()
        val dp = resources.displayMetrics.density
        w.hourly.forEach { h ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundResource(R.drawable.bg_card_minimal)
                setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams((76 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8 * dp).toInt()
                }
            }
            card.addView(TextView(this).apply {
                text = h.timeLabel
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_text_secondary))
            })
            card.addView(TextView(this).apply {
                text = "${h.tempC.toInt()}°C"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_text_primary))
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            })
            card.addView(TextView(this).apply {
                text = "Rain ${h.rainChancePct}%"
                textSize = 10f
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_blue))
            })
            binding.containerHourly.addView(card)
        }

        // Render 7-Day Forecast List
        binding.containerDaily.removeAllViews()
        w.daily.forEach { d ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_card_minimal)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * dp).toInt()
                }
            }

            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            leftCol.addView(TextView(this).apply {
                text = d.dateLabel
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_text_primary))
            })
            leftCol.addView(TextView(this).apply {
                text = "${d.condition} • Rain ${d.rainChancePct}% • Wind ${d.windMaxKmh.toInt()} km/h"
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_text_secondary))
            })

            val rightTemp = TextView(this).apply {
                text = "${d.minC.toInt()}° / ${d.maxC.toInt()}°C"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@WeatherForecastActivity, R.color.pwsb_text_primary))
            }

            row.addView(leftCol)
            row.addView(rightTemp)
            binding.containerDaily.addView(row)
        }
    }
}
