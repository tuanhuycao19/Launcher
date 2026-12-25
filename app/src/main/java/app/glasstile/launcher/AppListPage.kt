package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView

/** Alphabetical app list with search; tapping a letter header opens the jump grid. */
@SuppressLint("ViewConstructor")
class AppListPage(context: Context, private val style: TileStyle) : FrameLayout(context) {
    var onPin: (AppInfo) -> Unit = {}
    var isPinned: (AppInfo) -> Boolean = { false }
    var onLaunch: (AppInfo, View) -> Unit = { _, _ -> }
    var onUninstall: (AppInfo) -> Unit = {}
    var onSettings: () -> Unit = {}

    private val dp = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)

    private val rows = ArrayList<Any>() // Char (section header) or AppInfo.
    private val rowAdapter = RowAdapter()
    private val list = ListView(context).apply {
        divider = null
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        setSelector(android.R.color.transparent)
        adapter = rowAdapter
    }
    private val search = EditText(context).apply {
        hint = context.getString(R.string.search_hint)
        setHintTextColor(0x99FFFFFF.toInt())
        setTextColor(Color.WHITE)
        textSize = 17f
        typeface = light
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(px(12), 0, px(12), 0)
        setBackgroundColor(0x33FFFFFF)
    }
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isFocusableInTouchMode = true // Keeps the search box from taking focus by itself.
    }
    private val jump = GridLayout(context).apply {
        columnCount = 4
        setPadding(px(18), px(18), px(18), px(18))
    }
    private val jumpOverlay = ScrollView(context).apply {
        setBackgroundColor(0xE6000000.toInt())
        isFillViewport = true
        visibility = GONE
        addView(jump)
    }

    init {
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(search, LinearLayout.LayoutParams(0, px(44), 1f))
        bar.addView(
            TextView(context).apply {
                text = "⋯"
                textSize = 26f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                contentDescription = context.getString(R.string.settings_title)
                setOnClickListener { onSettings() }
            },
            LinearLayout.LayoutParams(px(52), px(48)),
        )
        column.addView(
            bar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(48)).apply {
                setMargins(px(16), px(10), px(4), px(6))
            },
        )
        column.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column)
        addView(jumpOverlay)
        jump.setOnClickListener { closeJump() }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                rebuild()
                list.setSelection(0)
            }
        })
        search.setOnEditorActionListener { v, _, _ ->
            (rows.firstOrNull { it is AppInfo } as? AppInfo)?.let { onLaunch(it, v) }
            true
        }
        list.setOnItemClickListener { _, view, position, _ ->
            when (val r = rows[position]) {
                is AppInfo -> onLaunch(r, view)
                is Char -> openJump()
            }
        }
        list.setOnItemLongClickListener { _, view, position, _ ->
            (rows[position] as? AppInfo)?.let { showMenu(it, view) }
            true
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
            }

            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) = Unit
        })
    }

    fun setInsets(top: Int, bottom: Int) {
        column.setPadding(0, top, 0, 0)
        list.setPadding(0, 0, 0, bottom + px(12))
        jumpOverlay.setPadding(0, top, 0, bottom)
    }

    fun rebuild() {
        val q = AppInfo.fold(search.text.toString().trim())
        rows.clear()
        if (q.isEmpty()) {
            var last: Char? = null
            for (a in style.apps.list) {
                if (a.letter != last) rows += a.letter
                last = a.letter
                rows += a
            }
        } else {
            // Names with a word starting with the query come first.
            rows.addAll(
                style.apps.list.filter { q in it.searchText }
                    .sortedBy { a -> if (a.searchText.split(' ').any { it.startsWith(q) }) 0 else 1 },
            )
        }
        rowAdapter.notifyDataSetChanged()
    }

    fun refreshIcons() = rowAdapter.notifyDataSetChanged()

    fun reset() {
        closeJump()
        hideKeyboard()
        if (search.text.isNotEmpty()) search.setText("")
        search.clearFocus()
        list.setSelection(0)
    }

    /** Returns true if there was something to close. */
    fun back(): Boolean = when {
        jumpOverlay.visibility == VISIBLE -> {
            closeJump()
            true
        }
        search.text.isNotEmpty() -> {
            search.setText("")
            true
        }
        else -> false
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        search.clearFocus()
    }

    private fun showMenu(app: AppInfo, anchor: View) {
        val menu = PopupMenu(context, anchor, Gravity.CENTER_HORIZONTAL)
        if (!isPinned(app)) menu.menu.add(R.string.pin).setOnMenuItemClickListener { onPin(app); true }
        menu.menu.add(R.string.app_info).setOnMenuItemClickListener { style.apps.showInfo(app); true }
        menu.menu.add(R.string.uninstall).setOnMenuItemClickListener { onUninstall(app); true }
        menu.show()
    }

    private fun openJump() {
        hideKeyboard()
        jump.removeAllViews()
        val present = rows.filterIsInstance<Char>().toSet()
        val cell = (width - px(36) - px(8) * 4) / 4
        for (c in listOf('#') + ('A'..'Z')) {
            val on = c in present
            jump.addView(
                TextView(context).apply {
                    text = c.lowercase()
                    textSize = 28f
                    typeface = light
                    gravity = Gravity.BOTTOM or Gravity.START
                    setPadding(px(8), 0, 0, px(4))
                    setTextColor(if (on) Color.WHITE else 0x66FFFFFF)
                    setBackgroundColor(if (on) style.accent else 0x22FFFFFF)
                    if (on) {
                        setOnClickListener {
                            closeJump()
                            list.setSelection(rows.indexOf(c))
                        }
                    }
                },
                GridLayout.LayoutParams().apply {
                    width = cell
                    height = (cell * 0.8f).toInt()
                    setMargins(px(4), px(4), px(4), px(4))
                },
            )
        }
        jumpOverlay.alpha = 0f
        jumpOverlay.visibility = VISIBLE
        jumpOverlay.animate().alpha(1f).setDuration(160).start()
    }

    private fun closeJump() {
        jumpOverlay.animate().cancel()
        jumpOverlay.visibility = GONE
    }

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is Char) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val r = rows[position]) {
                is AppInfo -> (convertView as? AppRow ?: AppRow(context)).also { it.bind(r) }
                else -> (convertView as? HeaderRow ?: HeaderRow(context)).also { it.bind(r as Char) }
            }
    }

    private inner class HeaderRow(context: Context) : FrameLayout(context) {
        private val text = TextView(context).apply {
            textSize = 24f
            typeface = light
            gravity = Gravity.BOTTOM or Gravity.START
            setPadding(px(7), 0, 0, px(2))
        }

        init {
            addView(text, LayoutParams(px(48), px(48)).apply { setMargins(px(16), px(8), 0, px(5)) })
        }

        fun bind(c: Char) {
            text.text = c.lowercase()
            text.setTextColor(Color.WHITE)
            text.background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(px(2), style.accent)
                setColor(0x22000000)
            }
        }
    }

    private inner class AppRow(context: Context) : LinearLayout(context) {
        private val icon = IconBox(context)
        private val name = TextView(context).apply {
            textSize = 20f
            typeface = light
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(px(14), 0, px(16), 0)
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LayoutParams(px(48), px(48)).apply { setMargins(px(16), px(5), 0, px(5)) })
            addView(name)
        }

        fun bind(a: AppInfo) {
            name.text = a.label
            icon.app = a
            icon.invalidate()
        }
    }

    private inner class IconBox(context: Context) : View(context) {
        var app: AppInfo? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val box = android.graphics.RectF()
        override fun onDraw(canvas: Canvas) {
            box.set(0f, 0f, width.toFloat(), height.toFloat())
            paint.color = (style.accent and 0xFFFFFF) or (0xA6 shl 24)
            val r = style.corner.coerceAtMost(width / 2f)
            canvas.drawRoundRect(box, r, r, paint)
            paint.color = Color.WHITE
            val bmp = app?.let { style.apps.icon(it) } ?: return
            box.inset(width * 0.15f, height * 0.15f)
            canvas.drawBitmap(bmp, null, box, paint)
        }
    }
}
