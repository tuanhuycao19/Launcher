package app.glasstile.launcher

import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Water poured over the tiles: a particle fluid (double density relaxation, after Clavet et al.)
 * that collides with the tiles, so it can only run through the gaps between them.
 *
 * Lengths are in dp, times in seconds. Not thread safe.
 */
class WaterSim(val width: Float, val height: Float, seed: Long = System.nanoTime()) {
    /** Tiles as left, top, right, bottom. */
    var tiles = FloatArray(0)
        private set

    /** The soft edges, one for each of [tiles]. */
    var soft: List<SoftTile> = emptyList()
        private set
    private val softById = HashMap<Any, SoftTile>()

    /** How far tiles give way, 0..1. */
    var softness = 1f
    private var deepest = 0f

    /** [ids] tell which tile is which when the page scrolls and the list changes. */
    fun setTiles(edges: FloatArray, ids: List<Any>) {
        tiles = edges
        soft = ids.mapIndexed { i, id ->
            val w = edges[i * 4 + 2] - edges[i * 4]
            val h = edges[i * 4 + 3] - edges[i * 4 + 1]
            softById[id]?.takeIf { it.fits(w, h) } ?: SoftTile(w, h).also { softById[id] = it }
        }
    }
    var corner = 0f

    /** Sideways pull from tilting the phone, -1..1. */
    var tilt = 0f
    var pouring = true
    var count = 0
        private set
    var time = 0f
        private set

    val x = FloatArray(MAX)
    val y = FloatArray(MAX)
    val vx = FloatArray(MAX)
    val vy = FloatArray(MAX)
    private val px = FloatArray(MAX)
    private val py = FloatArray(MAX)
    private val run = FloatArray(MAX) // Which way it runs along a tile's top.
    private val wall = ByteArray(MAX) // Side on which it slides down a tile: -1, 0 or 1.
    private val rnd = Random(seed)
    private var owed = 0f

    private val cols = (width / H).toInt() + 3
    private val rows = ((height + 2 * ABOVE) / H).toInt() + 3
    private val cellStart = IntArray(cols * rows + 1)
    private val cellOf = IntArray(MAX)
    private val sorted = IntArray(MAX)
    private val near = IntArray(NEAR)
    private val nearQ = FloatArray(NEAR)
    private var debt = 0f
    private var stopped = 0f

    /** True once the water is gone. A few drops always linger, so there is a time limit. */
    val finished get() = !pouring && ((count == 0 && deepest < 0.15f) || stopped > LINGER)

    /** Falls to 0 over the last second. */
    val opacity get() = ((LINGER - stopped) / 1f).coerceIn(0f, 1f)

    fun advance(seconds: Float) {
        debt = min(debt + seconds, 6 * DT) // A slow phone gets slow motion, not an explosion.
        while (debt >= DT) {
            debt -= DT
            step()
        }
    }

    private fun step() {
        time += DT
        if (pouring) pour() else stopped += DT
        val gx = tilt * GRAVITY * 0.7f
        for (i in 0 until count) {
            vx[i] += gx * DT
            vy[i] += GRAVITY * DT
        }
        index() // Also counts particles that were just added or removed.
        smoothSpeeds()
        for (i in 0 until count) {
            px[i] = x[i]
            py[i] = y[i]
            val s = sqrt(vx[i] * vx[i] + vy[i] * vy[i])
            if (s > MAX_SPEED) {
                vx[i] *= MAX_SPEED / s
                vy[i] *= MAX_SPEED / s
            }
            x[i] += vx[i] * DT
            y[i] += vy[i] * DT
        }
        index()
        relax()
        var i = 0
        while (i < count) {
            collide(i)
            vx[i] = (x[i] - px[i]) / DT
            vy[i] = (y[i] - py[i]) / DT
            touchTiles(i)
            if (y[i] > height + 12) remove(i) else i++
        }
        deepest = 0f
        // Tiles firm up once the tap is closed, and push the last water out.
        val give = softness * (1 - stopped / 2.5f).coerceIn(0f, 1f)
        for (s in soft) deepest = max(deepest, s.move(DT, give))
    }

