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
import android.widget.ScrollView
import android.widget.TextView

/** Alphabetical app list with search; tapping a letter header opens the jump grid. */
@SuppressLint("ViewConstructor")
class AppListPage(context: Context, private val style: TileStyle, private val lead: View? = null) : FrameLayout(context) {
    /** With a [lead] view above the apps this is the inside of the Start menu, drawn smaller. */
    private val inMenu = lead != null

    var onLaunch: (AppInfo, View) -> Unit = { _, _ -> }
    var onMenu: (AppInfo, View) -> Unit = { _, _ -> }
    var onSettings: () -> Unit = {}

    private val dp = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)

    /** Most used apps, best first. */
    var frequent: () -> List<AppInfo> = { emptyList() }
    var onShortcut: (Tile, View) -> Unit = { _, _ -> }
    var onSearchAction: (SearchAction, String) -> Unit = { _, _ -> }

    /** A search result that is not an app. [glyph] stands in for an icon. */
    private class Extra(val title: String, val note: String, val glyph: String, val tile: Tile?, val run: (View) -> Unit)

    /** Apps side by side: the most used ones, or a line of the grid. */
    private class Cells(val apps: List<AppInfo>, val frequent: Boolean)

    private object Lead

    private val rows = ArrayList<Any>() // Char (section header), AppInfo, Cells, Extra or Lead.

    /** The row where each letter starts. */
    private val letterRows = LinkedHashMap<Char, Int>()
    private val columns get() = if (style.appGrid || inMenu) 4 else 5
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
        if (inMenu) {
            textSize = 15f
            setPadding(px(16), 0, px(16), 0)
            compoundDrawablePadding = px(10)
            val glass = context.getDrawable(R.drawable.ic_search)!!.apply { setBounds(0, 0, px(18), px(18)) }
            setCompoundDrawables(glass, null, null, null)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x40000000)
                setStroke(px(1), 0x40FFFFFF)
                cornerRadius = 21 * dp
            }
        } else {
            setBackgroundColor(0x33FFFFFF)
        }
    }
    private val letterBar = LetterBar(context, style)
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
        bar.addView(search, LinearLayout.LayoutParams(0, px(if (inMenu) 42 else 44), 1f))
        if (!inMenu) bar.addView(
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
                if (inMenu) setMargins(px(16), px(14), px(16), px(8)) else setMargins(px(16), px(10), px(4), px(6))
            },
        )
        val body = FrameLayout(context).apply {
            addView(list)
            addView(letterBar)
        }
        letterBar.onLetter = { c ->
            hideKeyboard()
            letterRows[c]?.let(list::setSelection)
        }
        column.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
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
            // The best match: an app, else whatever comes first.
            when (val r = rows.firstOrNull { it is AppInfo } ?: rows.firstOrNull()) {
                is AppInfo -> onLaunch(r, v)
                is Extra -> r.run(v)
            }
            true
        }
        list.setOnItemClickListener { _, view, position, _ ->
            when (val r = rows[position]) {
                is AppInfo -> onLaunch(r, view)
                is Char -> openJump()
                is Extra -> r.run(view)
            }
        }
        list.setOnItemLongClickListener { _, view, position, _ ->
            (rows[position] as? AppInfo)?.let { onMenu(it, view) }
            true
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
            }

            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) = showLetters()
        })
        // Jumps to a row are not reported as scrolling, but they do lay the list out.
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showLetters() }
    }

    fun setInsets(top: Int, bottom: Int) {
        column.setPadding(0, top, 0, 0)
        list.setPadding(0, 0, 0, bottom + px(12))
        letterBar.setPadding(0, 0, 0, bottom)
        jumpOverlay.setPadding(0, top, 0, bottom)
    }

    /** Marks the letter at the top. In the menu they keep away from the pinned apps above the list. */
    private fun showLetters() {
        val top = rows.getOrNull(list.firstVisiblePosition)
        letterBar.current = when (top) {
            is Char -> top
            is AppInfo -> top.letter
            is Cells -> if (top.frequent) null else top.apps[0].letter
            else -> null
        }
        letterBar.visibility = if (letterBar.letters.isEmpty()) GONE else if (top === Lead) INVISIBLE else VISIBLE
    }

    fun rebuild() {
        val typed = search.text.toString().trim()
        val q = AppInfo.fold(typed)
        rows.clear()
        letterRows.clear()
        val shown = style.apps.list.filter { it.key !in style.hidden }
        if (q.isEmpty()) {
            if (inMenu) rows += Lead
            frequent().filter { it.key !in style.hidden }.take(columns).takeIf { it.isNotEmpty() }?.let { rows += Cells(it, true) }
            if (style.appGrid) {
                for (line in shown.chunked(columns)) {
                    line.forEach { letterRows.putIfAbsent(it.letter, rows.size) }
                    rows += Cells(line, false)
                }
            } else {
                for (a in shown) {
                    if (a.letter !in letterRows) {
                        letterRows[a.letter] = rows.size
                        rows += a.letter
                    }
                    rows += a
                }
            }
        } else {
            Calculator.answer(typed)?.let { answer ->
                rows += Extra("= $answer", context.getString(R.string.search_copy), "=", null) { onSearchAction(SearchAction.COPY, answer) }
            }
            // Names with a word starting with the query come first.
            rows.addAll(
                shown.filter { q in it.searchText }
                    .sortedBy { a -> if (a.searchText.split(' ').any { it.startsWith(q) }) 0 else 1 },
            )
            if (q.length > 1) {
                val packages = shown.map { it.packageName }.toSet()
                val words = q.split(' ')
                style.apps.allShortcuts.filter { s -> s.packageName in packages && words.all { it in s.searchText } }
                    // Typing an app's name alone lists the app, not everything it offers.
                    .filter { s -> words.any { it in AppInfo.fold(s.tile.label) } }.take(6)
                    .forEach { s -> rows += Extra(s.tile.label, s.appLabel, "", s.tile) { onShortcut(s.tile, it) } }
            }
            for (a in SearchAction.entries) {
                if (a == SearchAction.COPY) continue
                rows += Extra(context.getString(a.label), typed, a.glyph, null) { onSearchAction(a, typed) }
            }
        }
        letterBar.letters = letterRows.keys.toList() // None while searching.
        showLetters()
        rowAdapter.notifyDataSetChanged()
    }

    /** Repeats the search now that shortcuts are known. */
    fun shortcutsLoaded() {
        if (search.text.isNotEmpty()) rebuild()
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

    fun openSearch() {
        search.requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        search.clearFocus()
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
        override fun getViewTypeCount() = 6
        override fun getItemViewType(position: Int) = when (rows[position]) {
            is Char -> 0
            is AppInfo -> 1
            is Extra -> 2
            is Cells -> if ((rows[position] as Cells).frequent) 3 else 4
            else -> 5
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val r = rows[position]) {
                is AppInfo -> (convertView as? AppRow ?: AppRow(context)).also { it.bind(r) }
                is Extra -> (convertView as? ExtraRow ?: ExtraRow(context)).also { it.bind(r) }
                is Cells -> (convertView as? CellsRow)?.takeIf { it.columns == columns }.let { it ?: CellsRow(context, columns) }
                    .also { it.bind(r) }
                is Lead -> (convertView as? LeadRow ?: LeadRow(context)).also { it.bind() }
                else -> (convertView as? HeaderRow ?: HeaderRow(context)).also { it.bind(r as Char) }
            }
    }

    private inner class LeadRow(context: Context) : FrameLayout(context) {
        fun bind() {
            val v = lead!!
            if (v.parent === this) return
            (v.parent as? ViewGroup)?.removeView(v)
            addView(v)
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
            addView(text, LayoutParams(px(48), px(if (inMenu) 32 else 48)).apply { setMargins(px(if (inMenu) 20 else 16), px(8), 0, px(5)) })
        }

        fun bind(c: Char) {
            if (inMenu) {
                text.textSize = 14f
                text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                text.setTextColor(Color.WHITE)
                text.text = c.toString()
                return
            }
            text.text = c.lowercase()
            text.setTextColor(Color.WHITE)
            text.background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(px(2), style.accent)
                setColor(0x22000000)
            }
        }
    }

    private inner class AppRow(context: Context) : LinearLayout(context) {
        private val icon = IconBox(context, style)
        private val name = TextView(context).apply {
            textSize = 20f
            typeface = light
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(px(14), 0, px(34), 0)
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            if (inMenu) {
                icon.plain = true
                name.textSize = 15f
                name.typeface = Typeface.DEFAULT
                addView(icon, LayoutParams(px(32), px(32)).apply { setMargins(px(26), px(6), 0, px(6)) })
            } else {
                addView(icon, LayoutParams(px(48), px(48)).apply { setMargins(px(16), px(5), 0, px(5)) })
            }
            addView(name)
        }

        fun bind(a: AppInfo) {
            name.text = a.label
            icon.app = a
            icon.invalidate()
        }
    }

    private inner class ExtraRow(context: Context) : LinearLayout(context) {
        private val icon = IconBox(context, style)
        private fun line(size: Float, tint: Int) = TextView(context).apply {
            textSize = size
            typeface = light
            setTextColor(tint)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        private val title = line(18f, Color.WHITE)
        private val note = line(13f, 0xB3FFFFFF.toInt())

        init {
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LayoutParams(px(48), px(48)).apply { setMargins(px(16), px(5), 0, px(5)) })
            addView(
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(px(14), 0, px(16), 0)
                    addView(title)
                    addView(note)
                },
            )
        }

        fun bind(e: Extra) {
            title.text = e.title
            note.text = e.note
            icon.app = null
            icon.tile = e.tile
            icon.glyph = e.glyph
            icon.invalidate()
        }
    }

    private inner class CellsRow(context: Context, val columns: Int) : LinearLayout(context) {
        private val cells = List(columns) { AppCell(context) }

        init {
            for (c in cells) addView(c, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) // Empty cells keep the spacing.
        }

        fun bind(r: Cells) {
            // The grid leaves room for the letters on the right, and the row above it lines up.
            setPadding(px(10), px(6), px(if (style.appGrid) 30 else 10), px(if (r.frequent) 12 else 6))
            cells.forEachIndexed { i, c -> c.bind(r.apps.getOrNull(i)) }
        }
    }

    private inner class AppCell(context: Context) : LinearLayout(context) {
        private val icon = IconBox(context, style)
        private val name = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(px(2), px(4), px(2), 0)
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            icon.plain = inMenu
            px(if (inMenu) 44 else 54).let { addView(icon, LayoutParams(it, it)) }
            addView(name)
        }

        fun bind(app: AppInfo?) {
            visibility = if (app == null) INVISIBLE else VISIBLE
            if (app == null) return
            icon.app = app
            icon.invalidate()
            name.text = app.label
            setOnClickListener { onLaunch(app, this) }
            setOnLongClickListener {
                onMenu(app, this)
                true
            }
        }
    }
}

