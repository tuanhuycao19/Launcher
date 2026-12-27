package app.glasstile.launcher

import android.graphics.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The give of one tile's four edges, as if it were jelly: a row of springs along each edge, joined
 * to their neighbours, that water pushes inward. Corners stay put. All in dp, inward positive.
 */
class SoftTile(width: Float, height: Float) {
    /** One edge, measured from its left or top end. */
    class Edge(val length: Float) {
        private val n = (length / 8).toInt().coerceIn(6, 48)
        val dent = FloatArray(n + 1)
        private val speed = FloatArray(n + 1)
        private val load = FloatArray(n + 1)
        private val step get() = length / n

        fun at(s: Float): Float {
            val p = (s / step).coerceIn(0f, n - 0.001f)
            val i = p.toInt()
            return dent[i] + (dent[i + 1] - dent[i]) * (p - i)
        }

        fun slope(s: Float): Float {
            val i = (s / step).toInt().coerceIn(0, n - 1)
            return (dent[i + 1] - dent[i]) / step
        }

        fun press(s: Float, force: Float) {
            val p = (s / step).coerceIn(0f, n - 0.001f)
            val i = p.toInt()
            load[i] += force * (1 - (p - i))
            load[i + 1] += force * (p - i)
        }

        /** Returns the deepest dent. */
        fun move(dt: Float, softness: Float, limit: Float): Float {
            var deepest = 0f
            for (i in 1 until n) {
                val pull = dent[i - 1] + dent[i + 1] - 2 * dent[i]
                // Per length, so that long and short edges give alike.
                val push = min(load[i] / step * 8, 6f) * PUSH * softness
                speed[i] += (push - SPRING * dent[i] - DAMPING * speed[i] + TENSION * pull) * dt
            }
            for (i in 0..n) {
                load[i] = 0f
                if (i == 0 || i == n) continue
                dent[i] += speed[i] * dt
                if (dent[i] > limit || dent[i] < -OUTWARD) {
                    dent[i] = dent[i].coerceIn(-OUTWARD, limit)
                    speed[i] = 0f
                }
                deepest = max(deepest, abs(dent[i]))
            }
            return deepest
        }
    }

    val top = Edge(width)
    val bottom = Edge(width)
    val left = Edge(height)
    val right = Edge(height)
    val limit = min(MAX_DENT, min(width, height) * 0.16f)

    fun fits(width: Float, height: Float) = abs(top.length - width) < 0.5f && abs(left.length - height) < 0.5f

    fun move(dt: Float, softness: Float): Float = max(
        // Water stays in hollows on top, so those are kept shallow enough to drain.
        max(top.move(dt, softness * 0.45f, limit * 0.6f), bottom.move(dt, softness, limit)),
        max(left.move(dt, softness, limit), right.move(dt, softness, limit)),
    )

    companion object {
        const val MAX_DENT = 11f

        /** Edges may swing out a little, but not across the gap. */
        private const val OUTWARD = 1.2f
        private const val SPRING = 190f
        private const val DAMPING = 5.5f
        private const val TENSION = 260f
        private const val PUSH = 420f
    }
}

/** A copy of a [SoftTile] for drawing, in pixels. */
class TileWarp(from: SoftTile, scale: Float) {
    private val top = FloatArray(from.top.dent.size) { from.top.dent[it] * scale }
    private val bottom = FloatArray(from.bottom.dent.size) { from.bottom.dent[it] * scale }
    private val left = FloatArray(from.left.dent.size) { from.left.dent[it] * scale }
    private val right = FloatArray(from.right.dent.size) { from.right.dent[it] * scale }

    private fun at(e: FloatArray, t: Float): Float {
        val p = t.coerceIn(0f, 0.9999f) * (e.size - 1)
        val i = p.toInt()
        return e[i] + (e[i + 1] - e[i]) * (p - i)
    }

    /** The dented outline of a [w] x [h] tile with round corners. */
    fun outline(path: Path, w: Float, h: Float, radius: Float) {
        path.rewind()
        val r = min(radius, min(w, h) / 2)
        val across = max(8, top.size * 2)
        val down = max(8, left.size * 2)
        path.moveTo(r, at(top, r / w))
        for (i in 1..across) (r + (w - 2 * r) * i / across).let { path.lineTo(it, at(top, it / w)) }
        if (r > 0) path.quadTo(w - at(right, 0f), at(top, 1f), w - at(right, r / h), r)
        for (i in 1..down) (r + (h - 2 * r) * i / down).let { path.lineTo(w - at(right, it / h), it) }
        if (r > 0) path.quadTo(w, h, w - r, h - at(bottom, (w - r) / w))
        for (i in across - 1 downTo 0) (r + (w - 2 * r) * i / across).let { path.lineTo(it, h - at(bottom, it / w)) }
        if (r > 0) path.quadTo(0f, h, at(left, (h - r) / h), h - r)
        for (i in down - 1 downTo 0) (r + (h - 2 * r) * i / down).let { path.lineTo(at(left, it / h), it) }
        if (r > 0) path.quadTo(0f, 0f, r, at(top, r / w))
        path.close()
    }

    /** Corner points for drawBitmapMesh: the face follows the edges, less so towards the middle. */
    fun mesh(out: FloatArray, w: Float, h: Float) {
        var k = 0
        for (j in 0..MESH) {
            val v = j / MESH.toFloat()
            for (i in 0..MESH) {
                val u = i / MESH.toFloat()
                out[k++] = u * w + at(left, v) * fade(u) - at(right, v) * fade(1 - u)
                out[k++] = v * h + at(top, u) * fade(v) - at(bottom, u) * fade(1 - v)
            }
        }
    }

    private fun fade(t: Float) = (1 - t).pow(0.8f) * (1 - t * t * 0.4f)

    companion object {
        const val MESH = 22
        const val POINTS = (MESH + 1) * (MESH + 1) * 2
    }
}
