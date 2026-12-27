package app.glasstile.launcher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.Random
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The picture behind the tiles, plus a blurred copy the tiles show through.
 *
 * Android does not let ordinary apps read the system wallpaper (13+) or blur behind single views,
 * so the launcher draws its own picture. That makes the frosted effect work on every device, and
 * scrolling costs no blur work at all.
 */
class Backdrop private constructor(private val context: Context) {
    /** Null while loading and when the system wallpaper shows through. */
    var sharp: Bitmap? = null
        private set
    private var blurred: Bitmap? = null

    /** An accent that suits the picture; null until known. */
    var accent: Int? = null
        private set
    private var width = 0
    private var height = 0
    private var requested = ""
    @Volatile
    private var generation = 0
    private val listeners = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var source: Bitmap? = null // Touched by the worker only.
    private var sourceId = ""
    private var sourceAccent = 0

    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x38FFFFFF
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val box = RectF()
    private val full = Rect()

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    /** Makes sure the bitmaps match the screen size and the settings. */
    fun update(prefs: Prefs, w: Int = width, h: Int = height) {
        if (w <= 0 || h <= 0) return
        width = w
        height = h
        val mode = prefs.background
        if (mode == Background.SYSTEM) readSystemAccent() // It may have changed since last time.
        val blur = prefs.blur
        val file = pictureFile(context)
        val id = "$mode/$w/$h/${if (mode == Background.PICTURE) file.lastModified() else 0}"
        if (requested == "$id/$blur") return
        requested = "$id/$blur"
        val gen = ++generation
        if (mode == Background.SYSTEM) {
            publish(null, null, accent)
            return
        }
        worker.execute {
            if (gen != generation) return@execute // A newer request (slider drag) is queued.
            if (sourceId != id) {
                source = (if (mode == Background.PICTURE) loadPicture(file, w, h) else null) ?: paintDefault(w, h)
                sourceId = id
                sourceAccent = Colors.fromPicture(source!!)
            }
            val s = source!!
            val b = if (blur == 0) s else blur(s, blur)
            val a = sourceAccent
            main.post { if (gen == generation) publish(s, b, a) }
        }
    }

    /** Apps may not see the system wallpaper itself, but Android shares its main colours. */
    private fun readSystemAccent() = worker.execute {
        val c = runCatching {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
        }.getOrNull() ?: return@execute
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        if (hsv[1] >= 0.15f) hsv[1] = hsv[1].coerceIn(0.55f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.5f, 0.75f)
        main.post {
            if (requested.startsWith(Background.SYSTEM.name)) {
                accent = Color.HSVToColor(hsv)
                listeners.toList().forEach { it() }
            }
        }
    }

    private fun publish(s: Bitmap?, b: Bitmap?, a: Int?) {
        accent = a
        sharp = s
        blurred = b
        glassPaint.shader = b?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        listeners.toList().forEach { it() }
    }

    /** Draws the full-screen picture, cross-fading to the blurred one as [progress] goes to 1. */
    fun drawFull(canvas: Canvas, w: Int, h: Int, progress: Float) {
        full.set(0, 0, w, h)
        sharp?.let {
            bitmapPaint.alpha = 255
            canvas.drawBitmap(it, null, full, bitmapPaint)
            val b = blurred
            if (b != null && progress > 0f) {
                bitmapPaint.alpha = (progress * 255).roundToInt()
                canvas.drawBitmap(b, null, full, bitmapPaint)
            }
        }
        if (progress > 0f) canvas.drawColor(Color.argb((progress * 150).roundToInt(), 0, 0, 0))
    }