    /** A few uneven streams that wander and swell. */
    private fun pour() {
        val strength = min(1f, time / 0.4f)
        owed += RATE * strength * DT
        while (owed >= 1 && count < MAX) {
            owed--
            val s = rnd.nextInt(STREAMS)
            val center = width * ((s + 0.5f) / STREAMS + 0.09f * sin(time * (0.7f + 0.23f * s) + s * 2.1f))
            val i = count++
            x[i] = (center + rnd.nextGaussian().toFloat() * 7).coerceIn(2f, width - 2)
            y[i] = -4 - rnd.nextFloat() * 14
            vx[i] = rnd.nextGaussian().toFloat() * 20
            vy[i] = 170 + rnd.nextFloat() * 60
            run[i] = if (rnd.nextBoolean()) 1f else -1f
            wall[i] = 0
        }
        owed = min(owed, 4f)
    }

    private fun remove(i: Int) {
        val l = --count
        x[i] = x[l]; y[i] = y[l]; px[i] = px[l]; py[i] = py[l]
        vx[i] = vx[l]; vy[i] = vy[l]; run[i] = run[l]; wall[i] = wall[l]
    }

    // ---- Neighbours ---------------------------------------------------------------------------

    private fun col(v: Float) = (v / H).toInt().coerceIn(0, cols - 3) + 1
    private fun row(v: Float) = ((v + ABOVE) / H).toInt().coerceIn(0, rows - 3) + 1

    private fun index() {
        cellStart.fill(0)
        for (i in 0 until count) {
            val c = row(y[i]) * cols + col(x[i])
            cellOf[i] = c
            cellStart[c + 1]++
        }
        for (c in 1..cols * rows) cellStart[c] += cellStart[c - 1]
        for (i in count - 1 downTo 0) sorted[--cellStart[cellOf[i] + 1]] = i
        // cellStart[c + 1] now is where cell c begins.
    }

    private fun begin(c: Int) = cellStart[c + 1]
    private fun end(c: Int) = if (c + 2 <= cols * rows) cellStart[c + 2] else count

    /** Fills [near] with the neighbours of [i] after [i] in number, or all of them. */
    private fun neighbours(i: Int, all: Boolean): Int {
        var n = 0
        val c0 = cellOf[i]
        val xi = x[i]
        val yi = y[i]
        for (dr in -1..1) for (dc in -1..1) {
            val c = c0 + dr * cols + dc
            for (k in begin(c) until end(c)) {
                val j = sorted[k]
                if (j == i || (!all && j < i)) continue
                val dx = x[j] - xi
                val dy = y[j] - yi
                val d2 = dx * dx + dy * dy
                if (d2 < H * H) {
                    if (n == NEAR) return n
                    near[n] = j
                    nearQ[n++] = sqrt(d2) / H
                }
            }
        }
        return n
    }

    // ---- Fluid --------------------------------------------------------------------------------

    /** Viscosity: neighbours moving towards each other settle on a common speed. */
    private fun smoothSpeeds() {
        for (i in 0 until count) {
            val n = neighbours(i, false)
            for (k in 0 until n) {
                val j = near[k]
                val w = (1 - nearQ[k]) * VISCOSITY
                val dx = (vx[j] - vx[i]) * w
                val dy = (vy[j] - vy[i]) * w
                vx[i] += dx; vy[i] += dy
                vx[j] -= dx; vy[j] -= dy
            }
        }
    }

    /** Pushes crowded particles apart and pulls sparse ones together, which gives drops and strands. */
    private fun relax() {
        for (i in 0 until count) {
            val n = neighbours(i, true)
            var density = 0f
            var close = 0f
            for (k in 0 until n) {
                val w = 1 - nearQ[k]
                density += w * w
                close += w * w * w
            }
            val p = STIFF * (density - REST)
            val pn = STIFF_NEAR * close
            var mx = 0f
            var my = 0f
            for (k in 0 until n) {
                val j = near[k]
                val q = nearQ[k]
                val w = 1 - q
                val push = (DT * DT * (p * w + pn * w * w)).coerceIn(-0.25f, 0.5f) * 0.5f
                var dx = x[j] - x[i]
                var dy = y[j] - y[i]
                val d = q * H
                if (d < 0.001f) {
                    dx = rnd.nextFloat() - 0.5f
                    dy = rnd.nextFloat() - 0.5f
                } else {
                    dx /= d
                    dy /= d
                }
                x[j] += dx * push
                y[j] += dy * push
                mx -= dx * push
                my -= dy * push
            }
            x[i] += mx
            y[i] += my
        }
    }

    // ---- Tiles --------------------------------------------------------------------------------

    private var nx = 0f
    private var ny = 0f

    /** Which edge the last [distance] was measured to, and how far along it. */
    private var edge: SoftTile.Edge? = null
    private var along = 0f

