package app.glasstile.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * One tile: an app ([AppInfo.key]), an app shortcut, a folder of tiles, an Android widget, or one
 * of the built-in live tiles. [color] overrides the common accent; [data] is the date of a countdown;
 * [group] the group on Start it was put in by hand.
 */
data class Tile(
    val key: String,
    val label: String,
    val size: TileSize,
    val children: List<Tile> = emptyList(),
    val color: Int? = null,
    val data: String? = null,
    val group: String? = null,
) {
    val isFolder get() = key.startsWith(FOLDER)
    val isShortcut get() = key.startsWith(SHORTCUT)

    /** Folders hold apps and shortcuts only. */
    val canJoinFolder get() = !isFolder && !isBuiltIn && widgetId == null

    /** Drawn by the launcher itself. */
    val isBuiltIn get() = key in BUILT_IN || isCountdown || switch != null
    val switch: Switch? get() = Switch.entries.firstOrNull { key == switchKey(it) }
    val isCountdown get() = key.startsWith(COUNTDOWN)
    val widgetId: Int? get() = if (key.startsWith(WIDGET)) key.substringAfter(':').toIntOrNull() else null

    /** What the resize button does. Tiles with much to show also come in LARGE. */
    fun nextSize(): TileSize = when {
        widgetId != null -> when (size) {
            TileSize.MEDIUM -> TileSize.WIDE
            TileSize.WIDE -> TileSize.LARGE
            else -> TileSize.MEDIUM
        }
        size == TileSize.WIDE && (key == CALENDAR || key == PHOTOS) -> TileSize.LARGE
        else -> size.next()
    }

    companion object {
        const val CLOCK = "clock"
        const val CALENDAR = "calendar"
        const val WEATHER = "weather"
        const val MUSIC = "music"
        const val PHOTOS = "photos"
        private val BUILT_IN = setOf(CLOCK, CALENDAR, WEATHER, MUSIC, PHOTOS)
        private const val WIDGET = "widget:"
        private const val COUNTDOWN = "countdown:"

        fun countdown(label: String, date: Countdown) =
            Tile(COUNTDOWN + java.util.UUID.randomUUID(), label, TileSize.MEDIUM, data = date.encode())
        private const val FOLDER = "folder:"
        private const val SHORTCUT = "shortcut:"

        fun folder(label: String, size: TileSize, children: List<Tile>) =
            Tile(FOLDER + java.util.UUID.randomUUID(), label, size, children)

        fun switchKey(s: Switch) = "switch:" + s.name.lowercase(java.util.Locale.ROOT)

        fun widgetKey(id: Int) = "$WIDGET$id"

        fun shortcutKey(id: ShortcutId) = "$SHORTCUT${id.packageName}/${id.id}#${id.userSerial}"

        fun encode(tiles: List<Tile>): JSONArray = JSONArray().apply {
            tiles.forEach {
                val o = JSONObject().put("key", it.key).put("label", it.label).put("size", it.size.name)
                if (it.isFolder) o.put("children", encode(it.children))
                it.color?.let { c -> o.put("color", c) }
                it.data?.let { d -> o.put("data", d) }
                it.group?.let { g -> o.put("group", g) }
                put(o)
            }
        }

        /** Throws if the data is malformed. */
        fun decode(a: JSONArray): List<Tile> = (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Tile(
                o.getString("key"), o.getString("label"), TileSize.valueOf(o.getString("size")),
                o.optJSONArray("children")?.let(::decode).orEmpty(),
                if (o.has("color")) o.getInt("color") else null,
                if (o.has("data")) o.getString("data") else null,
                if (o.has("group")) o.getString("group") else null,
            )
        }
    }
}

/** Identifies a shortcut an app publishes, such as "New tab". */
data class ShortcutId(val packageName: String, val id: String, val userSerial: Long) {
    companion object {
        fun parse(tile: Tile): ShortcutId? {
            if (!tile.isShortcut) return null
            // Ids are free text and may hold '/' or '#', so cut at the first and the last one.
            val s = tile.key.substringAfter(':')
            val serial = s.substringAfterLast('#').toLongOrNull() ?: return null
            return ShortcutId(s.substringBefore('/'), s.substringAfter('/').substringBeforeLast('#'), serial)
        }
    }
}

/** Every tile, with folders replaced by what they hold. */
fun List<Tile>.flatten(): List<Tile> = flatMap { if (it.isFolder) it.children else listOf(it) }

/** Drops matching tiles, also inside folders. A folder left with one tile becomes that tile. */
fun List<Tile>.prune(match: (Tile) -> Boolean): List<Tile> = flatMap { t ->
    when {
        t.isFolder -> {
            val rest = t.children.filterNot(match)
            if (rest.size > 1) listOf(t.copy(children = rest)) else rest
        }
        match(t) -> emptyList()
        else -> listOf(t)
    }
}