/** What the search can do with the typed text itself. */
enum class SearchAction(val label: Int, val glyph: String) {
    COPY(R.string.search_copy, "="),
    GOOGLE(R.string.search_google, "G"),
    YOUTUBE(R.string.search_youtube, "▶"),
    MAPS(R.string.search_maps, "◎"),
    STORE(R.string.search_store, "↓"),
}

/** An app's icon on a square of the accent colour. Set one of [app], [tile] and [glyph]. */
@SuppressLint("ViewConstructor")
class IconBox(context: Context, private val style: TileStyle) : View(context) {
    var app: AppInfo? = null
    var tile: Tile? = null
    var glyph = ""

    /** Without the square, as in the Start menu. */
    var plain = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val box = android.graphics.RectF()
    override fun onDraw(canvas: Canvas) {
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        paint.color = (style.accent and 0xFFFFFF) or (0xA6 shl 24)
        val r = style.corner.coerceAtMost(width / 2f)
        if (!plain) canvas.drawRoundRect(box, r, r, paint)
        paint.color = Color.WHITE
        if (glyph.isNotEmpty()) {
            paint.textSize = height * 0.5f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(glyph, width / 2f, height * 0.5f - (paint.ascent() + paint.descent()) / 2, paint)
            return
        }
        val bmp = app?.let { style.apps.icon(it) } ?: tile?.let { style.apps.icon(it) } ?: return
        if (!plain) box.inset(width * 0.15f, height * 0.15f)
        canvas.drawBitmap(bmp, null, box, paint)
    }
}
