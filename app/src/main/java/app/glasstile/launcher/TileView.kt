package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

/** What the tiles share: data sources and the current look. */
class TileStyle(val backdrop: Backdrop, val apps: Apps, val live: LivePainter, val widgets: Widgets) {
    var hidden: Set<String> = emptySet()
    var lunar = true

    /** Show the app list as a grid. */
    var appGrid = false
    var accent = Color.BLUE
    var opacity = 30
    var corner = 0f
    var batteryPercent = -1
    var charging = false

    fun read(prefs: Prefs, density: Float) {
        accent = if (prefs.autoAccent) backdrop.accent ?: prefs.accent else prefs.accent
        hidden = prefs.hidden.keys
        lunar = prefs.lunar
        appGrid = prefs.appGrid
        opacity = prefs.opacity
        corner = prefs.corner * density
    }
}

@SuppressLint("ViewConstructor")
class TileView(context: Context, private val style: TileStyle, tile: Tile) : FrameLayout(context) {
    var tile = tile
        set(v) {
            field = v
            refresh()
        }

    /** The installed app; null for other kinds of tile, or while apps are loading. */
    val app: AppInfo?
        get() = if (tile.isBuiltIn || tile.isFolder || tile.isShortcut || tile.widgetId != null) null else style.apps.find(tile.key)

    /** Where the last touch was, for tiles with buttons. */
    var touchX = 0f
        private set
    var touchY = 0f
        private set
    private var widget: View? = null
    private val longPress = Runnable { performLongClick() }

    private var live: LiveInfo? = null
    private var folderCount = 0
    private var peek = 0f // 0 = front, 1 = the notification text has slid in.
    private var peekAnimator: android.animation.ValueAnimator? = null

