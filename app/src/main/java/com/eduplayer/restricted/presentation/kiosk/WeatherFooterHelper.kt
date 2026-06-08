package com.android.kiosk.presentation.kiosk

import android.content.Context
import android.graphics.Color
import android.location.Geocoder
import android.location.LocationManager
import android.util.Log
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.util.Locale

data class FooterWeatherData(
    val tempC: Int,
    val weatherCode: Int,
    val aqi: Int,
    val city: String
)

object WeatherFooterHelper {

    private const val TAG = "WeatherFooter"
    private var cache: FooterWeatherData? = null
    private var cacheTimeMs = 0L
    private const val CACHE_MS = 15 * 60_000L

    suspend fun fetch(context: Context): FooterWeatherData? {
        val now = System.currentTimeMillis()
        if (cache != null && now - cacheTimeMs < CACHE_MS) {
            Log.d(TAG, "Returning cached data: ${cache?.tempC}°C, AQI=${cache?.aqi}, city=${cache?.city}")
            return cache
        }

        Log.d(TAG, "Starting weather fetch...")
        val loc = resolveLocation(context)
        if (loc == null) {
            Log.e(TAG, "resolveLocation() returned null — no device location and IP geolocation failed")
            return cache
        }
        Log.d(TAG, "Location resolved: lat=${loc.lat}, lon=${loc.lon}, city=${loc.city}")

        // Weather is required — if it fails, bail and keep old cache
        val (tempC, code) = try {
            openMeteoWeather(loc.lat, loc.lon).also {
                Log.d(TAG, "Weather OK: temp=${it.first}°C, code=${it.second}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Weather fetch failed: ${e.javaClass.simpleName}: ${e.message}")
            return cache
        }

        // AQI and city are best-effort
        val aqi = try {
            openMeteoAqi(loc.lat, loc.lon).also { Log.d(TAG, "AQI OK: $it") }
        } catch (e: Exception) {
            Log.w(TAG, "AQI fetch failed (using 0): ${e.message}")
            0
        }
        val city = loc.city
            ?: try {
                reverseGeocode(context, loc.lat, loc.lon).also { Log.d(TAG, "City geocoded: $it") }
            } catch (e: Exception) {
                Log.w(TAG, "Reverse geocode failed (using --): ${e.message}")
                "--"
            }

        Log.d(TAG, "Fetch complete: ${tempC}°C, AQI=$aqi, city=$city")
        return FooterWeatherData(tempC, code, aqi, city)
            .also { cache = it; cacheTimeMs = now }
    }

    /** Green → lime → amber → red → purple based on European AQI. */
    fun aqiColor(aqi: Int): Int = when {
        aqi <= 20  -> Color.parseColor("#66BB6A")
        aqi <= 40  -> Color.parseColor("#D4E157")
        aqi <= 60  -> Color.parseColor("#FFB300")
        aqi <= 80  -> Color.parseColor("#EF5350")
        else       -> Color.parseColor("#AB47BC")
    }

    // ─── Location resolution ─────────────────────────────────────────

    private data class LocData(val lat: Double, val lon: Double, val city: String?)

    /** 1. Try GPS/Network cached location  2. Fall back to IP geolocation */
    private suspend fun resolveLocation(context: Context): LocData? {
        val device = lastKnownLocation(context)
        if (device != null) {
            Log.d(TAG, "Using device location: ${device.latitude}, ${device.longitude} (provider=${device.provider})")
            return LocData(device.latitude, device.longitude, null)
        }
        Log.d(TAG, "No device location cached — trying IP geolocation")
        return ipGeolocation()
    }

    private suspend fun lastKnownLocation(context: Context): android.location.Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        // Use a cached fix if it's < 30 minutes old
        val maxAgeMs = 30 * 60_000L
        val recent = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider ->
            try { lm.getLastKnownLocation(provider) }
            catch (_: SecurityException) { null }
            catch (_: Exception) { null }
        }
        .filter { System.currentTimeMillis() - it.time < maxAgeMs }
        .maxByOrNull { it.time }

        if (recent != null) {
            Log.d(TAG, "Using recent cached fix from ${recent.provider}: ${recent.latitude},${recent.longitude} (age ${(System.currentTimeMillis()-recent.time)/1000}s)")
            return recent
        }

        // Cache is stale or empty — request a fresh fix (up to 10 s, Network first)
        Log.d(TAG, "No recent fix — requesting fresh location update (10 s timeout)")
        return suspendCancellableCoroutine { cont ->
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var settled = false

            val listener = object : android.location.LocationListener {
                override fun onLocationChanged(loc: android.location.Location) {
                    if (settled) return
                    settled = true
                    handler.removeCallbacksAndMessages(null)
                    try { lm.removeUpdates(this) } catch (_: Exception) {}
                    Log.d(TAG, "Fresh fix: ${loc.latitude},${loc.longitude} via ${loc.provider}")
                    if (cont.isActive) cont.resume(loc)
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(p: String?, s: Int, b: android.os.Bundle?) {}
            }

            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                .filter { p -> try { lm.isProviderEnabled(p) } catch (_: Exception) { false } }

            if (providers.isEmpty()) {
                Log.w(TAG, "No location providers enabled — falling back to IP")
                cont.resume(null); return@suspendCancellableCoroutine
            }

            try {
                providers.forEach { p ->
                    try { lm.requestLocationUpdates(p, 0L, 0f, listener, android.os.Looper.getMainLooper()) }
                    catch (e: SecurityException) { Log.w(TAG, "Permission denied for $p") }
                }
            } catch (e: Exception) {
                Log.e(TAG, "requestLocationUpdates failed: ${e.message}")
                cont.resume(null); return@suspendCancellableCoroutine
            }

            handler.postDelayed({
                if (!settled) {
                    settled = true
                    try { lm.removeUpdates(listener) } catch (_: Exception) {}
                    Log.w(TAG, "Location request timed out — falling back to IP geolocation")
                    if (cont.isActive) cont.resume(null)
                }
            }, 10_000L)

            cont.invokeOnCancellation {
                try { lm.removeUpdates(listener) } catch (_: Exception) {}
                handler.removeCallbacksAndMessages(null)
            }
        }
    }

