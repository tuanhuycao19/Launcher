package app.glasstile.launcher

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.View
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

class AppInfo(val info: LauncherActivityInfo, val user: UserHandle, userSerial: Long) {
    val component: ComponentName = info.componentName
    val label: String = info.label?.toString() ?: component.packageName
    val packageName: String get() = component.packageName
    val key = "${component.flattenToShortString()}#$userSerial"
    val searchText = fold(label)
    val letter: Char = searchText.trim().firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

    companion object {
        /** Lower case without diacritics, so "dong ho" finds "Đồng hồ". */
        fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd').replace('Đ', 'D')
            .lowercase(Locale.ROOT)
    }
}

/** Installed apps and their icons. Call from the main thread; loading happens in the background. */
class Apps(private val context: Context) {
    interface Listener {
        fun onAppsChanged()
        fun onIconLoaded()
        fun onPackageRemoved(packageName: String, user: UserHandle)
    }

    var listener: Listener? = null
    var loaded = false
        private set
    var list: List<AppInfo> = emptyList()
        private set
    private var byKey: Map<String, AppInfo> = emptyMap()

    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val icons = HashMap<String, Bitmap>()
    private val pending = HashSet<String>()
    private var iconEpoch = 0
    private val iconPx = (context.resources.displayMetrics.density * 72).toInt()

