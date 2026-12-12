package org.pwsb.app.config

object AppConfig {
    // =========================================================================
    // STEP 1: APNA ONESIGNAL APP ID YAHAN PASTE KAREIN
    // OneSignal Dashboard -> Settings -> Keys & IDs -> OneSignal App ID
    // =========================================================================
    const val ONESIGNAL_APP_ID = "a6c35f85-fddc-41b9-a09e-e2d1ba445398"

    // IMD (India Meteorological Department) endpoints
    const val IMD_MAUSAM_URL = "https://mausam.imd.gov.in/"
    const val IMD_CAP_RSS_URL = "https://cap-sources.s3.amazonaws.com/in-imd-en/rss.xml"
    const val IMD_API_BASE_URL = "https://api.imd.gov.in/api/v1"
    const val DEFAULT_RSS_FEED_URL = "https://cap-sources.s3.amazonaws.com/in-imd-en/rss.xml"

    // Backward-compatible aliases (routed to IMD)
    const val DEFAULT_SACHET_RSS_URL = "https://cap-sources.s3.amazonaws.com/in-imd-en/rss.xml"
    const val SACHET_PORTAL_URL = "https://mausam.imd.gov.in/"

    // NCS (National Center for Seismology) & India Earthquakes
    const val NCS_PORTAL_URL = "https://riseq.seismo.gov.in/"
    const val NCS_MAP_PORTAL_URL = "https://riseq.seismo.gov.in/"
    const val USGS_INDIA_QUAKES_URL = "https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&limit=60&minlatitude=5.0&maxlatitude=38.5&minlongitude=65.0&maxlongitude=99.5"
    const val INDIA_EARTHQUAKES_JSON_URL = "https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&limit=60&minlatitude=5.0&maxlatitude=38.5&minlongitude=65.0&maxlongitude=99.5"

    // PWSB Render Backend
    const val DEFAULT_ADMIN_SYNC_URL = "https://pwsb.onrender.com"
    const val SERVER_IMD_ALERTS_URL = "https://pwsb.onrender.com/api/imd-alerts"
    const val SERVER_EARTHQUAKES_URL = "https://pwsb.onrender.com/api/earthquakes"

    // Notification Channels
    const val CHANNEL_EARTHQUAKE_SIREN = "pwsb_earthquake_siren_v2"
    const val CHANNEL_EARTHQUAKE_ALERT = "pwsb_earthquake_alert_v2"
    const val CHANNEL_WEATHER_ALERT = "pwsb_weather_alert_v2"
    const val CHANNEL_GENERAL_ALERT = "pwsb_general_alert_v2"
}
