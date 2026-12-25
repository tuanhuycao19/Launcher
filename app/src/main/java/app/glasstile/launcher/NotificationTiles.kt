package app.glasstile.launcher

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class LiveInfo(val count: Int, val title: String, val text: String)

/** Feeds counts and the latest message to the live tiles. Nothing is stored or sent anywhere. */
class NotificationTiles : NotificationListenerService() {
    private var connected = false

    override fun onListenerConnected() {
        connected = true
        refresh()
    }

    override fun onListenerDisconnected() {
        connected = false
        publish(emptyMap())
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refresh()

    private fun refresh() {
        if (!connected) return
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        publish(
            active.filter { it.isClearable && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
                .groupBy { it.packageName to it.user }
                .mapValues { (_, list) ->
                    val extras = list.maxByOrNull { it.postTime }!!.notification.extras
                    LiveInfo(
                        list.size,
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                    )
                },
        )
    }

    companion object {
        private val main = Handler(Looper.getMainLooper())
        var live: Map<Pair<String, UserHandle>, LiveInfo> = emptyMap()
            private set
        var onChange: (() -> Unit)? = null

        fun publish(map: Map<Pair<String, UserHandle>, LiveInfo>) {
            main.post {
                live = map
                onChange?.invoke()
            }
        }

        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, NotificationTiles::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
