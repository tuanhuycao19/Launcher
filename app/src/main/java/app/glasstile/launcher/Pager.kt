package app.glasstile.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/** Two side-by-side pages: Start, and the app list one swipe to the left. */
@SuppressLint("ViewConstructor")
class Pager(context: Context, start: View, list: View) : ViewGroup(context) {
    var locked = false
    var page = 0
        private set
    var onScroll: (Float) -> Unit = {}
    var onPage: (Int) -> Unit = {}

    private var slide: ValueAnimator? = null
    private val config = ViewConfiguration.get(context)
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false

    init {
        addView(start)
        addView(list)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        for (i in 0 until childCount) {
            getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        for (i in 0 until childCount) getChildAt(i).layout(i * w, 0, (i + 1) * w, b - t)
        if (changed && slide?.isRunning != true && !dragging) scrollTo(page * w, 0)
    }

    fun show(target: Int, smooth: Boolean = true) {
        val was = page
        page = target
        val to = target * width
        slide?.cancel()
        if (smooth && width > 0) {
            slide = ValueAnimator.ofInt(scrollX, to).apply {
                duration = 320
                interpolator = DecelerateInterpolator(2.2f)
                addUpdateListener { scrollTo(it.animatedValue as Int, 0) }
                start()
            }
        } else {
            scrollTo(to, 0)
        }
        if (was != target) onPage(target)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (width > 0) onScroll(l / width.toFloat())
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (locked) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                begin(ev)
                // Catch a page that is still sliding.
                dragging = slide?.isRunning == true && abs(page * width - scrollX) > config.scaledTouchSlop
                if (dragging) slide?.cancel()
            }
            MotionEvent.ACTION_MOVE -> maybeDrag(ev)
        }
        return dragging
    }

    private fun begin(ev: MotionEvent) {
        downX = ev.x
        downY = ev.y
        lastX = ev.x
        tracker?.recycle()
        tracker = VelocityTracker.obtain().apply { addMovement(ev) }
    }

    private fun maybeDrag(ev: MotionEvent) {
        val dx = ev.x - downX
        if (!dragging && abs(dx) > config.scaledPagingTouchSlop && abs(dx) > abs(ev.y - downY) * 1.3f) {
            dragging = true
            lastX = ev.x
            parent?.requestDisallowInterceptTouchEvent(true)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (locked && !dragging) return true
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (tracker == null) begin(ev)
            MotionEvent.ACTION_MOVE -> {
                maybeDrag(ev)
                if (dragging) {
                    scrollTo((scrollX + lastX - ev.x).toInt().coerceIn(0, width), 0)
                    lastX = ev.x
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    tracker?.computeCurrentVelocity(1000)
                    val v = tracker?.xVelocity ?: 0f
                    val fling = config.scaledMinimumFlingVelocity * 6
                    show(
                        when {
                            ev.actionMasked == MotionEvent.ACTION_CANCEL -> page
                            v < -fling -> 1
                            v > fling -> 0
                            else -> if (scrollX > width / 2) 1 else 0
                        },
                    )
                }
                dragging = false
                tracker?.recycle()
                tracker = null
            }
        }
        return true
    }
}
