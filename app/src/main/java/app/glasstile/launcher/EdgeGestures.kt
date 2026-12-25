package app.glasstile.launcher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Home, recents and back gestures of our own, for phones such as Xiaomi's that switch the system's
 * gestures off while another launcher is the default. Thin invisible strips along the edges of the
 * screen, which only an accessibility service may show over every app without a further permission.
 */
class EdgeGestures(private val context: Context, private val act: (Int) -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val prefs = Prefs(context)
    private val dp = context.resources.displayMetrics.density
    val shown = ArrayList<View>()

    // SharedPreferences holds its listeners weakly, so this field keeps it alive.
    private val onPrefs = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "homeGesture" || key == "backGesture") update()
    }

    fun start() {
        instance = this
        prefs.store.registerOnSharedPreferenceChangeListener(onPrefs)
        update()
    }

    fun stop() {
        if (instance === this) instance = null
        prefs.store.unregisterOnSharedPreferenceChangeListener(onPrefs)
        clear()
    }

    private fun clear() {
        shown.forEach { runCatching { windows.removeView(it) } }
        shown.clear()
    }

    fun update() {
        clear()
        if (prefs.homeGesture) {
            show(BottomStrip(context, act), WindowManager.LayoutParams.MATCH_PARENT, (16 * dp).toInt(), Gravity.BOTTOM)
        }
        // The launcher has its letters at the right edge, and needs no way back.
        if (prefs.backGesture && !homeVisible) {
            val h = (context.resources.displayMetrics.heightPixels * 0.6f).toInt()
            show(SideStrip(context, 1, act), (14 * dp).toInt(), h, Gravity.START or Gravity.CENTER_VERTICAL)
            show(SideStrip(context, -1, act), (14 * dp).toInt(), h, Gravity.END or Gravity.CENTER_VERTICAL)
        }
    }

    private fun show(v: View, w: Int, h: Int, where: Int) {
        val p = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        p.gravity = where
        // Reach the real edge of the screen, over the navigation bar.
        if (Build.VERSION.SDK_INT >= 30) p.fitInsetsTypes = 0
        if (runCatching { windows.addView(v, p) }.isSuccess) shown += v
    }

    companion object {
        private var instance: EdgeGestures? = null

        /** Whether our own home screen is in front. */
        var homeVisible = false
            set(v) {
                if (field == v) return
                field = v
                instance?.update()
            }
    }
}

/** Swipe up for home; swipe up and rest for recent apps. */
@SuppressLint("ViewConstructor")
private class BottomStrip(context: Context, private val act: (Int) -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var restX = 0f
    private var restY = 0f
    private var armed = false
    private var done = false
    private val rested = Runnable {
        done = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        act(AccessibilityService.GLOBAL_ACTION_RECENTS)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                armed = false
                done = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (done) return true
                val up = downY - ev.rawY
                // Pulling back down cancels.
                armed = up > 48 * dp && up > abs(ev.rawX - downX)
                if (!armed) {
                    removeCallbacks(rested)
                    restY = Float.MAX_VALUE
                } else if (hypot(ev.rawX - restX, ev.rawY - restY) > 10 * dp) {
                    restX = ev.rawX
                    restY = ev.rawY
                    removeCallbacks(rested)
                    postDelayed(rested, 260)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(rested)
                if (armed && !done) act(AccessibilityService.GLOBAL_ACTION_HOME)
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(rested)
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(rested)
    }
}

/** Swipe inward for back. [inward] is 1 at the left edge and -1 at the right one. */
@SuppressLint("ViewConstructor")
private class SideStrip(context: Context, private val inward: Int, private val act: (Int) -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var armed = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                armed = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (ev.rawX - downX) * inward
                val now = dx > 36 * dp && dx > abs(ev.rawY - downY)
                if (now && !armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                armed = now
            }
            MotionEvent.ACTION_UP -> if (armed) act(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        return true
    }
}
