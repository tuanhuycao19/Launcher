package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Remembers layouts while its message is showing, and offers to go back to them. */
@SuppressLint("ViewConstructor")
class UndoBar(context: Context, private val onUndo: (List<Tile>) -> Unit, private val onClosed: () -> Unit) :
    LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val history = ArrayDeque<List<Tile>>()

    /** Everything that an undo could still bring back. */
    val remembered: List<Tile> get() = history.flatten()

    private val message = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding((16 * dp).toInt(), 0, (8 * dp).toInt(), 0)
    }
    private val button = TextView(context).apply {
        setText(R.string.undo)
        textSize = 15f
        setTextColor(Color.WHITE)
        paint.isFakeBoldText = true
        gravity = Gravity.CENTER
        setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), 0)
        setOnClickListener { undo() }
    }
    private val middle = View(context)
    private val right = FrameLayout(context)
    private val timeout = Runnable { close() }

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        elevation = 8 * dp
        addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(middle, LayoutParams((StartBar.BUTTON_WIDTH * dp).toInt(), 1))
        addView(right, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        right.addView(button, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
    }

    /**
     * Inside the Start bar the message and the button sit on either side of the Start button, so
     * that no tile is covered. Otherwise this is a panel of its own.
     */
    var insideStartBar = false
        set(v) {
            field = v
            middle.visibility = if (v) INVISIBLE else GONE
            right.layoutParams = if (v) LayoutParams(0, LayoutParams.MATCH_PARENT, 1f) else LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            isClickable = !v // Lets touches through to the Start button.
            background = GradientDrawable().apply {
                setColor(if (v) 0xD9202024.toInt() else 0xF7202024.toInt())
                if (!v) setStroke((1 * dp).toInt(), 0x40FFFFFF)
            }
        }

    init {
        insideStartBar = false // Applies the look; needs the property above.
    }

    fun offer(before: List<Tile>, text: String) {
        history.addLast(before)
        if (history.size > 20) history.removeFirst()
        show(text)
    }

    private fun show(text: String) {
        message.text = text
        visibility = View.VISIBLE
        removeCallbacks(timeout)
        postDelayed(timeout, 7000)
    }

    private fun undo() {
        val last = history.removeLastOrNull() ?: return close()
        onUndo(last)
        if (history.isEmpty()) close() else show(context.getString(R.string.undone))
    }

    fun close() {
        removeCallbacks(timeout)
        if (visibility == GONE && history.isEmpty()) return
        visibility = GONE
        history.clear()
        onClosed()
    }
}
