package app.glasstile.launcher

import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * Vietnamese lunar calendar, after Ho Ngoc Duc's published algorithm (astronomical new moons and
 * solar terms at UTC+7, which is why it can differ from the Chinese calendar by a day or a month).
 */
data class LunarDate(val day: Int, val month: Int, val year: Int, val leap: Boolean = false) {
    /** Such as "Bính Ngọ". */
    val yearName get() = STEMS[(year + 6) % 10] + " " + BRANCHES[(year + 8) % 12]

    companion object {
        private val STEMS = listOf("Giáp", "Ất", "Bính", "Đinh", "Mậu", "Kỷ", "Canh", "Tân", "Nhâm", "Quý")
        private val BRANCHES =
            listOf("Tý", "Sửu", "Dần", "Mão", "Thìn", "Tỵ", "Ngọ", "Mùi", "Thân", "Dậu", "Tuất", "Hợi")

        private var today: Pair<LocalDate, LunarDate>? = null

        /** Today's date, worked out once a day. Main thread only. */
        fun today(): LunarDate {
            val now = LocalDate.now()
            today?.let { if (it.first == now) return it.second }
            return of(now).also { today = now to it }
        }

        fun of(date: LocalDate): LunarDate {
            val dayNumber = julian(date)
            val k = floor((dayNumber - 2415021.076998695) / MONTH).toInt()
            var monthStart = newMoon(k + 1)
            if (monthStart > dayNumber) monthStart = newMoon(k)
            var a11 = month11(date.year)
            var b11 = a11
            var year: Int
            if (a11 >= monthStart) {
                year = date.year
                a11 = month11(date.year - 1)
            } else {
                year = date.year + 1
                b11 = month11(date.year + 1)
            }
            val diff = (monthStart - a11) / 29
            var month = diff + 11
            var leap = false
            if (b11 - a11 > 365) {
                val offset = leapOffset(a11)
                if (diff >= offset) {
                    month = diff + 10
                    leap = diff == offset
                }
            }
            if (month > 12) month -= 12
            if (month >= 11 && diff < 4) year--
            return LunarDate(dayNumber - monthStart + 1, month, year, leap)
        }

        /** First day of an ordinary (not leap) month. */
        private fun monthStart(month: Int, year: Int): Int {
            val a11 = month11(if (month < 11) year - 1 else year)
            val b11 = month11(if (month < 11) year else year + 1)
            val k = floor(0.5 + (a11 - 2415021.076998695) / MONTH).toInt()
            var offset = month - 11
            if (offset < 0) offset += 12
            if (b11 - a11 > 365 && offset >= leapOffset(a11)) offset++
            return newMoon(k + offset)
        }

        /** The solar date of a yearly lunar day. Day 30 falls on the 29th in a short month. */
        fun toSolar(day: Int, month: Int, year: Int): LocalDate {
            val start = monthStart(month, year)
            val k = floor(0.5 + (start - 2415021.076998695) / MONTH).toInt()
            val length = newMoon(k + 1) - start
            return LocalDate.ofEpochDay(start + day.coerceAtMost(length) - 1 - EPOCH)
        }

        private const val MONTH = 29.530588853
        private const val ZONE = 7.0
        private const val EPOCH = 2440588L // Julian day number of 1970-01-01.
        private fun julian(d: LocalDate) = (d.toEpochDay() + EPOCH).toInt()

        private fun newMoon(k: Int): Int {
            val t = k / 1236.85
            val t2 = t * t
            val t3 = t2 * t
            val dr = PI / 180
            var jd = 2415020.75933 + 29.53058868 * k + 0.0001178 * t2 - 0.000000155 * t3
            jd += 0.00033 * sin((166.56 + 132.87 * t - 0.009173 * t2) * dr)
            val m = 359.2242 + 29.10535608 * k - 0.0000333 * t2 - 0.00000347 * t3
            val mpr = 306.0253 + 385.81691806 * k + 0.0107306 * t2 + 0.00001236 * t3
            val f = 21.2964 + 390.67050646 * k - 0.0016528 * t2 - 0.00000239 * t3
            var c = (0.1734 - 0.000393 * t) * sin(m * dr) + 0.0021 * sin(2 * dr * m)
            c = c - 0.4068 * sin(mpr * dr) + 0.0161 * sin(dr * 2 * mpr)
            c -= 0.0004 * sin(dr * 3 * mpr)
            c = c + 0.0104 * sin(dr * 2 * f) - 0.0051 * sin(dr * (m + mpr))
            c = c - 0.0074 * sin(dr * (m - mpr)) + 0.0004 * sin(dr * (2 * f + m))
            c = c - 0.0004 * sin(dr * (2 * f - m)) - 0.0006 * sin(dr * (2 * f + mpr))
            c = c + 0.0010 * sin(dr * (2 * f - mpr)) + 0.0005 * sin(dr * (2 * mpr + m))
            val delta = if (t < -11) {
                0.001 + 0.000839 * t + 0.0002261 * t2 - 0.00000845 * t3 - 0.000000081 * t * t3
            } else {
                -0.000278 + 0.000265 * t + 0.000262 * t2
            }
            return floor(jd + c - delta + 0.5 + ZONE / 24).toInt()
        }

        /** Which twelfth of the ecliptic the sun is in when that day begins. */
        private fun sunSector(dayNumber: Int): Int {
            val t = (dayNumber - 0.5 - ZONE / 24 - 2451545.0) / 36525
            val t2 = t * t
            val dr = PI / 180
            val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
            val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
            var dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m)
            dl += (0.019993 - 0.000101 * t) * sin(dr * 2 * m) + 0.000290 * sin(dr * 3 * m)
            var l = (l0 + dl) * dr
            l -= PI * 2 * floor(l / (PI * 2))
            return floor(l / PI * 6).toInt()
        }

