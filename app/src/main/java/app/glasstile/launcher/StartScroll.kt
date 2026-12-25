package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.ScrollView
import kotlin.math.abs

/** The scrolling Start page, with its two gestures: pull down at the top, and double tap. */
@SuppressLint("ViewConstructor")
class StartScroll(context: Context) : ScrollView(context) {
    var canPull: () -> Boolean = { false }
    var onPullDown: () -> Unit = {}

    /** Gets the position in this view; the caller decides whether that spot is empty. */
    var onDoubleTap: (Float, Float) -> Unit = { _, _ -> }

    private val threshold = 72 * resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var armed = false
    private var swallow = false
    private val taps = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                onDoubleTap(e.x, e.y)
                return true
            }
        },
    )

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        taps.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                armed = scrollY == 0
                swallow = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> armed = false
            MotionEvent.ACTION_MOVE -> {
                if (scrollY != 0) armed = false
                val dy = ev.y - downY
                if (armed && dy > threshold && dy > 2 * abs(ev.x - downX) && canPull()) {
                    armed = false
                    swallow = true
                    // The tile under the finger must not take this for a tap or a long press.
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    onPullDown()
                }
            }
        }
        return swallow || super.dispatchTouchEvent(ev)
    }
}