    /** Whether a point lies more than [depth] inside tile number [n], dents included. */
    fun covers(n: Int, ax: Float, ay: Float, depth: Float) = distance(n * 4, ax, ay) < -depth

    /** Distance to a rounded, dented tile, negative inside; sets the outward normal. */
    private fun distance(t: Int, ax: Float, ay: Float): Float {
        val cx = (tiles[t] + tiles[t + 2]) / 2
        val cy = (tiles[t + 1] + tiles[t + 3]) / 2
        val r = corner
        val dx = abs(ax - cx) - (tiles[t + 2] - tiles[t]) / 2 + r
        val dy = abs(ay - cy) - (tiles[t + 3] - tiles[t + 1]) / 2 + r
        val sx = if (ax < cx) -1f else 1f
        val sy = if (ay < cy) -1f else 1f
        val s = soft[t / 4]
        edge = null
        if (dx > 0 && dy > 0) {
            val d = sqrt(dx * dx + dy * dy)
            nx = sx * dx / d
            ny = sy * dy / d
            return d - r
        }
        if (dx > dy) {
            val e = if (sx < 0) s.left else s.right
            edge = e
            along = ay - tiles[t + 1]
            val slope = e.slope(along)
            val k = 1 / sqrt(1 + slope * slope)
            nx = sx * k
            ny = slope * k
            return dx - r + e.at(along)
        }
        val e = if (sy < 0) s.top else s.bottom
        edge = e
        along = ax - tiles[t]
        val slope = e.slope(along)
        val k = 1 / sqrt(1 + slope * slope)
        nx = slope * k
        ny = sy * k
        return dy - r + e.at(along)
    }

    private fun collide(i: Int) {
        if (x[i] < SKIN) x[i] = SKIN + rnd.nextFloat() * 0.1f
        if (x[i] > width - SKIN) x[i] = width - SKIN - rnd.nextFloat() * 0.1f
        var t = 0
        while (t < tiles.size) {
            if (x[i] > tiles[t] - SKIN && x[i] < tiles[t + 2] + SKIN && y[i] > tiles[t + 1] - SKIN && y[i] < tiles[t + 3] + SKIN) {
                val d = distance(t, x[i], y[i])
                if (d < SKIN) {
                    // Deep inside only happens when the page moves: do not fling it across the tile.
                    x[i] += nx * (SKIN - d)
                    y[i] += ny * (SKIN - d)
                    if (SKIN - d > 4) {
                        px[i] = x[i]
                        py[i] = y[i]
                    }
                }
            }
            t += 4
        }
    }

    /** Friction and clinging: what makes water follow an edge instead of just falling past it. */
    private fun touchTiles(i: Int) {
        if (x[i] <= SKIN + 0.2f || x[i] >= width - SKIN - 0.2f) {
            run[i] = if (x[i] < width / 2) 1f else -1f
            vy[i] *= 0.992f
        }
        var side = 0
        var t = 0
        while (t < tiles.size) {
            if (x[i] > tiles[t] - REACH && x[i] < tiles[t + 2] + REACH && y[i] > tiles[t + 1] - REACH && y[i] < tiles[t + 3] + REACH) {
                val d = distance(t, x[i], y[i])
                if (d < REACH) {
                    val touching = d < SKIN + 0.4f
                    // Fast water hits harder.
                    if (touching) edge?.press(along, 0.6f + (abs(vx[i]) + abs(vy[i])) / 500)
                    // Wet glass holds on to water.
                    if (!touching) {
                        val pull = CLING * (1 - (d - SKIN) / (REACH - SKIN)) * DT
                        vx[i] -= nx * pull
                        vy[i] -= ny * pull * 0.6f
                    }
                    if (ny < -0.7f && touching) {
                        vx[i] += (run[i] * 900 - vx[i] * 2.6f) * DT
                        if (abs(vx[i]) > 40) run[i] = if (vx[i] > 0) 1f else -1f
                    } else if (abs(nx) > 0.7f && touching) {
                        vy[i] *= 0.985f
                    }
                }
            }
            if (y[i] > tiles[t + 1] && y[i] < tiles[t + 3]) {
                if (x[i] >= tiles[t + 2] - soft[t / 4].limit && x[i] - tiles[t + 2] < BESIDE) side = -1
                else if (x[i] <= tiles[t] + soft[t / 4].limit && tiles[t] - x[i] < BESIDE && (side == 0 || rnd.nextBoolean())) side = 1
            }
            t += 4
        }
        // Past the lower corner of a tile, part of the water turns into the gap below it.
        val old = wall[i].toInt()
        if (old != 0 && side == 0 && vy[i] > 0 && rnd.nextFloat() < 0.55f) {
            run[i] = old.toFloat()
            vx[i] = old * (190 + rnd.nextFloat() * 130)
            vy[i] *= 0.25f
        }
        wall[i] = side.toByte()
    }

