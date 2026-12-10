package com.hk9.watch

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Free weather from Open-Meteo (no account or API key). Uses a city the user types,
 * so the app needs no location permission. Call from a background thread.
 */
object Weather {

    data class Place(val name: String, val lat: Double, val lon: Double)

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "HK9Watch/2.0")
        return try {
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun findCity(name: String): Place? {
        val q = URLEncoder.encode(name.trim(), "UTF-8")
        val json = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&language=en&format=json"))
        val results = json.optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        val r = results.getJSONObject(0)
        val label = listOfNotNull(r.optString("name").ifEmpty { null }, r.optString("country").ifEmpty { null })
            .joinToString(", ")
        return Place(label, r.getDouble("latitude"), r.getDouble("longitude"))
    }

    fun fetch(city: String, lat: Double, lon: Double): WeatherNow {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,relative_humidity_2m,wind_direction_10m,surface_pressure" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,uv_index_max&timezone=auto&forecast_days=7"
        val json = JSONObject(get(url))
        val cur = json.getJSONObject("current")
        val daily = json.getJSONObject("daily")
        val codes = daily.getJSONArray("weather_code")
        val maxs = daily.getJSONArray("temperature_2m_max")
        val mins = daily.getJSONArray("temperature_2m_min")
        val days = (0 until codes.length()).map { i ->
            Triple(codes.getInt(i), Math.round(maxs.getDouble(i)).toInt(), Math.round(mins.getDouble(i)).toInt())
        }
        val uv = daily.optJSONArray("uv_index_max")?.optDouble(0, 0.0) ?: 0.0
        return WeatherNow(
            city,
            Math.round(cur.getDouble("temperature_2m")).toInt(),
            cur.getInt("weather_code"),
            days,
            System.currentTimeMillis(),
            humidity = cur.optInt("relative_humidity_2m", 0),
            windDir = cur.optInt("wind_direction_10m", 0),
            uv = Math.round(uv).toInt(),
            pressure = Math.round(cur.optDouble("surface_pressure", 0.0)).toInt(),
        )
    }

    /** The phone's approximate location (no GPS needed). Calls back on the main thread; null if unavailable. */
    @android.annotation.SuppressLint("MissingPermission")
    fun locate(ctx: android.content.Context, cb: (Place?) -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val ok = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!ok) { cb(null); return }
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)
        fun finish(loc: android.location.Location?) {
            if (loc == null) { main.post { cb(null) }; return }
            Thread {
                val name = try {
                    @Suppress("DEPRECATION")
                    android.location.Geocoder(ctx).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
                        ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
                } catch (_: Exception) { null }
                main.post { cb(Place(name ?: "My location", loc.latitude, loc.longitude)) }
            }.start()
        }
        val last = listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER,
            android.location.LocationManager.GPS_PROVIDER)
            .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
            .maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 6 * 3600_000L) { finish(last); return }
        if (android.os.Build.VERSION.SDK_INT >= 30 && lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)) {
            lm.getCurrentLocation(android.location.LocationManager.NETWORK_PROVIDER, null, ctx.mainExecutor) { finish(it ?: last) }
        } else finish(last)
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Thunderstorm"
        else -> "—"
    }
}
