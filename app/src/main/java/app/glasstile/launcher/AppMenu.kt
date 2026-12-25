package app.glasstile.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

/** The long-press menu: an app's shortcuts, each with a pin button, then plain actions. */
class AppMenu(private val context: Context) {
    private val dp = context.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, px(6), 0, px(6))
    }
    private val popup = PopupWindow(context).apply {
        isFocusable = true
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        elevation = 12 * dp
    }

    /** [onPin] is null when the item cannot be pinned (again). */
    fun item(label: CharSequence, onPin: (() -> Unit)? = null, onClick: () -> Unit) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(
            TextView(context).apply {
                text = label
                textSize = 16f
                setTextColor(Color.WHITE)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(18), 0, px(12), 0)
                setOnClickListener {
                    popup.dismiss()
                    onClick()
                }
            },
            LinearLayout.LayoutParams(0, px(48), 1f),
        )
        if (onPin != null) {
            row.addView(
                TextView(context).apply {
                    text = "+"
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    contentDescription = context.getString(R.string.pin) + ": " + label
                    setOnClickListener {
                        popup.dismiss()
                        onPin()
                    }
                },
                LinearLayout.LayoutParams(px(52), px(48)),
            )
        }
        column.addView(row)
    }

    fun separator() = column.addView(
        View(context).apply { setBackgroundColor(0x33FFFFFF) },
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { setMargins(px(18), px(4), px(18), px(4)) },
    )

    /** Shows below ([x], [top]..[bottom]) in the window, or above if there is more room. */
    fun show(root: View, x: Int, top: Int, bottom: Int) {
        val scroll = ScrollView(context).apply {
            background = GradientDrawable().apply {
                setColor(0xF7202024.toInt())
                setStroke(px(1), 0x40FFFFFF)
            }
            addView(column)
        }
        val w = px(270).coerceAtMost(root.width - px(24))
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val margin = px(40)
        val h = scroll.measuredHeight.coerceAtMost(root.height - 2 * margin)
        val y = if (bottom + h <= root.height - margin) bottom else top - h
        popup.contentView = scroll
        popup.width = w
        popup.height = h
        popup.showAtLocation(
            root, Gravity.TOP or Gravity.START,
            x.coerceIn(px(12), root.width - w - px(12)), y.coerceIn(margin, root.height - margin - h),
        )
    }
}
