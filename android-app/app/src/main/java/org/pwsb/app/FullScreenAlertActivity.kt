package org.pwsb.app

import android.app.KeyguardManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.pwsb.app.data.LanguagePack
import org.pwsb.app.data.PrefsManager
import org.pwsb.app.databinding.ActivityFullScreenAlertBinding
import org.pwsb.app.model.DisasterCatalog

class FullScreenAlertActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFullScreenAlertBinding
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    // Crisp Cell Broadcast style ON/OFF blink (no smooth alpha fade)
    private val blinkHandler = Handler(Looper.getMainLooper())
    private var isWarningVisible = true
    private val warningBlinkRunnable = object : Runnable {
        override fun run() {
            isWarningVisible = !isWarningVisible
            binding.ivSirenIcon.visibility = if (isWarningVisible) View.VISIBLE else View.INVISIBLE
            blinkHandler.postDelayed(this, 500L)
        }
    }

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_MESSAGE = "extra_message"
        const val EXTRA_DISASTER_TYPE = "extra_disaster_type"
        const val EXTRA_SEVERITY = "extra_severity"
        const val EXTRA_LOCATION = "extra_location"
        const val EXTRA_MAGNITUDE = "extra_magnitude"
        const val EXTRA_SOUND_RES = "extra_sound_res"
        const val EXTRA_TIME = "extra_time"
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("android.software.leanback")
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLockScreenDisplay()

        binding = ActivityFullScreenAlertBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = PrefsManager(this)
        val strings = LanguagePack.byCode(prefs.language)
        val isTv = isTelevisionDevice()

        val rawTitle = intent.getStringExtra(EXTRA_TITLE) ?: "Earthquake Warning"
        val rawMessage = intent.getStringExtra(EXTRA_MESSAGE) ?: "Take immediate safety precautions."
        val disasterType = intent.getStringExtra(EXTRA_DISASTER_TYPE) ?: "Earthquake"
        val rawSeverity = intent.getStringExtra(EXTRA_SEVERITY) ?: "Extreme"
        val location = intent.getStringExtra(EXTRA_LOCATION) ?: "India"
        val rawMagnitude = intent.getStringExtra(EXTRA_MAGNITUDE) ?: ""
        val soundRes = intent.getIntExtra(EXTRA_SOUND_RES, R.raw.siren_earthquake)
        val time = intent.getStringExtra(EXTRA_TIME) ?: "Just now"

        val typeLow = disasterType.trim().lowercase()
        val sevLow = rawSeverity.trim().lowercase()
        val isEarthquake = typeLow.contains("earthquake")
        val isAdvisoryOrGeneral = typeLow.contains("advisory") ||
            typeLow.contains("general crisis") ||
            typeLow == "general" ||
            sevLow == "advisory"
        val isManualTest = rawTitle.contains("test", ignoreCase = true) ||
            rawMessage.contains("test flash", ignoreCase = true) ||
            rawMessage.contains("test alert", ignoreCase = true)

        var displayTitle = rawTitle
        var displayMessage = rawMessage
        var displaySeverity = rawSeverity
        var displayMag = rawMagnitude.trim()
        var safetyActionText = ""

        if (isManualTest || isAdvisoryOrGeneral) {
            // Hide Immediate Safety Action box for Test Flash, Advisory, or General Crisis
            binding.boxFsSafety.visibility = View.GONE
        } else if (isEarthquake) {
            val isDemoEarthquake = rawTitle.contains("demo", ignoreCase = true)
            val magVal = DisasterCatalog.extractMagnitude(rawMagnitude, rawTitle, rawMessage)
            if (magVal != null) {
                val eq = DisasterCatalog.earthquakeCopy(magVal)
                displayTitle = if (isDemoEarthquake) "DEMO EARTHQUAKE WARNING" else eq.title
                displayMag = eq.magFormatted
                displaySeverity = eq.severity
                // Magnitude statement outside the box; safety instructions inside IMMEDIATE SAFETY ACTION box
                displayMessage = eq.magnitudeSummary
                safetyActionText = eq.safetyInstruction
            } else {
                displayTitle = if (isDemoEarthquake) "DEMO EARTHQUAKE WARNING" else if (rawTitle.isBlank()) "Earthquake Warning" else rawTitle
                safetyActionText = DisasterCatalog.safetyTip("Earthquake", prefs.language)
            }
            binding.boxFsSafety.visibility = View.VISIBLE
            binding.tvFsSafetyTitle.text = strings.safetyTitle
            binding.tvFsSafetyText.text = safetyActionText
        } else {
            // Weather / Other Disaster Flash -> auto-populate safety instructions inside IMMEDIATE SAFETY ACTION box
            safetyActionText = DisasterCatalog.safetyTip(disasterType, prefs.language)
            binding.boxFsSafety.visibility = View.VISIBLE
            binding.tvFsSafetyTitle.text = strings.safetyTitle
            binding.tvFsSafetyText.text = safetyActionText
        }

        binding.tvFsSeverity.text = "${displaySeverity.uppercase()} • ${disasterType.uppercase()}"
        binding.tvFsTitle.text = displayTitle
        binding.tvFsMessage.text = displayMessage
        binding.tvFsLocation.text = if (displayMag.isNotBlank()) "$location  •  Magnitude M $displayMag" else location
        binding.tvFsTime.text = "Issued: $time"
        binding.btnDismissAlert.text = "OK"

        // Severity-based background color
        val bgColorRes = when (displaySeverity.lowercase()) {
            "extreme" -> R.color.pwsb_red_dark
            "severe" -> R.color.pwsb_orange
            "moderate" -> R.color.pwsb_amber
            "low", "advisory" -> R.color.pwsb_blue
            else -> if (isEarthquake) R.color.pwsb_red_dark else R.color.pwsb_blue
        }
        binding.rootFullScreen.setBackgroundColor(ContextCompat.getColor(this, bgColorRes))

        // TV-specific layout optimization:
        // 1) Hide Emergency 112 button on TV (keep on Mobile)
        // 2) Keep OK button well inside visible screen center-bottom (never pushed down off-screen)
        if (isTv) {
            binding.rowFsEmergencyCall.visibility = View.GONE
            binding.btnCallEmergency.visibility = View.GONE
            binding.viewFsSpacer.visibility = View.GONE
            binding.rootFullScreen.gravity = Gravity.CENTER
            binding.rootFullScreen.setPadding(dp(48), dp(10), dp(48), dp(14))

            (binding.tvFsHeaderBrand.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(2)
            binding.ivSirenIcon.layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                topMargin = dp(6)
            }
            (binding.tvFsSeverity.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(6)
            binding.tvFsTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            binding.tvFsTitle.maxLines = 2
            (binding.tvFsTitle.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(4)
            binding.tvFsMessage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            binding.tvFsMessage.maxLines = 3
            (binding.tvFsMessage.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(6)

            binding.boxFsSafety.setPadding(dp(12), dp(8), dp(12), dp(8))
            (binding.boxFsSafety.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(8)
            binding.tvFsSafetyText.maxLines = 3

            (binding.tvFsTime.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            }

            binding.btnDismissAlert.layoutParams = LinearLayout.LayoutParams(dp(260), dp(46)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            binding.btnDismissAlert.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        } else {
            binding.rowFsEmergencyCall.visibility = View.VISIBLE
            binding.btnCallEmergency.visibility = View.VISIBLE
            binding.btnCallEmergency.setOnClickListener {
                val savedContacts = prefs.getEmergencyContacts()
                val dialNumber = savedContacts.firstOrNull()?.second?.ifBlank { "112" } ?: "112"
                try {
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialNumber")))
                } catch (_: Exception) {
                }
            }
        }

        // Start crisp Cell Broadcast ON/OFF warning icon blink
        isWarningVisible = true
        binding.ivSirenIcon.visibility = View.VISIBLE
        blinkHandler.removeCallbacks(warningBlinkRunnable)
        blinkHandler.postDelayed(warningBlinkRunnable, 500L)

        startAlarmSound(soundRes)
        startEmergencyVibration()

        binding.btnDismissAlert.isFocusable = true
        binding.btnDismissAlert.isFocusableInTouchMode = true
        binding.btnDismissAlert.requestFocus()
        binding.btnDismissAlert.setOnClickListener {
            stopAlarmAndFinish()
        }
    }

    private fun enableLockScreenDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startAlarmSound(soundResId: Int) {
        try {
            val afd = resources.openRawResourceFd(soundResId) ?: return
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
        }
    }

    private fun startEmergencyVibration() {
        try {
            val pattern = longArrayOf(0, 600, 300, 600, 300, 800)
            vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopAlarmAndFinish() {
        cleanupMedia()
        finish()
    }

    private fun cleanupMedia() {
        blinkHandler.removeCallbacks(warningBlinkRunnable)
        try { mediaPlayer?.stop(); mediaPlayer?.release(); mediaPlayer = null } catch (_: Exception) {}
        try { vibrator?.cancel() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        cleanupMedia()
        super.onDestroy()
    }
}
