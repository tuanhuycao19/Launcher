package app.glasstile.launcher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

enum class Background { DEFAULT, PICTURE, SYSTEM }

class Prefs(context: Context) {
    val store: SharedPreferences = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    var accent: Int
        get() = store.getInt("accent", 0xFF1BA1E2.toInt())
        set(v) = store.edit().putInt("accent", v).apply()

    /** Strength of the accent tint over the glass, 0..100. */
    var opacity: Int
        get() = store.getInt("opacity", 30)
        set(v) = store.edit().putInt("opacity", v).apply()

    /** Frosted blur strength, 0..100. */
    var blur: Int
        get() = store.getInt("blur", 45)
        set(v) = store.edit().putInt("blur", v).apply()

    var corner: Int
        get() = store.getInt("corner", 0)
        set(v) = store.edit().putInt("corner", v).apply()

    var columns: Int
        get() = store.getInt("columns", 4)
        set(v) = store.edit().putInt("columns", v).apply()

    var whiteIcons: Boolean
        get() = store.getBoolean("whiteIcons", true)
        set(v) = store.edit().putBoolean("whiteIcons", v).apply()

    /** Pulling Start down opens the app search. */
    var swipeSearch: Boolean
        get() = store.getBoolean("swipeSearch", true)
        set(v) = store.edit().putBoolean("swipeSearch", v).apply()

    /** Take the accent from the background picture. */
    var autoAccent: Boolean
        get() = store.getBoolean("autoAccent", false)
        set(v) = store.edit().putBoolean("autoAccent", v).apply()

    /** Apps left out of the list: [AppInfo.key] to label. */
    var hidden: Map<String, String>
        get() = runCatching {
            val o = JSONObject(store.getString("hidden", "{}")!!)
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
        set(v) = store.edit().putString("hidden", JSONObject(v).toString()).apply()

    var city: City?
        get() = store.getString("city", null)?.let { runCatching { City.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = store.edit().putString("city", v?.toJson()?.toString()).apply()

    var weather: Weather?
        get() = store.getString("weather", null)?.let { runCatching { Weather.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = store.edit().putString("weather", v?.toJson()?.toString()).apply()

    var background: Background
        get() = runCatching { Background.valueOf(store.getString("background", null)!!) }
            .getOrDefault(Background.DEFAULT)
        set(v) = store.edit().putString("background", v.name).apply()

    var askedDefault: Boolean
        get() = store.getBoolean("askedDefault", false)
        set(v) = store.edit().putBoolean("askedDefault", v).apply()

    /** null until the first run has chosen the initial tiles. */
    var tiles: List<Tile>?
        get() = store.getString("tiles", null)?.let { runCatching { Tile.decode(JSONArray(it)) }.getOrNull() }
        set(v) = store.edit().putString("tiles", Tile.encode(v.orEmpty()).toString()).apply()
}
