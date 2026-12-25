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
        assertEquals(1, list.adapter.count)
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
}
