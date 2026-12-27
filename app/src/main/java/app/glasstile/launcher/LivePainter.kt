package app.glasstile.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Draws the calendar, weather, music and photo tiles over their glass. */
class LivePainter(
    private val context: Context,
    private val live: LiveTiles,
    private val prefs: Prefs,
    private val switches: Switches,
) {
    private val dp = context.resources.displayMetrics.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(3 * dp, 0f, 0f, 0x66000000)
    }
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pad = 10 * dp

    /** Returns true while it needs another frame. */
    fun draw(canvas: Canvas, tile: Tile, w: Float, h: Float, corner: Float, accent: Int): Boolean {
        tile.switch?.let {
            switch(canvas, it, tile.size, w, h, corner, accent)
            return false
        }
        if (tile.isCountdown) countdown(canvas, tile, w, h) else when (tile.key) {
            Tile.CALENDAR -> calendar(canvas, tile.size, w, h)
            Tile.WEATHER -> weather(canvas, tile.size, w, h)
            Tile.MUSIC -> music(canvas, tile.size, w, h, corner)
            Tile.PHOTOS -> return photos(canvas, tile, w, h, corner)
        }
        return false
    }

    private fun line(c: Canvas, s: String, x: Float, y: Float, size: Float, room: Float, thin: Boolean = false, alpha: Int = 255) {
        text.textSize = size
        text.typeface = if (thin) light else Typeface.DEFAULT
        text.alpha = alpha
        val t = TextUtils.ellipsize(s, text, max(1f, room), TextUtils.TruncateAt.END)
        c.drawText(t, 0, t.length, x, y, text)
        text.alpha = 255
    }

    private fun lines(c: Canvas, s: String, x: Float, y: Float, size: Float, room: Float, max: Int) {
        text.textSize = size
        text.typeface = Typeface.DEFAULT
        val l = StaticLayout.Builder.obtain(s, 0, s.length, text, room.toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(max.coerceAtLeast(1))
            .setEllipsize(TextUtils.TruncateAt.END).build()
        c.save()
        c.translate(x, y)
        l.draw(c)
        c.restore()
    }

    // ---- Calendar -----------------------------------------------------------------------------

    private fun calendar(c: Canvas, size: TileSize, w: Float, h: Float) {
        val now = Date()
        val locale = Locale.getDefault()
        val day = SimpleDateFormat("d", locale).format(now)
        val weekday = SimpleDateFormat("EEE", locale).format(now)
        if (size == TileSize.SMALL) {
            text.textAlign = Paint.Align.CENTER
            line(c, day, w / 2, h * 0.62f, h * 0.5f, w, thin = true)
            line(c, weekday, w / 2, h * 0.86f, 11 * dp, w)
            text.textAlign = Paint.Align.LEFT
            return
        }
        val big = 44 * dp
        line(c, day, pad, big, big, w, thin = true)
        text.textSize = big
        text.typeface = light
        val after = pad + text.measureText(day) + 6 * dp
        line(c, weekday, after, big, 15 * dp, w - after - pad)

        if (prefs.lunar) {
            val l = LunarDate.today()
            line(c, context.getString(R.string.lunar_short, l.day, l.month), after, big - 18 * dp, 11 * dp, w - after - pad, alpha = 210)
        }

        val events = live.events
        val message = when {
            !live.canReadCalendar -> context.getString(R.string.calendar_permission)
            events.isEmpty() -> context.getString(R.string.calendar_empty)
            else -> null
        }
        if (message != null) return lines(c, message, pad, big + 12 * dp, 13 * dp, w - 2 * pad, 3)
        if (size == TileSize.MEDIUM) {
            lines(c, title(events[0]), pad, big + 8 * dp, 13 * dp, w - 2 * pad, 2)
            return line(c, whenText(events[0]), pad, h - pad, 12 * dp, w - 2 * pad, alpha = 210)
        }
        // Wide: events beside the date. Large: below it.
        val wide = size == TileSize.WIDE
        val x = if (wide) w * 0.36f else pad
        var y = if (wide) 8 * dp else big + 14 * dp
        val step = 37 * dp
        for (e in events) {
            if (y + step > h - 2 * dp) break
            line(c, title(e), x, y + 14 * dp, 14 * dp, w - x - pad)
            line(c, whenText(e), x, y + 29 * dp, 12 * dp, w - x - pad, alpha = 200)
            y += step
        }
    }

    private fun title(e: CalendarEvent) = e.title.ifBlank { context.getString(R.string.calendar_untitled) }

    private fun whenText(e: CalendarEvent): String {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val date = Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate()
        val day = when {
            date <= today -> context.getString(R.string.today)
            date == today.plusDays(1) -> context.getString(R.string.tomorrow)
            else -> SimpleDateFormat("EEE d/M", Locale.getDefault()).format(Date(e.begin))
        }
        return if (e.allDay) day else day + " " + DateFormat.getTimeFormat(context).format(Date(e.begin))
    }

    // ---- Switches -----------------------------------------------------------------------------

    private fun switch(c: Canvas, s: Switch, size: TileSize, w: Float, h: Float, corner: Float, accent: Int) {
        val on = switches.isOn(s)
        if (on) {
            // Lit: nearly solid colour instead of clear glass.
            fill.color = (accent and 0xFFFFFF) or (0xB3 shl 24)
            box.set(0f, 0f, w, h)
            c.drawRoundRect(box, corner, corner, fill)
        }
        if (!withoutIcon) switchIcon(c, s, size, w, h)
        if (size == TileSize.SMALL) return
        val state = switches.stateText(s)
        line(c, state, w - pad - width(state, 13 * dp), h - pad, 13 * dp, w, alpha = 215)
        line(c, context.getString(s.label), pad, h - pad, 13 * dp, w - 3 * pad - width(state, 13 * dp))
    }

    /** Set for a tile whose icon the flood has taken. */
    var withoutIcon = false

    fun switchIcon(c: Canvas, s: Switch, size: TileSize, w: Float, h: Float) {
        val small = size == TileSize.SMALL
        val r = h * if (small) 0.23f else 0.18f
        val cy = if (small) h / 2 else h * 0.44f
        val icon = icons.getOrPut(s) { context.getDrawable(s.icon)!!.mutate() }
        icon.setBounds((w / 2 - r).toInt(), (cy - r).toInt(), (w / 2 + r).toInt(), (cy + r).toInt())
        icon.alpha = if (switches.isOn(s)) 255 else 140
        icon.draw(c)
    }

    private val icons = HashMap<Switch, Drawable>()

    private fun width(s: String, size: Float): Float {
        text.textSize = size
        text.typeface = Typeface.DEFAULT
        return text.measureText(s)
    }

    // ---- Countdown ----------------------------------------------------------------------------

    /** For screen readers; null for other tiles. */
    fun stateText(tile: Tile): String? {
        tile.switch?.let { return switches.stateText(it) }
        val days = daysLeft(tile) ?: return null
        return if (days == 0L) context.getString(R.string.countdown_today) else "$days " + context.getString(unit(days))
    }

    private fun daysLeft(tile: Tile): Long? {
        val today = LocalDate.now()
        return Countdown.decode(tile.data)?.let { ChronoUnit.DAYS.between(today, it.next(today)) }
    }

    private fun unit(days: Long) = if (days < 0) R.string.countdown_past else R.string.countdown_days

    private fun countdown(c: Canvas, tile: Tile, w: Float, h: Float) {
        val days = daysLeft(tile) ?: return line(c, tile.label, pad, h - pad, 13 * dp, w - 2 * pad)
        val number = abs(days).toString()
        if (tile.size == TileSize.SMALL) {
            text.textAlign = Paint.Align.CENTER
            line(c, number, w / 2, h * 0.58f, h * if (number.length > 3) 0.3f else 0.44f, w, thin = true)
            line(c, tile.label, w / 2, h * 0.86f, 10 * dp, w - 6 * dp)
            text.textAlign = Paint.Align.LEFT
            return
        }
        val big = 54 * dp
        if (days == 0L) {
            line(c, context.getString(R.string.countdown_today), pad, big * 0.8f, 28 * dp, w - 2 * pad, thin = true)
        } else {
            line(c, number, pad, big, big, w - 2 * pad, thin = true)
            val x = pad + text.measureText(number) + 6 * dp
            line(c, context.getString(unit(days)), x, big, 14 * dp, w - x - 4 * dp)
        }
        val date = Countdown.decode(tile.data)!!
        val day = date.next(LocalDate.now()).format(DateTimeFormatter.ofPattern("EEE, d/M/yyyy", Locale.getDefault()))
        lines(c, tile.label, pad, big + 8 * dp, 15 * dp, w - 2 * pad, 2)
        val shown = if (date is Countdown.Lunar) day + "  ·  " + context.getString(R.string.lunar_short, date.day, date.month) else day
        line(c, shown, pad, h - pad, 11 * dp, w - 2 * pad, alpha = 210)
    }

    // ---- Weather ------------------------------------------------------------------------------

    private fun weather(c: Canvas, size: TileSize, w: Float, h: Float) {
        val city = prefs.city
        val data = live.weather
        if (city == null || data == null) {
            val s = context.getString(if (city == null) R.string.weather_pick else R.string.weather_loading)
            return if (size == TileSize.SMALL) {
                text.textAlign = Paint.Align.CENTER
                line(c, "⛅", w / 2, h * 0.66f, h * 0.42f, w)
                text.textAlign = Paint.Align.LEFT
            } else {
                line(c, "⛅", pad, 40 * dp, 32 * dp, w)
                lines(c, s, pad, 54 * dp, 13 * dp, w - 2 * pad, 3)
            }
        }
        val temp = "${data.temp}°"
        if (size == TileSize.SMALL) {
            text.textAlign = Paint.Align.CENTER
            line(c, data.icon, w / 2, h * 0.46f, h * 0.36f, w)
            line(c, temp, w / 2, h * 0.86f, h * 0.32f, w, thin = true)
            text.textAlign = Paint.Align.LEFT
            return
        }
        val wide = size != TileSize.MEDIUM
        val big = if (wide) 60 * dp else 46 * dp
        line(c, temp, pad, big, big, w, thin = true)
        text.textAlign = Paint.Align.RIGHT
        line(c, data.icon, w - pad, big * 0.92f, big * 0.7f, w)
        text.textAlign = Paint.Align.LEFT
        line(c, context.getString(data.text), pad, big + 22 * dp, 14 * dp, w - 2 * pad)
        // Old data must not pass for current.
        val stale = System.currentTimeMillis() - data.at > 3 * 3600_000L
        val range = "↑${data.max}°  ↓${data.min}°"
        val extra = if (stale) {
            context.getString(R.string.weather_stale, SimpleDateFormat("HH:mm d/M", Locale.getDefault()).format(Date(data.at)))
        } else {
            range
        }
        line(c, extra, pad, big + 40 * dp, 12 * dp, w - 2 * pad, alpha = 210)
        if (h - pad > big + 52 * dp) line(c, city.name, pad, h - pad, 13 * dp, w - 2 * pad)
    }

    // ---- Music --------------------------------------------------------------------------------

    private fun music(c: Canvas, size: TileSize, w: Float, h: Float, corner: Float) {
        val m = live.music
        m?.art?.let {
            cover(c, it, w, h, corner, 255)
            c.save()
            clip(c, w, h, corner)
            c.drawColor(0x73000000)
            c.restore()
        }
        if (size == TileSize.SMALL) return playButton(c, w / 2, h / 2, h * 0.2f, m?.playing == true)
        if (m == null) {
            line(c, "♪", pad, 44 * dp, 40 * dp, w)
            val s = if (NotificationTiles.isEnabled(context)) R.string.music_idle else R.string.music_permission
            return lines(c, context.getString(s), pad, 56 * dp, 13 * dp, w - 2 * pad, 3)
        }
        lines(c, m.title, pad, 8 * dp, 15 * dp, w - 2 * pad, 2)
        line(c, m.artist, pad, h * CONTROLS_TOP - 3 * dp, 12 * dp, w - 2 * pad, alpha = 215)
        val y = h * (1 + CONTROLS_TOP) / 2
        val r = 11 * dp
        skip(c, w / 6, y, r * 0.8f, -1f)
        playButton(c, w / 2, y, r * 1.25f, m.playing)
        skip(c, w * 5 / 6, y, r * 0.8f, 1f)
    }

    private fun playButton(c: Canvas, x: Float, y: Float, r: Float, playing: Boolean) {
        fill.color = Color.WHITE
        if (playing) {
            c.drawRect(x - r * 0.7f, y - r, x - r * 0.2f, y + r, fill)
            c.drawRect(x + r * 0.2f, y - r, x + r * 0.7f, y + r, fill)
        } else {
            triangle(c, x - r * 0.6f, x + r, y, r)
        }
    }

    private fun skip(c: Canvas, x: Float, y: Float, r: Float, dir: Float) {
        fill.color = Color.WHITE
        triangle(c, x - dir * r, x + dir * r * 0.7f, y, r)
        val bar = x + dir * r * 0.9f
        c.drawRect(bar - r * 0.15f, y - r, bar + r * 0.15f, y + r, fill)
    }

    private fun triangle(c: Canvas, base: Float, tip: Float, y: Float, r: Float) {
        path.rewind()
        path.moveTo(base, y - r)
        path.lineTo(tip, y)
        path.lineTo(base, y + r)
        path.close()
        c.drawPath(path, fill)
    }

    // ---- Photos -------------------------------------------------------------------------------

    private fun photos(c: Canvas, tile: Tile, w: Float, h: Float, corner: Float): Boolean {
        val now = live.photo
        if (now == null) {
            if (tile.size == TileSize.SMALL) {
                text.textAlign = Paint.Align.CENTER
                line(c, "🖼️", w / 2, h * 0.64f, h * 0.4f, w)
                text.textAlign = Paint.Align.LEFT
            } else {
                line(c, "🖼️", pad, 42 * dp, 32 * dp, w)
                lines(c, context.getString(R.string.photos_pick), pad, 56 * dp, 13 * dp, w - 2 * pad, 3)
            }
            return false
        }
        val t = ((SystemClock.uptimeMillis() - live.photoSince) / 700f).coerceIn(0f, 1f)
        if (t < 1f) live.lastPhoto?.let { cover(c, it, w, h, corner, 255) }
        cover(c, now, w, h, corner, (t * 255).toInt())
        return t < 1f
    }

    private val path = Path()
    private val box = RectF()
    private val src = Rect()

    private fun clip(c: Canvas, w: Float, h: Float, corner: Float) {
        path.rewind()
        path.addRoundRect(0f, 0f, w, h, corner, corner, Path.Direction.CW)
        c.clipPath(path)
    }

    /** Fills the tile with the middle of the picture. */
    private fun cover(c: Canvas, b: Bitmap, w: Float, h: Float, corner: Float, alpha: Int) {
        val k = max(w / b.width, h / b.height)
        val sw = (w / k).toInt()
        val sh = (h / k).toInt()
        src.set((b.width - sw) / 2, (b.height - sh) / 2, (b.width + sw) / 2, (b.height + sh) / 2)
        box.set(0f, 0f, w, h)
        picture.alpha = alpha
        c.save()
        clip(c, w, h, corner)
        c.drawBitmap(b, src, box, picture)
        c.restore()
    }

    companion object {
        /** The music buttons take the part of the tile below this. */
        const val CONTROLS_TOP = 0.66f
    }
}
