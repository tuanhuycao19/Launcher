package app.glasstile.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Drives the real screens with real rendering; screenshots land in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class HomeScreenTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val names = listOf(
        "Điện thoại", "Tin nhắn", "Chrome", "Máy ảnh", "Cài đặt", "Ảnh", "Bản đồ", "Lịch", "Nhạc", "Zalo", "Đồng hồ", "YouTube",
    )

    @Before
    fun installApps() {
        Prefs(context).askedDefault = true
        Prefs(context).startMenu = false // Likewise.
        Prefs(context).autoGroup = false // Has its own test; the others count on the plain layout.
        val shadow = shadowOf(context.getSystemService(LauncherApps::class.java))
        val drawables = listOf(
            android.R.drawable.ic_menu_call, android.R.drawable.ic_dialog_email, android.R.drawable.ic_menu_compass,
            android.R.drawable.ic_menu_camera, android.R.drawable.ic_menu_manage, android.R.drawable.ic_menu_gallery,
            android.R.drawable.ic_menu_mapmode, android.R.drawable.ic_menu_my_calendar,
        )
        names.forEachIndexed { i, name ->
            val info = ActivityInfo().apply {
                packageName = "com.example.app$i"
                this.name = "com.example.app$i.Main"
                nonLocalizedLabel = name
                icon = drawables[i % drawables.size]
                applicationInfo = ApplicationInfo().apply { packageName = "com.example.app$i" }
            }
            shadow.addActivity(Process.myUserHandle(), launcherInfo(info))
        }
    }

    private fun launcherInfo(info: ActivityInfo): LauncherActivityInfo {
        val m = org.mockito.Mockito.mock(LauncherActivityInfo::class.java)
        org.mockito.Mockito.`when`(m.componentName).thenReturn(ComponentName(info.packageName, info.name))
        org.mockito.Mockito.`when`(m.label).thenReturn(info.nonLocalizedLabel)
        org.mockito.Mockito.`when`(m.user).thenReturn(Process.myUserHandle())
        org.mockito.Mockito.`when`(m.getIcon(0)).thenReturn(context.getDrawable(info.icon))
        return m
    }

    private fun settle(ms: Long = 1500) {
        repeat(8) {
            Thread.sleep(60) // Real background threads: app loading and blur.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms / 8))
        }
    }

    private fun shot(a: Activity, name: String): Bitmap {
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b)) // The first draw requests the icons.
        settle(16)
        v.draw(Canvas(b))
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    private fun home(): ActivityController<HomeActivity> =
        Robolectric.buildActivity(HomeActivity::class.java).setup().also { settle() }

    private inline fun <reified T : View> find(a: Activity): T = all(a.window.decorView).filterIsInstance<T>().first()
    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private var downAt = 0L
    private fun touch(a: Activity, action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) downAt = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
        a.window.decorView.dispatchTouchEvent(e)
        e.recycle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun center(v: View): Pair<Float, Float> {
        val p = IntArray(2)
        v.getLocationInWindow(p)
        return p[0] + v.width / 2f to p[1] + v.height / 2f
    }

    private fun tap(a: Activity, x: Float, y: Float) {
        touch(a, MotionEvent.ACTION_DOWN, x, y)
        touch(a, MotionEvent.ACTION_UP, x, y)
        settle(600)
    }

    private fun swipe(a: Activity, x0: Float, y0: Float, x1: Float, y1: Float) {
        touch(a, MotionEvent.ACTION_DOWN, x0, y0)
        for (i in 1..12) touch(a, MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 12, y0 + (y1 - y0) * i / 12)
        touch(a, MotionEvent.ACTION_UP, x1, y1)
        settle(800)
    }

    @Test
    fun firstRunShowsGlassTiles() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        assertEquals(12, grid.views.size)
        assertNotNull(Backdrop.get(a).sharp)
        NotificationTiles.publish(
            mapOf(("com.example.app5" to Process.myUserHandle()) to LiveInfo(3, "Lan", "Tối nay đi ăn không?")),
        )
        settle(100)
        val live = grid.views.first { it.tile.label == "Ảnh" }
        live.flip()
        settle()
        shot(a, "start")
        assertTrue(live.contentDescription.contains("Lan"))
    }

    @Test
    fun swipeOpensAppListWithJumpGridAndBackReturns() {
        val a = home().get()
        val pager = find<Pager>(a)
        swipe(a, 900f, 1200f, 150f, 1210f)
        assertEquals(1, pager.page)
        shot(a, "applist")
        val list = find<android.widget.ListView>(a)
        val (x, y) = center(list.getChildAt(0))
        tap(a, x - 400, y)
        shot(a, "jump")
        @Suppress("DEPRECATION") a.onBackPressed()
        assertEquals(1, pager.page)
        find<android.widget.EditText>(a).setText("dong")
        settle(200)
        assertEquals("Đồng hồ", (list.adapter.getItem(0) as AppInfo).label)
        assertEquals(1, (0 until list.adapter.count).count { list.adapter.getItem(it) is AppInfo })
        @Suppress("DEPRECATION") a.onBackPressed()
        @Suppress("DEPRECATION") a.onBackPressed()
        assertEquals(0, pager.page)
        assertFalse(a.isFinishing)
    }

    @Test
    fun longPressEditsResizesUnpinsAndDrags() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val v = grid.views[2]
        val (x, y) = center(v)
        touch(a, MotionEvent.ACTION_DOWN, x, y)
        settle(900)
        assertTrue(grid.editing)
        // Same gesture carries on into a drag.
        val before = grid.views.indexOf(v)
        for (i in 1..20) touch(a, MotionEvent.ACTION_MOVE, x, y + i * 40f)
        shot(a, "drag")
        touch(a, MotionEvent.ACTION_UP, x, y + 800f)
        settle()
        assertTrue(grid.views.indexOf(v) > before)
        assertEquals(0f, v.translationY, 0.5f)
        assertEquals(grid.views.map { it.tile }, Prefs(a).tiles)
        shot(a, "edit")

        val p = IntArray(2)
        grid.getLocationInWindow(p)
        fun corner(bottom: Boolean) = Pair(p[0] + v.right - 4f, p[1] + (if (bottom) v.bottom else v.top).toFloat())
        assertEquals(TileSize.MEDIUM, v.tile.size)
        corner(true).let { tap(a, it.first, it.second) }
        assertEquals(TileSize.SMALL, v.tile.size)
        corner(false).let { tap(a, it.first, it.second) }
        assertFalse(v in grid.views)
        assertEquals(11, Prefs(a).tiles!!.size)
        @Suppress("DEPRECATION") a.onBackPressed()
        assertFalse(grid.editing)
    }

    @Test
    fun tapLaunchesTheApp() {
        val a = home().get()
        val launched = ArrayList<String>()
        val grid = find<TileGrid>(a)
        grid.onLaunch = { launched += it.tile.label }
        val v = grid.views[1]
        center(v).let { tap(a, it.first, it.second) }
        assertEquals(listOf(v.tile.label), launched)
    }

    @Test
    fun settingsApplyWhenReturningHome() {
        val c = home()
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        settle()
        shot(s.get(), "settings")
        c.pause().stop()
        Prefs(context).apply {
            columns = 6
            accent = 0xFFD80073.toInt()
            opacity = 45
            blur = 100
            corner = 14
        }
        c.start().resume()
        settle()
        assertEquals(6, find<TileGrid>(c.get()).columns)
        shot(c.get(), "six_columns_magenta")
    }

    @Test
    fun blurKeepsFlatColourAndSoftensEdges() {
        val src = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        Canvas(src).apply {
            drawColor(0xFF000000.toInt())
            drawRect(200f, 0f, 400f, 400f, android.graphics.Paint().apply { color = 0xFFFFFFFF.toInt() })
        }
        val b = Backdrop.blur(src, 100)
        fun red(x: Int) = b.getPixel(x * b.width / 400, b.height / 2) shr 16 and 255
        assertEquals(0, red(4))
        assertEquals(255, red(395))
        assertTrue(red(200) in 90..165)
    }

    private fun longPress(a: Activity, v: View): Pair<Float, Float> {
        val at = center(v)
        touch(a, MotionEvent.ACTION_DOWN, at.first, at.second)
        settle(700)
        return at
    }

    /** Continues a long press as a drag, rests at the end, and lets go. */
    private fun dragTo(a: Activity, from: Pair<Float, Float>, to: Pair<Float, Float>, shot: String? = null) {
        for (i in 1..15) {
            touch(a, MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * i / 15, from.second + (to.second - from.second) * i / 15)
        }
        shot?.let { shot(a, it) }
        touch(a, MotionEvent.ACTION_UP, to.first, to.second)
        settle()
    }

    @Test
    fun folderCanBeMadeOpenedReorderedAndEmptied() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val names = { grid.snapshot().map { it.label } }
        val maps = grid.views[2]
        val photos = grid.views[1]
        dragTo(a, longPress(a, maps), center(photos), "folder_merge")
        val folder = grid.views[1]
        assertTrue(folder.tile.isFolder)
        assertEquals(listOf("Ảnh", "Bản đồ"), folder.tile.children.map { it.label })
        assertEquals(11, grid.views.size)
        // A third one joins the closed folder.
        dragTo(a, longPress(a, grid.views[2]), center(folder))
        assertEquals(listOf("Ảnh", "Bản đồ", "Cài đặt"), folder.tile.children.map { it.label })
        assertEquals(grid.snapshot(), Prefs(a).tiles)
        @Suppress("DEPRECATION") a.onBackPressed()
        assertFalse(grid.editing)
        settle()

        center(folder).let { tap(a, it.first, it.second) }
        settle()
        assertTrue(grid.folderOpen)
        shot(a, "folder_open")

        // Drag a tile out of the band, onto the clock's place at the top.
        fun kid(name: String) = all(a.window.decorView).filterIsInstance<TileView>().first { it.tile.label == name }
        val top = center(grid.views[0])
        dragTo(a, longPress(a, kid("Cài đặt")), top)
        assertEquals("Cài đặt", names().first())
        assertEquals(2, grid.snapshot().first { it.isFolder }.children.size)
        dragTo(a, longPress(a, kid("Bản đồ")), center(grid.views.first { it.tile.label == "Đồng hồ" && it.tile.key == Tile.CLOCK }))
        // One tile left: the folder dissolves and nothing is lost.
        assertFalse(grid.folderOpen)
        assertTrue(grid.snapshot().none { it.isFolder })
        assertEquals(12, grid.snapshot().size)
        assertEquals(grid.snapshot(), Prefs(a).tiles)
    }

    @Test
    fun unpinningAFolderKeepsItsTiles() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        dragTo(a, longPress(a, grid.views[2]), center(grid.views[1]))
        val f = grid.views[1]
        val p = IntArray(2)
        grid.getLocationInWindow(p)
        tap(a, p[0] + f.right - 4f, p[1] + f.top.toFloat())
        assertEquals(12, grid.snapshot().size)
        assertTrue(grid.snapshot().none { it.isFolder })
    }

    @Test
    fun liftingRightAfterLongPressEndsTheDrag() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val before = grid.snapshot()
        val at = longPress(a, grid.views[1])
        touch(a, MotionEvent.ACTION_UP, at.first, at.second)
        // Scrolling elsewhere must not carry the first tile along.
        val (x, y) = center(grid.views[4])
        swipe(a, x, y, x, y - 300)
        assertEquals(before, grid.snapshot())
        shot(a, "edit_buttons")
    }

    @Test
    fun pullingDownOpensSearchAndCanBeTurnedOff() {
        val a = home().get()
        val launched = ArrayList<String>()
        find<TileGrid>(a).onLaunch = { launched += it.tile.label }
        val pager = find<Pager>(a)
        Prefs(a).swipeSearch = false
        swipe(a, 300f, 700f, 310f, 1300f)
        assertEquals(0, pager.page)
        Prefs(a).swipeSearch = true
        swipe(a, 300f, 700f, 310f, 1300f)
        assertEquals(1, pager.page)
        assertTrue(find<android.widget.EditText>(a).isFocused)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun appMenuOpensFromTheList() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val v = grid.views[1]
        grid.onMenu(v)
        settle()
        val popup = shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow
        assertTrue(popup.isShowing)
        val texts = all(popup.contentView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertEquals(listOf("Màu ô", "Thông tin ứng dụng", "Gỡ cài đặt"), texts) // Already pinned.
    }

    @Test
    fun backupRoundTripRestoresLayoutAndLook() {
        val c = home()
        val p = Prefs(context)
        val shortcut = Tile(Tile.shortcutKey(ShortcutId("com.x", "a/b#1", 0)), "Tab mới", TileSize.SMALL)
        assertEquals(ShortcutId("com.x", "a/b#1", 0), ShortcutId.parse(shortcut))
        val layout = listOf(p.tiles!![0], Tile.folder("Hay dùng", TileSize.WIDE, listOf(p.tiles!![1], shortcut)))
        p.tiles = layout
        p.columns = 6
        p.accent = 0xFFD80073.toInt()
        p.background = Background.PICTURE
        val bytes = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(20, 40, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        Backdrop.pictureFile(context).writeBytes(bytes)
        val text = Backup.create(context, p)

        c.pause().stop()
        p.store.edit().clear().commit()
        Backdrop.pictureFile(context).delete()
        Backup.parse(text)!!.restore(context, p)
        assertEquals(layout, p.tiles)
        assertEquals(6, p.columns)
        assertEquals(0xFFD80073.toInt(), p.accent)
        assertEquals(Background.PICTURE, p.background)
        assertTrue(bytes.contentEquals(Backdrop.pictureFile(context).readBytes()))
        c.start().resume()
        settle()
        assertEquals(layout, find<TileGrid>(c.get()).snapshot())

        assertEquals(null, Backup.parse("not json"))
        assertEquals(null, Backup.parse("""{"format":"glass-tiles-backup","version":1,"settings":{},"tiles":[{"key":"x"}]}"""))
    }

    @Test
    fun uninstallPrunesFoldersToo() {
        val t = { k: String -> Tile(k, k, TileSize.SMALL) }
        val tiles = listOf(t("a"), Tile.folder("f", TileSize.MEDIUM, listOf(t("b"), t("c"))), t("d"))
        assertEquals(listOf(t("a"), t("c"), t("d")), tiles.prune { it.key == "b" })
    }

    private fun <T> field(o: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o) as T
    }

    private fun photo(color: Int) = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).drawColor(color)
        Canvas(this).drawCircle(150f, 100f, 70f, android.graphics.Paint().apply { this.color = 0xFFFFE08A.toInt() })
    }

    @Test
    fun liveTilesDrawTheirData() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        val p = Prefs(context)
        p.city = City("Hà Nội", "Việt Nam", 21.03, 105.85)
        p.weather = Weather(24, 61, true, 27, 19, System.currentTimeMillis())
        p.tiles = listOf(
            Tile(Tile.CALENDAR, "Lịch", TileSize.WIDE), Tile(Tile.WEATHER, "Thời tiết", TileSize.MEDIUM),
            Tile(Tile.MUSIC, "Nhạc", TileSize.MEDIUM, color = 0xFFD80073.toInt()), Tile(Tile.PHOTOS, "Ảnh", TileSize.WIDE),
            Tile.countdown("Tết Nguyên Đán", Countdown.Lunar(1, 1)).copy(color = 0xFFE51400.toInt()),
            Tile(Tile.CLOCK, "Đồng hồ", TileSize.MEDIUM),
        )
        val c = home()
        val a = c.get()
        val live = field<LiveTiles>(a, "live")
        val now = System.currentTimeMillis()
        live.events = listOf(
            CalendarEvent(1, "Họp nhóm thiết kế", now + 3_600_000, now + 7_200_000, false),
            CalendarEvent(2, "Sinh nhật mẹ", now + 30 * 3_600_000, now + 40 * 3_600_000, true),
        )
        live.music = Music("Bài hát mẫu", "Ca sĩ mẫu", photo(0xFF7A3FA0.toInt()), true, null)
        live.showPhoto(photo(0xFF2F7F9F.toInt()))
        settle()
        shot(a, "live_tiles")
    }

    @Test
    fun widgetTileTakesTapsAndStillDragsOnLongPress() {
        Prefs(context).tiles = listOf(
            Tile(Tile.widgetKey(5), "W", TileSize.WIDE), Tile(Tile.CLOCK, "C", TileSize.WIDE),
        )
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        val a = c.get()
        var taps = 0
        field<Widgets>(a, "widgets").createView = { android.widget.Button(a).apply { setOnClickListener { taps++ } } }
        val grid = find<TileGrid>(a)
        grid.setTiles(Prefs(a).tiles!!)
        c.start().resume().visible()
        settle()
        val v = grid.views[0]
        assertEquals(1, v.childCount)
        center(v).let { tap(a, it.first, it.second) }
        assertEquals(1, taps)
        val at = longPress(a, v)
        assertTrue(grid.editing)
        dragTo(a, at, at.first to at.second + 700)
        assertEquals(1, taps)
        assertEquals(listOf("C", "W"), grid.snapshot().map { it.label })
        // Widgets grow to LARGE and are left out of backups.
        assertEquals(TileSize.LARGE, v.tile.nextSize())
        assertEquals(listOf("C"), Backup.parse(Backup.create(a, Prefs(a)))!!.tiles.map { it.label })
    }

    @Test
    fun hiddenAppsLeaveTheListAndSearch() {
        Prefs(context).hidden = mapOf("com.example.app9/.Main#0" to "Zalo")
        val a = home().get()
        val list = find<android.widget.ListView>(a)
        fun labels() = (0 until list.adapter.count).map { list.adapter.getItem(it) }.filterIsInstance<AppInfo>().map { it.label }
        assertEquals(names.size - 1, labels().size)
        find<android.widget.EditText>(a).setText("zalo")
        assertTrue(labels().isEmpty())
    }

    @Test
    fun accentFollowsThePicture() {
        fun hue(c: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(c, it) }[0]
        assertEquals(120f, hue(Colors.fromPicture(photo(0xFF208020.toInt()))), 12f)
        assertEquals(0xFF647687.toInt(), Colors.fromPicture(Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF888888.toInt()) }))
        Prefs(context).autoAccent = true
        val a = home().get()
        assertEquals(Backdrop.get(a).accent, field<TileStyle>(a, "style").accent)
        shot(a, "auto_accent")
    }

    @Test
    fun weatherAnswersAreRead() {
        val w = WeatherApi.parseWeather(
            """{"current":{"time":"2026-12-25T18:00","interval":900,"temperature_2m":18.6,"weather_code":3,"is_day":0},
               "daily":{"time":["2026-12-25"],"temperature_2m_max":[22.4],"temperature_2m_min":[15.5]}}""", 7,
        )
        assertEquals(Weather(19, 3, false, 22, 16, 7), w)
        assertEquals(w, Weather.fromJson(w.toJson()))
        assertTrue(WeatherApi.parseCities("""{"generationtime_ms":0.5}""").isEmpty())
    }

    @Test
    fun allDayEventsKeepTheirLocalDate() {
        val zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh")
        val utc = java.time.LocalDate.of(2026, 12, 25).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(utc - 7 * 3_600_000, LiveTiles.utcDayToLocal(utc, zone))
    }

    private fun texts(a: Activity) =
        all(a.window.decorView).filterIsInstance<android.widget.TextView>().filter { it.isShown }.map { it.text.toString() }

    @Test
    fun undoBringsBackEveryStep() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val before = grid.snapshot()
        dragTo(a, longPress(a, grid.views[2]), center(grid.views[1]))
        val withFolder = grid.snapshot()
        assertTrue(withFolder.any { it.isFolder })
        val v = grid.views[1]
        val p = IntArray(2)
        grid.getLocationInWindow(p)
        tap(a, p[0] + v.right - 4f, p[1] + v.bottom.toFloat()) // Resize.
        assertTrue(grid.snapshot() != withFolder)
        shot(a, "undo")
        fun undo() = all(a.window.decorView).first { it is android.widget.TextView && it.text == "HOÀN TÁC" }.performClick()
        undo()
        assertEquals(withFolder, grid.snapshot())
        undo()
        assertEquals(before, grid.snapshot())
        assertEquals(before, Prefs(a).tiles)
        assertFalse("HOÀN TÁC" in texts(a))
    }

    @Test
    fun searchAlsoCalculatesAndLooksElsewhere() {
        val a = home().get()
        find<Pager>(a).show(1)
        settle()
        val box = find<android.widget.EditText>(a)
        box.setText("12*3")
        settle(200)
        assertTrue("= 36" in texts(a))
        box.setText("zalo")
        settle(200)
        shot(a, "search")
        assertTrue(texts(a).containsAll(listOf("Zalo", "Tìm trên Google", "Tìm trên YouTube")))
        val list = find<android.widget.ListView>(a)
        list.performItemClick(list.getChildAt(1), 1, 1)
        val i = shadowOf(a).nextStartedActivity
        assertEquals("https://www.google.com/search?q=zalo", i.dataString)
    }

    @Test
    fun mostUsedAppsLeadTheList() {
        val zalo = "com.example.app9/.Main#0"
        val maps = "com.example.app6/.Main#0"
        val now = System.currentTimeMillis()
        Prefs(context).usage = Usage(emptyMap()).opened(zalo, now).opened(zalo, now).opened(maps, now)
        val a = home().get()
        find<Pager>(a).show(1)
        settle()
        shot(a, "frequent")
        val first = find<android.widget.ListView>(a).getChildAt(0)
        assertEquals(listOf("Zalo", "Bản đồ"), all(first).filterIsInstance<android.widget.TextView>().filter { it.isShown }.map { it.text.toString() })
        Prefs(context).frequent = false
        assertTrue(Prefs(context).usage.top(now).isEmpty())
    }

    @Test
    fun pinnedShortcutReachesTheRunningHomeScreen() {
        val a = home().get()
        val grid = find<TileGrid>(a)
        val t = Tile(Tile.shortcutKey(ShortcutId("com.example.app2", "news", 0)), "Báo", TileSize.MEDIUM)
        HomeActivity.addTile!!(t)
        HomeActivity.addTile!!(t)
        assertEquals(t, grid.snapshot().last())
        assertEquals(1, Prefs(a).tiles!!.count { it.key == t.key })
        // Without a request from the system the dialog closes at once.
        assertTrue(Robolectric.buildActivity(PinActivity::class.java).setup().get().isFinishing)
    }

    @Test
    fun usageForgetsOldHabits() {
        val week = 7 * 24 * 3600_000L
        var u = Usage(emptyMap())
        repeat(5) { u = u.opened("old", 0) }
        repeat(2) { u = u.opened("new", 3 * week) }
        assertEquals(listOf("new", "old"), Usage.decode(u.encode()).top(3 * week))
    }

    @Test
    fun switchTilesShowStateAndAct() {
        val camera = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val flash = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
        shadowOf(flash).set(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        shadowOf(camera).addCamera("0", flash)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val music = android.media.AudioManager.STREAM_MUSIC
        audio.setStreamVolume(music, audio.getStreamMaxVolume(music), 0)
        fun tile(s: Switch, size: TileSize) = Tile(Tile.switchKey(s), context.getString(s.label), size)
        Prefs(context).tiles = Switch.entries.map { tile(it, TileSize.SMALL) } + Tile(Tile.CLOCK, "C", TileSize.WIDE)
        val a = home().get()
        val grid = find<TileGrid>(a)
        fun press(i: Int) = center(grid.views[i]).let { tap(a, it.first, it.second) }
        press(0)
        assertTrue(shadowOf(camera).getTorchMode("0"))
        assertTrue(grid.views[0].contentDescription.contains("Bật"))
        shot(a, "switches")
        press(0)
        assertFalse(shadowOf(camera).getTorchMode("0"))
        assertTrue(grid.views[0].contentDescription.contains("Tắt"))
        press(1)
        assertEquals(android.provider.Settings.Panel.ACTION_WIFI, shadowOf(a).nextStartedActivity.action)
        press(2)
        assertEquals(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(a).nextStartedActivity.action)
        press(3)
        assertEquals(android.provider.Settings.Panel.ACTION_VOLUME, shadowOf(a).nextStartedActivity.action)
        assertTrue(grid.views[3].contentDescription.contains("100%"))
        grid.setTiles(Switch.entries.map { tile(it, TileSize.MEDIUM) })
        settle()
        shot(a, "switches_medium")
    }

    @Test
    fun slidingOverTheLettersScrollsTheList() {
        val a = home().get()
        val pager = find<Pager>(a)
        pager.show(1)
        settle()
        val list = find<android.widget.ListView>(a)
        val bar = find<LetterBar>(a)
        assertEquals(listOf('A', 'B', 'C', 'D', 'L', 'M', 'N', 'T', 'Y', 'Z'), bar.letters)
        val p = IntArray(2)
        bar.getLocationInWindow(p)
        val x = p[0] + bar.width - 20f
        fun y(c: Char) = p[1] + bar.centerOf(c)
        touch(a, MotionEvent.ACTION_DOWN, x, y('A'))
        // Slides down while drifting far to the side: the page must not turn.
        for (i in 1..10) touch(a, MotionEvent.ACTION_MOVE, x - i * 30, y('A') + (y('D') - y('A')) * i / 10)
        settle(200)
        shot(a, "letters")
        assertEquals('D', list.adapter.getItem(list.firstVisiblePosition))
        touch(a, MotionEvent.ACTION_UP, x - 300, y('D'))
        settle(200)
        assertEquals(1, pager.page)
        // Touches beside the strip still reach the apps.
        val row = list.getChildAt(1)
        center(row).let { tap(a, it.first, it.second) }
        assertTrue(find<android.widget.EditText>(a).text.isEmpty())
        find<android.widget.EditText>(a).setText("a")
        settle(200)
        assertEquals(View.GONE, bar.visibility)
    }

    @Test
    fun appListCanBeAGrid() {
        val now = System.currentTimeMillis()
        Prefs(context).appGrid = true
        Prefs(context).usage = Usage(emptyMap()).opened("com.example.app9/.Main#0", now)
        val c = home()
        val a = c.get()
        find<Pager>(a).show(1)
        settle()
        shot(a, "app_grid")
        val list = find<android.widget.ListView>(a)
        assertEquals(1 + 3, list.adapter.count) // The most used, then 12 apps in fours.
        val bar = find<LetterBar>(a)
        assertEquals(10, bar.letters.size)
        val shown = texts(a)
        assertTrue(names.all { it in shown })

        var menuFor = ""
        find<AppListPage>(a).onMenu = { app, _ -> menuFor = app.label }
        val cell = all(list).filterIsInstance<android.widget.TextView>().first { it.text == "Lịch" }.parent as View
        cell.performLongClick()
        assertEquals("Lịch", menuFor)
        var opened = ""
        find<AppListPage>(a).onLaunch = { app, _ -> opened = app.label }
        center(cell).let { tap(a, it.first, it.second) }
        assertEquals("Lịch", opened)

        // Switching back takes effect on the way home.
        c.pause().stop()
        Prefs(context).appGrid = false
        c.start().resume()
        settle()
        assertTrue((0 until list.adapter.count).any { list.adapter.getItem(it) == 'A' })
    }

    @Test
    fun startButtonGoesHomeAndOpensTheList() {
        val c = home()
        val a = c.get()
        val pager = find<Pager>(a)
        val grid = find<TileGrid>(a)
        val scroll = find<StartScroll>(a)
        val bar = find<StartBar>(a)
        shot(a, "start_bar")
        val (x, _) = center(bar)
        val y = bar.top + 26 * a.resources.displayMetrics.density
        fun press() = tap(a, x, y)
        press()
        assertEquals(1, pager.page)
        shot(a, "start_bar_list")
        press()
        assertEquals(0, pager.page)
        // Scrolled down, it first goes back to the top.
        scroll.scrollTo(0, 300)
        assertTrue(scroll.scrollY > 0)
        press()
        settle()
        shot(a, "start_bar_scrolled") // Smooth scrolling moves on when drawn.
        assertEquals(0, pager.page)
        assertEquals(0, scroll.scrollY)
        // While editing it ends that. Beside the button, tiles take their own taps.
        val at = longPress(a, grid.views[1])
        touch(a, MotionEvent.ACTION_UP, at.first, at.second)
        assertTrue(grid.editing)
        press()
        assertFalse(grid.editing)
        val launched = ArrayList<String>()
        grid.onLaunch = { launched += it.tile.label }
        tap(a, 100f, y)
        assertEquals(1, launched.size)
        // The last tile can be scrolled clear of the bar.
        scroll.scrollTo(0, 100_000)
        val last = grid.views.maxByOrNull { it.bottom }!!
        val p = IntArray(2)
        last.getLocationInWindow(p)
        assertTrue(p[1] + last.height <= bar.top)

        c.pause().stop()
        Prefs(context).startBar = false
        c.start().resume()
        settle()
        assertEquals(View.GONE, bar.visibility)
        assertEquals(0, scroll.paddingBottom)
    }

    @Test
    fun edgeGesturesWorkOverOtherApps() {
        val home = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
        val recents = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
        val back = android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
        val did = ArrayList<Int>()
        val p = Prefs(context)
        EdgeGestures.homeVisible = false
        val g = EdgeGestures(context) { did += it }
        g.start()
        assertTrue(g.shown.isEmpty()) // Off until asked for.
        p.homeGesture = true
        p.backGesture = true
        settle(50)
        assertEquals(3, g.shown.size)
        fun swipe(v: View, dx: Float, dy: Float, restMs: Long = 0) {
            fun send(action: Int, k: Float) {
                val e = MotionEvent.obtain(0, SystemClock.uptimeMillis(), action, 500 + dx * k, 1500 + dy * k, 0)
                v.dispatchTouchEvent(e)
                e.recycle()
            }
            send(MotionEvent.ACTION_DOWN, 0f)
            for (i in 1..10) {
                send(MotionEvent.ACTION_MOVE, i / 10f)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(12))
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(restMs))
            send(MotionEvent.ACTION_UP, 1f)
        }
        val (bottom, left, right) = g.shown
        swipe(bottom, 20f, -600f)
        assertEquals(listOf(home), did)
        swipe(bottom, 20f, -600f, restMs = 400) // Rests: recents, and no home on top of it.
        assertEquals(listOf(home, recents), did)
        swipe(bottom, 400f, -30f)
        swipe(bottom, 0f, -40f)
        assertEquals(2, did.size)
        swipe(left, 300f, 20f)
        swipe(right, -300f, 20f)
        swipe(left, 20f, 400f)
        assertEquals(listOf(home, recents, back, back), did)
        // On our own screen the sides belong to the letters and pages.
        EdgeGestures.homeVisible = true
        assertEquals(1, g.shown.size)
        EdgeGestures.homeVisible = false
        assertEquals(3, g.shown.size)
        g.stop()
        assertTrue(g.shown.isEmpty())
    }

    @Test
    fun waterButtonPoursAndCleansUp() {
        val a = home().get()
        val water = find<WaterView>(a)
        val drop = all(find<StartBar>(a)).filterIsInstance<android.widget.ImageView>().first()
        // Frames only as fast as this test asks for them.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        fun frames(n: Int) = repeat(n) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(8)
        }
        center(drop).let {
            touch(a, MotionEvent.ACTION_DOWN, it.first, it.second)
            touch(a, MotionEvent.ACTION_UP, it.first, it.second)
        }
        frames(1)
        assertTrue(water.running)
        frames(200)
        shot(a, "water_home") // Loads the icons.
        frames(30)
        shot(a, "water_home")
        assertTrue(find<TileGrid>(a).views.any { it.warp != null })
        val launched = ArrayList<String>()
        find<TileGrid>(a).onLaunch = { launched += it.tile.label }
        center(find<TileGrid>(a).views[1]).let { tap(a, it.first, it.second) }
        assertEquals(1, launched.size) // Water does not get in the way of the tiles.
        find<Pager>(a).show(1)
        settle()
        assertFalse(water.running)
        assertTrue(find<TileGrid>(a).views.all { it.warp == null })
        assertEquals(View.GONE, water.visibility)
        assertEquals(View.GONE, drop.visibility)
    }

    @Test
    fun floodTakesTheIconsAndTheyComeBack() {
        Prefs(context).waterSpeed = 200
        val a = home().get()
        val water = find<WaterView>(a)
        val tiles = find<TileGrid>(a).views
        shot(a, "flood_0") // Loads the icons.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        var frames = 0
        fun until(what: String, done: () -> Boolean) {
            while (!done()) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                Thread.sleep(14)
                assertTrue(what, ++frames < 1500)
            }
        }
        fun more(n: Int) = (frames + n).let { end -> until("frames") { frames >= end } }
        water.toggle()
        until("flood") { tiles.any { it.iconAway } }
        assertTrue(tiles.first { it.tile.key == Tile.CLOCK }.iconAway.not())
        water.speed = 1f
        more(28); shot(a, "flood_1")
        more(30); shot(a, "flood_2")
        more(40); shot(a, "flood_3")
        until("first icon back") { tiles.count { it.iconAway } < 8 }
        shot(a, "flood_4")
        until("all over") { !water.running }
        assertTrue(tiles.none { it.iconAway })

        // Pressing the drop during the flood calls it off at once.
        water.speed = 2f
        water.toggle()
        until("second flood") { tiles.any { it.iconAway } }
        water.toggle()
        assertFalse(water.running)
        assertTrue(tiles.none { it.iconAway })
    }

    @Test
    fun tilesGatherUnderHeadings() {
        Prefs(context).autoGroup = true
        val c = home()
        val a = c.get()
        val grid = find<TileGrid>(a)
        val before = grid.snapshot()
        val groupOf = grid.groupOf!!
        fun groups() = grid.views.associate { it.tile.label to groupOf(it.tile) }
        assertEquals("talk", groups()["Điện thoại"])
        assertEquals("photo", groups()["Ảnh"])
        assertEquals("travel", groups()["Bản đồ"])
        assertEquals("fun", groups()["YouTube"])
        assertEquals("tools", groups()["Cài đặt"])
        shot(a, "groups")
        fun tile(name: String) = grid.views.last { it.tile.label == name }
        // The clock stays on top, and each group is below the one before.
        assertEquals(grid.views.minOf { it.top }, grid.views.first { it.tile.key == Tile.CLOCK }.top)
        assertTrue(tile("Bản đồ").top >= tile("Điện thoại").bottom + 50 * 2.6f)
        assertEquals(tile("Điện thoại").top, tile("Tin nhắn").top)
        assertEquals(before, grid.snapshot()) // Grouping changes no layout data.

        // Dragged into another group by hand, a tile stays there and is remembered.
        val from = longPress(a, tile("Bản đồ"))
        val to = tile("Tin nhắn").let { v -> center(v).let { it.first + v.width * 0.42f to it.second } }
        dragTo(a, from, to)
        assertEquals("talk", tile("Bản đồ").tile.group)
        assertEquals("talk", Prefs(a).tiles!!.last { it.label == "Bản đồ" }.group)
        grid.exitEdit()
        settle()
        shot(a, "groups_moved")

        // The user's own words win, and turning it off restores the plain layout.
        c.pause().stop()
        Prefs(a).groupWords = mapOf("games" to listOf("Chrome"))
        c.start().resume()
        settle()
        assertEquals("games", grid.groupOf!!(tile("Chrome").tile))
        c.pause().stop()
        Prefs(a).autoGroup = false
        c.start().resume()
        settle()
        assertFalse(grid.grouped)
    }

    private fun dialog() = org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as android.app.AlertDialog
    private fun popupTexts() = all(shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow.contentView).filterIsInstance<android.widget.TextView>()

    @Test
    fun groupsCanBeMovedAddedAndDeleted() {
        Prefs(context).autoGroup = true
        val a = home().get()
        val grid = find<TileGrid>(a)
        fun tile(name: String) = grid.views.last { it.tile.label == name }
        fun heading(name: String): Pair<Float, Float> {
            val p = IntArray(2)
            tile(name).getLocationInWindow(p)
            return 200f to p[1] - 25 * 2.6f
        }
        val layout = grid.snapshot()

        // Hold the second heading and drag it above the first.
        assertTrue(tile("Điện thoại").top < tile("Bản đồ").top)
        val at = heading("Bản đồ")
        touch(a, MotionEvent.ACTION_DOWN, at.first, at.second)
        settle(700)
        for (i in 1..10) touch(a, MotionEvent.ACTION_MOVE, at.first, at.second - i * 30f)
        shot(a, "group_move")
        touch(a, MotionEvent.ACTION_UP, at.first, at.second - 300f)
        settle()
        assertTrue(tile("Bản đồ").top < tile("Điện thoại").top)
        assertEquals("travel", Prefs(a).groupSetup.order.first())
        assertEquals(layout, grid.snapshot())
        assertEquals(Groups.ALL.size, Prefs(a).groupSetup.order.toSet().size)

        // A tap opens the menu; from there comes a new group, filled from the list of apps.
        heading("Bản đồ").let { tap(a, it.first, it.second) }
        popupTexts().first { it.text == "Thêm nhóm mới" }.performClick()
        all(dialog().window!!.decorView).filterIsInstance<android.widget.EditText>().first().setText("Của tôi")
        dialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        val id = Prefs(a).groupSetup.own.single()
        shot(a, "group_empty")
        val picker = dialog()
        val names = (0 until picker.listView.adapter.count).map { picker.listView.adapter.getItem(it).toString() }
        for (n in listOf("Zalo", "Nhạc")) names.indexOf(n).let { picker.listView.performItemClick(picker.listView, it, it.toLong()) }
        picker.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(id, tile("Nhạc").tile.group)
        assertEquals(id, tile("Zalo").tile.group) // Was not on Start before.
        assertEquals(tile("Nhạc").top, tile("Zalo").top)
        assertTrue(tile("Nhạc").top < tile("Bản đồ").top)
        shot(a, "group_new")

        heading("Nhạc").let { tap(a, it.first, it.second) }
        popupTexts().first { it.text == "Xóa nhóm" }.performClick()
        settle()
        assertTrue(Prefs(a).groupSetup.own.isEmpty())
        assertEquals("fun", grid.groupOf!!(tile("Nhạc").tile))
        assertEquals(null, tile("Zalo").tile.group)
        assertEquals("travel", Prefs(a).groupSetup.order.first())
        assertEquals(Prefs(a).groupSetup, GroupSetup.fromJson(Prefs(a).groupSetup.toJson()))
    }

    @Test
    fun startMenuFloatsOverTheTiles() {
        Prefs(context).startMenu = true
        Prefs(context).usage = Usage(emptyMap()).opened("com.example.app9/.Main#0", System.currentTimeMillis()).opened("com.example.app6/.Main#0", System.currentTimeMillis() - 3 * 24 * 3600_000L)
        val a = home().get()
        val menu = find<StartMenu>(a)
        val bar = find<StartBar>(a)
        val x = center(bar).first
        val y = bar.top + 26 * a.resources.displayMetrics.density
        assertFalse(menu.isOpen)
        tap(a, x, y)
        settle()
        assertTrue(menu.isOpen)
        assertEquals(0, find<Pager>(a).page) // The tiles stay where they are.
        shot(a, "menu")
        fun shown() = all(menu).filterIsInstance<android.widget.TextView>().filter { it.isShown }.map { it.text.toString() }
        assertTrue(shown().containsAll(listOf("Đã ghim", "Đề xuất", "Tất cả", "Xem: Danh sách  ▾", "Điện thoại", "Zalo", "Bản đồ")))
        val panel = menu.getChildAt(0)
        assertTrue(panel.height < a.window.decorView.height * 0.95f && panel.bottom <= bar.top)

        // All apps follow in the same scroll, without another step.
        val list = all(menu).filterIsInstance<android.widget.ListView>().single()
        val items = (0 until list.adapter.count).map { list.adapter.getItem(it) }
        assertEquals(names.size, items.filterIsInstance<AppInfo>().size)
        assertEquals('A', items[1])
        val letters = all(menu).filterIsInstance<LetterBar>().single()
        assertFalse(letters.isShown)
        list.setSelection(5)
        settle()
        assertTrue(letters.isShown)
        shot(a, "menu_all")
        menu.onGrid(true)
        settle()
        list.setSelection(0)
        settle()
        assertTrue(Prefs(a).appGrid)
        shot(a, "menu_grid")

        // Search replaces it all; Back clears that first, then closes.
        all(menu).filterIsInstance<android.widget.EditText>().single().setText("zalo")
        settle(200)
        assertTrue("Tìm trên Google" in shown())
        assertFalse("Đã ghim" in shown())
        @Suppress("DEPRECATION") a.onBackPressed()
        settle(200)
        assertTrue(menu.isOpen && "Đã ghim" in shown())
        @Suppress("DEPRECATION") a.onBackPressed()
        settle()
        assertEquals(View.GONE, menu.visibility)

        // The button closes it too, and so does a touch beside it, which goes no further.
        tap(a, x, y)
        settle()
        tap(a, x, y)
        settle()
        assertEquals(View.GONE, menu.visibility)
        val launched = ArrayList<String>()
        find<TileGrid>(a).onLaunch = { launched += it.tile.label }
        tap(a, x, y)
        settle()
        tap(a, x, 60f)
        settle()
        assertEquals(View.GONE, menu.visibility)
        assertTrue(launched.isEmpty())
    }
}
