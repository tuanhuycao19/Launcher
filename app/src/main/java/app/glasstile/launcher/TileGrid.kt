package app.glasstile.launcher

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The Start screen's tiles. Long-pressing one enters edit mode: drag to move, or use the round
 * buttons on the selected tile to unpin it, resize it or open its menu.
 *
 * Dropping an app on the middle of another makes a folder. An open folder shows its tiles in a
 * band below it; tiles can be dragged into and out of that band.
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
    var onMenu: (TileView) -> Unit = {}
    var onEmptyLongPress: () -> Unit = {}
    var onEditModeChanged: (Boolean) -> Unit = {}

    /** Tiles directly on Start. */
    val views = ArrayList<TileView>()

    /** Tiles of the open folder. */
    private val kids = ArrayList<TileView>()
    private var openFolder: TileView? = null
    val folderOpen get() = openFolder != null
    private val all get() = views + kids
    private val band = Rect()
    private val title = TextView(context).apply {
        textSize = 20f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        visibility = GONE
        setOnClickListener { renameFolder() }
    }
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

    /** Where the dragged tile goes once the finger rests there or lets go. */
    private data class Place(val inFolder: Boolean, val index: Int, val group: String? = null)
    private var plan: Place? = null
    private var mergeTarget: TileView? = null

    init {
        clipChildren = false
        clipToPadding = false
        isLongClickable = true
        setOnLongClickListener {
            val s = headingAt(downY)
            if (!editing && (s == null || !startMove(s))) onEmptyLongPress()
            true
        }
        setOnClickListener { headingAt(downY)?.id?.let { onHeading(it, headingAt(downY)!!.top) } }
        addView(title)
    }

    /** The current layout, including changes inside the open folder. */
    fun snapshot(): List<Tile> = views.map { v ->
        if (v === openFolder) v.tile.copy(children = kids.map { it.tile }) else v.tile
    }

    /** Edges of the tiles between [top] and [bottom] of this grid, moved down by [dy]. */
    fun edges(top: Int, bottom: Int, dy: Float): Pair<FloatArray, List<TileView>> {
        val seen = all.filter { it.bottom + it.translationY >= top && it.top + it.translationY <= bottom }
        val out = FloatArray(seen.size * 4)
        seen.forEachIndexed { i, v ->
            out[i * 4] = v.left + v.translationX
            out[i * 4 + 1] = v.top + v.translationY + dy
            out[i * 4 + 2] = v.right + v.translationX
            out[i * 4 + 3] = v.bottom + v.translationY + dy
        }
        return out to seen
    }

    /** Icons of the tiles between [top] and [bottom], placed as in [edges]. */
    fun looseIcons(top: Int, bottom: Int, dy: Float): List<LooseIcon> =
        all.filter { it.bottom >= top && it.top <= bottom }.mapNotNull { v ->
            v.looseIcon()?.let { (b, r) -> LooseIcon(v, b, r.apply { offset(v.left.toFloat(), v.top + dy) }) }
        }

    fun refresh() = all.forEach { it.refresh() }

    /** Replaces what a tile shows, wherever it is. */
    fun update(v: TileView, tile: Tile) {
        v.tile = tile
        commit()
    }

    fun hasTileAt(x: Float, y: Float) = tileAt(x, y) != null || headingAt(y) != null || band.contains(x.toInt(), y.toInt())

    fun setTiles(tiles: List<Tile>) {
        exitEdit()
        removeAllViews()
        views.clear()
        kids.clear()
        openFolder = null
        slots.clear()
        title.visibility = GONE
        addView(title)
        tiles.forEach { views += create(it) }
        views.forEach(::addView)
    }

    fun add(tile: Tile) {
        val v = create(tile)
        views += v
        addView(v)
    }

    private fun drop(v: TileView) {
        if (dragging === v) dragging = null
        if (selected === v) selected = null
        views.remove(v)
        kids.remove(v)
        slots.remove(v)
        removeView(v)
    }

    private fun create(tile: Tile) = TileView(context, style, tile).apply {
        setOnClickListener { if (editing) select(this) else open(this) }
        setOnLongClickListener {
            startDrag(this)
            true
        }
    }

    private fun open(v: TileView) = when {
        !v.tile.isFolder -> onLaunch(v)
        v === openFolder -> closeFolder()
        else -> openFolder(v)
    }

    private fun commit() {
        settleFolder()
        animateNextLayout = true
        requestLayout()
        invalidate()
        onEdited(snapshot())
    }

    // ---- Folders ------------------------------------------------------------------------------

    private fun openFolder(v: TileView) {
        closeFolder()
        openFolder = v
        title.text = v.tile.label
        title.visibility = VISIBLE
        v.tile.children.forEach {
            val kid = create(it)
            kids += kid
            addView(kid)
            kid.alpha = 0f
            kid.animate().alpha(1f).setStartDelay(80).setDuration(220).start()
        }
        animateNextLayout = true
        requestLayout()
        post { reveal() }
    }

    fun closeFolder(animate: Boolean = true) {
        val v = openFolder ?: return
        v.tile = v.tile.copy(children = kids.map { it.tile })
        openFolder = null
        kids.toList().forEach(::drop)
        title.visibility = GONE
        animateNextLayout = animate
        requestLayout()
        invalidate()
    }

    /** Scrolls so that the band just opened can be seen. */
    private fun reveal() {
        val scroller = scroller() ?: return
        val folder = openFolder ?: return
        val visible = scroller.height - scroller.paddingTop - scroller.paddingBottom
        val by = (band.bottom - scroller.scrollY - visible).coerceAtMost(folder.top - scroller.scrollY)
        if (by > 0) scroller.smoothScrollBy(0, by)
    }

    /** Copies the band into the folder's tile, or dissolves a folder left with a single tile. */
    private fun settleFolder() {
        val f = openFolder ?: return
        if (kids.size > 1) {
            f.tile = f.tile.copy(children = kids.map { it.tile })
        } else {
            dissolve(f)
        }
    }

    /** Puts the open folder's tiles where the folder was. */
    private fun dissolve(f: TileView) {
        val rest = kids.toList()
        kids.clear()
        openFolder = null
        title.visibility = GONE
        val at = views.indexOf(f)
        drop(f)
        views.addAll(at, rest)
    }

    private fun canMerge(v: TileView, target: TileView) =
        v.tile.canJoinFolder && target in views && (target.tile.isFolder || target.tile.canJoinFolder)

    private fun merge(v: TileView, target: TileView) {
        if (target === openFolder) {
            views.remove(v)
            kids.remove(v)
            kids += v
            return
        }
        val t = target.tile
        target.tile = if (t.isFolder) {
            t.copy(children = t.children + v.tile)
        } else {
            Tile.folder(context.getString(R.string.folder), t.size, listOf(t, v.tile)).copy(group = t.group)
        }
        drop(v)
        select(target)
    }

    private fun renameFolder() {
        val v = openFolder ?: return
        val input = EditText(context).apply {
            setText(v.tile.label)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            selectAll()
        }
        AlertDialog.Builder(context).setTitle(R.string.rename_folder).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty() && v === openFolder) {
                    v.tile = v.tile.copy(label = name)
                    title.text = name
                    commit()
                }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    // ---- Groups -------------------------------------------------------------------------------

    /** Null while tiles are not grouped. */
    var groups: Groups? = null
        set(v) {
            field = v
            requestLayout()
            invalidate()
        }
    val grouped get() = groups != null
    val groupOf: ((Tile) -> String)? get() = groups?.let { g -> { tile -> g.of(tile, style.apps) } }

    /** A heading was tapped; gives the group and where to put a menu. */
    var onHeading: (String, Float) -> Unit = { _, _ -> }

    /** The headings on Start were put in a new order. */
    var onGroupsMoved: (List<String>) -> Unit = {}

    private class Section(val id: String?, val label: String?, val views: List<TileView>) {
        var top = 0f
        var bottom = 0f
    }

    private var sections: List<Section> = emptyList()

    /** One section for everything, or one for each group that has tiles, in the groups' order. */
    private fun makeSections(): List<Section> {
        val of = groupOf ?: return listOf(Section(null, null, views))
        val byGroup = views.groupBy { of(it.tile) }
        val g = groups!!
        return (listOf(Groups.TOP) + g.all.map { it.id }).mapNotNull { id ->
            // Groups of one's own show even when empty, so that tiles can be dragged in.
            (byGroup[id] ?: if (g.isOwn(id)) emptyList() else null)?.let { Section(id, g.labelOf(id), it) }
        }
    }

    private val heading = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 27 * dp
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setShadowLayer(6 * dp, 0f, 1 * dp, 0x99000000.toInt())
    }

    private fun drawHeadings(canvas: Canvas) {
        for (s in sections) {
            val label = s.label ?: continue
            val text = TextUtils.ellipsize(label, heading, width - 2 * side, TextUtils.TruncateAt.END)
            val y = s.top + HEADING * dp - 13 * dp
            canvas.drawText(text, 0, text.length, side, y, heading)
            for (i in 0..2) canvas.drawCircle(width - side - (4 + i * 7) * dp, y - 9 * dp, 1.8f * dp, dots)
            if (s.views.isEmpty()) canvas.drawText(context.getString(R.string.group_empty), side, y + 36 * dp, hint)
        }
    }

    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3FFFFFF.toInt() }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3FFFFFF.toInt()
        textSize = 14 * dp
    }

    private fun headingAt(y: Float) =
        sections.firstOrNull { it.label != null && y >= it.top && y < it.top + HEADING * dp }

    /**
     * Moving a whole group. The tiles step aside for a list of all headings, short enough to fit
     * on the screen, so that a group can go anywhere in one stroke.
     */
    private class Mover(val order: MutableList<Section>, val moving: Section, val top: Float, val step: Float, val visible: Rect)

    private var mover: Mover? = null

    private fun startMove(s: Section): Boolean {
        val list = sections.filter { it.label != null }.toMutableList()
        val scroller = scroller() ?: return false
        if (list.size < 2) return false
        val from = scroller.scrollY - topIn(scroller) + scroller.paddingTop
        val area = Rect(0, from, width, from + scroller.height - scroller.paddingTop - scroller.paddingBottom)
        val step = minOf(54 * dp, (area.height() - 2 * gap) / list.size)
        // The heading stays under the finger if there is room above and below.
        val top = (touchY - (list.indexOf(s) + 0.5f) * step)
            .coerceIn(area.top + gap, maxOf(area.top + gap, area.bottom - gap - step * list.size))
        mover = Mover(list, s, top, step, area)
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
        return true
    }

    private fun moveGroup(ev: MotionEvent, m: Mover) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val to = ((ev.y - m.top) / m.step).toInt().coerceIn(0, m.order.lastIndex)
                if (m.order.indexOf(m.moving) != to) {
                    m.order.remove(m.moving)
                    m.order.add(to, m.moving)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mover = null
                val ids = m.order.mapNotNull { it.id }
                val before = sections.filter { it.label != null }.mapNotNull { it.id }
                if (ev.actionMasked == MotionEvent.ACTION_UP && ids != before) {
                    animateNextLayout = true
                    onGroupsMoved(ids)
                }
                invalidate()
            }
        }
    }

    private fun drawMover(canvas: Canvas, m: Mover) {
        bandPaint.color = 0xA6000000.toInt()
        canvas.drawRect(m.visible.left.toFloat(), m.visible.top - height.toFloat(), width.toFloat(), m.visible.bottom + height.toFloat(), bandPaint)
        fun row(s: Section, y: Float, on: Boolean) {
            val inset = side
            bandPaint.color = if (on) (style.accent or (0xFF shl 24)) else 0x33FFFFFF
            canvas.drawRect(inset, y + 2 * dp, width - inset, y + m.step - 2 * dp, bandPaint)
            val size = heading.textSize
            heading.textSize = minOf(21 * dp, m.step * 0.5f)
            val text = TextUtils.ellipsize(s.label, heading, width - 2 * inset - 60 * dp, TextUtils.TruncateAt.END)
            canvas.drawText(text, 0, text.length, inset + 14 * dp, y + m.step / 2 + heading.textSize * 0.35f, heading)
            heading.textSize = size
            for (i in -1..1) canvas.drawRect(width - inset - 32 * dp, y + m.step / 2 + i * 5 * dp - dp, width - inset - 14 * dp, y + m.step / 2 + i * 5 * dp, dots)
        }
        m.order.forEachIndexed { i, s -> if (s !== m.moving) row(s, m.top + i * m.step, false) }
        row(m.moving, (touchY - m.step / 2).coerceIn(m.top - m.step / 2, m.top + (m.order.size - 0.5f) * m.step), true)
    }

    // ---- Layout -------------------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val unit = (w - 2 * side - gap * (columns - 1)) / columns
        val pitch = unit + gap
        var bottom = 0
        fun place(v: TileView, cell: Cell, top: Float) {
            val s = v.tile.size
            val l = (side + cell.col * pitch).toInt()
            val t = (top + cell.row * pitch).toInt()
            val tw = (unit * s.w + gap * (s.w - 1)).toInt()
            val th = (unit * s.h + gap * (s.h - 1)).toInt()
            slots.getOrPut(v) { Rect() }.set(l, t, l + tw, t + th)
            v.measure(
                MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(th, MeasureSpec.EXACTLY),
            )
            bottom = maxOf(bottom, t + th)
        }

        band.setEmpty()
        sections = makeSections()
        var y = gap
        for (section in sections) {
            section.top = y
            if (section.label != null) y += HEADING * dp
            val sizes = section.views.map { it.tile.size }
            val cells = GridPacker.pack(sizes, columns)
            var bandRow = Int.MAX_VALUE
            var bandHeight = 0f
            val folder = section.views.indexOf(openFolder)
            if (folder >= 0) {
                bandRow = GridPacker.rowBelow(cells, sizes, folder)
                val kidCells = GridPacker.pack(kids.map { it.tile.size }, columns)
                val rows = kids.indices.maxOfOrNull { kidCells[it].row + kids[it].tile.size.h } ?: 1
                val top = y + bandRow * pitch
                val header = 46 * dp
                kids.forEachIndexed { i, v -> place(v, kidCells[i], top + header) }
                bandHeight = header + rows * pitch + 2 * gap
                band.set(0, top.toInt(), w, (top + bandHeight - gap).toInt())
                title.measure(
                    MeasureSpec.makeMeasureSpec((w - 2 * side).toInt(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(header.toInt(), MeasureSpec.EXACTLY),
                )
                bottom = maxOf(bottom, band.bottom)
            }
            section.views.forEachIndexed { i, v -> place(v, cells[i], y + if (cells[i].row >= bandRow) bandHeight else 0f) }
            y += (cells.indices.maxOfOrNull { cells[it].row + sizes[it].h } ?: 0) * pitch + bandHeight
            if (section.views.isEmpty()) y += 34 * dp // Room for the hint.
            bottom = maxOf(bottom, y.toInt())
            section.bottom = y
        }
        setMeasuredDimension(w, resolveSize((bottom + side).toInt(), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val animate = animateNextLayout
        animateNextLayout = false
        if (!band.isEmpty) {
            title.layout(side.toInt(), band.top, side.toInt() + title.measuredWidth, band.top + title.measuredHeight)
        }
        for (v in all) {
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
        if (v === openFolder) closeFolder()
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
        all.forEach {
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
        endDrag(drop = false)
        selected = null
        all.forEach { it.settle() }
        onEditModeChanged(false)
        invalidate()
    }

    private fun endDrag(drop: Boolean) {
        val v = dragging ?: return
        val target = mergeTarget
        removeCallbacks(autoScroll)
        removeCallbacks(applyPlan)
        markMerge(null)
        if (drop && target != null) {
            dragging = null
            merge(v, target)
        } else {
            if (drop) applyPlan.run()
            dragging = null
            slideHome(v)
        }
        plan = null
        commit()
    }

    /** Lights up the tile that a drop would turn into a folder. */
    private fun markMerge(target: TileView?) {
        if (target === mergeTarget) return
        mergeTarget?.animate()?.alpha(0.6f)?.scaleX(0.92f)?.scaleY(0.92f)?.setStartDelay(0)?.setDuration(120)?.start()
        mergeTarget = target
        target?.animate()?.alpha(1f)?.scaleX(1.04f)?.scaleY(1.04f)?.setStartDelay(0)?.setDuration(120)?.start()
    }

    private fun followFinger() {
        val v = dragging ?: return
        if (!moved) return
        v.translationX = touchX - grabX - v.left
        v.translationY = touchY - grabY - v.top
        v.invalidate()
        invalidate()
    }

    /** Works out what a drop here would do: merge into the tile below, or move beside it. */
    private fun hover() {
        val v = dragging ?: return
        val cx = (touchX - grabX + v.width / 2).toInt()
        val cy = (touchY - grabY + v.height / 2).toInt()
        val over = all.firstOrNull { it !== v && slots[it]?.contains(cx, cy) == true }
        val core = over?.takeIf { canMerge(v, it) }?.let { slots[it] }?.let {
            abs(cx - it.exactCenterX()) < it.width() * 0.27f && abs(cy - it.exactCenterY()) < it.height() * 0.27f
        } == true
        markMerge(if (core) over else null)

        var next = when {
            core -> null
            over != null -> if (over in kids) Place(true, kids.indexOf(over)) else Place(false, views.indexOf(over), groupOf?.invoke(over.tile))
            slots[v]?.contains(cx, cy) == true -> null
            band.contains(cx, cy) -> Place(true, Int.MAX_VALUE)
            // The empty part of a group, or its heading: to the end of that group.
            grouped -> (sections.firstOrNull { cy < it.bottom } ?: sections.lastOrNull())?.let { s ->
                val last = s.views.lastOrNull { it !== v }
                when {
                    last != null -> Place(false, views.indexOf(last), s.id)
                    s.views.isEmpty() -> Place(false, Int.MAX_VALUE, s.id)
                    else -> null
                }
            }
            cy > (views.filter { it !== v }.maxOfOrNull { slots[it]?.bottom ?: 0 } ?: 0) -> Place(false, Int.MAX_VALUE)
            else -> null
        }
        if (next?.inFolder == true && !v.tile.canJoinFolder) next = null
        // Wait for real movement after a swap, or two tiles could trade places forever.
        if (next != null && hypot(touchX - lastSwapX, touchY - lastSwapY) < 14 * dp) next = null
        if (next == plan) return
        plan = next
        removeCallbacks(applyPlan)
        // A short rest is needed, so that tiles do not flee while being approached for a folder.
        if (next != null) postDelayed(applyPlan, 170)
    }

    private val applyPlan = Runnable {
        val v = dragging ?: return@Runnable
        val p = plan ?: return@Runnable
        plan = null
        val to = if (p.inFolder) kids else views
        val from = if (v in kids) kids else views
        val index = if (p.index == Int.MAX_VALUE) to.size else p.index
        val regroup = p.group != null && groupOf?.invoke(v.tile) != p.group
        if (!regroup && from === to && from.indexOf(v) == index.coerceAtMost(from.lastIndex)) return@Runnable
        // Dragged into another group by hand, a tile stays there.
        if (regroup) v.tile = v.tile.copy(group = p.group)
        from.remove(v)
        to.add(index.coerceAtMost(to.size), v)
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
            hover()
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
        // Lifting right after the long press never reaches onTouchEvent.
        if (editing && (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL)) {
            endDrag(drop = false)
        }
        return editing
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        touchX = ev.x
        touchY = ev.y
        mover?.let {
            moveGroup(ev, it)
            return true
        }
        if (!editing) return super.onTouchEvent(ev)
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
                } else if (pressed != null || headingAt(ev.y) != null) {
                    postDelayed(grabPressed, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(ev.x - downX, ev.y - downY) > slop) {
                    removeCallbacks(grabPressed)
                    moved = true
                    if (dragging == null && pressed != null && pressed === selected) startDrag(pressed!!)
                    if (dragging != null) moved = true // startDrag() cleared it.
                }
                followFinger()
                if (moved) hover()
                if (moved && dragging != null) {
                    removeCallbacks(autoScroll)
                    postOnAnimation(autoScroll)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(grabPressed)
                val wasDragging = dragging != null
                endDrag(drop = moved)
                if (!wasDragging && !moved) tap()
                pressed = null
                pressedButton = 0
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(grabPressed)
                endDrag(drop = false)
                pressed = null
                pressedButton = 0
            }
        }
        return true
    }

    /** A long press picks up any tile, also while another one is selected. */
    private val grabPressed = Runnable {
        if (!editing) return@Runnable
        val v = pressed
        if (v != null) {
            if (v.parent === this) startDrag(v)
        } else {
            headingAt(downY)?.let(::startMove)
        }
    }

    private fun tap() {
        val s = selected
        when {
            pressedButton == UNPIN && s != null -> {
                if (s.tile.isFolder) {
                    // Taking a folder apart keeps its tiles on Start.
                    if (s !== openFolder) openFolder(s)
                    dissolve(s)
                    all.forEach { it.animate().cancel(); it.alpha = 0.6f; it.scaleX = 0.92f; it.scaleY = 0.92f }
                } else {
                    drop(s)
                }
                commit()
                if (views.isEmpty()) exitEdit() else invalidate()
            }
            pressedButton == RESIZE && s != null -> {
                s.tile = s.tile.copy(size = s.tile.nextSize())
                commit()
            }
            pressedButton == MENU && s != null -> onMenu(s)
            pressed == null && title.visibility == VISIBLE && downY.toInt() in title.top..title.bottom -> renameFolder()
            pressed != null && pressed !== s -> select(pressed!!)
            else -> exitEdit()
        }
    }

    private fun tileAt(x: Float, y: Float) =
        all.firstOrNull { slots[it]?.contains(x.toInt(), y.toInt()) == true }

    private fun buttonCenter(which: Int): Pair<Float, Float>? {
        val s = selected ?: return null
        val r = BUTTON * dp
        if (which == MENU) {
            return (s.left + s.translationX).coerceAtLeast(r + 1) to s.top + s.translationY + s.height
        }
        val right = s.left + s.translationX + s.width
        val x = right.coerceAtMost(width - r - 1)
        val top = s.top + s.translationY
        return if (which == UNPIN) x to top.coerceAtLeast(r + 1) else x to top + s.height
    }

    private fun buttonAt(x: Float, y: Float): Int = listOf(UNPIN, RESIZE, MENU)
        .mapNotNull { b -> buttonCenter(b)?.let { b to hypot(it.first - x, it.second - y) } }
        .filter { it.second < 26 * dp }.minByOrNull { it.second }?.first ?: 0

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2 * dp
    }

    private val bandPaint = Paint()

    override fun dispatchDraw(canvas: Canvas) {
        mover?.let { return drawMover(canvas, it) }
        drawHeadings(canvas)
        if (openFolder != null && !band.isEmpty) {
            bandPaint.color = 0x66000000
            canvas.drawRect(band, bandPaint)
            bandPaint.color = style.accent
            canvas.drawRect(0f, band.top.toFloat(), width.toFloat(), band.top + 2 * dp, bandPaint)
        }
        super.dispatchDraw(canvas)
        if (!editing || selected == null || (dragging != null && moved)) return
        val k = 5 * dp
        buttonCenter(UNPIN)?.let { (x, y) ->
            canvas.drawCircle(x, y, BUTTON * dp, fill)
            canvas.drawLine(x - k, y - k, x + k, y + k, ink)
            canvas.drawLine(x - k, y + k, x + k, y - k, ink)
        }
        buttonCenter(MENU)?.let { (x, y) ->
            canvas.drawCircle(x, y, BUTTON * dp, fill)
            for (i in -1..1) canvas.drawPoint(x + i * k, y, ink)
        }
        buttonCenter(RESIZE)?.let { (x, y) ->
            canvas.drawCircle(x, y, BUTTON * dp, fill)
            // The arrow points the way the tile will change: out for wider, in for smaller.
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(
                selected!!.tile.let {
                    val next = it.nextSize()
                    when {
                        next.w > it.size.w -> 0f
                        next.h > it.size.h -> 90f
                        next.h == it.size.h -> 180f
                        else -> 225f
                    }
                },
            )
            canvas.drawLine(-k * 1.2f, 0f, k * 1.2f, 0f, ink)
            canvas.drawLine(k * 1.2f, 0f, k * 0.3f, -k * 0.9f, ink)
            canvas.drawLine(k * 1.2f, 0f, k * 0.3f, k * 0.9f, ink)
            canvas.restore()
        }
    }

    // ---- Effects ------------------------------------------------------------------------------

    fun invalidateTiles() = all.forEach { it.invalidate() }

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
        const val MENU = 3
        const val BUTTON = 15f

        /** Height of the line with a group's name, in dp. */
        const val HEADING = 58
    }
}
