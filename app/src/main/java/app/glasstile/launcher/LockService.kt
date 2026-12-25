package app.glasstile.launcher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Locks the screen on a double tap and runs the [EdgeGestures]. For the lock, only an accessibility service may do that and still allow
 * fingerprint unlock. It asks for no events and no screen content. Declared in "live" only.
 */
class LockService : AccessibilityService() {
    private var gestures: EdgeGestures? = null

    override fun onServiceConnected() {
        instance = this
        gestures?.stop()
        gestures = EdgeGestures(this) { performGlobalAction(it) }.also { it.start() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gestures?.update() // The strips depend on the screen's size.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        gestures?.stop()
        gestures = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gestures?.stop()
        gestures = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        private var instance: LockService? = null
        fun lock() {
            instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }

        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, LockService::class.java)
            return Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
