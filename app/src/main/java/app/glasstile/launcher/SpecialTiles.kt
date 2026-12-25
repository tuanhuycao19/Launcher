package app.glasstile.launcher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

/** Adding, tapping and configuring the tiles that are not apps. */
class SpecialTiles(
    private val activity: Activity,
    private val prefs: Prefs,
    private val live: LiveTiles,
    private val widgets: Widgets,
    private val pinnedKeys: () -> Set<String>,
    private val pin: (Tile) -> Unit,
) {
    private var pendingWidget = 0

    private fun str(res: Int) = activity.getString(res)
    private fun toast(res: Int) = Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
    private fun open(i: Intent) {
        if (runCatching { activity.startActivity(i) }.isFailure) toast(R.string.cannot_open)
    }

    // ---- Adding -------------------------------------------------------------------------------

    fun showAddDialog() {
        val pinned = pinnedKeys()
        val choices = listOfNotNull(
            Tile(Tile.CLOCK, str(R.string.clock), TileSize.WIDE),
            Tile(Tile.CALENDAR, str(R.string.calendar), TileSize.WIDE),
            Tile(Tile.WEATHER, str(R.string.weather), TileSize.MEDIUM),
            Tile(Tile.PHOTOS, str(R.string.photos), TileSize.WIDE),
            Tile(Tile.MUSIC, str(R.string.music), TileSize.WIDE)
                .takeIf { activity.resources.getBoolean(R.bool.live_tiles) },
        ).filter { it.key !in pinned }
        val names = choices.map { it.label } + str(R.string.widget)
        AlertDialog.Builder(activity).setTitle(R.string.add_tile).setItems(names.toTypedArray()) { _, i ->
            if (i == choices.size) return@setItems pickWidget()
            pin(choices[i])
            when (choices[i].key) {
                Tile.CALENDAR -> if (!live.canReadCalendar) askCalendar()
                Tile.WEATHER -> if (prefs.city == null) askCity()
                Tile.PHOTOS -> pickPhotos()
            }
        }.show()
    }

    // ---- Tapping ------------------------------------------------------------------------------

    /** Returns false if the tile is an ordinary one. */
    fun tap(v: TileView): Boolean {
        when {
            v.tile.key == Tile.CLOCK -> open(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            v.tile.key == Tile.CALENDAR -> tapCalendar()
            v.tile.key == Tile.WEATHER -> {
                val city = prefs.city
                if (city == null) askCity() else open(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + Uri.encode(str(R.string.weather) + " " + city.name)),
                    ),
                )
            }
            v.tile.key == Tile.PHOTOS ->
                if (live.photo == null) pickPhotos() else open(main(Intent.CATEGORY_APP_GALLERY))
            v.tile.key == Tile.MUSIC -> tapMusic(v)
            v.tile.widgetId != null -> Unit // The widget handles its own touches.
            else -> return false
        }
        return true
    }

    private fun main(category: String) =
        Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun tapCalendar() {
        if (!live.canReadCalendar) return askCalendar()
        val e = live.events.firstOrNull()
        val uri = if (e != null) {
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)
        } else {
            CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath("${System.currentTimeMillis()}").build()
        }
        val i = Intent(Intent.ACTION_VIEW, uri)
        if (e != null) {
            i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        }
        open(i)
    }

    private fun tapMusic(v: TileView) {
        val c = live.music?.controller
        when {
            c == null -> if (NotificationTiles.isEnabled(activity)) {
                open(main(Intent.CATEGORY_APP_MUSIC))
            } else {
                open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            v.tile.size == TileSize.SMALL -> togglePlay()
            v.touchY > v.height * LivePainter.CONTROLS_TOP -> when {
                v.touchX < v.width / 3f -> c.transportControls.skipToPrevious()
                v.touchX > v.width * 2 / 3f -> c.transportControls.skipToNext()
                else -> togglePlay()
            }
            else -> activity.packageManager.getLaunchIntentForPackage(c.packageName)?.let(::open)
        }
    }

    private fun togglePlay() {
        val m = live.music ?: return
        m.controller?.transportControls?.let { if (m.playing) it.pause() else it.play() }
    }

    /** The tile's own entries in its menu. */
    fun addMenuItems(tile: Tile, menu: AppMenu) {
        when (tile.key) {
            Tile.WEATHER -> menu.item(str(R.string.weather_city)) { askCity() }
            Tile.PHOTOS -> menu.item(str(R.string.photos_choose)) { pickPhotos() }
        }
    }

    // ---- Calendar, weather, photos ------------------------------------------------------------

    private fun askCalendar() = activity.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), CALENDAR)

    fun onPermissionResult(code: Int, results: IntArray) {
        if (code != CALENDAR || results.isEmpty()) return
        if (results[0] == PackageManager.PERMISSION_GRANTED) {
            live.tick()
        } else if (!activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
            toast(R.string.calendar_denied) // Android will not ask again.
        }
    }

    private fun askCity() {
        val input = EditText(activity).apply {
            setHint(R.string.weather_hint)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        AlertDialog.Builder(activity).setTitle(R.string.weather_city).setView(input)
            .setPositiveButton(R.string.search) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) live.searchCity(name, ::chooseCity)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseCity(found: List<City>?) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (found == null) return toast(R.string.weather_offline)
        if (found.isEmpty()) return toast(R.string.weather_not_found)
        AlertDialog.Builder(activity).setTitle(R.string.weather_city)
            .setItems(found.map { "${it.name} – ${it.region}" }.toTypedArray()) { _, i -> live.setCity(found[i]) }
            .show()
    }

    private fun pickPhotos() = startForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
        PHOTOS,
    )

    @Suppress("DEPRECATION")
    private fun startForResult(i: Intent, code: Int) {
        if (runCatching { activity.startActivityForResult(i, code) }.isFailure) toast(R.string.cannot_open)
    }

    // ---- Widgets ------------------------------------------------------------------------------

    private fun pickWidget() {
        val pm = activity.packageManager
        fun app(i: AppWidgetProviderInfo) = runCatching {
            pm.getApplicationLabel(pm.getApplicationInfo(i.provider.packageName, 0)).toString()
        }.getOrDefault(i.provider.packageName)

        val all = widgets.manager.installedProviders.map { it to "${app(it)} – ${it.loadLabel(pm)}" }
            .sortedBy { AppInfo.fold(it.second) }
        if (all.isEmpty()) return toast(R.string.widget_none)
        AlertDialog.Builder(activity).setTitle(R.string.widget)
            .setItems(all.map { it.second }.toTypedArray()) { _, i -> bind(all[i].first) }.show()
    }

    private fun bind(info: AppWidgetProviderInfo) {
        val id = widgets.host.allocateAppWidgetId()
        pendingWidget = id
        if (widgets.manager.bindAppWidgetIdIfAllowed(id, info.provider)) return configure(id)
        startForResult(
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
            BIND,
        )
    }

    private fun configure(id: Int) {
        val info = widgets.manager.getAppWidgetInfo(id) ?: return cancelWidget()
        val optional = Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) return finishWidget(id)
        val started = runCatching { widgets.host.startAppWidgetConfigureActivityForResult(activity, id, 0, CONFIGURE, null) }
        if (started.isFailure) {
            toast(R.string.cannot_open)
            cancelWidget()
        }
    }

    private fun finishWidget(id: Int) {
        val info = widgets.manager.getAppWidgetInfo(id) ?: return cancelWidget()
        pendingWidget = 0
        val dp = activity.resources.displayMetrics.density
        val size = when {
            info.minHeight / dp > 180 -> TileSize.LARGE
            info.minWidth / dp > 160 -> TileSize.WIDE
            else -> TileSize.MEDIUM
        }
        pin(Tile(Tile.widgetKey(id), info.loadLabel(activity.packageManager), size))
    }

    private fun cancelWidget() {
        if (pendingWidget != 0) widgets.host.deleteAppWidgetId(pendingWidget)
        pendingWidget = 0
    }

    fun onActivityResult(code: Int, ok: Boolean, data: Intent?) {
        when (code) {
            BIND -> if (ok && pendingWidget != 0) configure(pendingWidget) else cancelWidget()
            CONFIGURE -> if (ok && pendingWidget != 0) finishWidget(pendingWidget) else cancelWidget()
            PHOTOS -> {
                val clip = data?.clipData
                val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data?.data)
                if (ok && uris.isNotEmpty()) {
                    live.importPhotos(uris) { n ->
                        val s = if (n == 0) str(R.string.bg_failed) else activity.getString(R.string.photos_added, n)
                        Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private companion object {
        const val BIND = 10
        const val CONFIGURE = 11
        const val PHOTOS = 12
        const val CALENDAR = 13
    }
}
