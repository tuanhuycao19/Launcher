package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The Start screen's tiles. Long-pressing one enters edit mode: drag to move, and use the two
 * round buttons on the selected tile to unpin or resize it.
 */
@SuppressLint("ViewConstructor")
class TileGrid(context: Context, private val style: TileStyle) : ViewGroup(context) {
    var columns = 4
        set(v) {
            if (field != v) {
                field = v
                requestLayout()
            }
        }
    var onLaunch: (TileView) -> Unit = {}
    var onEdited: (List<Tile>) -> Unit = {}
    var onEmptyLongPress: () -> Unit = {}
    var onEditModeChanged: (Boolean) -> Unit = {}

    val views = ArrayList<TileView>()
    var editing = false
        private set
    private var selected: TileView? = null
    private var dragging: TileView? = null

    private val dp = resources.displayMetrics.density
    private val gap = 5 * dp
    private val side = 12 * dp
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val slots = HashMap<TileView, Rect>()
    private var animateNextLayout = false

    private var touchX = 0f
    private var touchY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var pressed: TileView? = null
    private var pressedButton = 0
    private var lastSwapX = 0f
    private var lastSwapY = 0f

    init {
        clipChildren = false
        clipToPadding = false
        isLongClickable = true
        setOnLongClickListener {
            if (!editing) onEmptyLongPress()
            true
        }
    }

    fun setTiles(tiles: List<Tile>) {
        exitEdit()
        removeAllViews()
        views.clear()
        slots.clear()
        tiles.forEach { views += create(it) }
        views.forEach(::addView)
    }

    fun add(tile: Tile) {
        val v = create(tile)
        views += v
        addView(v)
    }

    fun removeWhere(match: (Tile) -> Boolean) {
        val gone = views.filter { match(it.tile) }
        if (gone.isEmpty()) return
        gone.forEach(::drop)
        commit()
    }

    private fun drop(v: TileView) {
        if (dragging === v) dragging = null
        if (selected === v) selected = null
        views.remove(v)
        slots.remove(v)
        removeView(v)
    }

    private fun create(tile: Tile) = TileView(context, style, tile).apply {
        setOnClickListener { if (editing) select(this) else onLaunch(this) }
        setOnLongClickListener {
            startDrag(this)
            true
        }
    }

    private fun commit() {
        animateNextLayout = true
        requestLayout()
        invalidate()
        onEdited(views.map { it.tile })
    }

