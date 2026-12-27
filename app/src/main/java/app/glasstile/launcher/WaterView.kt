package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Choreographer
import android.view.View
import java.nio.IntBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max

/**
 * Lies over the Start page and shows a [WaterSim]. Each frame is worked out on a background thread
 * and shown on the next one, so the launcher itself stays smooth. Nothing runs between showers.
 */
@SuppressLint("ViewConstructor")
class WaterView(context: Context, private val backdrop: Backdrop) : View(context) {
    /** Visible tiles on this view, in pixels: left, top, right, bottom of each. */
    var tiles: () -> Pair<FloatArray, List<TileView>> = { FloatArray(0) to emptyList() }

    /** 1 is normal speed. */
    var speed = 1f
    var softness = 1f
    private var bent: List<TileView> = emptyList()
    var corner: () -> Float = { 0f }
    var onRunning: (Boolean) -> Unit = {}

    private class Shower(val sim: WaterSim, val painter: WaterPainter) {
        val bitmaps = Array(2) { Bitmap.createBitmap(painter.w, painter.h, Bitmap.Config.ARGB_8888) }
        val buffer: IntBuffer = IntBuffer.wrap(painter.pixels)
        var front = 0
    }

    private var shower: Shower? = null
    private var job: Future<*>? = null
    private var last = 0L
    private var poured = 0f
    private val worker = Executors.newSingleThreadExecutor()
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var tilt = 0f

    /** Tipping the phone sideways makes the water run that way. */
    private val gravity = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            tilt = (-e.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    val running get() = shower != null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    /** Starts pouring, or turns the water off and lets it drain. */
    fun toggle() {
        val s = shower
        if (s == null) start() else {
            job?.get() // The simulation is not thread safe; at most one frame of waiting.
            s.sim.pouring = !s.sim.pouring && s.sim.opacity == 1f
            if (s.sim.pouring) poured = 0f
        }
    }

    private fun start() {
        val parent = parent as View
        if (parent.width == 0) return
        val sim = WaterSim(parent.width / dp, parent.height / dp)
        val painter = WaterPainter(sim, redLow)
        backdrop.sharp?.let { b ->
            val small = Bitmap.createScaledBitmap(b, painter.w, painter.h, true)
            painter.behind = IntArray(painter.w * painter.h).also { small.getPixels(it, 0, painter.w, 0, 0, painter.w, painter.h) }
        }
        shower = Shower(sim, painter)
        last = 0
        poured = 0f
        tilt = 0f
        visibility = VISIBLE
        sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(gravity, it, SensorManager.SENSOR_DELAY_UI) }
        Choreographer.getInstance().postFrameCallback(frame)
        onRunning(true)
    }

    fun stop() {
        if (shower == null) return
        Choreographer.getInstance().removeFrameCallback(frame)
        sensors?.unregisterListener(gravity)
        shower = null // A frame still being worked out ends on its own.
        job = null
        visibility = GONE
        bent.forEach { it.warp = null }
        bent = emptyList()
        onRunning(false)
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val s = shower ?: return
            Choreographer.getInstance().postFrameCallback(this)
            if (job?.isDone == false) return // Too slow for this frame: keep showing the last one.
            if (job != null) {
                s.front = 1 - s.front
                invalidate()
                // The worker is idle here, so its state can be read.
                val scale = dp * s.sim.opacity
                if (s.sim.softness > 0) bent.forEachIndexed { i, v -> v.warp = s.sim.soft.getOrNull(i)?.let { TileWarp(it, scale) } }
            }
            if (s.sim.finished) return stop()
            val seconds = if (last == 0L) 1 / 60f else (now - last) / 1e9f
            last = now
            poured += seconds * max(speed, 0.6f) // Slow water takes longer, within reason.
            if (poured > POUR_SECONDS) s.sim.pouring = false
            paint.alpha = (s.sim.opacity * 255).toInt()
            val (edges, seen) = tiles()
            for (i in edges.indices) edges[i] /= dp
            (bent - seen.toSet()).forEach { it.warp = null }
            bent = seen
            s.sim.softness = softness
            s.sim.setTiles(edges, seen)
            s.sim.corner = corner() / dp
            s.sim.tilt = tilt
            val back = s.bitmaps[1 - s.front]
            job = worker.submit {
                s.sim.advance(seconds * speed)
                s.painter.paint()
                s.buffer.rewind()
                back.copyPixelsFromBuffer(s.buffer)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = shower ?: return
        target.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(s.bitmaps[s.front], null as Rect?, target, paint)
    }

    fun destroy() {
        stop()
        worker.shutdown()
    }

    companion object {
        private const val POUR_SECONDS = 7f

        /** Android's own order is red first, but a one pixel test is cheaper than being wrong. */
        val redLow: Boolean by lazy {
            val one = IntArray(1)
            val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.RED)
            b.copyPixelsToBuffer(IntBuffer.wrap(one))
            one[0] and 0xFF == 0xFF
        }
    }
}
