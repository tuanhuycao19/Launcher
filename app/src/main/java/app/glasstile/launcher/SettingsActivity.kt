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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.EditText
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
    private lateinit var swatches: GridLayout
    private lateinit var hiddenButton: TextView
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

        toggle(R.string.start_bar_show, prefs.startBar) { prefs.startBar = it }
        toggle(R.string.start_menu_show, prefs.startMenu) { prefs.startMenu = it }
        toggle(R.string.lunar_show, prefs.lunar) { prefs.lunar = it }

        header(R.string.group_heading)
        toggle(R.string.group_auto_show, prefs.autoGroup) { prefs.autoGroup = it }
        button(R.string.group_words) { showGroups() }
        text(getString(R.string.group_note), 13f, 0xB3FFFFFF.toInt()).setPadding(0, px(6), 0, 0)

        header(R.string.water_heading)
        toggle(R.string.water_show, prefs.waterButton) { prefs.waterButton = it }
        toggle(R.string.water_flood, prefs.waterFlood) { prefs.waterFlood = it }
        slider(R.string.water_speed, prefs.waterSpeed, 200, min = 30) { prefs.waterSpeed = it }
        slider(R.string.water_bend, prefs.waterBend, 100) { prefs.waterBend = it }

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

        header(R.string.apps)
        toggle(R.string.app_grid, prefs.appGrid) { prefs.appGrid = it }
        toggle(R.string.frequent_show, prefs.frequent) { prefs.frequent = it }
        hiddenButton = button(R.string.hidden_apps) { showHidden() }
        hiddenButton.text = getString(R.string.hidden_apps, prefs.hidden.size)

        header(R.string.gestures)
        toggle(R.string.swipe_search, prefs.swipeSearch) { prefs.swipeSearch = it }
        if (resources.getBoolean(R.bool.live_tiles)) {
            toggle(R.string.gesture_home, prefs.homeGesture) { prefs.homeGesture = it; askForService(it) }
            toggle(R.string.gesture_back, prefs.backGesture) { prefs.backGesture = it; askForService(it) }
            text(getString(R.string.gesture_note), 13f, 0xB3FFFFFF.toInt()).setPadding(0, 0, 0, px(8))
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

    private fun slider(res: Int, value: Int, max: Int, min: Int = 0, onChange: (Int) -> Unit) {
        val label = text(getString(res, value), 16f)
        label.setPadding(0, px(8), 0, 0)
        column.addView(
            SeekBar(this).apply {
                this.min = min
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

    private fun toggle(res: Int, on: Boolean, onChange: (Boolean) -> Unit): Switch {
        val v = Switch(this).apply {
                setText(res)
                textSize = 16f
                typeface = light
                setTextColor(Color.WHITE)
                isChecked = on
                setOnCheckedChangeListener { _, on -> onChange(on) }
            }
        column.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(52)))
        return v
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
        val auto = toggle(R.string.auto_accent, prefs.autoAccent) {
            prefs.autoAccent = it
            preview.invalidate()
            swatches.invalidateAll()
        }
        swatches = Colors.swatches(
            this, resources.displayMetrics.widthPixels - px(40), { if (prefs.autoAccent) null else prefs.accent },
        ) {
            prefs.accent = it
            auto.isChecked = false
            preview.invalidate()
        }
        column.addView(swatches)
    }

    private fun ViewGroup.invalidateAll() = (0 until childCount).forEach { getChildAt(it).invalidate() }

    /** The gestures run in the accessibility service, so it has to be on. */
    private fun askForService(on: Boolean) {
        if (!on || LockService.isEnabled(this)) return
        toast(R.string.gesture_needs_service)
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun showGroups() {
        val groups = Groups(prefs.groupWords, prefs.groupSetup).all.filter { it.id != Groups.OTHER }
        val changed = prefs.groupWords
        val names = groups.map { "${it.label} (${it.words.size})" + if (it.id in changed) " ✎" else "" }
        AlertDialog.Builder(this).setTitle(R.string.group_words)
            .setItems(names.toTypedArray()) { _, i -> editGroup(groups[i]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun editGroup(g: Group) {
        val input = EditText(this).apply {
            setText(g.words.joinToString(", "))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            maxLines = 12
            setHint(R.string.group_hint)
        }
        AlertDialog.Builder(this).setTitle(g.label).setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val words = Groups.parse(input.text.toString())
                prefs.groupWords = if (words == Groups.ALL.firstOrNull { it.id == g.id }?.words) prefs.groupWords - g.id else prefs.groupWords + (g.id to words)
                showGroups()
            }
            .setNeutralButton(R.string.group_reset) { _, _ ->
                prefs.groupWords = prefs.groupWords - g.id
                showGroups()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showHidden() {
        val hidden = prefs.hidden.toList().sortedBy { AppInfo.fold(it.second) }
        if (hidden.isEmpty()) return toast(R.string.hidden_none)
        val show = BooleanArray(hidden.size)
        AlertDialog.Builder(this).setTitle(R.string.hidden_show)
            .setMultiChoiceItems(hidden.map { it.second }.toTypedArray(), show) { _, i, on -> show[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.hidden = hidden.filterIndexed { i, _ -> !show[i] }.toMap()
                hiddenButton.text = getString(R.string.hidden_apps, prefs.hidden.size)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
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
                    canvas, w, h, l, t + offset, prefs.corner * dp,
                    if (prefs.autoAccent) backdrop.accent ?: prefs.accent else prefs.accent, prefs.opacity,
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
    }
}
