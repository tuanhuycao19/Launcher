package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * A Start menu that floats over the tiles, in the manner of Windows 11: search, what is pinned,
 * what is used most, and all apps one tap away. This view covers the screen; a touch beside the
 * panel closes it.
 */
@SuppressLint("ViewConstructor")
class StartMenu(context: Context, private val style: TileStyle, val list: AppListPage) : FrameLayout(context) {
    /** What to show under "pinned": apps and shortcuts. */
    var pinned: () -> List<Tile> = { emptyList() }
    var frequent: () -> List<AppInfo> = { emptyList() }
    var onLaunch: (AppInfo, View) -> Unit = { _, _ -> }
    var onShortcut: (Tile, View) -> Unit = { _, _ -> }
    var onMenu: (AppInfo, View) -> Unit = { _, _ -> }
    var onSettings: () -> Unit = {}

    /** Null hides the lock button. */
    var lock: () -> (() -> Unit)? = { null }
    var onOpened: () -> Unit = {}

    private val dp = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val radius = 14 * dp

    private val panel = object : FrameLayout(context) {
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (style.backdrop.sharp == null) canvas.drawColor(0xF0202028.toInt()) else {
                // Blurred picture under a dark coat, so that names read well over any background.
                style.backdrop.drawGlass(canvas, w, h, left + translationX, top + translationY, radius, style.accent, style.opacity / 3)
                canvas.drawColor(0x8C14141C.toInt())
            }
        }
    }.apply {
        setWillNotDraw(false)
        isClickable = true // Touches on the panel must not close it.
        elevation = 18 * dp
        foreground = pill(0, 0x4DFFFFFF, radius)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(16), 0, px(16), px(8))
    }
    private val front = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val everything = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val lockButton = label("⏻", 20f).apply {
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.lock_now)
    }

    val isOpen get() = visibility == VISIBLE && !closing
    private var closing = false

    init {
        visibility = GONE
        setOnClickListener { close() }

        front.addView(
            label(context.getString(R.string.search_hint), 15f, 0xB3FFFFFF.toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(18), 0, px(18), 0)
                background = pill(0x33000000, 0x40FFFFFF)
                setOnClickListener {
                    showAll()
                    list.openSearch()
                }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(42)).apply { setMargins(px(18), px(18), px(18), px(6)) },
        )
        front.addView(
            ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        front.addView(foot(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(54)))
        panel.addView(front)

        everything.addView(
            button("‹  " + context.getString(R.string.back)) { showFront() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(32)).apply { setMargins(px(16), px(12), 0, 0) },
        )
        everything.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        panel.addView(everything)
        addView(panel, LayoutParams(0, 0, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
    }

    private fun label(s: String, size: Float, color: Int = Color.WHITE) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(color)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun pill(color: Int, line: Int, r: Float = 21 * dp) = GradientDrawable().apply {
        setColor(color)
        setStroke(px(1), line)
        cornerRadius = r
    }

    private fun button(s: String, onClick: () -> Unit) = label(s, 13f).apply {
        gravity = Gravity.CENTER
        setPadding(px(12), 0, px(12), 0)
        background = pill(0x26FFFFFF, 0x1FFFFFFF, 5 * dp)
        setOnClickListener { onClick() }
    }

    private fun foot() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0x33000000)
        setPadding(px(24), 0, px(14), 0)
        addView(
            label("⚙   " + context.getString(R.string.settings_title), 14f).apply {
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { onSettings() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
        addView(lockButton, LinearLayout.LayoutParams(px(48), LinearLayout.LayoutParams.MATCH_PARENT))
    }

    /** Free space above and below the panel, taken by the system bars, the keyboard and the Start button. */
    fun setInsets(top: Int, bottom: Int) {
        setPadding(0, top + px(8), 0, bottom + px(8))
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        panel.layoutParams = (panel.layoutParams as LayoutParams).apply {
            width = minOf(MeasureSpec.getSize(widthMeasureSpec) - px(24), px(460))
            height = minOf(room, px(620)).coerceAtLeast(0)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    // ---- Contents -----------------------------------------------------------------------------

    /** Rebuilds the front page; cheap enough to do on every opening. */
    fun refresh() {
        if (visibility != VISIBLE) return
        body.removeAllViews()
        heading(R.string.menu_pinned, button(context.getString(R.string.menu_all) + "  ›") { showAll() })
        val tiles = pinned().take(20)
        for (line in tiles.chunked(COLUMNS)) {
            val row = LinearLayout(context)
            for (i in 0 until COLUMNS) row.addView(line.getOrNull(i)?.let(::cell) ?: View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(row)
        }
        val used = frequent().take(6)
        if (used.isNotEmpty()) {
            heading(R.string.menu_suggested, null)
            for (pair in used.chunked(2)) {
                val row = LinearLayout(context)
                for (i in 0..1) row.addView(pair.getOrNull(i)?.let(::suggestion) ?: View(context), LinearLayout.LayoutParams(0, px(54), 1f))
                body.addView(row)
            }
        }
        val action = lock()
        lockButton.visibility = if (action == null) GONE else VISIBLE
        lockButton.setOnClickListener { action?.invoke() }
        panel.invalidate()
    }

    private fun heading(text: Int, end: View?) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(label(context.getString(text), 15f).apply { typeface = bold }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        end?.let { row.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(28))) }
        body.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(44)).apply { setMargins(px(8), px(4), px(8), 0) })
    }

    private fun press(v: View, app: AppInfo?, tile: Tile?) {
        v.setOnClickListener { if (app != null) onLaunch(app, v) else if (tile != null) onShortcut(tile, v) }
        if (app != null) v.setOnLongClickListener {
            onMenu(app, v)
            true
        }
    }

    private fun cell(tile: Tile): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(2), px(8), px(2), px(6))
        val app = if (tile.isShortcut) null else style.apps.find(tile.key)
        addView(IconBox(context, style).apply { this.app = app; this.tile = tile }, LinearLayout.LayoutParams(px(46), px(46)))
        addView(
            label(app?.label ?: tile.label, 12f).apply {
                gravity = Gravity.CENTER
                setPadding(0, px(5), 0, 0)
            },
        )
        press(this, app, tile)
    }

    private fun suggestion(app: AppInfo): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(8), 0, px(4), 0)
        addView(IconBox(context, style).apply { this.app = app }, LinearLayout.LayoutParams(px(36), px(36)))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(10), 0, 0, 0)
                addView(label(app.label, 13f))
                addView(label(context.getString(R.string.menu_often), 11f, 0x99FFFFFF.toInt()))
            },
        )
        press(this, app, null)
    }

    /** Icons that have just been loaded. */
    fun refreshIcons() {
        if (visibility != VISIBLE) return
        fun walk(v: View) {
            if (v is IconBox) v.invalidate()
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(body)
        list.refreshIcons()
    }

    private fun showAll() {
        front.visibility = GONE
        everything.visibility = VISIBLE
        list.rebuild()
    }

    private fun showFront() {
        list.reset()
        everything.visibility = GONE
        front.visibility = VISIBLE
    }

    // ---- Opening and closing ------------------------------------------------------------------

    fun toggle() = if (isOpen) close() else open()

    private fun open() {
        closing = false
        visibility = VISIBLE
        showFront()
        refresh()
        onOpened()
        panel.animate().cancel()
        panel.alpha = 0f
        panel.translationY = 70 * dp
        slide(0f, 1f, 260).start()
    }

    fun close(animate: Boolean = true) {
        if (visibility != VISIBLE) return
        list.reset()
        panel.animate().cancel()
        if (!animate) {
            closing = false
            visibility = GONE
            return
        }
        closing = true
        slide(50 * dp, 0f, 150).withEndAction {
            // Opened again in the meantime?
            if (closing) {
                closing = false
                visibility = GONE
            }
        }.start()
    }

    private fun slide(y: Float, alpha: Float, ms: Long) = panel.animate().translationY(y).alpha(alpha).setDuration(ms)
        .setInterpolator(DecelerateInterpolator(2.2f)).withEndAction(null)
        .setUpdateListener { panel.invalidate() } // The glass shows what is behind it at each height.

    /** Returns false if there was nothing to go back from. */
    fun back(): Boolean {
        if (!isOpen) return false
        when {
            front.visibility == VISIBLE -> close()
            !list.back() -> showFront()
        }
        return true
    }

    private companion object {
        const val COLUMNS = 4
    }
}
