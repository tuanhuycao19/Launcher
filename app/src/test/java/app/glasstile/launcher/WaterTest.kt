package app.glasstile.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WaterTest {
    private fun layout(): FloatArray {
        val sizes = listOf(
            TileSize.WIDE, TileSize.MEDIUM, TileSize.SMALL, TileSize.SMALL, TileSize.SMALL, TileSize.SMALL,
            TileSize.MEDIUM, TileSize.MEDIUM, TileSize.WIDE, TileSize.SMALL, TileSize.SMALL, TileSize.MEDIUM, TileSize.MEDIUM,
        )
        val unit = (411f - 24 - 15) / 4
        return GridPacker.pack(sizes, 4).flatMapIndexed { i, c ->
            val l = 12 + c.col * (unit + 5)
            val t = 11 + c.row * (unit + 5)
            listOf(l, t, l + unit * sizes[i].w + 5 * (sizes[i].w - 1), t + unit * sizes[i].h + 5 * (sizes[i].h - 1))
        }.toFloatArray()
    }

    @Test
    fun runsThroughTheGapsAndDrainsAway() {
        val sim = WaterSim(411f, 891f, seed = 4)
        sim.tiles = layout()
        val painter = WaterPainter(sim, WaterView.redLow)
        val back = Backdrop.paintDefault(painter.w, painter.h)
        painter.behind = IntArray(painter.w * painter.h).also { back.getPixels(it, 0, painter.w, 0, 0, painter.w, painter.h) }
        var passed = false
        val wet = HashSet<Int>()
        var ms = 0L
        var simUs = 0L
        var frames = 0
        for (f in 1..60 * 20) {
            if (f == 60 * 7) sim.pouring = false
            val t0 = System.nanoTime()
            sim.advance(1 / 60f)
            simUs += (System.nanoTime() - t0) / 1000
            painter.paint()
            ms += (System.nanoTime() - t0) / 1000
            frames++
            for (i in 0 until sim.count) {
                assertTrue(sim.x[i].isFinite() && sim.y[i].isFinite())
                for (t in sim.tiles.indices step 4) {
                    val inside = sim.x[i] > sim.tiles[t] + 1 && sim.x[i] < sim.tiles[t + 2] - 1 &&
                        sim.y[i] > sim.tiles[t + 1] + 1 && sim.y[i] < sim.tiles[t + 3] - 1
                    assertTrue("in a tile at frame $f", !inside)
                }
                if (sim.y[i] > 880) passed = true
                // Around the middle column, just above each row of tiles.
                if (sim.x[i] in 150f..260f) listOf(202, 398, 595, 791, 880).forEachIndexed { n, yy -> if (sim.y[i] in yy - 6f..yy + 8f) wet += n }
            }
            if (f in listOf(60, 120, 240, 400, 540)) save(back, painter, sim, "water_$f")
            if (f % 60 == 0) println("water t=${f / 60} n=${sim.count} wet=$wet")
            if (sim.finished) break
        }
        println("water ${ms / frames} us per frame, ${simUs / frames} of it simulation, $frames frames")
        assertTrue(passed)
        assertTrue(sim.finished)
        assertTrue("left: ${sim.count}", sim.count < 60)
        // Every gap got wet, not just the edges of the screen.
        assertTrue("gaps: $wet", wet.size == 5)
    }

    private fun save(back: Bitmap, p: WaterPainter, sim: WaterSim, name: String) {
        val k = 2.4f
        val out = Bitmap.createBitmap((411 * k).toInt(), (891 * k).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val all = android.graphics.RectF(0f, 0f, out.width.toFloat(), out.height.toFloat())
        val smooth = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(back, null, all, smooth)
        val tile = android.graphics.Paint().apply { color = 0xFF2A5590.toInt() }
        for (t in sim.tiles.indices step 4) c.drawRect(sim.tiles[t] * k, sim.tiles[t + 1] * k, sim.tiles[t + 2] * k, sim.tiles[t + 3] * k, tile)
        val water = Bitmap.createBitmap(p.w, p.h, Bitmap.Config.ARGB_8888)
        water.copyPixelsFromBuffer(java.nio.IntBuffer.wrap(p.pixels))
        c.drawBitmap(water, null, all, smooth)
        File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
