package app.glasstile.launcher

import java.util.Random
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Water poured over the tiles: a particle fluid (double density relaxation, after Clavet et al.)
 * that collides with the tiles, so it can only run through the gaps between them.
 *
 * As a [flood] it is one broad wave without tiles to stop it.
 *
 * Lengths are in dp, times in seconds. Not thread safe.
 */
class WaterSim(val width: Float, val height: Float, seed: Long = System.nanoTime(), private val flood: Boolean = false) {
    /** The slow, coarse flood can do with longer steps. */
    private val dt = if (flood) 1f / 60 else 1f / 120
    private val most = if (flood) FLOOD_MAX else MAX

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

    val x = FloatArray(most)
    val y = FloatArray(most)
    val vx = FloatArray(most)
    val vy = FloatArray(most)
    private val px = FloatArray(most)
    private val py = FloatArray(most)
    private val run = FloatArray(most) // Which way it runs along a tile's top.
    private val wall = ByteArray(most) // Side on which it slides down a tile: -1, 0 or 1.
    private val rnd = Random(seed)
    private var owed = 0f

    private val cols = (width / H).toInt() + 3
    private val rows = ((height + 2 * ABOVE) / H).toInt() + 3
    private val cellStart = IntArray(cols * rows + 1)
    private val cellOf = IntArray(most)
    private val sorted = IntArray(most)
    private val near = IntArray(NEAR)
    private val nearQ = FloatArray(NEAR)
    private var debt = 0f
    private var stopped = 0f

    /** True once the water is gone. A few drops always linger, so there is a time limit. */
    val finished get() = !pouring && ((count == 0 && deepest < 0.15f) || stopped > linger)

    /** How long the last drops are left to drain. */
    var linger = LINGER

    /** Falls to 0 over the last second. */
    val opacity get() = ((linger - stopped) / 1f).coerceIn(0f, 1f)

    fun advance(seconds: Float) {
        debt = min(debt + seconds, 6 * dt) // A slow phone gets slow motion, not an explosion.
        while (debt >= dt) {
            debt -= dt
            step()
        }
    }

    private fun step() {
        time += dt
        if (pouring) pour() else stopped += dt
        val gx = tilt * GRAVITY * 0.7f
        for (i in 0 until count) {
            vx[i] += gx * dt
            vy[i] += GRAVITY * dt
            if (flood) swirl(i)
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
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
        }
        index()
        relax()
        var i = 0
        while (i < count) {
            collide(i)
            vx[i] = (x[i] - px[i]) / dt
            vy[i] = (y[i] - py[i]) / dt
            touchTiles(i)
            if (y[i] > height + 12) remove(i) else i++
        }
        deepest = 0f
        // Tiles firm up once the tap is closed, and push the last water out.
        val give = softness * (1 - stopped / 2.5f).coerceIn(0f, 1f)
        for (s in soft) deepest = max(deepest, s.move(dt, give))
    }