    // ---- Layout -------------------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val unit = (w - 2 * side - gap * (columns - 1)) / columns
        val cells = GridPacker.pack(views.map { it.tile.size }, columns)
        var bottom = 0
        views.forEachIndexed { i, v ->
            val s = v.tile.size
            val l = (side + cells[i].col * (unit + gap)).toInt()
            val t = (gap + cells[i].row * (unit + gap)).toInt()
            val tw = (unit * s.w + gap * (s.w - 1)).toInt()
            val th = (unit * s.h + gap * (s.h - 1)).toInt()
            slots.getOrPut(v) { Rect() }.set(l, t, l + tw, t + th)
            v.measure(
                MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(th, MeasureSpec.EXACTLY),
            )
            bottom = maxOf(bottom, t + th)
        }
        setMeasuredDimension(w, resolveSize((bottom + side).toInt(), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val animate = animateNextLayout
        animateNextLayout = false
        for (v in views) {
            val s = slots[v] ?: continue
            val dx = v.left + v.translationX - s.left
            val dy = v.top + v.translationY - s.top
            val placed = v.width > 0
            v.layout(s.left, s.top, s.right, s.bottom)
            if (v === dragging) {
                followFinger()
            } else if (animate && placed && (dx != 0f || dy != 0f)) {
                v.translationX = dx
                v.translationY = dy
                slideHome(v)
            }
        }
    }

    private fun slideHome(v: TileView) {
        v.animate().translationX(0f).translationY(0f).setStartDelay(0).setDuration(260)
            .setInterpolator(DecelerateInterpolator(2f))
            .setUpdateListener {
                v.invalidate() // The glass shows a different spot of the picture as it moves.
                invalidate()
            }.start()
    }

    // ---- Edit mode ----------------------------------------------------------------------------

    private fun startDrag(v: TileView) {
        if (!editing) {
            editing = true
            onEditModeChanged(true)
        }
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        select(v)
        dragging = v
        moved = false
        grabX = downX - v.left
        grabY = downY - v.top
        lastSwapX = downX
        lastSwapY = downY
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun select(v: TileView) {
        selected = v
        v.bringToFront()
        views.forEach {
            it.animate().cancel()
            it.resetPivot()
            val on = it === v
            it.animate().rotationX(0f).rotationY(0f).setStartDelay(0).setDuration(180)
                .scaleX(if (on) 1f else 0.92f).scaleY(if (on) 1f else 0.92f)
                .alpha(if (on) 1f else 0.6f).start()
            if (it.translationX != 0f || it.translationY != 0f) slideHome(it)
        }
        invalidate()
    }

    fun exitEdit() {
        if (!editing) return
        editing = false
        endDrag()
        selected = null
        views.forEach { it.settle() }
        onEditModeChanged(false)
        invalidate()
    }

    private fun endDrag() {
        val v = dragging ?: return
        dragging = null
        removeCallbacks(autoScroll)
        slideHome(v)
        onEdited(views.map { it.tile })
    }

    private fun followFinger() {
        val v = dragging ?: return
        if (!moved) return
        v.translationX = touchX - grabX - v.left
        v.translationY = touchY - grabY - v.top
        v.invalidate()
        invalidate()
    }

    private fun reorder() {
        val v = dragging ?: return
        // Wait for real movement after a swap, or two tiles could trade places forever.
        if (hypot(touchX - lastSwapX, touchY - lastSwapY) < 14 * dp) return
        val cx = (touchX - grabX + v.width / 2).toInt()
        val cy = (touchY - grabY + v.height / 2).toInt()
        val over = views.firstOrNull { it !== v && slots[it]?.contains(cx, cy) == true }
        val target = when {
            over != null -> views.indexOf(over)
            cy > (views.filter { it !== v }.maxOfOrNull { slots[it]?.bottom ?: 0 } ?: 0) -> views.lastIndex
            else -> return
        }
        if (views.indexOf(v) == target) return
        views.remove(v)
        views.add(target, v)
        lastSwapX = touchX
        lastSwapY = touchY
        animateNextLayout = true
        requestLayout()
    }

    private val autoScroll = object : Runnable {
        override fun run() {
            val scroller = scroller() ?: return
            if (dragging == null || !moved) return
            val y = touchY + topIn(scroller) - scroller.scrollY
            val edge = 90 * dp
            val by = when {
                y < edge -> -((edge - y) / 7)
                y > scroller.height - edge -> (y - scroller.height + edge) / 7
                else -> 0f
            }.toInt()
            val before = scroller.scrollY
            if (by != 0) scroller.scrollBy(0, by)
            val delta = scroller.scrollY - before
            if (delta == 0) return // Away from the edges; the next finger move checks again.
            touchY += delta
            followFinger()
            reorder()
            postOnAnimation(this)
        }
    }

    private fun scroller(): ScrollView? {
        var p = parent
        while (p != null && p !is ScrollView) p = p.parent
        return p as? ScrollView
    }

    private fun topIn(scroller: ScrollView): Int {
        var y = 0
        var v: View = this
        while (v !== scroller) {
            y += v.top
            v = v.parent as View
        }
        return y
    }

    // ---- Touch --------------------------------------------------------------------------------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        touchX = ev.x
        touchY = ev.y
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x
            downY = ev.y
        }
        return editing
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!editing) return super.onTouchEvent(ev)
        touchX = ev.x
        touchY = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                moved = false
                pressedButton = buttonAt(ev.x, ev.y)
                pressed = if (pressedButton != 0) null else tileAt(ev.x, ev.y)
                // Dragging the selected tile moves it; dragging anything else scrolls the page.
                if (pressedButton != 0 || (pressed != null && pressed === selected)) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(ev.x - downX, ev.y - downY) > slop) {
                    moved = true
                    if (dragging == null && pressed != null && pressed === selected) startDrag(pressed!!)
                    if (dragging != null) moved = true // startDrag() cleared it.
                }
                followFinger()
                if (moved) reorder()
                if (moved && dragging != null) {
                    removeCallbacks(autoScroll)
                    postOnAnimation(autoScroll)
                }
            }
            MotionEvent.ACTION_UP -> {
                val wasDragging = dragging != null
                endDrag()
                if (!wasDragging && !moved) tap()
                pressed = null
                pressedButton = 0
            }
            MotionEvent.ACTION_CANCEL -> {
                endDrag()
                pressed = null
                pressedButton = 0
            }
        }
        return true
    }

    private fun tap() {
        val s = selected
        when {
            pressedButton == UNPIN && s != null -> {
                drop(s)
                commit()
                if (views.isEmpty()) exitEdit() else invalidate()
            }
            pressedButton == RESIZE && s != null -> {
                s.tile = s.tile.copy(size = s.tile.size.next())
                commit()
            }
            pressed != null && pressed !== s -> select(pressed!!)
            else -> exitEdit()
        }
    }

    private fun tileAt(x: Float, y: Float) =
        views.firstOrNull { slots[it]?.contains(x.toInt(), y.toInt()) == true }

    private fun buttonCenter(which: Int): Pair<Float, Float>? {
        val s = selected ?: return null
        val r = BUTTON * dp
        val right = s.left + s.translationX + s.width
        val x = right.coerceAtMost(width - r - 1)
        val top = s.top + s.translationY
        return if (which == UNPIN) x to top.coerceAtLeast(r + 1) else x to top + s.height
    }

    private fun buttonAt(x: Float, y: Float): Int = listOf(UNPIN, RESIZE)
        .mapNotNull { b -> buttonCenter(b)?.let { b to hypot(it.first - x, it.second - y) } }
        .filter { it.second < 26 * dp }.minByOrNull { it.second }?.first ?: 0

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2 * dp
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!editing || selected == null || (dragging != null && moved)) return
        val k = 5 * dp
        buttonCenter(UNPIN)?.let { (x, y) ->
            canvas.drawCircle(x, y, BUTTON * dp, fill)
            canvas.drawLine(x - k, y - k, x + k, y + k, ink)
            canvas.drawLine(x - k, y + k, x + k, y - k, ink)
        }
        buttonCenter(RESIZE)?.let { (x, y) ->
            canvas.drawCircle(x, y, BUTTON * dp, fill)
            // The arrow points the way the tile will change: out for wider, in for smaller.
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(
                when (selected!!.tile.size) {
                    TileSize.SMALL -> 0f
                    TileSize.MEDIUM -> 225f
                    TileSize.WIDE -> 180f
                },
            )
            canvas.drawLine(-k * 1.2f, 0f, k * 1.2f, 0f, ink)
            canvas.drawLine(k * 1.2f, 0f, k * 0.3f, -k * 0.9f, ink)
            canvas.drawLine(k * 1.2f, 0f, k * 0.3f, k * 0.9f, ink)
            canvas.restore()
        }
    }

    // ---- Effects ------------------------------------------------------------------------------

    fun invalidateTiles() = views.forEach { it.invalidate() }

    /** Tiles swing in from the left edge, in the spirit of Windows Phone's turnstile. */
    fun playEntrance(viewTop: Int, viewHeight: Int) {
        if (editing || abs(translationX) > 0) return
        for (v in views) {
            if (v.bottom < viewTop || v.top > viewTop + viewHeight) continue
            v.animate().cancel()
            v.cameraDistance = 6000 * dp
            v.pivotX = -v.left.toFloat()
            v.pivotY = v.height / 2f
            v.rotationX = 0f
            v.rotationY = -60f
            v.scaleX = 1f
            v.scaleY = 1f
            v.alpha = 0f
            v.animate().rotationY(0f).alpha(1f).setInterpolator(DecelerateInterpolator(2.2f))
                .setStartDelay(((v.top - viewTop).coerceAtLeast(0) / dp * 0.22f + v.left / dp * 0.12f).toLong())
                .setDuration(380).start()
        }
    }

    private companion object {
        const val UNPIN = 1
        const val RESIZE = 2
        const val BUTTON = 15f
    }
}
