package app.glasstile.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** An icon that can be torn off its tile. [home] is where it belongs, in pixels on the page. */
class LooseIcon(val view: TileView, val bitmap: Bitmap, val home: RectF)

/**
 * The flood that ends a shower: one big wave over the faces of the tiles, which carries the icons
 * away. [width] and [height] are in dp. The fluid is the same as in the gaps, only coarser.
 */
class Flood(width: Float, height: Float, private val icons: List<LooseIcon>, private val dp: Float, redLow: Boolean, seed: Long = System.nanoTime()) {
    val sim = WaterSim(width / COARSE, height / COARSE, seed, flood = true)
    val painter = WaterPainter(sim, redLow, scale = 0.6f * COARSE, bend = 4f, blob = 5.4f, froth = 0.8f)
    private val rnd = Random(seed)
    private val bottom = height / COARSE
    private var time = 0f

    private class Body(val x0: Float, val y0: Float, val r: Float) {
        var x = x0
        var y = y0
        var vx = 0f
        var vy = 0f
        var angle = 0f
        var spin = 0f
        var roll = 0f
        var loose = false
    }

    private val bodies = icons.map {
        Body(it.home.centerX() / dp / COARSE, it.home.centerY() / dp / COARSE, it.home.width() / 2 / dp / COARSE)
    }

    /** For drawing: x, y in pixels, turn in degrees, and width factor of each icon. */
    class Pose(val x: Float, val y: Float, val angle: Float, val flip: Float)

    fun poses() = bodies.map { Pose(it.x * COARSE * dp, it.y * COARSE * dp, it.angle, cos(it.roll)) }

    val finished get() = time > 9f || (sim.finished && bodies.all { it.y - it.r * 2 > bottom })

    fun advance(seconds: Float) {
        val dt = min(seconds, 0.05f)
        time += dt
        if (time > POUR) sim.pouring = false
        sim.advance(dt)
        for (b in bodies) carry(b, dt)
    }

    private fun carry(b: Body, dt: Float) {
        var n = 0
        var ux = 0f
        var uy = 0f
        var turn = 0f
        val reach = b.r + 2
        for (i in 0 until sim.count) {
            val dx = sim.x[i] - b.x
            val dy = sim.y[i] - b.y
            if (abs(dx) > reach || abs(dy) > reach) continue
            n++
            ux += sim.vx[i]
            uy += sim.vy[i]
            turn += dx * sim.vy[i] - dy * sim.vx[i]
        }
        if (!b.loose) {
            // It holds on for a moment and shakes before it gives.
            if (n > 0) b.angle = (rnd.nextFloat() - 0.5f) * min(n, 20)
            if (n < 14 && time < POUR + 1.2f) return
            b.loose = true
            b.spin = (if (rnd.nextBoolean()) 1 else -1) * (90 + rnd.nextFloat() * 160)
        }
        if (n > 2) {
            val k = min(1f, 7 * dt)
            b.vx += (ux / n - b.vx) * k
            b.vy += (uy / n - b.vy) * k
            b.spin += (turn / n / (reach * reach) * 700 - b.spin * 0.4f) * dt
        } else {
            b.vy += 500 * dt
        }
        b.x += b.vx * dt
        b.y += b.vy * dt
        b.angle += b.spin * dt
        b.roll += abs(b.spin) / 60 * dt
    }

    companion object {
        /** A particle here stands for this many times the length of one in the gaps. */
        const val COARSE = 2.6f
        private const val POUR = 1.3f
    }
}

/** Brings the icons back one after another: gathering sparks, a flash, and there they are. */
class Revival(private val icons: List<LooseIcon>, private val dp: Float) {
    private var time = 0f
    private val total = icons.size * STAGGER + LENGTH

    /** From the top of the page down. */
    private val order = icons.sortedWith(compareBy({ it.home.centerY() }, { it.home.centerX() }))
    private val done = HashSet<LooseIcon>()
    val finished get() = time >= total

    /** Returns the icons whose tiles should draw them again from now on. */
    fun advance(seconds: Float): List<LooseIcon> {
        time += seconds
        return order.filterIndexed { i, icon -> progress(i) >= SHOWN && done.add(icon) }
    }