    companion object {
        private const val LINGER = 7f
        const val MAX = 2200
        private const val DT = 1f / 120
        private const val GRAVITY = 1250f
        private const val MAX_SPEED = 620f
        private const val RATE = 560f
        private const val STREAMS = 4

        /** How far particles feel each other. */
        private const val H = 6.2f
        private const val ABOVE = 40f
        private const val NEAR = 32
        private const val REST = 2.6f
        private const val STIFF = 520f
        private const val STIFF_NEAR = 1500f
        private const val VISCOSITY = 0.06f

        /** Half the width of a particle, and how near a tile starts to hold it. */
        private const val SKIN = 1.3f
        private const val REACH = 4f
        private const val BESIDE = 9f
        private const val CLING = 1500f
    }
}

/**
 * Turns the particles into a picture of water: refraction, shine and foam. [redLow] is how bitmaps
 * keep their pixels in memory: red in the lowest byte, or blue.
 */
class WaterPainter(private val sim: WaterSim, private val redLow: Boolean) {
    val w = max(1, (sim.width * SCALE).toInt())
    val h = max(1, (sim.height * SCALE).toInt())

    /** The picture, laid out as bitmaps keep it in memory, premultiplied. */
    val pixels = IntArray(w * h)

    /** What lies behind the water, [w] x [h]; null when only the system knows. */
    var behind: IntArray? = null

    /** The pixels that hold any water at all; the rest of the screen costs nothing. */
    private val wet = IntArray(w * h)
    private var wetCount = 0
    private val field = FloatArray(w * h)
    private val foam = FloatArray(w * h)
    /** 0 outside the tiles, 1 well inside, n + 2 near an edge of tile n, where dents decide. */
    private val dry = ShortArray(w * h)
    private var maskFor = FloatArray(0)

    private fun mask() {
        if (maskFor.contentEquals(sim.tiles)) return
        maskFor = sim.tiles.copyOf()
        dry.fill(0)
        var t = 0
        while (t < maskFor.size) {
            fillTile(t, 0.5f, (t / 4 + 2).toShort())
            fillTile(t, sim.soft[t / 4].limit + 1.5f, 1)
            t += 4
        }
    }

    private fun fillTile(t: Int, inset: Float, value: Short) {
        val r = max(0f, sim.corner - inset)
        val l = maskFor[t] + inset
        val tp = maskFor[t + 1] + inset
        val rt = maskFor[t + 2] - inset
        val b = maskFor[t + 3] - inset
        for (row in max(0, (tp * SCALE).toInt() + 1)..min(h - 1, (b * SCALE).toInt())) {
            val yy = row / SCALE
            val e = max(0f, max(tp + r - yy, yy - (b - r)))
            val cut = r - sqrt(max(0f, r * r - e * e))
            val from = max(0, ((l + cut) * SCALE).toInt() + 1)
            val to = min(w - 1, ((rt - cut) * SCALE).toInt())
            if (to > from) dry.fill(value, row * w + from, row * w + to + 1)
        }
    }

