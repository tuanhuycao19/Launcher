package app.glasstile.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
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
    private val timeout = Runnable { close() }

    init {
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        background = GradientDrawable().apply {
            setColor(0xF7202024.toInt())
            setStroke((1 * dp).toInt(), 0x40FFFFFF)
        }
        elevation = 8 * dp
        isClickable = true
        addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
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
