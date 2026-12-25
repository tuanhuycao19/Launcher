package app.glasstile.launcher

import org.json.JSONArray
import org.json.JSONObject

/** One tile: an app ([AppInfo.key]), an app shortcut, a folder of tiles, or the clock. */
data class Tile(val key: String, val label: String, val size: TileSize, val children: List<Tile> = emptyList()) {
    val isFolder get() = key.startsWith(FOLDER)
    val isShortcut get() = key.startsWith(SHORTCUT)

    /** Folders hold apps and shortcuts only. */
    val canJoinFolder get() = !isFolder && key != CLOCK

    companion object {
        const val CLOCK = "clock"
        private const val FOLDER = "folder:"
        private const val SHORTCUT = "shortcut:"

        fun folder(label: String, size: TileSize, children: List<Tile>) =
            Tile(FOLDER + java.util.UUID.randomUUID(), label, size, children)

        fun shortcutKey(id: ShortcutId) = "$SHORTCUT${id.packageName}/${id.id}#${id.userSerial}"

        fun encode(tiles: List<Tile>): JSONArray = JSONArray().apply {
            tiles.forEach {
                val o = JSONObject().put("key", it.key).put("label", it.label).put("size", it.size.name)
                if (it.isFolder) o.put("children", encode(it.children))
                put(o)
            }
        }

        /** Throws if the data is malformed. */
        fun decode(a: JSONArray): List<Tile> = (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Tile(
                o.getString("key"), o.getString("label"), TileSize.valueOf(o.getString("size")),
                o.optJSONArray("children")?.let(::decode).orEmpty(),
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