    fun paint() {
        mask()
        for (k in 0 until wetCount) {
            val p = wet[k]
            field[p] = 0f
            foam[p] = 0f
            pixels[p] = 0
        }
        wetCount = 0
        val r = BLOB * SCALE
        for (i in 0 until sim.count) {
            val speed = sqrt(sim.vx[i] * sim.vx[i] + sim.vy[i] * sim.vy[i])
            // Fast water is drawn out along its path.
            val s = min(1f, speed / 500)
            val ux = if (speed > 1) sim.vx[i] / speed else 0f
            val uy = if (speed > 1) sim.vy[i] / speed else 1f
            val along = 1 / (1 + 1.5f * s)
            val across = 1 + 0.25f * s
            val white = s * s
            val cx = sim.x[i] * SCALE
            val cy = sim.y[i] * SCALE
            // The box around the tilted ellipse.
            val ex = r * sqrt(ux * ux / (along * along) + uy * uy / (across * across))
            val ey = r * sqrt(uy * uy / (along * along) + ux * ux / (across * across))
            val inv = 1 / (r * r)
            val y0 = max(0, (cy - ey).toInt())
            val y1 = min(h - 1, (cy + ey).toInt() + 1)
            val x0 = max(0, (cx - ex).toInt())
            val x1 = min(w - 1, (cx + ex).toInt() + 1)
            if (y1 < y0 || x1 < x0) continue
            for (yy in y0..y1) for (xx in x0..x1) {
                val dx = xx - cx
                val dy = yy - cy
                val a = (dx * ux + dy * uy) * along
                val b = (dx * uy - dy * ux) * across
                val q = 1 - (a * a + b * b) * inv
                if (q <= 0) continue
                val k = q * q
                val p = yy * w + xx
                if (field[p] == 0f) wet[wetCount++] = p
                field[p] += k
                foam[p] += k * white
            }
        }
        for (k in 0 until wetCount) {
            val p = wet[k]
            val f = field[p]
            val m = dry[p].toInt()
            if (f <= EDGE || m == 1) continue
            val xx = p % w
            val yy = p / w
            // Water may lap over a tile's edge by a hair, but not lie on its face.
            if (m > 1 && sim.covers(m - 2, xx / SCALE, yy / SCALE, 0.9f)) continue
            if (xx > 0 && yy > 0 && xx < w - 1 && yy < h - 1) pixels[p] = shade(p, xx, yy, f)
        }
    }

    private fun depth(p: Int): Float {
        val f = field[p]
        return f / (f + 0.9f) // Levels off, so that deep water has a calm surface.
    }

    private fun shade(p: Int, xx: Int, yy: Int, f: Float): Int {
        val cover = ((f - EDGE) / 0.22f).coerceAtMost(1f)
        val gx = depth(p + 1) - depth(p - 1)
        val gy = depth(p + w) - depth(p - w)
        // Surface normal: the slope of the water's thickness.
        val steep = 3.4f
        val len = sqrt(gx * gx * steep * steep + gy * gy * steep * steep + 1)
        val nx = -gx * steep / len
        val ny = -gy * steep / len
        val nz = 1 / len

        // Bent light: a drop shows what lies further along its slope, like a lens.
        var r: Float
        var g: Float
        var b: Float
        var alpha: Float
        val back = behind
        val rim = 1 - nz
        if (back != null) {
            val sx = (xx - nx * 15 * SCALE).toInt().coerceIn(0, w - 1)
            val sy = (yy - ny * 15 * SCALE).toInt().coerceIn(0, h - 1)
            val c = back[sy * w + sx]
            r = (c shr 16 and 255).toFloat()
            g = (c shr 8 and 255).toFloat()
            b = (c and 255).toFloat()
            alpha = 1f
        } else {
            r = 120f; g = 165f; b = 200f
            alpha = 0.28f + 0.5f * rim
        }
        // Thick water swallows red first; the sky is mirrored where the surface is steep.
        val thick = depth(p)
        r *= 1.02f - 0.24f * thick
        g *= 1.05f - 0.08f * thick
        b *= 1.08f
        val dark = 1 - 0.55f * rim * (0.6f - 0.4f * ny)
        r *= dark; g *= dark; b *= dark
        val sky = 0.10f + 0.35f * rim * max(0f, -ny)
        r += (205 - r) * sky
        g += (228 - g) * sky
        b += (250 - b) * sky
        // Light from the upper left: a hard glint, and a soft glow where it leaves the drop.
        val glint = pow24(max(0f, nx * -0.42f + ny * -0.56f + nz * 0.714f))
        val glow = max(0f, nx * 0.5f + ny * 0.75f) * 0.42f
        val white = min(0.55f, foam[p] / f * 0.32f * (1 - thick * 0.4f))
        val add = glint * 235 + glow * 200
        r += (235 - r) * white + add
        g += (244 - g) * white + add
        b += (250 - b) * white + add
        if (back == null) alpha = min(1f, alpha + glint + glow + white * 0.6f)
        val a = (cover * alpha).coerceIn(0f, 1f)
        fun part(v: Float) = (v.coerceIn(0f, 255f) * a).toInt()
        val high = part(if (redLow) b else r)
        val low = part(if (redLow) r else b)
        return ((a * 255).toInt() shl 24) or (high shl 16) or (part(g) shl 8) or low
    }

    private fun pow24(v: Float): Float {
        val a = v * v * v
        val b = a * a
        val c = b * b
        return c * c
    }

    companion object {
        /** Pixels per dp. */
        const val SCALE = 1.4f

        /** How far a particle's water reaches, in dp, and where the surface is drawn. */
        private const val BLOB = 4.4f
        private const val EDGE = 0.42f
    }
}
