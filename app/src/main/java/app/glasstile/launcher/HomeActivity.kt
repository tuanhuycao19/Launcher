package app.glasstile.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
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
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast

class HomeActivity : Activity(), Apps.Listener {
    private lateinit var prefs: Prefs
    private lateinit var backdrop: Backdrop
    private lateinit var apps: Apps
    private lateinit var style: TileStyle
    private lateinit var live: LiveTiles
    private lateinit var widgets: Widgets
    private lateinit var switches: Switches
    private lateinit var special: SpecialTiles
    private lateinit var backdropView: BackdropView
    private lateinit var grid: TileGrid
    private lateinit var start: StartScroll
    private lateinit var listPage: AppListPage
    private lateinit var pager: Pager
    private lateinit var undoBar: UndoBar
    private lateinit var startBar: StartBar
    private lateinit var water: WaterView
    private lateinit var startMenu: StartMenu
    private val lists get() = listOf(listPage, startMenu.list)
    private var groups: Groups? = null
    private lateinit var footer: View
    private var insetTop = 0
    private var insetBottom = 0
    private var keyboard = false
    private var keptTiles: List<Tile> = emptyList()
    private var progress = 0f
    private var resumed = false
    private var flipCursor = 0
    private var flips = 0

    private val dp get() = resources.displayMetrics.density
    private val onBackdrop: () -> Unit = {
        style.read(prefs, dp)
        backdropView.invalidate()
        startBar.invalidate()
        grid.invalidateTiles()
        listPage.refreshIcons()
        startMenu.refreshIcons()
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
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) live.tick()
        }
    }

    private val flipper = object : Runnable {
        override fun run() {
            if (++flips % 3 == 0) live.nextPhoto()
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
        live = LiveTiles(this, prefs)
        widgets = Widgets(this)
        switches = Switches(this)
        if (savedInstanceState == null) widgets.keepOnly(prefs.tiles.orEmpty())
        style = TileStyle(backdrop, apps, LivePainter(this, live, prefs, switches), widgets)
        special = SpecialTiles(this, prefs, live, widgets, switches, { grid.snapshot().map { it.key }.toSet() }, ::pin) { v, t ->
            grid.update(v, t)
        }
        style.read(prefs, dp)
        buildViews()
        backdrop.addListener(onBackdrop)
        live.onChange = { grid.invalidateTiles() }
        switches.onChange = { grid.views.forEach { if (it.tile.switch != null) it.refresh() } }
        apps.listener = this
        apps.start()
        NotificationTiles.onChange = { grid.refresh() }
        addTile = { t -> if (grid.snapshot().flatten().none { it.key == t.key }) pin(t) }
        askToBeDefaultOnce()
    }

    private fun buildViews() {
        edgeToEdge()
        backdropView = BackdropView(this)
        grid = TileGrid(this, style).apply {
            columns = prefs.columns
            setTiles(prefs.tiles.orEmpty())
            onLaunch = ::launchTile
            onEdited = ::saveEdit
            onMenu = { v -> showMenu(v.app, v, v) }
            onEditModeChanged = {
                pager.locked = it
                water.stop()
            }
            onEmptyLongPress = ::showStartMenu
            onHeading = ::showGroupMenu
            onGroupsMoved = { ids -> groups?.let { changeGroups(it.reordered(ids)) } }
        }
        footer = TextView(this).apply {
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
        start = StartScroll(this).apply {
            canPull = { prefs.swipeSearch && !grid.editing && pager.page == 0 && progress == 0f }
            onPullDown = {
                pager.show(1)
                listPage.openSearch()
            }
            onDoubleTap = { x, y ->
                if (!grid.editing && pager.page == 0 && !grid.hasTileAt(x, y + scrollY - paddingTop)) LockService.lock()
            }
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            addView(column)
            setOnScrollChangeListener { _, _, _, _, _ -> grid.invalidateTiles() }
        }
        listPage = newList()
        pager = Pager(this, start, listPage).apply {
            onScroll = {
                progress = it
                water.translationX = -it * water.width
                if (it == 1f) water.stop()
                startBar.waterVisible = prefs.waterButton && it < 0.5f
                backdropView.invalidate()
                grid.invalidateTiles()
            }
            onPage = { if (it == 0) listPage.reset() else apps.loadAllShortcuts { if (pager.page == 1) listPage.shortcutsLoaded() } }
        }
        startMenu = StartMenu(this, style) { lead -> newList(lead) }.apply {
            pinned = { grid.snapshot().flatten().filter { it.canJoinFolder } }
            recommended = ::recommended
            onGrid = {
                prefs.appGrid = it
                style.read(prefs, dp)
                lists.forEach { l -> l.rebuild() }
            }
            onLaunch = ::launch
            onShortcut = ::launchShortcut
            onMenu = { app, v -> showMenu(app, null, v) }
            onSettings = ::openSettings
            lock = { if (LockService.isEnabled(this@HomeActivity)) LockService::lock else null }
            onOpened = { apps.loadAllShortcuts { list.shortcutsLoaded() } }
            elevation = 9 * dp // Over the page and the undo message, under the Start button.
        }
        undoBar = UndoBar(this, onUndo = { tiles ->
            grid.setTiles(tiles)
            save(tiles)
        }, onClosed = ::keepOnlyUsed)
        startBar = StartBar(this, style).apply {
            elevation = 10 * dp // Stays above the undo message, which shares its place.
            onStart = ::pressStart
            onMenu = ::showStartMenu
            onWater = ::toggleWater
        }
        water = WaterView(this, backdrop).apply {
            tiles = {
                val dy = (start.paddingTop - start.scrollY).toFloat()
                grid.edges((-dy).toInt(), (start.height - dy).toInt(), dy)
            }
            corner = { style.corner }
            headings = { grid.grouped }
            icons = {
                val dy = (start.paddingTop - start.scrollY).toFloat()
                grid.looseIcons((-dy).toInt(), (start.height - dy).toInt(), dy)
            }
            page = {
                backdropView.draw(it)
                pager.draw(it)
            }
            onRunning = startBar::setWaterRunning
        }
        val root = FrameLayout(this).apply {
            addView(backdropView)
            addView(pager)
            addView(water)
            addView(startMenu)
            addView(startBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
            addView(
                undoBar,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (52 * dp).toInt(), Gravity.BOTTOM),
            )
            setOnApplyWindowInsetsListener { _, insets ->
                val (top, bottom) = verticalInsets(insets)
                insetTop = top
                insetBottom = bottom
                keyboard = if (Build.VERSION.SDK_INT >= 30) insets.isVisible(WindowInsets.Type.ime()) else bottom > 160 * dp
                applyInsets()
                insets
            }
        }
        setContentView(root)
        applyInsets()
    }

    private fun applyGroups() {
        groups = if (prefs.autoGroup) Groups(prefs.groupWords, prefs.groupSetup) else null
        grid.groups = groups
    }

    private fun newList(lead: View? = null) = AppListPage(this, style, lead).apply {
        onLaunch = { app, v -> launch(app, v) }
        onMenu = { app, v -> showMenu(app, null, v) }
        onSettings = ::openSettings
        if (lead == null) frequent = ::mostUsed
        onShortcut = ::launchShortcut
        onSearchAction = ::search
    }

    /** Fits the pages between the system bars and, if it is on, the Start bar. */
    private fun applyInsets() {
        // The bar would only be in the way on top of the keyboard.
        val bar = if (prefs.startBar && !keyboard) (StartBar.HEIGHT * dp).toInt() else 0
        startBar.waterVisible = prefs.waterButton && progress < 0.5f
        startBar.visibility = if (bar > 0) View.VISIBLE else View.GONE
        startBar.layoutParams = startBar.layoutParams.apply { height = bar + insetBottom }
        // With the bar there is always a way to the list, so the arrow can go.
        footer.visibility = if (prefs.startBar) View.GONE else View.VISIBLE
        val bottom = insetBottom + bar
        start.setPadding(0, insetTop + (6 * dp).toInt(), 0, bottom)
        listPage.setInsets(insetTop, bottom)
        startMenu.list.setInsets(0, 0)
        startMenu.setInsets(insetTop, bottom)
        val space = (12 * dp).toInt()
        undoBar.layoutParams = (undoBar.layoutParams as FrameLayout.LayoutParams)
            .apply { if (bar > 0) setMargins(0, 0, 0, insetBottom) else setMargins(space, 0, space, bottom + space) }
        undoBar.insideStartBar = bar > 0
    }

    private fun toggleWater() {
        if (!water.running) {
            water.speed = prefs.waterSpeed / 100f
            water.flood = prefs.waterFlood
            water.softness = prefs.waterBend / 100f
            grid.exitEdit()
            pager.show(0)
        }
        water.toggle()
    }

    /** The Start button leads home from anywhere. On Start it opens the menu, or else the app list. */
    private fun pressStart() {
        when {
            pager.page == 1 -> pager.show(0)
            grid.editing -> grid.exitEdit()
            grid.folderOpen -> grid.closeFolder()
            prefs.startMenu -> startMenu.toggle()
            start.scrollY > 0 -> start.smoothScrollTo(0, 0)
            else -> pager.show(1)
        }
    }

    private inner class BackdropView(context: Context) : View(context) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = backdrop.update(prefs, w, h)
        override fun onDraw(canvas: Canvas) = backdrop.drawFull(canvas, width, height, progress.coerceIn(0f, 1f))
    }

    // ---- Lifecycle ----------------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        EdgeGestures.homeVisible = true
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
        startBar.invalidate()
        applyInsets()
        grid.columns = prefs.columns
        applyGroups()
        apps.whiteIcons = prefs.whiteIcons
        backdrop.update(prefs)
        val saved = prefs.tiles
        if (saved != null && saved != grid.snapshot()) { // A backup was restored.
            keptTiles = emptyList()
            grid.setTiles(saved)
            keepOnlyUsed()
        }
        live.weather = prefs.weather
        live.start(grid.snapshot())
        widgets.start()
        switches.start()
        grid.refresh()
        lists.forEach { it.rebuild() }
        grid.playEntrance(start.scrollY, start.height)
        grid.postDelayed(flipper, 2500)
    }

    override fun onStop() {
        super.onStop()
        EdgeGestures.homeVisible = false
        unregisterReceiver(ticker)
        live.stop()
        widgets.stop()
        switches.stop()
        grid.removeCallbacks(flipper)
        grid.exitEdit()
        grid.closeFolder(animate = false)
        water.stop()
        startMenu.close(animate = false)
        pager.show(0, smooth = false)
        undoBar.close()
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
        addTile = null
        apps.stop()
        live.destroy()
        water.destroy()
    }

    /** The Home button while we are already on screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasCategory(Intent.CATEGORY_HOME)) return
        grid.exitEdit()
        grid.closeFolder()
        startMenu.close()
        val visible = hasWindowFocus() || resumed
        pager.show(0, smooth = visible)
        if (visible) start.smoothScrollTo(0, 0) else start.scrollTo(0, 0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            startMenu.back() -> Unit
            grid.editing -> grid.exitEdit()
            pager.page == 1 -> if (!listPage.back()) pager.show(0)
            grid.folderOpen -> grid.closeFolder()
            else -> start.smoothScrollTo(0, 0) // A home screen never closes.
        }
    }

    // ---- Apps ---------------------------------------------------------------------------------

    override fun onAppsChanged() {
        groups?.forget()
        if (groups != null) grid.requestLayout()
        if (prefs.tiles == null && apps.list.isNotEmpty()) {
            val tiles = apps.defaultTiles(getString(R.string.clock))
            prefs.tiles = tiles
            grid.setTiles(tiles)
        }
        keptTiles = emptyList() // Shortcuts of apps that have just come back need pinning again.
        keepOnlyUsed()
        grid.refresh()
        lists.forEach { it.rebuild() }
    }

    override fun onIconLoaded() {
        grid.invalidateTiles()
        listPage.refreshIcons()
        startMenu.refreshIcons()
    }

    override fun onPackageRemoved(packageName: String, user: UserHandle) {
        val serial = getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(user)
        val before = grid.snapshot()
        val after = before.prune {
            val shortcut = ShortcutId.parse(it)
            if (shortcut != null) shortcut.packageName == packageName && shortcut.userSerial == serial
            else it.key.startsWith("$packageName/") && it.key.endsWith("#$serial")
        }
        if (after != before) {
            undoBar.close() // Older layouts still hold the removed app.
            grid.setTiles(after)
            save(after)
        }
    }

    /** A change made by hand on Start, which can be undone. */
    private fun saveEdit(tiles: List<Tile>) {
        val before = prefs.tiles.orEmpty()
        if (before == tiles) return
        val left = tiles.flatten().map { it.key }.toSet()
        val gone = before.flatten().firstOrNull { it.key !in left }
        undoBar.offer(before, if (gone != null) getString(R.string.unpinned, gone.label) else getString(R.string.layout_changed))
        save(tiles)
    }

    /** Frees widgets and shortcuts that neither Start nor an undo needs. */
    private fun keepOnlyUsed() {
        val used = prefs.tiles.orEmpty() + undoBar.remembered
        apps.syncPins(keptTiles, used)
        keptTiles = used
        widgets.keepOnly(used)
    }

    private fun save(tiles: List<Tile>) {
        prefs.tiles = tiles
        keepOnlyUsed()
        live.setTiles(tiles)
    }

    private fun launchTile(v: TileView) {
        if (special.tap(v)) return
        if (v.tile.isShortcut) {
            if (!apps.launchShortcut(v.tile, v)) toast(getString(R.string.cannot_open_shortcut))
            return
        }
        val app = v.app
        when {
            app != null -> launch(app, v)
            // Typically a tile from a backup: offer the store page.
            apps.loaded -> startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + v.tile.key.substringBefore('/'))))
        }
    }

    /** New apps and the ones used most, the latest first, with when that was. */
    private fun recommended(): List<Pair<AppInfo, String>> {
        val now = System.currentTimeMillis()
        val usage = prefs.usage
        val used = mostUsed().take(12).associateWith { usage.last(it.key) ?: 0 }
        val fresh = apps.list.filter { usage.last(it.key) == null && now - it.info.firstInstallTime in 0..WEEK }
            .associateWith { it.info.firstInstallTime }
        return (used + fresh).filterKeys { it.key !in style.hidden }.toList().sortedByDescending { it.second }.take(12)
            .map { (app, at) -> app to if (app in fresh) getString(R.string.menu_new) else whenText(at, now) }
    }

    /** Such as "Hôm nay lúc 13:49" or "Thứ Sáu lúc 10:36". */
    private fun whenText(at: Long, now: Long): String {
        val zone = java.time.ZoneId.systemDefault()
        fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(day(at), day(now))
        val locale = java.util.Locale.getDefault()
        val date = when (days) {
            0L -> getString(R.string.today)
            1L -> getString(R.string.yesterday)
            in 2L..6L -> java.text.SimpleDateFormat("EEEE", locale).format(at).replaceFirstChar { it.titlecase(locale) }
            else -> return java.text.SimpleDateFormat("d/M/yyyy", locale).format(at)
        }
        return getString(R.string.day_at, date, android.text.format.DateFormat.getTimeFormat(this).format(at))
    }

    private fun mostUsed(): List<AppInfo> =
        if (prefs.frequent) prefs.usage.top(System.currentTimeMillis()).mapNotNull(apps::exact) else emptyList()

    private fun launchShortcut(t: Tile, v: View) {
        if (!apps.launchShortcut(t, v)) toast(getString(R.string.cannot_open_shortcut))
    }

    private fun launch(app: AppInfo, v: View) {
        if (!apps.launch(app, v)) return toast(getString(R.string.cannot_open))
        if (prefs.frequent) prefs.usage = prefs.usage.opened(app.key, System.currentTimeMillis())
    }

    private fun search(action: SearchAction, text: String) {
        fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url + Uri.encode(text)))
        when (action) {
            SearchAction.COPY -> {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(text, text))
                toast(getString(R.string.copied, text))
            }
            SearchAction.GOOGLE -> startSafely(view("https://www.google.com/search?q="))
            SearchAction.YOUTUBE -> startSafely(view("https://www.youtube.com/results?search_query="))
            SearchAction.MAPS -> startSafely(view("geo:0,0?q="))
            SearchAction.STORE -> startSafely(view("market://search?q="))
        }
    }

    private fun pin(tile: Tile) {
        grid.add(tile)
        save(grid.snapshot())
        toast(getString(R.string.pinned, tile.label))
    }

    private fun refreshClock() = grid.views.forEach { if (it.tile.key == Tile.CLOCK) it.invalidate() }

    // ---- Menus --------------------------------------------------------------------------------

    /** The menu for an app in the list ([tileView] is null) or for any tile on Start. */
    private fun showMenu(app: AppInfo?, tileView: TileView?, anchor: View) {
        val pinned = grid.snapshot().flatten().map { it.key }.toSet()
        val menu = AppMenu(this)
        val shortcuts = app?.let { apps.shortcuts(it) }.orEmpty()
        for (s in shortcuts) {
            menu.item(s.label, onPin = if (s.key in pinned) null else ({ pin(s) })) {
                if (!apps.launchShortcut(s, anchor)) toast(getString(R.string.cannot_open_shortcut))
            }
        }
        if (shortcuts.isNotEmpty()) menu.separator()
        if (tileView != null) {
            special.addMenuItems(tileView.tile, menu)
            if (grid.grouped) menu.item(getString(R.string.move_group)) { askGroup(tileView) }
            menu.item(getString(R.string.tile_color)) {
                Colors.ask(this, tileView.tile.color) { grid.update(tileView, tileView.tile.copy(color = it)) }
            }
        }
        if (app != null) {
            if (app.key !in pinned) menu.item(getString(R.string.pin)) { pin(Tile(app.key, app.label, TileSize.MEDIUM)) }
            if (tileView == null) menu.item(getString(R.string.hide)) { hide(app) }
            menu.item(getString(R.string.app_info)) { apps.showInfo(app) }
            menu.item(getString(R.string.uninstall)) {
                startSafely(
                    Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.packageName, null))
                        .putExtra(Intent.EXTRA_USER, app.user),
                )
            }
        }
        val p = IntArray(2)
        anchor.getLocationInWindow(p)
        menu.show(window.decorView, p[0] + (16 * dp).toInt(), p[1], p[1] + anchor.height)
    }

    private fun askGroup(v: TileView) {
        val all = groups?.all ?: return
        val names = listOf(getString(R.string.group_auto), getString(R.string.group_add)) + all.map { it.label }
        AlertDialog.Builder(this).setTitle(R.string.move_group).setItems(names.toTypedArray()) { _, i ->
            if (i == 1) return@setItems askName(R.string.group_add, "") { grid.update(v, v.tile.copy(group = addGroup(it))) }
            grid.update(v, v.tile.copy(group = all.getOrNull(i - 2)?.id))
        }.show()
    }

    private fun changeGroups(setup: GroupSetup) {
        prefs.groupSetup = setup
        applyGroups()
    }

    /** Puts a new, empty group at the top and returns its id. */
    private fun addGroup(name: String): String {
        val id = GroupSetup.newId()
        val old = prefs.groupSetup
        prefs.autoGroup = true
        changeGroups(old.copy(own = old.own + id, labels = old.labels + (id to name), order = if (old.order.isEmpty()) old.order else listOf(id) + old.order))
        return id
    }

    private fun askName(title: Int, now: String, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(now)
            setHint(R.string.group_name)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            selectAll()
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> input.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Asks for a name, makes the group and offers to fill it. */
    private fun newGroup() = askName(R.string.group_add, "") {
        val id = addGroup(it)
        start.smoothScrollTo(0, 0)
        pickApps(id)
    }

    private fun showGroupMenu(id: String, y: Float) {
        val g = groups ?: return
        val menu = AppMenu(this)
        menu.item(getString(R.string.group_pick)) { pickApps(id) }
        menu.item(getString(R.string.group_rename)) {
            askName(R.string.group_rename, g.labelOf(id).orEmpty()) { changeGroups(g.setup.copy(labels = g.setup.labels + (id to it))) }
        }
        menu.item(getString(R.string.group_add)) { newGroup() }
        if (g.isOwn(id)) menu.item(getString(R.string.group_delete)) { deleteGroup(id) }
        val p = IntArray(2)
        grid.getLocationInWindow(p)
        val top = p[1] + y.toInt()
        menu.show(window.decorView, p[0] + (16 * dp).toInt(), top, top + (54 * dp).toInt())
    }

    /** Its tiles go back to where their names put them. */
    private fun deleteGroup(id: String) {
        val old = prefs.groupSetup
        prefs.groupWords = prefs.groupWords - id
        changeGroups(old.copy(own = old.own - id, labels = old.labels - id, order = old.order - id))
        replaceTiles(grid.snapshot().map { if (it.group == id) it.copy(group = null) else it })
    }

    private fun replaceTiles(tiles: List<Tile>) {
        if (tiles == grid.snapshot()) return
        saveEdit(tiles)
        grid.setTiles(tiles)
    }

    /** Ticks the apps of a group. Apps that are not on Start yet are pinned. */
    private fun pickApps(id: String) {
        val g = groups ?: return
        val now = grid.snapshot()
        val here = now.filter { !it.isFolder && g.of(it, apps) == id }.map { it.key }.toSet()
        val inFolders = now.filter { it.isFolder }.flatMap { it.children }.map { it.key }.toSet()
        val list = apps.list.filter { it.key !in inFolders }.sortedBy { it.key !in here }
        val ticked = BooleanArray(list.size) { list[it].key in here }
        AlertDialog.Builder(this).setTitle(g.labelOf(id))
            .setMultiChoiceItems(list.map { it.label }.toTypedArray(), ticked) { _, i, on -> ticked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val want = list.filterIndexed { i, _ -> ticked[i] }
                replaceTiles(regroup(now, id, here, want.map { Tile(it.key, it.label, TileSize.MEDIUM) }, list.map { it.key }.toSet()))
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** [now] with exactly [want] of the [offered] apps in group [id]; [here] were in it before. */
    private fun regroup(now: List<Tile>, id: String, here: Set<String>, want: List<Tile>, offered: Set<String>): List<Tile> {
        val wanted = want.map { it.key }.toSet()
        val moved = now.map { t ->
            when {
                t.key !in offered -> t
                t.key in wanted -> if (t.key in here) t else t.copy(group = id)
                t.key !in here -> t
                // Taken out: back to its own group, or aside if this one is its own.
                t.group == id -> t.copy(group = null).let { if (groups!!.of(it, apps) == id) it.copy(group = Groups.OTHER) else it }
                else -> t.copy(group = Groups.OTHER)
            }
        }
        val pinned = now.map { it.key }.toSet()
        return moved + want.filter { it.key !in pinned }.map { it.copy(group = id) }
    }

    private fun hide(app: AppInfo) {
        prefs.hidden = prefs.hidden + (app.key to app.label)
        style.read(prefs, dp)
        lists.forEach { it.rebuild() }
        toast(getString(R.string.hidden_done, app.label))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) =
        special.onActivityResult(requestCode, resultCode == RESULT_OK, data)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        special.onPermissionResult(requestCode, grantResults)

    private fun showStartMenu() {
        val anchor = View(this)
        val root = pager.parent as FrameLayout
        root.addView(anchor, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
        val menu = PopupMenu(this, anchor, Gravity.CENTER)
        menu.menu.add(R.string.settings_title).setOnMenuItemClickListener { openSettings(); true }
        menu.menu.add(R.string.all_apps).setOnMenuItemClickListener { pager.show(1); true }
        menu.menu.add(R.string.group_add).setOnMenuItemClickListener { newGroup(); true }
        menu.menu.add(R.string.water).setOnMenuItemClickListener { toggleWater(); true }
        menu.menu.add(R.string.add_tile).setOnMenuItemClickListener { special.showAddDialog(); true }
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

    companion object {
        private const val WEEK = 7 * 24 * 3600_000L

        /** Lets [PinActivity] add a tile to the running home screen. */
        var addTile: ((Tile) -> Unit)? = null
            private set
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
