package app.glasstile.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class LunarTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun tetFallsOnTheKnownDates() {
        // 1985, 2007 and 2030 are years where Vietnam and China differ.
        for (s in listOf(
            "1985-01-21", "2000-02-05", "2007-02-17", "2020-01-25", "2023-01-22", "2024-02-10",
            "2025-01-29", "2026-02-17", "2027-02-06", "2028-01-26", "2030-02-02",
        )) {
            assertEquals(s, LunarDate(1, 1, d(s).year), LunarDate.of(d(s)))
            assertEquals(d(s), LunarDate.toSolar(1, 1, d(s).year))
        }
        assertEquals("Bính Ngọ", LunarDate(1, 1, 2026).yearName)
        assertEquals("Giáp Thìn", LunarDate(1, 1, 2024).yearName)
    }

    @Test
    fun leapMonths() {
        assertEquals(LunarDate(1, 2, 2023, leap = true), LunarDate.of(d("2023-03-22")))
        assertEquals(LunarDate(1, 6, 2025, leap = true), LunarDate.of(d("2025-07-25")))
        assertEquals(LunarDate(15, 8, 2025), LunarDate.of(d("2025-10-06")))
    }

    @Test
    fun everyDayFollowsTheOneBefore() {
        var day = d("1990-01-01")
        var last = LunarDate.of(day.minusDays(1))
        while (day.year < 2051) {
            val l = LunarDate.of(day)
            if (l.day == 1) {
                assertEquals("$day", true, last.day in 29..30)
            } else {
                assertEquals("$day", last.copy(day = last.day + 1), l)
            }
            if (!l.leap) assertEquals("$day", day, LunarDate.toSolar(l.day, l.month, l.year))
            last = l
            day = day.plusDays(1)
        }
    }

    @Test
    fun countdowns() {
        assertEquals(d("2027-02-06"), Countdown.Lunar(1, 1).next(d("2026-12-25")))
        assertEquals(d("2026-02-17"), Countdown.Lunar(1, 1).next(d("2026-02-17")))
        // 23 of the twelfth month of lunar 2026 lies in solar 2027.
        assertEquals(d("2027-01-30"), Countdown.Lunar(23, 12).next(d("2027-01-02")))
        assertEquals(d("2027-02-28"), Countdown.Yearly(29, 2).next(d("2026-12-25")))
        assertEquals(d("2028-02-29"), Countdown.Yearly(29, 2).next(d("2027-03-01")))
        for (c in listOf(Countdown.Once(d("2027-06-01")), Countdown.Yearly(2, 9), Countdown.Lunar(10, 3))) {
            assertEquals(c, Countdown.decode(c.encode()))
        }
        assertNull(Countdown.decode("yearly:31-13"))
        assertNull(Countdown.decode(null))
    }

    @Test
    fun calculator() {
        val vi = Locale.forLanguageTag("vi-VN")
        fun calc(s: String, l: Locale = vi) = Calculator.answer(s, l)
        assertEquals("7", calc("1 + 2 * 3"))
        assertEquals("9", calc("(1+2)x3"))
        assertEquals("3.000", calc("1.500 * 2"))
        assertEquals("3", calc("1,5*2"))
        assertEquals("3", calc("1.5 * 2", Locale.US))
        assertEquals("3,000", calc("1,500*2", Locale.US))
        assertEquals("0,3", calc("0,1+0,2"))
        assertEquals("220", calc("200+10%"))
        assertEquals("20", calc("200*10%"))
        assertEquals("-4", calc("-2^2"))
        assertEquals("0,3333333333", calc("1/3"))
        for (s in listOf("1/0", "2+", "c++", "x", "12", "a-1", "2^9999")) assertNull(s, calc(s))
    }
}