    private suspend fun ipGeolocation(): LocData? = withContext(Dispatchers.IO) {
        // Try multiple free IP-geolocation APIs in order; first success wins
        tryIpWhoIs() ?: tryFreeIpApi()
    }

    private fun tryIpWhoIs(): LocData? = try {
        Log.d(TAG, "Trying ipwho.is...")
        val conn = (URL("https://ipwho.is/").openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 5_000; readTimeout = 5_000
            setRequestProperty("Accept", "application/json")
        }
        val code = conn.responseCode
        if (code != 200) {
            Log.w(TAG, "ipwho.is HTTP $code"); null
        } else {
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            if (!json.optBoolean("success", true)) {
                Log.w(TAG, "ipwho.is success=false: ${json.optString("message")}"); null
            } else {
                val lat  = json.getDouble("latitude")
                val lon  = json.getDouble("longitude")
                val city = json.optString("city").takeIf { it.isNotBlank() }
                    ?: json.optString("region").takeIf { it.isNotBlank() }
                Log.d(TAG, "ipwho.is OK: lat=$lat, lon=$lon, city=$city")
                LocData(lat, lon, city)
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "ipwho.is failed: ${e.javaClass.simpleName}: ${e.message}"); null
    }

    private fun tryFreeIpApi(): LocData? = try {
        Log.d(TAG, "Trying freeipapi.com...")
        val conn = (URL("https://freeipapi.com/api/json").openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 5_000; readTimeout = 5_000
            setRequestProperty("Accept", "application/json")
        }
        val code = conn.responseCode
        if (code != 200) {
            Log.w(TAG, "freeipapi.com HTTP $code"); null
        } else {
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val lat  = json.getDouble("latitude")
            val lon  = json.getDouble("longitude")
            val city = json.optString("cityName").takeIf { it.isNotBlank() }
                ?: json.optString("regionName").takeIf { it.isNotBlank() }
            Log.d(TAG, "freeipapi.com OK: lat=$lat, lon=$lon, city=$city")
            LocData(lat, lon, city)
        }
    } catch (e: Exception) {
        Log.e(TAG, "freeipapi.com failed: ${e.javaClass.simpleName}: ${e.message}"); null
    }

    // ─── Open-Meteo calls ────────────────────────────────────────────

    private suspend fun openMeteoWeather(lat: Double, lon: Double): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val url = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weathercode&timezone=auto"
            val cur = JSONObject(URL(url).readText()).getJSONObject("current")
            cur.getDouble("temperature_2m").toInt() to cur.getInt("weathercode")
        }

    private suspend fun openMeteoAqi(lat: Double, lon: Double): Int =
        withContext(Dispatchers.IO) {
            val url = "https://air-quality-api.open-meteo.com/v1/air-quality" +
                "?latitude=$lat&longitude=$lon&current=european_aqi"
            JSONObject(URL(url).readText())
                .getJSONObject("current")
                .optInt("european_aqi", 0)
        }

    private suspend fun reverseGeocode(context: Context, lat: Double, lon: Double): String =
        withContext(Dispatchers.IO) {
            // 1. Android Geocoder (fast, works offline if Google services available)
            try {
                @Suppress("DEPRECATION")
                val addresses = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 1)
                val city = addresses?.firstOrNull()?.locality
                    ?: addresses?.firstOrNull()?.subAdminArea
                if (!city.isNullOrBlank()) {
                    Log.d(TAG, "Geocoder city: $city")
                    return@withContext city
                }
            } catch (e: Exception) {
                Log.w(TAG, "Geocoder error: ${e.message}")
            }

            // 2. Nominatim reverse geocoding (accurate, free, no API key)
            try {
                val conn = (URL("https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lon&format=json&zoom=10")
                    .openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 6_000; readTimeout = 6_000
                    setRequestProperty("User-Agent", "KioskApp/1.0")
                    setRequestProperty("Accept", "application/json")
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val addr = json.optJSONObject("address")
                val city = addr?.optString("city")?.takeIf { it.isNotBlank() }
                    ?: addr?.optString("town")?.takeIf { it.isNotBlank() }
                    ?: addr?.optString("village")?.takeIf { it.isNotBlank() }
                    ?: addr?.optString("county")?.takeIf { it.isNotBlank() }
                    ?: addr?.optString("state")?.takeIf { it.isNotBlank() }
                    ?: "--"
                Log.d(TAG, "Nominatim city: $city")
                city
            } catch (e: Exception) {
                Log.w(TAG, "Nominatim geocode failed: ${e.message}")
                "--"
            }
        }
}
