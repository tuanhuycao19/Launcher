package app.glasstile.launcher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.GridLayout

object Colors {
    /** Windows Phone 8 accents, plus white and black for clear or smoked glass. */
    val ACCENTS = listOf(
        "lime" to 0xFFA4C400.toInt(), "green" to 0xFF60A917.toInt(), "emerald" to 0xFF008A00.toInt(),
        "teal" to 0xFF00ABA9.toInt(), "cyan" to 0xFF1BA1E2.toInt(), "cobalt" to 0xFF0050EF.toInt(),
        "indigo" to 0xFF6A00FF.toInt(), "violet" to 0xFFAA00FF.toInt(), "pink" to 0xFFF472D0.toInt(),
        "magenta" to 0xFFD80073.toInt(), "crimson" to 0xFFA20025.toInt(), "red" to 0xFFE51400.toInt(),
        "orange" to 0xFFFA6800.toInt(), "amber" to 0xFFF0A30A.toInt(), "yellow" to 0xFFE3C800.toInt(),
        "brown" to 0xFF825A2C.toInt(), "olive" to 0xFF6D8764.toInt(), "steel" to 0xFF647687.toInt(),
        "mauve" to 0xFF76608A.toInt(), "taupe" to 0xFF87794E.toInt(),
        "white" to 0xFFFFFFFF.toInt(), "black" to 0xFF000000.toInt(),
    )

    /** The accents as a grid [width] pixels wide. [current] says which one to outline. */
    fun swatches(context: Context, width: Int, current: () -> Int?, onPick: (Int) -> Unit): GridLayout {
        val dp = context.resources.displayMetrics.density
        val cols = 6
        val margin = (3 * dp).toInt()
        val grid = GridLayout(context).apply { columnCount = cols }
        for ((name, color) in ACCENTS) {
            val v = object : View(context) {
                private val p = Paint().apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 5 * dp
                    this.color = if (color == Color.WHITE) 0xFF1BA1E2.toInt() else Color.WHITE
                }

                override fun onDraw(canvas: Canvas) {
                    canvas.drawColor(color)
                    if (current() == color) canvas.drawRect(0f, 0f, this.width.toFloat(), height.toFloat(), p)
                }
            }
            v.contentDescription = name
            v.setOnClickListener {
                onPick(color)
                for (i in 0 until grid.childCount) grid.getChildAt(i).invalidate()
            }
            grid.addView(
                v,
                GridLayout.LayoutParams().apply {
                    this.width = width / cols - 2 * margin
                    height = this.width
                    setMargins(margin, margin, margin, margin)
                },
            )
        }
        return grid
    }

    /** Asks for a tile's own colour; null means the common accent. */
    fun ask(context: Context, current: Int?, onPick: (Int?) -> Unit) {
        val dp = context.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val width = minOf(context.resources.displayMetrics.widthPixels - 5 * pad, (320 * dp).toInt())
        lateinit var dialog: AlertDialog
        val grid = swatches(context, width, { current }) {
            dialog.dismiss()
            onPick(it)
        }
        grid.setPadding(pad, pad / 2, pad, 0)
        dialog = AlertDialog.Builder(context).setTitle(R.string.tile_color).setView(grid)
            .setNeutralButton(R.string.tile_color_common) { _, _ -> onPick(null) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** The strongest hue of a picture, toned so that white text stays readable on it. */
    fun fromPicture(src: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(src, 48, 96, true)
        val px = IntArray(48 * 96)
        small.getPixels(px, 0, 48, 0, 0, 48, 96)
        val bins = 24
        val weight = FloatArray(bins)
        val hue = FloatArray(bins)
        val sat = FloatArray(bins)
        val hsv = FloatArray(3)
        for (p in px) {
            Color.colorToHSV(p, hsv)
            if (hsv[1] < 0.15f || hsv[2] < 0.15f) continue
            val w = hsv[1] * hsv[2]
            val b = (hsv[0] / 360f * bins).toInt().coerceAtMost(bins - 1)
            weight[b] += w
            hue[b] += hsv[0] * w
            sat[b] += hsv[1] * w
        }
        val best = weight.indices.maxByOrNull { weight[it] }!!
        if (weight[best] < px.size * 0.004f) return 0xFF647687.toInt() // Nearly grey picture: steel.
        return Color.HSVToColor(
            floatArrayOf(hue[best] / weight[best], (sat[best] / weight[best]).coerceIn(0.55f, 0.9f), 0.75f),
        )
    }
}