    /** Draws a pane of glass of [w]x[h] at the canvas origin, which is at ([x], [y]) on screen. */
    fun drawGlass(canvas: Canvas, w: Float, h: Float, x: Float, y: Float, radius: Float, accent: Int, opacity: Int, shape: Path? = null) {
        if (shape != null) return drawGlass(canvas, x, y, accent, opacity, shape)
        val b = blurred
        if (b != null && width > 0) {
            // Draw in the blurred bitmap's own coordinates, so the shared shader needs no matrix.
            val sx = width / b.width.toFloat()
            val sy = height / b.height.toFloat()
            canvas.save()
            canvas.translate(-x, -y)
            canvas.scale(sx, sy)
            box.set(x / sx, y / sy, (x + w) / sx, (y + h) / sy)
            canvas.drawRoundRect(box, radius / sx, radius / sy, glassPaint)
            canvas.restore()
        }
        box.set(0f, 0f, w, h)
        tintPaint.color = 0x26000000 // Keeps white text readable over bright pictures.
        canvas.drawRoundRect(box, radius, radius, tintPaint)
        tintPaint.color = (accent and 0xFFFFFF) or ((opacity * 255 / 100) shl 24)
        canvas.drawRoundRect(box, radius, radius, tintPaint)
        val stroke = max(1f, context.resources.displayMetrics.density * 0.75f)
        edgePaint.strokeWidth = stroke
        box.inset(stroke / 2, stroke / 2)
        canvas.drawRoundRect(box, radius, radius, edgePaint)
    }

    private val moved = Path()
    private val toBitmap = Matrix()

    /** The same for a pane that is bent out of shape; [shape] is relative to the canvas origin. */
    private fun drawGlass(canvas: Canvas, x: Float, y: Float, accent: Int, opacity: Int, shape: Path) {
        val b = blurred
        if (b != null && width > 0) {
            val sx = width / b.width.toFloat()
            val sy = height / b.height.toFloat()
            toBitmap.setTranslate(x, y)
            toBitmap.postScale(1 / sx, 1 / sy)
            shape.transform(toBitmap, moved)
            canvas.save()
            canvas.translate(-x, -y)
            canvas.scale(sx, sy)
            canvas.drawPath(moved, glassPaint)
            canvas.restore()
        }
        tintPaint.color = 0x26000000
        canvas.drawPath(shape, tintPaint)
        tintPaint.color = (accent and 0xFFFFFF) or ((opacity * 255 / 100) shl 24)
        canvas.drawPath(shape, tintPaint)
        edgePaint.strokeWidth = max(1f, context.resources.displayMetrics.density * 0.75f)
        canvas.drawPath(shape, edgePaint)
    }

    companion object {
        private var instance: Backdrop? = null
        fun get(context: Context): Backdrop =
            instance ?: Backdrop(context.applicationContext).also { instance = it }

        fun pictureFile(context: Context) = File(context.filesDir, "background.jpg")

        /** Reads a picture, at most [longest] pixels on its longer side. */
        fun decode(context: Context, uri: Uri, longest: Int): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = longest / max(info.size.width, info.size.height).toFloat()
                if (k < 1) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
            }

        /** Copies the chosen picture into the app, so no lasting storage permission is needed. */
        fun importPicture(context: Context, uri: Uri): Boolean = runCatching {
            val bmp = decode(context, uri, 3200)
            val tmp = File(context.filesDir, "background.tmp")
            tmp.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            check(tmp.renameTo(pictureFile(context)))
        }.isSuccess

        private fun loadPicture(file: File, w: Int, h: Int): Bitmap? = runCatching {
            centerCrop(BitmapFactory.decodeFile(file.path)!!, w, h)
        }.getOrNull()

        fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
            val k = max(w / src.width.toFloat(), h / src.height.toFloat())
            val cw = (w / k).roundToInt().coerceIn(1, src.width)
            val ch = (h / k).roundToInt().coerceIn(1, src.height)
            val l = (src.width - cw) / 2
            val t = (src.height - ch) / 2
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(src, Rect(l, t, l + cw, t + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }

        /** Shrinks to about 200px wide, then box-blurs three times (close to a Gaussian). */
        fun blur(src: Bitmap, strength: Int): Bitmap {
            var cur = src
            val targetW = 200
            // Halve step by step: one big bilinear jump would skip pixels and shimmer.
            while (cur.width / 2 >= targetW) {
                cur = Bitmap.createScaledBitmap(cur, cur.width / 2, max(1, cur.height / 2), true)
            }
            val w = cur.width
            val h = cur.height
            val radius = max(1, (strength / 100f * w / 14f).roundToInt())
            val a = IntArray(w * h)
            cur.getPixels(a, 0, w, 0, 0, w, h)
            val b = IntArray(w * h)
            repeat(3) {
                boxBlurTransposed(a, b, w, h, radius)
                boxBlurTransposed(b, a, h, w, radius)
            }
            return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
        }

        /** Blurs rows and writes the result transposed; two calls blur both directions. */
        private fun boxBlurTransposed(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
            val n = 2 * r + 1
            for (y in 0 until h) {
                val row = y * w
                var sr = 0
                var sg = 0
                var sb = 0
                for (i in -r..r) {
                    val p = src[row + i.coerceIn(0, w - 1)]
                    sr += p shr 16 and 255
                    sg += p shr 8 and 255
                    sb += p and 255
                }
                for (x in 0 until w) {
                    dst[x * h + y] = Color.rgb((sr + r) / n, (sg + r) / n, (sb + r) / n)
                    val add = src[row + (x + r + 1).coerceAtMost(w - 1)]
                    val sub = src[row + (x - r).coerceAtLeast(0)]
                    sr += (add shr 16 and 255) - (sub shr 16 and 255)
                    sg += (add shr 8 and 255) - (sub shr 8 and 255)
                    sb += (add and 255) - (sub and 255)
                }
            }
        }

        /** Built-in picture: mountains at dusk. */
        fun paintDefault(w: Int, h: Int): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val fw = w.toFloat()
            val fh = h.toFloat()
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
            p.shader = LinearGradient(
                0f, 0f, 0f, fh * 0.75f,
                intArrayOf(0xFF0B1437.toInt(), 0xFF3B2A78.toInt(), 0xFFB5478B.toInt(), 0xFFFF9A6B.toInt()),
                floatArrayOf(0f, 0.38f, 0.72f, 1f), Shader.TileMode.CLAMP,
            )
            c.drawRect(0f, 0f, fw, fh, p)
            p.shader = null
            val rnd = Random(8)
            repeat(170) {
                val y = rnd.nextFloat() * rnd.nextFloat() * fh * 0.5f
                p.color = Color.argb(70 + rnd.nextInt(170), 255, 255, 255)
                c.drawCircle(rnd.nextFloat() * fw, y, fw * (0.0008f + rnd.nextFloat() * 0.0022f), p)
            }
            val sx = fw * 0.68f
            val sy = fh * 0.5f
            p.shader = RadialGradient(
                sx, sy, fw * 0.6f, intArrayOf(0xAAFFE0B0.toInt(), 0x33FFB080, 0), null, Shader.TileMode.CLAMP,
            )
            c.drawCircle(sx, sy, fw * 0.6f, p)
            p.shader = null
            p.color = 0xFFFFF0D0.toInt()
            c.drawCircle(sx, sy, fw * 0.085f, p)

            val colors = intArrayOf(
                0xFF8E4A8C.toInt(), 0xFF5F3A82.toInt(), 0xFF3A2C6B.toInt(), 0xFF1E1D4C.toInt(), 0xFF0C1030.toInt(),
            )
            colors.forEachIndexed { i, color ->
                val base = fh * (0.56f + i * 0.095f)
                val amp = fh * (0.055f - i * 0.004f)
                val path = Path().apply { moveTo(0f, fh) }
                var x = 0f
                while (x <= fw + 4) {
                    val t = x / fw * 6.283f
                    val y = base - amp * (sin(t * (0.9f + i * 0.35f) + i * 2.1f) +
                        0.45f * sin(t * (2.7f + i * 0.4f) + i * 1.3f) + 0.16f * sin(t * (8.3f + i) + i))
                    path.lineTo(x, y)
                    x += 4
                }
                path.lineTo(fw + 4, fh)
                path.close()
                p.color = color
                c.drawPath(path, p)
            }
            return out
        }
    }
}