    private fun progress(i: Int) = (time - i * STAGGER) / LENGTH

    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            0f, 0f, 1f, intArrayOf(Color.WHITE, 0xB3FFF3C4.toInt(), 0x40FFD76A, 0x00FFD76A), floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP,
        )
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFFF0B8.toInt()
    }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val star = Path().apply {
        for (k in 0 until 8) {
            val r = if (k % 2 == 0) 1f else 0.16f
            val a = k * PI.toFloat() / 4
            if (k == 0) moveTo(r, 0f) else lineTo(cos(a) * r, sin(a) * r)
        }
        close()
    }
    private val spark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    fun draw(canvas: Canvas) {
        order.forEachIndexed { i, icon ->
            val t = progress(i)
            if (t <= 0 || t >= 1) return@forEachIndexed
            canvas.save()
            canvas.translate(icon.home.centerX(), icon.home.centerY())
            drawOne(canvas, icon, t, i)
            canvas.restore()
        }
    }

    private fun drawOne(c: Canvas, icon: LooseIcon, t: Float, seed: Int) {
        val size = icon.home.width() / 2
        val reach = size + 34 * dp
        // Light swells, bursts at the moment of return, and fades.
        val light = if (t < BURST) (t / BURST).let { it * it } * 0.7f else 1 - (t - BURST) / (1 - BURST)
        light(c, 0f, 0f, size * (0.6f + 1.1f * light), light)
        if (t in BURST..0.95f) {
            val p = (t - BURST) / (0.95f - BURST)
            line.strokeWidth = 3 * dp * (1 - p)
            line.alpha = (220 * (1 - p)).toInt()
            c.drawCircle(0f, 0f, size * (0.5f + 1.2f * sqrt(p)), line)
        }
        if (t > BURST - 0.06f && t < SHOWN) {
            val p = ((t - BURST + 0.06f) / (SHOWN - BURST + 0.06f)).coerceIn(0f, 1f)
            // Springs past its size and settles.
            val q = p - 1
            val s = 1 + 2.4f * q * q * q + 1.4f * q * q
            c.save()
            c.rotate(-40 * (1 - p) * (1 - p))
            c.scale(max(0.01f, s), max(0.01f, s))
            picture.alpha = (min(1f, p * 3) * 255).toInt()
            box.set(-size, -icon.home.height() / 2, size, icon.home.height() / 2)
            c.drawBitmap(icon.bitmap, null, box, picture)
            c.restore()
        }
        for (k in 0 until SPARKS) {
            val h = hash(seed * 31 + k)
            val a0 = k * 2 * PI.toFloat() / SPARKS + h
            if (t < BURST) {
                // Spiralling in.
                val p = ((t / BURST) * 1.25f - h * 0.25f).coerceIn(0f, 1f)
                if (p == 0f) continue
                val r = reach * (1 - p * p)
                spark(c, cos(a0 + p * 3.4f) * r, sin(a0 + p * 3.4f) * r, (3 + 4 * h) * dp, min(1f, p * 3), t * 400 + h * 90, k)
            } else {
                val p = (t - BURST) / (1 - BURST)
                val r = reach * (0.35f + 0.8f * sqrt(p)) * (0.6f + 0.6f * h)
                val twinkle = 0.5f + 0.5f * sin(t * 60 + h * 20)
                spark(c, cos(a0) * r, sin(a0) * r + 10 * dp * p * p, (2 + 4 * h) * dp * (1 - p * 0.6f), (1 - p) * twinkle, t * 200, k)
            }
        }
    }

    private fun light(c: Canvas, x: Float, y: Float, r: Float, alpha: Float) {
        glow.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        c.save()
        c.translate(x, y)
        c.scale(r, r)
        c.drawCircle(0f, 0f, 1f, glow)
        c.restore()
    }

    private fun spark(c: Canvas, x: Float, y: Float, r: Float, alpha: Float, turn: Float, k: Int) {
        light(c, x, y, r * 1.6f, alpha * 0.6f)
        spark.color = COLORS[k % COLORS.size]
        spark.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        c.save()
        c.translate(x, y)
        c.rotate(turn)
        c.scale(r, r)
        c.drawPath(star, spark)
        c.restore()
    }

    private fun hash(n: Int): Float {
        val v = sin(n * 12.9898f) * 43758.547f
        return v - kotlin.math.floor(v)
    }

    private companion object {
        const val STAGGER = 0.11f
        const val LENGTH = 1.15f
        const val BURST = 0.5f
        const val SHOWN = 0.82f
        const val SPARKS = 12
        val COLORS = intArrayOf(Color.WHITE, 0xFFFFE9A0.toInt(), 0xFFA8E6FF.toInt(), 0xFFFFC2EC.toInt())
    }
}
