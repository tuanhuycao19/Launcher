package app.glasstile.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Saves the layout, the look and the chosen picture as one JSON file. */
class Backup private constructor(private val json: JSONObject, val tiles: List<Tile>, private val picture: ByteArray?) {

    fun restore(context: Context, prefs: Prefs) {
        val s = json.getJSONObject("settings")
        picture?.let { Backdrop.pictureFile(context).writeBytes(it) }
        prefs.accent = s.optInt("accent", prefs.accent) or (0xFF shl 24)
        prefs.opacity = s.optInt("opacity", prefs.opacity).coerceIn(0, 100)
        prefs.blur = s.optInt("blur", prefs.blur).coerceIn(0, 100)
        prefs.corner = s.optInt("corner", prefs.corner).coerceIn(0, 28)
        prefs.columns = if (s.optInt("columns", prefs.columns) == 6) 6 else 4
        prefs.whiteIcons = s.optBoolean("whiteIcons", prefs.whiteIcons)
        prefs.swipeSearch = s.optBoolean("swipeSearch", prefs.swipeSearch)
        val bg = runCatching { Background.valueOf(s.getString("background")) }.getOrDefault(Background.DEFAULT)
        prefs.background = if (bg == Background.PICTURE && picture == null) Background.DEFAULT else bg
        prefs.autoAccent = s.optBoolean("autoAccent", prefs.autoAccent)
        s.optJSONObject("hidden")?.let { h -> prefs.hidden = h.keys().asSequence().associateWith { h.getString(it) } }
        s.optJSONObject("city")?.let {
            prefs.city = runCatching { City.fromJson(it) }.getOrNull()
            prefs.weather = null
        }
        prefs.startBar = s.optBoolean("startBar", prefs.startBar)
        prefs.waterButton = s.optBoolean("waterButton", prefs.waterButton)
        prefs.waterSpeed = s.optInt("waterSpeed", prefs.waterSpeed).coerceIn(30, 200)
        prefs.waterFlood = s.optBoolean("waterFlood", prefs.waterFlood)
        prefs.waterBend = s.optInt("waterBend", prefs.waterBend).coerceIn(0, 100)
        prefs.autoGroup = s.optBoolean("autoGroup", prefs.autoGroup)
        s.optJSONObject("groupSetup")?.let { o -> runCatching { GroupSetup.fromJson(o) }.onSuccess { prefs.groupSetup = it } }
        s.optJSONObject("groupWords")?.let { o ->
            prefs.groupWords = o.keys().asSequence().associateWith { Groups.parse(o.getString(it)) }
        }
        prefs.startMenu = s.optBoolean("startMenu", prefs.startMenu)
        prefs.appGrid = s.optBoolean("appGrid", prefs.appGrid)
        prefs.lunar = s.optBoolean("lunar", prefs.lunar)
        prefs.frequent = s.optBoolean("frequent", prefs.frequent)
        prefs.tiles = tiles
    }

    companion object {
        private const val FORMAT = "glass-tiles-backup"

        fun create(context: Context, prefs: Prefs): String {
            val settings = JSONObject()
                .put("accent", prefs.accent).put("opacity", prefs.opacity).put("blur", prefs.blur)
                .put("corner", prefs.corner).put("columns", prefs.columns).put("whiteIcons", prefs.whiteIcons)
                .put("swipeSearch", prefs.swipeSearch).put("background", prefs.background.name)
                .put("startBar", prefs.startBar).put("waterButton", prefs.waterButton).put("waterSpeed", prefs.waterSpeed).put("waterBend", prefs.waterBend).put("waterFlood", prefs.waterFlood).put("autoGroup", prefs.autoGroup).put("groupSetup", prefs.groupSetup.toJson())
                .put("groupWords", JSONObject(prefs.groupWords.mapValues { it.value.joinToString(", ") }))
                .put("startMenu", prefs.startMenu).put("appGrid", prefs.appGrid).put("lunar", prefs.lunar).put("frequent", prefs.frequent)
                .put("autoAccent", prefs.autoAccent).put("hidden", JSONObject(prefs.hidden))
                .put("city", prefs.city?.toJson())
            // Android ties widgets to this installation, so they cannot be carried over.
            val tiles = prefs.tiles.orEmpty().filter { it.widgetId == null }
            val out = JSONObject().put("format", FORMAT).put("version", 1)
                .put("settings", settings).put("tiles", Tile.encode(tiles))
            val picture = Backdrop.pictureFile(context)
            if (prefs.background == Background.PICTURE && picture.exists()) {
                out.put("picture", Base64.encodeToString(picture.readBytes(), Base64.NO_WRAP))
            }
            return out.toString()
        }

        /** Checks the whole file before anything is changed; null if it is not a usable backup. */
        fun parse(text: String): Backup? = runCatching {
            val o = JSONObject(text)
            require(o.getString("format") == FORMAT && o.getInt("version") == 1)
            o.getJSONObject("settings")
            val tiles = Tile.decode(o.getJSONArray("tiles") as JSONArray)
            val picture = o.optString("picture").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.DEFAULT) }
            if (picture != null) {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(picture, 0, picture.size, size)
                require(size.outWidth > 0)
            }
            Backup(o, tiles, picture)
        }.getOrNull()
    }
}
