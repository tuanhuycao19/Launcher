package app.glasstile.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var backdrop: Backdrop
    private lateinit var column: LinearLayout
    private lateinit var preview: Preview
    private lateinit var defaultButton: TextView
    private var notifButton: TextView? = null
    private var lockButton: TextView? = null
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val onBackdrop: () -> Unit = { preview.invalidate() }

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        backdrop = Backdrop.get(this)
        edgeToEdge()
        preview = Preview(this)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), px(24))
        }
        build()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            // The preview stays put while the options scroll.
            addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(230)))
            addView(
                ScrollView(context).apply { addView(column) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
            )
            setOnApplyWindowInsetsListener { v, insets ->
                val (_, bottom) = verticalInsets(insets)
                v.setPadding(0, 0, 0, bottom)
                insets
            }
        }
        setContentView(root)
        backdrop.addListener(onBackdrop)
        val m = resources.displayMetrics
        backdrop.update(prefs)
        if (backdrop.sharp == null) root.post {
            // Opened without the home screen running: size the picture ourselves.
            if (backdrop.sharp == null) backdrop.update(prefs, m.widthPixels, window.decorView.height)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        backdrop.removeListener(onBackdrop)
    }

    override fun onResume() {
        super.onResume()
        defaultButton.setText(if (isDefaultHome()) R.string.is_default else R.string.set_default)
        notifButton?.setText(
            if (NotificationTiles.isEnabled(this)) R.string.notif_access_on else R.string.notif_access,
        )
        lockButton?.setText(if (LockService.isEnabled(this)) R.string.lock_on else R.string.lock_off)
    }

    private fun build() {
        text(getString(R.string.settings_heading), 40f)

        header(R.string.tiles)
        slider(R.string.opacity, prefs.opacity, 100) { prefs.opacity = it; preview.invalidate() }
        slider(R.string.blur, prefs.blur, 100) { prefs.blur = it; backdrop.update(prefs) }
        slider(R.string.corner, prefs.corner, 28) { prefs.corner = it; preview.invalidate() }
        toggle(R.string.more_columns, prefs.columns == 6) { prefs.columns = if (it) 6 else 4 }
        toggle(R.string.white_icons, prefs.whiteIcons) { prefs.whiteIcons = it }

        header(R.string.accent)
        accents()

        header(R.string.background)
        button(R.string.bg_pick) {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK,
            )
        }
        button(R.string.bg_default) { setBackground(Background.DEFAULT) }
        button(R.string.bg_system) { setBackground(Background.SYSTEM) }
        button(R.string.bg_apply) { applyToSystem() }

        header(R.string.gestures)
        toggle(R.string.swipe_search, prefs.swipeSearch) { prefs.swipeSearch = it }
        if (resources.getBoolean(R.bool.live_tiles)) {
            lockButton = button(R.string.lock_off) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            text(getString(R.string.lock_note), 13f, 0xB3FFFFFF.toInt()).setPadding(0, px(6), 0, 0)
        }

        header(R.string.backup)
        button(R.string.backup_save) {
            val day = java.time.LocalDate.now()
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "glass-tiles-$day.json"),
                SAVE,
            )
        }
        button(R.string.backup_restore) {
            // Not every file manager knows the JSON type, so show all files.
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RESTORE,
            )
        }

        header(R.string.system)
        defaultButton = button(R.string.set_default) { requestHomeRole() }
        if (resources.getBoolean(R.bool.live_tiles)) {
            notifButton = button(R.string.notif_access) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
    }

    private fun setBackground(b: Background) {
        prefs.background = b
        backdrop.update(prefs)
    }

    private fun applyToSystem() {
        val bmp = backdrop.sharp ?: return
        thread {
            val ok = runCatching { WallpaperManager.getInstance(this).setBitmap(bmp) }.isSuccess
            runOnUiThread { toast(if (ok) R.string.bg_applied else R.string.bg_failed) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            PICK -> importPicture(uri)
            SAVE -> saveBackup(uri)
            RESTORE -> readBackup(uri)
        }
    }

    private fun saveBackup(uri: Uri) = thread {
        val ok = runCatching {
            val text = Backup.create(this, prefs)
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
        }.isSuccess
        runOnUiThread { toast(if (ok) R.string.backup_saved else R.string.backup_failed) }
    }

    private fun readBackup(uri: Uri) = thread {
        val backup = runCatching {
            contentResolver.openInputStream(uri)!!.use { Backup.parse(it.readBytes().decodeToString()) }
        }.getOrNull()
        runOnUiThread {
            when {
                isFinishing || isDestroyed -> Unit
                backup == null -> toast(R.string.backup_invalid)
                else -> AlertDialog.Builder(this)
                    .setMessage(getString(R.string.backup_confirm, backup.tiles.size))
                    .setPositiveButton(R.string.backup_replace) { _, _ -> applyBackup(backup) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
    }

    private fun applyBackup(backup: Backup) {
        if (runCatching { backup.restore(this, prefs) }.isFailure) return toast(R.string.backup_failed)
        backdrop.update(prefs)
        toast(R.string.backup_restored)
        recreate()
    }

    private fun importPicture(uri: Uri) {
        thread {
            val ok = Backdrop.importPicture(applicationContext, uri)
            runOnUiThread { if (ok) setBackground(Background.PICTURE) else toast(R.string.bg_failed) }
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    // ---- Widgets ------------------------------------------------------------------------------

    private fun text(s: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = s
        textSize = size
        typeface = light
        setTextColor(color)
        column.addView(this)
    }

    private fun header(res: Int) = text(getString(res), 24f).setPadding(0, px(22), 0, px(6))

    private fun slider(res: Int, value: Int, max: Int, onChange: (Int) -> Unit) {
        val label = text(getString(res, value), 16f)
        label.setPadding(0, px(8), 0, 0)
        column.addView(
            SeekBar(this).apply {
                this.max = max
                progress = value
                contentDescription = label.text
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, v: Int, fromUser: Boolean) {
                        label.text = getString(res, v)
                        contentDescription = label.text
                        onChange(v)
                    }

                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(40)),
        )
    }

    private fun toggle(res: Int, on: Boolean, onChange: (Boolean) -> Unit) {
        column.addView(
            Switch(this).apply {
                setText(res)
                textSize = 16f
                typeface = light
                setTextColor(Color.WHITE)
                isChecked = on
                setOnCheckedChangeListener { _, v -> onChange(v) }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(52)),
        )
    }

    private fun button(res: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        setText(res)
        textSize = 16f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = px(48)
        setPadding(px(14), px(8), px(14), px(8))
        background = android.graphics.drawable.GradientDrawable().apply { setStroke(px(2), 0xCCFFFFFF.toInt()) }
        setOnClickListener { onClick() }
        column.addView(
            this,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = px(8) },
        )
    }

    private fun accents() {
        val cols = 6
        val cell = (resources.displayMetrics.widthPixels - px(40)) / cols - px(6)
        val g = GridLayout(this).apply { columnCount = cols }
        val swatches = ArrayList<View>()
        for ((name, color) in ACCENTS) {
            val v = object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    canvas.drawColor(color)
                    if (prefs.accent != color) return
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 5 * dp
                    p.color = Color.WHITE
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
                }
            }
            v.contentDescription = name
            v.setOnClickListener {
                prefs.accent = color
                swatches.forEach(View::invalidate)
                preview.invalidate()
            }
            swatches += v
            g.addView(
                v,
                GridLayout.LayoutParams().apply {
                    width = cell
                    height = cell
                    setMargins(px(3), px(3), px(3), px(3))
                },
            )
        }
        column.addView(g)
    }

    /** Sample tiles over the current background. */
    private inner class Preview(context: Context) : View(context) {
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13 * dp
        }

        override fun onDraw(canvas: Canvas) {
            val screenH = rootView.height
            // Show the middle of the picture, where there is most to see.
            val offset = (screenH * 0.42f)
            canvas.save()
            canvas.translate(0f, -offset)
            if (backdrop.sharp != null) backdrop.drawFull(canvas, width, screenH, 0f) else canvas.drawColor(0xFF444444.toInt())
            canvas.restore()
            val gap = 5 * dp
            val s = 122 * dp
            val x = 14 * dp
            val y = height - s - 14 * dp
            val half = (s - gap) / 2
            fun pane(l: Float, t: Float, w: Float, h: Float, name: String) {
                canvas.save()
                canvas.translate(l, t)
                backdrop.drawGlass(
                    canvas, w, h, l, t + offset, prefs.corner * dp, prefs.accent, prefs.opacity,
                )
                canvas.drawText(name, 8 * dp, h - 10 * dp, label)
                canvas.restore()
            }
            pane(x, y, s, s, "Start")
            pane(x + s + gap, y, half, half, "")
            pane(x + s + gap, y + half + gap, half, half, "")
            val l = x + s + gap + half + gap
            pane(l, y, width - l - x, s, "Glass Tiles")
        }
    }

    private companion object {
        const val PICK = 2
        const val SAVE = 3
        const val RESTORE = 4

        /** Windows Phone 8 accents, plus white and black for clear or smoked glass. */
        val ACCENTS = listOf(
            "lime" to 0xFFA4C400.toInt(), "green" to 0xFF60A917.toInt(), "emerald" to 0xFF008A00.toInt(),
            "teal" to 0xFF00ABA9.toInt(), "cyan" to 0xFF1BA1E2.toInt(), "cobalt" to 0xFF0050EF.toInt(),
            "indigo" to 0xFF6A00FF.toInt(), "violet" to 0xFFAA00FF.toInt(), "pink" to 0xFFF472D0.toInt(),
            "magenta" to 0xFFD80073.toInt(), "crimson" to 0xFFA20025.toInt(), "red" to 0xFFE51400.toInt(),
            "orange" to 0xFFFA6800.toInt(), "amber" to 0xFFF0A30A.toInt(), "yellow" to 0xFFE3C800.toInt(),
            "brown" to 0xFF825A2C.toInt(), "olive" to 0xFF6D8764.toInt(), "steel" to 0xFF647687.toInt(),
            "mauve" to 0xFF76608A.toInt(), "taupe" to 0xFF87794E.toInt(),
            "white" to 0xFFFFFFFF.toInt(), "black" to 0xFF000000.toInt(),
        )
    }
}
