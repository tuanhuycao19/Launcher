package app.glasstile.launcher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.View

/** Android widgets shown inside tiles. */
class Widgets(private val context: Context) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
    val host = AppWidgetHost(context.applicationContext, HOST_ID)

    /** Makes the view for a widget id; null when the widget no longer exists. Replaceable in tests. */
    var createView: (Int) -> View? = { id ->
        manager.getAppWidgetInfo(id)?.let { info -> runCatching { host.createView(context, id, info) }.getOrNull() }
    }

    fun start() {
        // Fails if a provider sends too much data at once; the widgets then update later.
        runCatching { host.startListening() }
    }

    fun stop() {
        runCatching { host.stopListening() }
    }

    fun resized(view: View, w: Int, h: Int) {
        val dp = context.resources.displayMetrics.density
        val wd = (w / dp).toInt()
        val hd = (h / dp).toInt()
        @Suppress("DEPRECATION")
        (view as? AppWidgetHostView)?.updateAppWidgetSize(null, wd, hd, wd, hd)
    }

    /** Frees every widget that has no tile any more. */
    fun keepOnly(tiles: List<Tile>) {
        val used = tiles.mapNotNull { it.widgetId }.toSet()
        host.appWidgetIds.filter { it !in used }.forEach(host::deleteAppWidgetId)
    }

    private companion object {
        const val HOST_ID = 7
    }
}
