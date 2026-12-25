package app.glasstile.launcher

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class City(val name: String, val region: String, val lat: Double, val lon: Double) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("region", region).put("lat", lat).put("lon", lon)

    companion object {
        fun fromJson(o: JSONObject) =
            City(o.getString("name"), o.optString("region"), o.getDouble("lat"), o.getDouble("lon"))
    }
}

data class Weather(val temp: Int, val code: Int, val isDay: Boolean, val max: Int, val min: Int, val at: Long) {
    fun toJson(): JSONObject = JSONObject().put("temp", temp).put("code", code).put("isDay", isDay)
        .put("max", max).put("min", min).put("at", at)

    /** WMO weather codes, grouped. */
    val icon: String
        get() = when (code) {
            0, 1 -> if (isDay) "☀️" else "🌙"
            2 -> if (isDay) "⛅" else "☁️"
            3 -> "☁️"
            45, 48 -> "🌫️"
            in 51..57 -> "🌦️"
            in 61..67, in 80..82 -> "🌧️"
            in 71..77, 85, 86 -> "❄️"
            in 95..99 -> "⛈️"
            else -> "☁️"
        }

    val text: Int
        get() = when (code) {
            0, 1 -> R.string.weather_clear
            2 -> R.string.weather_partly
            3 -> R.string.weather_cloudy
            45, 48 -> R.string.weather_fog
            in 51..57 -> R.string.weather_drizzle
            in 61..67, in 80..82 -> R.string.weather_rain
            in 71..77, 85, 86 -> R.string.weather_snow
            in 95..99 -> R.string.weather_storm
            else -> R.string.weather_cloudy
        }

    companion object {
        fun fromJson(o: JSONObject) = Weather(
            o.getInt("temp"), o.getInt("code"), o.getBoolean("isDay"), o.getInt("max"), o.getInt("min"), o.getLong("at"),
        )
    }
}

/** Open-Meteo: free, no key. Only the chosen city's position is sent. Call off the main thread. */
object WeatherApi {
    fun search(name: String): List<City> = parseCities(
        get(
            "https://geocoding-api.open-meteo.com/v1/search?count=10&language=vi&format=json&name=" +
                URLEncoder.encode(name, "UTF-8"),
        ),
    )

    fun fetch(city: City): Weather = parseWeather(
        get(
            String.format(
                Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                    "&current=temperature_2m,weather_code,is_day" +
                    "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto",
                city.lat, city.lon,
            ),
        ),
        System.currentTimeMillis(),
    )

    fun parseCities(json: String): List<City> {
        val a = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            val region = listOf(o.optString("admin1"), o.optString("country")).filter { s -> s.isNotEmpty() }
            City(o.getString("name"), region.joinToString(", "), o.getDouble("latitude"), o.getDouble("longitude"))
        }
    }

    fun parseWeather(json: String, at: Long): Weather {
        val o = JSONObject(json)
        val now = o.getJSONObject("current")
        val day = o.getJSONObject("daily")
        fun round(d: Double) = Math.round(d).toInt()
        return Weather(
            round(now.getDouble("temperature_2m")), now.getInt("weather_code"), now.getInt("is_day") == 1,
            round(day.getJSONArray("temperature_2m_max").getDouble(0)),
            round(day.getJSONArray("temperature_2m_min").getDouble(0)), at,
        )
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }
}
