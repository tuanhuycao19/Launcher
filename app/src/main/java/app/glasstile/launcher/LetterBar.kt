package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * The strip of letters along the right edge of the app list. Sliding a finger over it scrolls the
 * list. It covers the whole list so that it can draw the big letter, but only its edge takes touches.
 */
@SuppressLint("ViewConstructor")
class LetterBar(context: Context, private val style: TileStyle) : View(context) {
    var onLetter: (Char) -> Unit = {}
    var letters: List<Char> = emptyList()
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /** The section at the top of the list. */
    var current: Char? = null
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val strip = 30 * dp
    private var held: Char? = null
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)

    init {
        // Screen readers use the letter headers, which open the jump grid.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val top get() = paddingTop + 4 * dp

    /** Letters keep close together when there are only a few. */
    private val step get() = ((height - paddingBottom - 4 * dp - top) / letters.size.coerceAtLeast(1)).coerceIn(1f, 30 * dp)
    private val first get() = top + (height - paddingBottom - 4 * dp - top - step * letters.size) / 2

    /** Where a letter is drawn, from the top of this view. */
    fun centerOf(c: Char) = first + (letters.indexOf(c) + 0.5f) * step

    override fun onDraw(canvas: Canvas) {
        val x = width - strip / 2
        for (c in letters) {
            val y = centerOf(c)
            val on = c == (held ?: current)
            text.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            text.textSize = (step * 0.8f).coerceAtMost(13 * dp)
            text.color = if (on) Color.WHITE else 0x99FFFFFF.toInt()
            canvas.drawText(c.toString(), x, y + text.textSize * 0.36f, text)
        }
        val h = held ?: return
        val size = 72 * dp
        val left = width - strip - 24 * dp - size
        val y = centerOf(h).coerceIn(paddingTop + size / 2, (height - paddingBottom - size / 2).coerceAtLeast(paddingTop + size / 2))
        fill.color = style.accent
        val r = style.corner
        canvas.drawRoundRect(left, y - size / 2, left + size, y + size / 2, r, r, fill)
        text.typeface = light
        text.textSize = 44 * dp
        text.color = Color.WHITE
        canvas.drawText(h.lowercase(), left + size / 2, y + text.textSize * 0.34f, text)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (ev.x < width - strip || letters.isEmpty()) return false
                parent.requestDisallowInterceptTouchEvent(true) // Or a slanted slide would turn the page.
                hold(ev.y)
            }
            MotionEvent.ACTION_MOVE -> hold(ev.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current = held
                held = null
                invalidate()
            }
        }
        return true
    }

    private fun hold(y: Float) {
        if (letters.isEmpty()) return
        val c = letters[((y - first) / step).toInt().coerceIn(0, letters.lastIndex)]
        if (c == held) return
        held = c
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
        onLetter(c)
    }
}
