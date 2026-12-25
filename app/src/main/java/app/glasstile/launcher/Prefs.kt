package app.glasstile.launcher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** One pinned tile. [key] is an [AppInfo.key], or [CLOCK]. */
data class Tile(val key: String, val label: String, val size: TileSize) {
    companion object {
        const val CLOCK = "clock"
    }
}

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

    var background: Background
        get() = runCatching { Background.valueOf(store.getString("background", null)!!) }
            .getOrDefault(Background.DEFAULT)
        set(v) = store.edit().putString("background", v.name).apply()

    var askedDefault: Boolean
        get() = store.getBoolean("askedDefault", false)
        set(v) = store.edit().putBoolean("askedDefault", v).apply()

    /** null until the first run has chosen the initial tiles. */
    var tiles: List<Tile>?
        get() = store.getString("tiles", null)?.let(::decodeTiles)
        set(v) = store.edit().putString("tiles", encodeTiles(v.orEmpty())).apply()

    companion object {
        fun encodeTiles(tiles: List<Tile>): String = JSONArray().apply {
            tiles.forEach {
                put(JSONObject().put("key", it.key).put("label", it.label).put("size", it.size.name))
            }
        }.toString()

        fun decodeTiles(s: String): List<Tile>? = runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Tile(o.getString("key"), o.getString("label"), TileSize.valueOf(o.getString("size")))
            }
        }.getOrNull()
    }
}