        /** Start of the lunar month that holds the winter solstice. */
        private fun month11(year: Int): Int {
            val off = julian(LocalDate.of(year, 12, 31)) - 2415021
            val k = floor(off / MONTH).toInt()
            val nm = newMoon(k)
            return if (sunSector(nm) >= 9) newMoon(k - 1) else nm
        }

        private fun leapOffset(a11: Int): Int {
            val k = floor((a11 - 2415021.076998695) / MONTH + 0.5).toInt()
            var i = 1
            var arc = sunSector(newMoon(k + i))
            var last: Int
            do {
                last = arc
                i++
                arc = sunSector(newMoon(k + i))
            } while (arc != last && i < 14)
            return i - 1
        }
    }
}

/** The date behind a countdown tile, stored in [Tile.data]. */
sealed interface Countdown {
    fun next(today: LocalDate): LocalDate
    fun encode(): String

    data class Once(val date: LocalDate) : Countdown {
        override fun next(today: LocalDate) = date
        override fun encode() = "once:$date"
    }

    data class Yearly(val day: Int, val month: Int) : Countdown {
        /** 29 February falls on the 28th in ordinary years. */
        private fun inYear(y: Int): LocalDate =
            LocalDate.of(y, month, 1).let { it.withDayOfMonth(day.coerceAtMost(it.lengthOfMonth())) }

        override fun next(today: LocalDate) = inYear(today.year).let { if (it < today) inYear(today.year + 1) else it }
        override fun encode() = "yearly:$day-$month"
    }

    data class Lunar(val day: Int, val month: Int) : Countdown {
        // The end of a lunar year falls in the next solar year, so start one year back.
        override fun next(today: LocalDate) =
            (today.year - 1..today.year + 1).map { LunarDate.toSolar(day, month, it) }.first { it >= today }

        override fun encode() = "lunar:$day-$month"
    }

    companion object {
        fun decode(s: String?): Countdown? = runCatching {
            val (kind, value) = s!!.split(':')
            if (kind == "once") return@runCatching Once(LocalDate.parse(value))
            val (d, m) = value.split('-').map { it.toInt() }
            require(m in 1..12 && d in 1..(if (kind == "lunar") 30 else java.time.Month.of(m).maxLength()))
            if (kind == "lunar") Lunar(d, m) else Yearly(d, m)
        }.getOrNull()
    }
}
