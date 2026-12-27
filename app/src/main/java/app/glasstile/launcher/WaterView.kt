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
import android.view.HapticFeedbackConstants
import android.view.View
import java.nio.IntBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.min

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

    /** Whether a shower ends in a flood that takes the icons. */
    var flood = true
    var icons: () -> List<LooseIcon> = { emptyList() }

    /** Whether there is more than the background to see between the tiles. */
    var headings: () -> Boolean = { false }

    /** Draws the page, for what is seen through the water. */
    var page: (Canvas) -> Unit = {}

    private class Shower(val sim: WaterSim, val painter: WaterPainter, val flood: Flood? = null) {
        val bitmaps = Array(2) { Bitmap.createBitmap(painter.w, painter.h, Bitmap.Config.ARGB_8888) }
        val buffer: IntBuffer = IntBuffer.wrap(painter.pixels)
        var front = 0
    }

    private var lost: List<LooseIcon> = emptyList()
    private var poses: List<Flood.Pose> = emptyList()
    private var revival: Revival? = null

    private var shower: Shower? = null
    private var job: Future<*>? = null
    private var last = 0L
    private var poured = 0f
    private val worker = Executors.newSingleThreadExecutor()
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()
    private val box = RectF()
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val veil = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var tilt = 0f

    /** Tipping the phone sideways makes the water run that way. */
    private val gravity = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            tilt = (-e.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    val running get() = shower != null || revival != null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    /** Starts pouring, or turns the water off and lets it drain. */
    fun toggle() {
        val s = shower
        if (s == null || s.flood != null) {
            if (running) stop() else start()
        } else {
            job?.get() // The simulation is not thread safe; at most one frame of waiting.
            s.sim.pouring = !s.sim.pouring && s.sim.opacity == 1f
            if (s.sim.pouring) poured = 0f
        }
    }

    private fun start() {
        val parent = parent as View
        if (parent.width == 0) return
        val sim = WaterSim(parent.width / dp, parent.height / dp)
        if (flood) sim.linger = 3.2f
        val painter = WaterPainter(sim, redLow)
        backdrop.sharp?.let { b ->
            painter.behind = if (headings()) copyPage(painter, parent.width, parent.height) else {
                val small = Bitmap.createScaledBitmap(b, painter.w, painter.h, true)
                IntArray(painter.w * painter.h).also { small.getPixels(it, 0, painter.w, 0, 0, painter.w, painter.h) }
            }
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
        if (!running) return
        Choreographer.getInstance().removeFrameCallback(frame)
        sensors?.unregisterListener(gravity)
        revival = null
        lost.forEach { it.view.iconAway = false }
        lost = emptyList()
        poses = emptyList()
        shower = null // A frame still being worked out ends on its own.
        job = null
        visibility = GONE
        bent.forEach { it.warp = null }
        bent = emptyList()
        onRunning(false)
    }

    private fun copyPage(p: WaterPainter, width: Int, height: Int): IntArray {
        val small = Bitmap.createBitmap(p.w, p.h, Bitmap.Config.ARGB_8888)
        val c = Canvas(small)
        c.scale(p.w / width.toFloat(), p.h / height.toFloat())
        // Pictures kept in graphics memory cannot be drawn here; the background alone will do.
        if (runCatching { page(c) }.isFailure) backdrop.drawFull(c, width, height, 0f)
        return IntArray(p.w * p.h).also { small.getPixels(it, 0, p.w, 0, 0, p.w, p.h) }
    }

    private fun startFlood() {
        bent.forEach { it.warp = null }
        bent = emptyList()
        lost = icons()
        val f = Flood(width / dp, height / dp, lost, dp, redLow)
        lost.forEach { it.view.iconAway = true }
        if (backdrop.sharp != null) {
            // The page itself, so that tiles and text waver under the water.
            f.painter.behind = copyPage(f.painter, width, height)
        }
        poses = f.poses()
        paint.alpha = 255
        shower = Shower(f.sim, f.painter, f)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    /** The flood is over: a breath of silence, then the icons return. */
    private fun startRevival() {
        shower = null
        poses = emptyList()
        revival = Revival(lost, dp).also { it.advance(-0.45f) }
        invalidate()
    }

    private fun revive(r: Revival, seconds: Float) {
        for (icon in r.advance(seconds)) {
            icon.view.iconAway = false
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
        if (r.finished) stop()
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            revival?.let {
                revive(it, min(0.05f, (now - last) / 1e9f))
                last = now
                return
            }
            val s = shower ?: return
            if (job?.isDone == false) return // Too slow for this frame: keep showing the last one.
            if (job != null) {
                s.front = 1 - s.front
                invalidate()
                // The worker is idle here, so its state can be read.
                val scale = dp * s.sim.opacity
                if (s.sim.softness > 0) bent.forEachIndexed { i, v -> v.warp = s.sim.soft.getOrNull(i)?.let { TileWarp(it, scale) } }
            }
            if (s.flood != null) {
                poses = s.flood.poses()
                if (s.flood.finished) {
                    job = null
                    return if (lost.isEmpty()) stop() else startRevival()
                }
                val seconds = (now - last) / 1e9f
                last = now
                val back = s.bitmaps[1 - s.front]
                job = worker.submit {
                    s.flood.advance(seconds * speed)
                    s.painter.paint()
                    s.buffer.rewind()
                    back.copyPixelsFromBuffer(s.buffer)
                }
                return
            }
            if (s.sim.finished) {
                job = null
                return if (flood) startFlood() else stop()
            }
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
        revival?.draw(canvas)
        val s = shower ?: return
        target.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(s.bitmaps[s.front], null as Rect?, target, paint)
        if (s.flood == null) return
        poses.forEachIndexed { i, p ->
            val icon = lost.getOrNull(i) ?: return@forEachIndexed
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(p.angle)
            canvas.scale(p.flip, 1f)
            box.set(-icon.home.width() / 2, -icon.home.height() / 2, icon.home.width() / 2, icon.home.height() / 2)
            canvas.drawBitmap(icon.bitmap, null, box, iconPaint)
            canvas.restore()
        }
        // A thin layer of the same water over the icons puts them in it, not on it.
        veil.alpha = 105
        canvas.drawBitmap(s.bitmaps[s.front], null as Rect?, target, veil)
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