    /** A few uneven streams that wander and swell. */
    private fun pour() {
        if (flood) return pourFlood()
        val strength = min(1f, time / 0.4f)
        owed += RATE * strength * dt
        while (owed >= 1 && count < most) {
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

    /** The whole width at once, with a ragged front. */
    private fun pourFlood() {
        owed += FLOOD_RATE * dt
        while (owed >= 1 && count < most) {
            owed--
            val i = count++
            x[i] = 1.5f + rnd.nextFloat() * (width - 3)
            y[i] = -3 - rnd.nextFloat() * 9
            vx[i] = rnd.nextGaussian().toFloat() * 25
            vy[i] = 150 + rnd.nextFloat() * 60
            run[i] = 1f
            wall[i] = 0
        }
        owed = min(owed, 4f)
    }

    /** Drag from the ground, uneven so that the wave has tongues, and slow eddies. */
    private fun swirl(i: Int) {
        val lane = 1 + 0.2f * sin(x[i] * 0.075f + 1.3f) + 0.12f * sin(x[i] * 0.21f + time * 2)
        vy[i] -= vy[i] * GRAVITY / (180f * lane) * dt
        vx[i] += (75 * sin(y[i] * 0.045f + time * 3.1f) * sin(x[i] * 0.05f + time) - vx[i]) * 4 * dt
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
            // A flood spreads over everything; only small water draws itself together.
            val p = STIFF * (density - REST) * if (flood && density < REST) 0.12f else 1f
            val pn = STIFF_NEAR * close
            var mx = 0f
            var my = 0f
            for (k in 0 until n) {
                val j = near[k]
                val q = nearQ[k]
                val w = 1 - q
                val push = (dt * dt * (p * w + pn * w * w)).coerceIn(-0.25f, 0.5f) * 0.5f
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
                        val pull = CLING * (1 - (d - SKIN) / (REACH - SKIN)) * dt
                        vx[i] -= nx * pull
                        vy[i] -= ny * pull * 0.6f
                    }
                    if (ny < -0.7f && touching) {
                        vx[i] += (run[i] * 900 - vx[i] * 2.6f) * dt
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
        private const val FLOOD_RATE = 3300f
        private const val FLOOD_MAX = 3600
        const val MAX = 2200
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
class WaterPainter(
    private val sim: WaterSim,
    private val redLow: Boolean,
    /** Pixels per dp of the simulation. */
    private val scale: Float = 1.4f,
    /** How far light is bent, in dp. */
    private val bend: Float = 15f,
    /** How far a particle's water reaches, in dp. */
    private val blob: Float = 4.4f,
    /** White water where it is thin and ragged, 0..1. */
    private val froth: Float = 0f,
) {
    val w = max(1, (sim.width * scale).toInt())
    val h = max(1, (sim.height * scale).toInt())

    /** The picture, laid out as bitmaps keep it in memory, premultiplied. */
    val pixels = IntArray(w * h)

    /** What lies behind the water, [w] x [h]; null when only the system knows. */
    var behind: IntArray? = null

    /** The pixels that hold any water at all; the rest of the screen costs nothing. */
    private val wet = IntArray(w * h)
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
        for (row in max(0, (tp * scale).toInt() + 1)..min(h - 1, (b * scale).toInt())) {
            val yy = row / scale
            val e = max(0f, max(tp + r - yy, yy - (b - r)))
            val cut = r - sqrt(max(0f, r * r - e * e))
            val from = max(0, ((l + cut) * scale).toInt() + 1)
            val to = min(w - 1, ((rt - cut) * scale).toInt())
            if (to > from) dry.fill(value, row * w + from, row * w + to + 1)
        }
    }

    /** The screen is worked on in bands of rows, side by side on the processor's cores. */
    private val bands = 4
    private val wetCount = IntArray(bands)
    private fun rowOf(band: Int) = h * band / bands

    private inline fun share(crossinline job: (Int) -> Unit) = IntStream.range(0, bands).parallel().forEach { job(it) }

    fun paint() {
        mask()
        phase = sim.time
        share(::gather)
        // Looks at the tiles' dents through the simulation, which is not safe to share.
        if (sim.tiles.isEmpty()) share(::shadeBand) else for (b in 0 until bands) shadeBand(b)
    }

    /** Adds up the water of all particles that reach into a band. */
    private fun gather(band: Int) {
        val rows = rowOf(band)
        val rowEnd = rowOf(band + 1) - 1
        val first = rows * w
        for (k in first until first + wetCount[band]) {
            val p = wet[k]
            field[p] = 0f
            foam[p] = 0f
            pixels[p] = 0
        }
        var n = first
        val r = blob * scale
        val inv = 1 / (r * r)
        for (i in 0 until sim.count) {
            val cy = sim.y[i] * scale
            if (cy < rows - r * 2.6f || cy > rowEnd + r * 2.6f) continue
            val speed = sqrt(sim.vx[i] * sim.vx[i] + sim.vy[i] * sim.vy[i])
            // Fast water is drawn out along its path.
            val s = min(1f, speed / 500)
            val ux = if (speed > 1) sim.vx[i] / speed else 0f
            val uy = if (speed > 1) sim.vy[i] / speed else 1f
            val along = 1 / (1 + 1.5f * s)
            val across = 1 + 0.25f * s
            val white = s * s
            val cx = sim.x[i] * scale
            // The box around the tilted ellipse.
            val ex = r * sqrt(ux * ux / (along * along) + uy * uy / (across * across))
            val ey = r * sqrt(uy * uy / (along * along) + ux * ux / (across * across))
            val y0 = max(rows, (cy - ey).toInt())
            val y1 = min(rowEnd, (cy + ey).toInt() + 1)
            val x0 = max(0, (cx - ex).toInt())
            val x1 = min(w - 1, (cx + ex).toInt() + 1)
            for (yy in y0..y1) {
                val dy = yy - cy
                for (xx in x0..x1) {
                    val dx = xx - cx
                    val a = (dx * ux + dy * uy) * along
                    val b = (dx * uy - dy * ux) * across
                    val q = 1 - (a * a + b * b) * inv
                    if (q <= 0) continue
                    val k = q * q
                    val p = yy * w + xx
                    if (field[p] == 0f) wet[n++] = p
                    field[p] += k
                    foam[p] += k * white
                }
            }
        }
        wetCount[band] = n - first
    }

    private fun shadeBand(band: Int) {
        val first = rowOf(band) * w
        for (k in first until first + wetCount[band]) {
            val p = wet[k]
            val f = field[p]
            val m = dry[p].toInt()
            if (f <= EDGE || m == 1) continue
            val xx = p % w
            val yy = p / w
            // Water may lap over a tile's edge by a hair, but not lie on its face.
            if (m > 1 && sim.covers(m - 2, xx / scale, yy / scale, 0.9f)) continue
            if (xx > 0 && yy > 0 && xx < w - 1 && yy < h - 1) pixels[p] = shade(p, xx, yy, f)
        }
    }

    private var phase = 0f

    /** Sine from a table; the argument is in turns. */
    private fun wave(turns: Float): Float = WAVE[((turns * 256).toInt() % 256 + 256) % 256]

    private fun depth(p: Int): Float {
        val f = field[p]
        return f / (f + 0.9f) // Levels off, so that deep water has a calm surface.
    }

    private fun shade(p: Int, xx: Int, yy: Int, f: Float): Int {
        val cover = ((f - EDGE) / 0.22f).coerceAtMost(1f)
        var gx = depth(p + 1) - depth(p - 1)
        var gy = depth(p + w) - depth(p - w)
        if (froth > 0) {
            // Ripples that run ahead with the wave, crossing at odd angles.
            val u = xx / scale / 40
            val v = yy / scale / 40 - phase * 3.2f
            val a = wave(u * 1.3f + v * 2.1f + 0.35f * wave(u * 0.7f - v * 0.4f))
            val b = wave(u * -2.3f + v * 1.7f + 0.3f * wave(u * 0.9f + v * 0.6f))
            val c = wave(u * 0.6f + v * 4.3f + 0.4f * wave(u * 1.7f))
            val swell = 0.45f + 0.4f * wave(u * 0.31f + v * 0.27f) // Calm patches between rough ones.
            gx += (0.055f * a - 0.05f * b + 0.012f * c) * swell
            gy += (0.07f * a + 0.04f * b + 0.055f * c) * swell
        }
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
            val sx = (xx - nx * bend * scale).toInt().coerceIn(0, w - 1)
            val sy = (yy - ny * bend * scale).toInt().coerceIn(0, h - 1)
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
        var white = min(0.55f, foam[p] / f * 0.32f * (1 - thick * 0.4f))
        if (froth > 0) {
            val thin = ((1.9f - f) / 1.4f).coerceIn(0f, 1f)
            white = min(0.85f, white + froth * (thin * thin * 0.8f + rim * 0.35f))
        }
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
        private val WAVE = FloatArray(256) { sin(it / 256f * 6.2831855f) }

        /** Where the surface is drawn. */
        private const val EDGE = 0.42f
    }
}
