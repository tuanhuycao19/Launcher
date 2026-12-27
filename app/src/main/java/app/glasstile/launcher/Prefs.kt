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

    /** Show the Vietnamese lunar date on the clock and calendar tiles. */
    var lunar: Boolean
        get() = store.getBoolean("lunar", true)
        set(v) = store.edit().putBoolean("lunar", v).apply()

    /** Our own swipe up from the bottom edge, see [EdgeGestures]. */
    var homeGesture: Boolean
        get() = store.getBoolean("homeGesture", false)
        set(v) = store.edit().putBoolean("homeGesture", v).apply()

    /** Our own swipe in from the sides. */
    var backGesture: Boolean
        get() = store.getBoolean("backGesture", false)
        set(v) = store.edit().putBoolean("backGesture", v).apply()

    /** Show the bar with the Start button. */
    var startBar: Boolean
        get() = store.getBoolean("startBar", true)
        set(v) = store.edit().putBoolean("startBar", v).apply()

    /** Show the drop beside the Start button. */
    var waterButton: Boolean
        get() = store.getBoolean("waterButton", true)
        set(v) = store.edit().putBoolean("waterButton", v).apply()

    /** Percent of the normal speed. */
    var waterSpeed: Int
        get() = store.getInt("waterSpeed", 100)
        set(v) = store.edit().putInt("waterSpeed", v).apply()

    /** End each shower with a flood that takes the icons, which then come back. */
    var waterFlood: Boolean
        get() = store.getBoolean("waterFlood", true)
        set(v) = store.edit().putBoolean("waterFlood", v).apply()

    /** How much water bends the tiles, 0..100. */
    var waterBend: Int
        get() = store.getInt("waterBend", 60)
        set(v) = store.edit().putInt("waterBend", v).apply()

    /** Show the tiles on Start under group headings, see [Groups]. */
    var autoGroup: Boolean
        get() = store.getBoolean("autoGroup", true)
        set(v) = store.edit().putBoolean("autoGroup", v).apply()

    /** The user's own words for some groups, by group id. */
    var groupWords: Map<String, List<String>>
        get() = runCatching {
            val o = JSONObject(store.getString("groupWords", "{}")!!)
            o.keys().asSequence().associateWith { Groups.parse(o.getString(it)) }
        }.getOrDefault(emptyMap())
        set(v) = store.edit().putString("groupWords", JSONObject(v.mapValues { it.value.joinToString(", ") }).toString()).apply()

    var groupSetup: GroupSetup
        get() = store.getString("groupSetup", null)
            ?.let { runCatching { GroupSetup.fromJson(JSONObject(it)) }.getOrNull() } ?: GroupSetup()
        set(v) = store.edit().putString("groupSetup", v.toJson().toString()).apply()

    /** The Start button opens the floating [StartMenu] instead of the full app list. */
    var startMenu: Boolean
        get() = store.getBoolean("startMenu", true)
        set(v) = store.edit().putBoolean("startMenu", v).apply()

    /** Show the app list as a grid instead of one app per line. */
    var appGrid: Boolean
        get() = store.getBoolean("appGrid", false)
        set(v) = store.edit().putBoolean("appGrid", v).apply()

    /** Show the most used apps above the list. Turning it off forgets what was counted. */
    var frequent: Boolean
        get() = store.getBoolean("frequent", true)
        set(v) {
            store.edit().putBoolean("frequent", v).apply()
            if (!v) store.edit().remove("usage").apply()
        }

    var usage: Usage
        get() = Usage.decode(store.getString("usage", null))
        set(v) = store.edit().putString("usage", v.encode()).apply()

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