    var whiteIcons = true
        set(v) {
            if (field != v) {
                field = v
                clearIcons()
            }
        }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            listener?.onPackageRemoved(packageName, user)
            reload()
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) {
            clearIcons() // Retry icons that failed while the app was missing.
            reload()
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            clearIcons()
            reload()
        }

        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
    }

    fun start() {
        launcherApps.registerCallback(callback, main)
        reload()
    }

    fun stop() {
        launcherApps.unregisterCallback(callback)
        worker.shutdown()
        listener = null
    }

    private fun clearIcons() {
        iconEpoch++
        icons.clear()
        pending.clear()
    }

    fun reload() {
        if (worker.isShutdown) return
        worker.execute {
            val collator = Collator.getInstance()
            val result = launcherApps.profiles.flatMap { user ->
                val serial = users.getSerialNumberForUser(user)
                runCatching { launcherApps.getActivityList(null, user) }.getOrDefault(emptyList()).map {
                    AppInfo(it, user, serial)
                }
            }.filter { it.packageName != context.packageName }
                .sortedWith { a, b ->
                    // '#' sorts first, then by letter so sections stay contiguous.
                    val c = a.letter.compareTo(b.letter)
                    if (c != 0) c else collator.compare(a.label, b.label)
                }
            main.post {
                list = result
                byKey = result.associateBy { it.key }
                loaded = true
                listener?.onAppsChanged()
            }
        }
    }

    fun exact(key: String): AppInfo? = byKey[key]

    /** Finds a pinned app, following it if an update renamed its main activity. */
    fun find(key: String): AppInfo? = byKey[key] ?: run {
        val pkg = key.substringBefore('/')
        val serial = key.substringAfterLast('#')
        list.firstOrNull { it.packageName == pkg && it.key.endsWith("#$serial") }
    }

    /** The icon, or null while it loads ([Listener.onIconLoaded] follows). */
    fun icon(app: AppInfo): Bitmap? = cachedIcon(app.key) { app.info.getIcon(0) }

    /** Same for anything that can be pinned, except folders. */
    fun icon(tile: Tile): Bitmap? {
        val id = ShortcutId.parse(tile) ?: return find(tile.key)?.let(::icon)
        return cachedIcon(tile.key) {
            val info = queryShortcuts(id.packageName, userOf(id.userSerial), listOf(id.id)).firstOrNull()
            info?.let { launcherApps.getShortcutIconDrawable(it, context.resources.displayMetrics.densityDpi) }
        }
    }

    private fun cachedIcon(key: String, load: () -> Drawable?): Bitmap? {
        icons[key]?.let { return it }
        if (!worker.isShutdown && pending.add(key)) {
            val epoch = iconEpoch
            val white = whiteIcons
            worker.execute {
                val bmp = runCatching { load()?.let { render(it, white) } }.getOrNull() ?: return@execute
                main.post {
                    if (epoch == iconEpoch) {
                        icons[key] = bmp
                        listener?.onIconLoaded()
                    }
                }
            }
        }
        return null
    }

    private fun render(d: Drawable, white: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val mono = if (white && Build.VERSION.SDK_INT >= 33 && d is AdaptiveIconDrawable) d.monochrome else null
        if (mono != null) {
            // Adaptive layers are 108dp around a 72dp visible area. Enlarge a little more
            // because monochrome glyphs leave wide margins for a background we do not draw.
            val extra = (iconPx * 0.4f).toInt()
            mono.mutate().setTint(Color.WHITE)
            mono.setBounds(-extra, -extra, iconPx + extra, iconPx + extra)
            mono.draw(canvas)
        } else {
            d.setBounds(0, 0, iconPx, iconPx)
            d.draw(canvas)
        }
        return bmp
    }

    fun launch(app: AppInfo, source: View): Boolean = runCatching {
        val opts = ActivityOptions.makeScaleUpAnimation(source, 0, 0, source.width, source.height)
        launcherApps.startMainActivity(app.component, app.user, null, opts.toBundle())
    }.isSuccess

    // ---- Shortcuts (Android shares them with the default launcher only) ------------------------

    private fun userOf(serial: Long): UserHandle = users.getUserForSerialNumber(serial) ?: Process.myUserHandle()

    private fun queryShortcuts(packageName: String, user: UserHandle, ids: List<String>?): List<ShortcutInfo> {
        val q = LauncherApps.ShortcutQuery().setPackage(packageName).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                if (ids != null) LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED else 0,
        )
        if (ids != null) q.setShortcutIds(ids)
        return runCatching { launcherApps.getShortcuts(q, user) }.getOrNull().orEmpty()
    }

    /** What an app offers on a long press, as small tiles ready to pin. */
    fun shortcuts(app: AppInfo): List<Tile> {
        if (!launcherApps.hasShortcutHostPermission()) return emptyList()
        return queryShortcuts(app.packageName, app.user, null).filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(6).map {
                val id = ShortcutId(it.`package`, it.id, users.getSerialNumberForUser(app.user))
                Tile(Tile.shortcutKey(id), (it.shortLabel ?: it.id).toString(), TileSize.MEDIUM)
            }
    }

    /** Shortcuts of all apps, for the search. Empty until [loadAllShortcuts] has run. */
    var allShortcuts: List<FoundShortcut> = emptyList()
        private set

    class FoundShortcut(val tile: Tile, val packageName: String, val appLabel: String, val searchText: String)

    fun loadAllShortcuts(done: () -> Unit) {
        if (worker.isShutdown || !launcherApps.hasShortcutHostPermission()) return
        val names = list.associate { (it.packageName to it.user) to it.label }
        worker.execute {
            val q = LauncherApps.ShortcutQuery().setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST,
            )
            val found = launcherApps.profiles.flatMap { user ->
                val serial = users.getSerialNumberForUser(user)
                runCatching { launcherApps.getShortcuts(q, user) }.getOrNull().orEmpty().filter { it.isEnabled }.mapNotNull {
                    val app = names[it.`package` to user] ?: return@mapNotNull null
                    val label = (it.shortLabel ?: return@mapNotNull null).toString()
                    val key = Tile.shortcutKey(ShortcutId(it.`package`, it.id, serial))
                    FoundShortcut(Tile(key, label, TileSize.MEDIUM), it.`package`, app, AppInfo.fold("$label $app"))
                }
            }
            main.post {
                allShortcuts = found
                done()
            }
        }
    }

    fun launchShortcut(tile: Tile, source: View): Boolean = runCatching {
        val id = ShortcutId.parse(tile)!!
        val opts = ActivityOptions.makeScaleUpAnimation(source, 0, 0, source.width, source.height)
        launcherApps.startShortcut(id.packageName, id.id, null, opts.toBundle(), userOf(id.userSerial))
    }.isSuccess

    /** Tells Android which shortcuts are on Start, so that they keep working. */
    fun syncPins(before: List<Tile>, after: List<Tile>) {
        fun ids(l: List<Tile>) = l.flatten().mapNotNull(ShortcutId::parse).distinct().groupBy { it.packageName to it.userSerial }
        val old = ids(before)
        val new = ids(after)
        for (k in old.keys + new.keys) {
            if (old[k]?.toSet() == new[k]?.toSet()) continue
            runCatching { launcherApps.pinShortcuts(k.first, new[k].orEmpty().map { it.id }, userOf(k.second)) }
        }
    }

    fun showInfo(app: AppInfo) {
        runCatching { launcherApps.startAppDetailsActivity(app.component, app.user, null, null) }
    }

    /** First-run layout: the phone's own default apps, in a Windows Phone like arrangement. */
    fun defaultTiles(clockLabel: String): List<Tile> {
        val pm = context.packageManager
        fun handler(i: Intent): String? = pm.resolveActivity(i, 0)?.activityInfo?.packageName
        fun main(category: String) = handler(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category))

        val wanted = listOf(
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage to TileSize.MEDIUM,
            runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull() to TileSize.MEDIUM,
            handler(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))) to TileSize.SMALL,
            handler(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) to TileSize.SMALL,
            handler(Intent(Settings.ACTION_SETTINGS)) to TileSize.SMALL,
            main(Intent.CATEGORY_APP_MARKET) to TileSize.SMALL,
            main(Intent.CATEGORY_APP_EMAIL) to TileSize.MEDIUM,
            main(Intent.CATEGORY_APP_GALLERY) to TileSize.WIDE,
            main(Intent.CATEGORY_APP_CALENDAR) to TileSize.MEDIUM,
            main(Intent.CATEGORY_APP_MAPS) to TileSize.MEDIUM,
            main(Intent.CATEGORY_APP_MUSIC) to TileSize.MEDIUM,
        )
        val mine = list.filter { it.user == Process.myUserHandle() }
        val used = HashSet<String>()
        val tiles = arrayListOf(Tile(Tile.CLOCK, clockLabel, TileSize.WIDE))
        for ((pkg, size) in wanted) {
            val app = mine.firstOrNull { it.packageName == pkg && it.key !in used } ?: continue
            used += app.key
            tiles += Tile(app.key, app.label, size)
        }
        for (app in mine) {
            if (tiles.size >= 12) break
            if (used.add(app.key)) tiles += Tile(app.key, app.label, TileSize.MEDIUM)
        }
        return tiles
    }
}
