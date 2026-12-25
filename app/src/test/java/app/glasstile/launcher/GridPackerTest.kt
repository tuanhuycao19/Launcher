package app.glasstile.launcher

import app.glasstile.launcher.TileSize.MEDIUM
import app.glasstile.launcher.TileSize.SMALL
import app.glasstile.launcher.TileSize.WIDE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class GridPackerTest {
    @Test
    fun smallTilesFillTheGapBesideAMedium() {
        assertEquals(
            listOf(Cell(0, 0), Cell(2, 0), Cell(3, 0), Cell(2, 1), Cell(0, 2)),
            GridPacker.pack(listOf(MEDIUM, SMALL, SMALL, SMALL, WIDE), 4),
        )
    }

    @Test
    fun neverOverlapsOrLeavesTheGrid() {
        val rnd = Random(1)
        repeat(300) {
            val columns = if (it % 2 == 0) 4 else 6
            val sizes = List(rnd.nextInt(40)) { TileSize.entries[rnd.nextInt(3)] }
            val seen = HashSet<Cell>()
            GridPacker.pack(sizes, columns).forEachIndexed { i, c ->
                for (x in c.col until c.col + sizes[i].w) for (y in c.row until c.row + sizes[i].h) {
                    assertTrue(x < columns)
                    assertTrue(seen.add(Cell(x, y)))
                }
            }
        }
    }

    @Test
    fun folderBandNeverCutsThroughATile() {
        // The small folder ends at row 1, but its medium neighbour reaches row 2.
        val sizes = listOf(SMALL, MEDIUM, WIDE)
        assertEquals(2, GridPacker.rowBelow(GridPacker.pack(sizes, 4), sizes, 0))
    }
}
