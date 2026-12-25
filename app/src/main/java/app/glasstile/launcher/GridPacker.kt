package app.glasstile.launcher

/** Tile sizes, in grid units. */
enum class TileSize(val w: Int, val h: Int) {
    SMALL(1, 1), MEDIUM(2, 2), WIDE(4, 2), LARGE(4, 4);

    /** Same order as Windows Phone's resize button. */
    fun next() = when (this) {
        MEDIUM -> SMALL
        SMALL -> WIDE
        WIDE, LARGE -> MEDIUM
    }
}

data class Cell(val col: Int, val row: Int)

/** Places tiles, in order, in the first free spot (top to bottom, left to right). */
object GridPacker {
    fun pack(sizes: List<TileSize>, columns: Int): List<Cell> {
        val rows = ArrayList<BooleanArray>()
        fun row(i: Int): BooleanArray {
            while (rows.size <= i) rows.add(BooleanArray(columns))
            return rows[i]
        }

        fun fits(c: Int, r: Int, s: TileSize): Boolean {
            for (y in r until r + s.h) for (x in c until c + s.w) if (row(y)[x]) return false
            return true
        }
        return sizes.map { s ->
            require(s.w <= columns)
            var r = 0
            var found: Cell? = null
            while (found == null) {
                for (c in 0..columns - s.w) {
                    if (fits(c, r, s)) {
                        found = Cell(c, r)
                        break
                    }
                }
                r++
            }
            for (y in found.row until found.row + s.h) row(y).fill(true, found.col, found.col + s.w)
            found
        }
    }

    /** The first row boundary at or below tile [index] that cuts through no other tile. */
    fun rowBelow(cells: List<Cell>, sizes: List<TileSize>, index: Int): Int {
        var row = cells[index].row + sizes[index].h
        while (true) {
            val cut = cells.indices.filter { cells[it].row < row && cells[it].row + sizes[it].h > row }
            row = cut.maxOfOrNull { cells[it].row + sizes[it].h } ?: return row
        }
    }
}