    private val dp = resources.displayMetrics.density
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13 * dp
        setShadowLayer(3 * dp, 0f, 0f, 0x66000000)
    }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = light
        setShadowLayer(4 * dp, 0f, 0f, 0x55000000)
    }
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val iconBox = RectF()

    init {
        setWillNotDraw(false)
        val inset = (4 * dp).toInt()
        tile.widgetId?.let(style.widgets.createView)?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            widget = it
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply { setMargins(inset, inset, inset, inset) })
        }
        isClickable = true
        isLongClickable = true
        refresh()
    }

    /** Re-reads the app and notification data. */
    fun refresh() {
        val a = app
        val now = a?.let { NotificationTiles.live[it.packageName to it.user] }
        live = now
        folderCount = tile.children.sumOf { c ->
            style.apps.find(c.key)?.let { NotificationTiles.live[it.packageName to it.user]?.count } ?: 0
        }
        if (now == null || !canPeek()) resetPeek()
        contentDescription = listOfNotNull(
            a?.label ?: tile.label, style.live.stateText(tile), now?.count?.toString(), now?.title,
        ).joinToString(", ")
        invalidate()
    }

    private fun canPeek() = tile.size != TileSize.SMALL && live?.let { it.title.isNotBlank() || it.text.isNotBlank() } == true

    private fun resetPeek() {
        peekAnimator?.cancel()
        peek = 0f
    }

    /** Slides between the icon and the latest notification, like a Windows Phone live tile. */
    fun flip() {
        val target = if (peek < 0.5f && canPeek()) 1f else 0f
        if (target == peek) return
        peekAnimator?.cancel()
        peekAnimator = android.animation.ValueAnimator.ofFloat(peek, target).apply {
            duration = 650
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                peek = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        peekAnimator?.cancel()
        removeCallbacks(longPress)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        widget?.let { style.widgets.resized(it, w - (8 * dp).toInt(), h - (8 * dp).toInt()) }
    }

    /** Widgets take their own taps, but a long press on one still picks up the tile. */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (widget == null) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchX = ev.x
                touchY = ev.y
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(ev.x - touchX, ev.y - touchY) > ViewConfiguration.get(context).scaledTouchSlop) removeCallbacks(longPress)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return false
    }

    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow) removeCallbacks(longPress) // The widget is scrolling.
        super.requestDisallowInterceptTouchEvent(disallow)
    }

    /** Tilts toward the finger while pressed. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        removeCallbacks(longPress) // Nothing in the widget took the touch; View times it itself.
        touchX = event.x
        touchY = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cameraDistance = 6000 * dp
                animate().cancel()
                resetPivot() // The entrance effect turns tiles around the screen edge.
                animate().rotationY((event.x / width - 0.5f) * 18f).rotationX((0.5f - event.y / height) * 18f)
                    .scaleX(0.96f).scaleY(0.96f).setStartDelay(0).setDuration(90).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> settle()
        }
        return super.onTouchEvent(event)
    }

    fun settle() {
        animate().cancel()
        animate().rotationX(0f).rotationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(0).setDuration(180).start()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Position on screen, ignoring tilt: glass must show what is right behind it.
        var x = 0f
        var y = 0f
        var v: View = this
        while (true) {
            x += v.left + v.translationX
            y += v.top + v.translationY
            val p = v.parent as? View ?: break
            x -= p.scrollX
            y -= p.scrollY
            v = p
        }
        val bend = warp
        if (bend != null) bend.outline(outline, w, h, style.corner)
        style.backdrop.drawGlass(
            canvas, w, h, x, y, style.corner, tile.color ?: style.accent, style.opacity, outline.takeIf { bend != null },
        )
        if (widget != null) return // Its own view draws the rest, unbent.
        if (bend == null || !drawBent(canvas, bend, w, h)) drawFace(canvas, w, h)
    }

    /** Set while water pushes the tile out of shape. */
    var warp: TileWarp? = null
        set(v) {
            if (field == null && v == null) return
            field = v
            if (v == null) face = null
            invalidate()
        }
    private val outline = Path()
    private var face: Bitmap? = null
    private var faceAt = 0L
    private val mesh by lazy { FloatArray(TileWarp.POINTS) }

    /** Draws the icon and text through a bent mesh. Returns false if they cannot be copied. */
    private fun drawBent(canvas: Canvas, bend: TileWarp, w: Float, h: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val old = face?.takeIf { it.width == width && it.height == height }
        // The face seldom changes, so a copy a few times a second will do, unless it is turning.
        if (old == null || now - faceAt > 300 || (peek > 0f && peek < 1f)) {
            val b = old ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            b.eraseColor(0)
            // Fails for pictures that live in graphics memory, such as some album covers.
            if (runCatching { drawFace(Canvas(b), w, h) }.isFailure) return false
            face = b
            faceAt = now
        }
        bend.mesh(mesh, w, h)
        canvas.drawBitmapMesh(face!!, TileWarp.MESH, TileWarp.MESH, mesh, 0, null, 0, iconPaint)
        return true
    }

    /** Everything on top of the glass. */
    private fun drawFace(canvas: Canvas, w: Float, h: Float) {
        if (tile.isBuiltIn && tile.key != Tile.CLOCK) {
            style.live.withoutIcon = iconAway
            if (style.live.draw(canvas, tile, w, h, style.corner, tile.color ?: style.accent)) postInvalidateOnAnimation()
            return
        }

        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        if (peek < 1f) {
            canvas.save()
            canvas.translate(0f, -peek * h)
            if (tile.key == Tile.CLOCK) drawClock(canvas, w, h) else drawApp(canvas, w, h)
            canvas.restore()
        }
        if (peek > 0f) {
            canvas.save()
            canvas.translate(0f, (1 - peek) * h)
            drawLive(canvas, w, h)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun placeIcon(w: Float, h: Float) {
        val small = tile.size == TileSize.SMALL
        val s = h * if (small) 0.58f else 0.40f
        val cy = if (small) h / 2 else h * 0.46f
        iconBox.set(w / 2 - s / 2, cy - s / 2, w / 2 + s / 2, cy + s / 2)
    }

    /** True while the flood has the icon. */
    var iconAway = false
        set(v) {
            if (field == v) return
            field = v
            faceAt = 0
            invalidate()
        }

    /** The icon as a thing of its own, placed relative to this tile; null if there is none to take. */
    fun looseIcon(): Pair<Bitmap, RectF>? {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || peek > 0f) return null // A tile that shows a message keeps it.
        val area = RectF(0f, 0f, w, h)
        if (tile.isFolder || tile.switch != null) {
            // Several small pictures, or one drawn by the painter: take a copy of the tile's face.
            val side = kotlin.math.min(width, height)
            val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.translate(-(w - side) / 2, 0f)
            if (tile.isFolder) drawFolder(c, w, h) else style.live.switchIcon(c, tile.switch!!, tile.size, w, h)
            area.set((w - side) / 2, 0f, (w + side) / 2, side.toFloat())
            return b to area
        }
        if (tile.isBuiltIn || tile.widgetId != null) return null
        val icon = style.apps.icon(tile) ?: return null
        placeIcon(w, h)
        return icon to RectF(iconBox)
    }

    private fun drawApp(canvas: Canvas, w: Float, h: Float) {
        val a = app
        val small = tile.size == TileSize.SMALL
        val icon = if (tile.isFolder || iconAway) null else style.apps.icon(tile)
        val count = if (tile.isFolder) folderCount else live?.count ?: 0
        if (tile.isFolder && !iconAway) drawFolder(canvas, w, h)
        if (icon != null) {
            placeIcon(w, h)
            canvas.drawBitmap(icon, null, iconBox, iconPaint)
        }
        val badge = if (count > 99) "99+" else count.toString()
        if (small) {
            if (count > 0) {
                label.textAlign = Paint.Align.RIGHT
                canvas.drawText(badge, w - 6 * dp, h - 6 * dp, label)
                label.textAlign = Paint.Align.LEFT
            }
            return
        }
        var room = w - 16 * dp
        if (count > 0) {
            big.textSize = 24 * dp
            big.textAlign = Paint.Align.RIGHT
            canvas.drawText(badge, w - 9 * dp, h - 9 * dp, big)
            room -= big.measureText(badge) + 8 * dp
        }
        drawLabel(canvas, a?.label ?: tile.label, h, room)
    }

    /** A miniature of what the folder holds. */
    private fun drawFolder(canvas: Canvas, w: Float, h: Float) {
        val small = tile.size == TileSize.SMALL
        val cols = when (tile.size) {
            TileSize.SMALL -> 2
            TileSize.MEDIUM -> 3
            TileSize.WIDE, TileSize.LARGE -> 6
        }
        val rows = if (small) 2 else 3
        val top = if (small) 6 * dp else 10 * dp
        val areaH = h - top - if (small) top else 30 * dp
        val areaW = w - 2 * top
        val cell = minOf(areaW / cols, areaH / rows)
        val icon = cell * 0.8f
        val left = (w - cell * cols) / 2
        tile.children.take(cols * rows).forEachIndexed { i, c ->
            val bmp = style.apps.icon(c) ?: return@forEachIndexed
            val x = left + (i % cols) * cell + (cell - icon) / 2
            val y = top + (i / cols) * cell + (cell - icon) / 2
            iconBox.set(x, y, x + icon, y + icon)
            canvas.drawBitmap(bmp, null, iconBox, iconPaint)
        }
    }

    private fun drawLabel(canvas: Canvas, s: String, h: Float, room: Float) {
        val t = TextUtils.ellipsize(s, label, room, TextUtils.TruncateAt.END)
        canvas.drawText(t, 0, t.length, 8 * dp, h - 10 * dp, label)
    }

    private fun drawLive(canvas: Canvas, w: Float, h: Float) {
        val l = live ?: return
        val room = (w - 18 * dp).toInt().coerceAtLeast(1)
        big.textAlign = Paint.Align.LEFT
        big.textSize = 18 * dp
        val title = TextUtils.ellipsize(l.title, big, room.toFloat(), TextUtils.TruncateAt.END)
        canvas.drawText(title, 0, title.length, 9 * dp, 26 * dp, big)
        val lines = ((h - 34 * dp - 26 * dp) / (label.fontSpacing)).toInt().coerceIn(1, 6)
        val body = StaticLayout.Builder.obtain(l.text, 0, l.text.length, label, room)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END).build()
        canvas.save()
        canvas.translate(9 * dp, 34 * dp)
        body.draw(canvas)
        canvas.restore()
        drawLabel(canvas, app?.label ?: tile.label, h, w - 16 * dp)
    }

    private fun drawClock(canvas: Canvas, w: Float, h: Float) {
        val now = Date()
        val locale = Locale.getDefault()
        val time = android.text.format.DateFormat.getTimeFormat(context).format(now)
        big.textAlign = Paint.Align.LEFT
        fun fit(s: String, size: Float, room: Float) {
            big.textSize = size
            val m = big.measureText(s)
            if (m > room) big.textSize = size * room / m
        }
        val pad = 11 * dp
        when (tile.size) {
            TileSize.SMALL -> {
                fit(time, h * 0.4f, w - 8 * dp)
                big.textAlign = Paint.Align.CENTER
                canvas.drawText(time, w / 2, h / 2 + big.textSize * 0.35f, big)
            }
            else -> {
                fit(time, h * 0.46f, w - 2 * pad)
                canvas.drawText(time, pad, h * 0.47f, big)
                val wide = tile.size == TileSize.WIDE
                val date = SimpleDateFormat(if (wide) "EEEE, d MMMM" else "EEE, d/M", locale).format(now)
                    .replaceFirstChar { it.titlecase(locale) }
                fit(date, h * if (wide) 0.14f else 0.13f, w - 2 * pad)
                canvas.drawText(date, pad, h * 0.70f, big)
                val battery = if (style.batteryPercent < 0) null else {
                    context.getString(if (style.charging) R.string.charging else R.string.battery, style.batteryPercent)
                }
                val lunar = if (!style.lunar) null else LunarDate.today().let {
                    val day = context.getString(R.string.lunar_short, it.day, it.month)
                    if (wide) "$day ${it.yearName}" else day
                }
                val line = listOfNotNull(lunar, battery).joinToString("  ·  ")
                drawLabelAt(canvas, line, pad, h - 11 * dp, w - 2 * pad)
            }
        }
    }

    private fun drawLabelAt(canvas: Canvas, s: String, x: Float, y: Float, room: Float) {
        val t = TextUtils.ellipsize(s, label, room, TextUtils.TruncateAt.END)
        canvas.drawText(t, 0, t.length, x, y, label)
    }
}
