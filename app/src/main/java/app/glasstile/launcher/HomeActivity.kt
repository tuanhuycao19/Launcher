package app.glasstile.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class HomeActivity : Activity(), Apps.Listener {
    private lateinit var prefs: Prefs
    private lateinit var backdrop: Backdrop
    private lateinit var apps: Apps
    private lateinit var style: TileStyle
    private lateinit var backdropView: BackdropView
    private lateinit var grid: TileGrid
    private lateinit var start: ScrollView
    private lateinit var listPage: AppListPage
    private lateinit var pager: Pager
    private var progress = 0f
    private var resumed = false
    private var flipCursor = 0

    private val dp get() = resources.displayMetrics.density
    private val onBackdrop: () -> Unit = {
        backdropView.invalidate()
        grid.invalidateTiles()
    }

    private val ticker = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                style.batteryPercent = if (level < 0) -1 else level * 100 / scale
                style.charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
            refreshClock()
        }
    }

    private val flipper = object : Runnable {
        override fun run() {
            // One tile at a time, so the screen feels alive without being busy.
            if (!grid.editing && progress == 0f && grid.views.isNotEmpty()) {
                val n = grid.views.size
                for (i in 1..n) {
                    val v = grid.views[(flipCursor + i) % n]
                    if (v.app?.let { NotificationTiles.live[it.packageName to it.user] } != null) {
                        flipCursor = (flipCursor + i) % n
                        v.flip()
                        break
                    }
                }
            }
            grid.postDelayed(this, 3500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        backdrop = Backdrop.get(this)
        apps = Apps(this)
        apps.whiteIcons = prefs.whiteIcons
        style = TileStyle(backdrop, apps)
        style.read(prefs, dp)
        buildViews()
        backdrop.addListener(onBackdrop)
        apps.listener = this
        apps.start()
        NotificationTiles.onChange = { grid.views.forEach { it.refresh() } }
        askToBeDefaultOnce()
    }

    private fun buildViews() {
        edgeToEdge()
        backdropView = BackdropView(this)
        grid = TileGrid(this, style).apply {
            columns = prefs.columns
            setTiles(prefs.tiles.orEmpty())
            onLaunch = ::launchTile
            onEdited = { prefs.tiles = it }
            onEditModeChanged = { pager.locked = it }
            onEmptyLongPress = ::showStartMenu
        }
        val footer = TextView(this).apply {
            text = "→"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = getString(R.string.all_apps)
            setOnClickListener { pager.show(1) }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                footer,
                LinearLayout.LayoutParams((60 * dp).toInt(), (56 * dp).toInt()).apply { gravity = Gravity.END },
            )
        }
        start = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            addView(column)
            setOnScrollChangeListener { _, _, _, _, _ -> grid.invalidateTiles() }
        }
        listPage = AppListPage(this, style).apply {
            onLaunch = { app, v -> launch(app, v) }
            isPinned = { app -> grid.views.any { it.tile.key == app.key } }
            onPin = ::pin
            onUninstall = { app ->
                startSafely(
                    Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null))
                        .putExtra(Intent.EXTRA_USER, app.user),
                )
            }
            onSettings = ::openSettings
        }
        pager = Pager(this, start, listPage).apply {
            onScroll = {
                progress = it
                backdropView.invalidate()
                grid.invalidateTiles()
            }
            onPage = { if (it == 0) listPage.reset() }
        }
        val root = FrameLayout(this).apply {
            addView(backdropView)
            addView(pager)
            setOnApplyWindowInsetsListener { _, insets ->
                val (top, bottom) = verticalInsets(insets)
                start.setPadding(0, top + (6 * dp).toInt(), 0, bottom)
                listPage.setInsets(top, bottom)
                insets
            }
        }
        setContentView(root)
    }

    private inner class BackdropView(context: Context) : View(context) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = backdrop.update(prefs, w, h)
        override fun onDraw(canvas: Canvas) = backdrop.drawFull(canvas, width, height, progress.coerceIn(0f, 1f))
    }

    // ---- Lifecycle ----------------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        registerReceiver(
            ticker,
            IntentFilter(Intent.ACTION_TIME_TICK).apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            },
        )
        // Settings may have changed while we were away.
        style.read(prefs, dp)
        grid.columns = prefs.columns
        apps.whiteIcons = prefs.whiteIcons
        backdrop.update(prefs)
        grid.views.forEach { it.refresh() }
        listPage.refreshIcons()
        grid.playEntrance(start.scrollY, start.height)
        grid.postDelayed(flipper, 2500)
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(ticker)
        grid.removeCallbacks(flipper)
        grid.exitEdit()
        pager.show(0, smooth = false)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        super.onPause()
        resumed = false
    }

    override fun onDestroy() {
        super.onDestroy()
        backdrop.removeListener(onBackdrop)
        NotificationTiles.onChange = null
        apps.stop()
    }

    /** The Home button while we are already on screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasCategory(Intent.CATEGORY_HOME)) return
        grid.exitEdit()
        val visible = hasWindowFocus() || resumed
        pager.show(0, smooth = visible)
        if (visible) start.smoothScrollTo(0, 0) else start.scrollTo(0, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            grid.editing -> grid.exitEdit()
            pager.page == 1 -> if (!listPage.back()) pager.show(0)
            else -> start.smoothScrollTo(0, 0) // A home screen never closes.
        }
    }

    // ---- Apps ---------------------------------------------------------------------------------

    override fun onAppsChanged() {
        if (prefs.tiles == null && apps.list.isNotEmpty()) {
            val tiles = apps.defaultTiles(getString(R.string.clock))
            prefs.tiles = tiles
            grid.setTiles(tiles)
        }
        grid.views.forEach { it.refresh() }
        listPage.rebuild()
    }

    override fun onIconLoaded() {
        grid.invalidateTiles()
        listPage.refreshIcons()
    }

    override fun onPackageRemoved(packageName: String, user: UserHandle) {
        val serial = getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(user)
        grid.removeWhere { it.key.startsWith("$packageName/") && it.key.endsWith("#$serial") }
    }

    private fun launchTile(v: TileView) {
        if (v.tile.key == Tile.CLOCK) {
            startSafely(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            return
        }
        val app = v.app
        if (app == null) toast(getString(R.string.cannot_open)) else launch(app, v)
    }

    private fun launch(app: AppInfo, v: View) {
        if (!apps.launch(app, v)) toast(getString(R.string.cannot_open))
    }

    private fun pin(app: AppInfo) {
        grid.add(Tile(app.key, app.label, TileSize.MEDIUM))
        prefs.tiles = grid.views.map { it.tile }
        toast(getString(R.string.pinned, app.label))
    }

    private fun refreshClock() = grid.views.forEach { if (it.tile.key == Tile.CLOCK) it.invalidate() }

    // ---- Menus --------------------------------------------------------------------------------

    private fun showStartMenu() {
        val anchor = View(this)
        val root = pager.parent as FrameLayout
        root.addView(anchor, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
        val menu = PopupMenu(this, anchor, Gravity.CENTER)
        menu.menu.add(R.string.settings_title).setOnMenuItemClickListener { openSettings(); true }
        menu.menu.add(R.string.all_apps).setOnMenuItemClickListener { pager.show(1); true }
        if (grid.views.none { it.tile.key == Tile.CLOCK }) {
            menu.menu.add(R.string.add_clock).setOnMenuItemClickListener {
                grid.add(Tile(Tile.CLOCK, getString(R.string.clock), TileSize.WIDE))
                prefs.tiles = grid.views.map { it.tile }
                true
            }
        }
        menu.setOnDismissListener { root.removeView(anchor) }
        anchor.post { if (anchor.isAttachedToWindow) menu.show() }
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun startSafely(i: Intent) {
        if (runCatching { startActivity(i) }.isFailure) toast(getString(R.string.cannot_open))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun askToBeDefaultOnce() {
        if (prefs.askedDefault || isDefaultHome()) return
        prefs.askedDefault = true
        requestHomeRole()
    }
}

// ---- Helpers shared by both screens -----------------------------------------------------------

fun Activity.edgeToEdge() {
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
}

/** Space taken by the system bars, the camera cutout and the keyboard. */
fun verticalInsets(insets: WindowInsets): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
    val i = insets.getInsets(
        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
    )
    i.top to i.bottom
} else {
    @Suppress("DEPRECATION")
    insets.systemWindowInsetTop to insets.systemWindowInsetBottom
}

fun Activity.isDefaultHome(): Boolean {
    if (Build.VERSION.SDK_INT >= 29) return getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return packageManager.resolveActivity(home, 0)?.activityInfo?.packageName == packageName
}

fun Activity.requestHomeRole() {
    runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                @Suppress("DEPRECATION")
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
                return
            }
        }
        startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }
}
