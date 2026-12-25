package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** A strip of glass along the bottom edge with a Start button, as on a Windows Phone. */
@SuppressLint("ViewConstructor")
class StartBar(context: Context, private val style: TileStyle) : FrameLayout(context) {
    var onStart: () -> Unit = {}
    var onMenu: () -> Unit = {}

    /** 0 on Start, 1 on the app list, where the picture is darker. */
    var progress = 0f
        set(v) {
            field = v
            invalidate()
        }

    private val button = StartButton(context).apply {
        contentDescription = context.getString(R.string.start_button)
        setOnClickListener { onStart() }
        setOnLongClickListener {
            onMenu()
            true
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = true // Touches beside the button must not reach the tiles underneath.
        val dp = resources.displayMetrics.density
        addView(button, LayoutParams((BUTTON_WIDTH * dp).toInt(), (HEIGHT * dp).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    override fun onDraw(canvas: Canvas) {
        style.backdrop.drawGlass(
            canvas, width.toFloat(), height.toFloat(), left.toFloat(), top.toFloat(), 0f, style.accent, style.opacity,
        )
        canvas.drawColor(Color.argb((60 + progress.coerceIn(0f, 1f) * 90).roundToInt(), 0, 0, 0))
    }

    private inner class StartButton(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pane = Path()

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            animate().scaleX(if (isPressed) 0.85f else 1f).scaleY(if (isPressed) 0.85f else 1f).setDuration(90).start()
            invalidate()
        }

        /** A window of four panes, seen slightly from the side. */
        override fun onDraw(canvas: Canvas) {
            val size = height * 0.44f
            val x0 = (width - size) / 2
            val mid = height / 2f
            val gap = size * 0.07f
            // Half the height of the window at a point from its left (0) to its right edge (1).
            fun half(t: Float) = size * (0.40f + 0.10f * t)
            paint.color = if (isPressed) style.accent else Color.WHITE
            val split = 0.44f
            for ((a, b) in listOf(0f to split - 0.035f, split + 0.035f to 1f)) {
                for (up in listOf(-1, 1)) {
                    pane.rewind()
                    pane.moveTo(x0 + a * size, mid + up * gap / 2)
                    pane.lineTo(x0 + b * size, mid + up * gap / 2)
                    pane.lineTo(x0 + b * size, mid + up * half(b))
                    pane.lineTo(x0 + a * size, mid + up * half(a))
                    pane.close()
                    canvas.drawPath(pane, paint)
                }
            }
        }
    }

    companion object {
        /** In dp, without the system's navigation area below. */
        const val HEIGHT = 52
        const val BUTTON_WIDTH = 88
    }
}
