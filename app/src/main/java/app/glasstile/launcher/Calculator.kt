package app.glasstile.launcher

import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Works out sums typed into the search box. */
object Calculator {
    /** The answer, ready to show; null if [text] is not a complete sum. */
    fun answer(text: String, locale: Locale = Locale.getDefault()): String? {
        if (text.none { it in "+-*/x×÷:^%−" } || text.none { it.isDigit() }) return null
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val v = runCatching { Parser(normalize(text, symbols)).parse() }.getOrNull() ?: return null
        return DecimalFormat("#,##0.##########", symbols).format(v.round(MathContext(14)))
    }

    /** "1.500" is 1500 where dots group digits, and 1.5 where they mark decimals. */
    private fun normalize(text: String, symbols: DecimalFormatSymbols): String {
        val group = if (symbols.decimalSeparator == ',') '.' else ','
        val grouped = Regex("(?<![\\d.,])\\d{1,3}(\\Q$group\\E\\d{3})+(?!\\d)")
        return grouped.replace(text) { it.value.replace(group.toString(), "") }
            .replace(',', '.').replace('×', '*').replace('x', '*').replace('X', '*')
            .replace('÷', '/').replace(':', '/').replace('−', '-').filterNot { it.isWhitespace() }
    }

    private class Parser(private val s: String) {
        private var i = 0
        private val mc = MathContext.DECIMAL64
        private fun eat(c: Char) = (i < s.length && s[i] == c).also { if (it) i++ }

        fun parse(): BigDecimal = sum().also { require(i == s.length) }

        private fun sum(): BigDecimal {
            var v = product()
            while (true) {
                v = when {
                    eat('+') -> v.add(percentOf(v, product()), mc)
                    eat('-') -> v.subtract(percentOf(v, product()), mc)
                    else -> return v
                }
            }
        }

        /** "200 + 10%" adds a tenth of 200, as on a pocket calculator. */
        private fun percentOf(base: BigDecimal, v: BigDecimal) = if (lastWasPercent) base.multiply(v, mc) else v
        private var lastWasPercent = false

        private fun product(): BigDecimal {
            var v = power()
            var alone = true
            while (true) {
                v = when {
                    eat('*') -> v.multiply(power(), mc)
                    eat('/') -> v.divide(power(), mc)
                    else -> {
                        if (!alone) lastWasPercent = false
                        return v
                    }
                }
                alone = false
            }
        }

        private fun power(): BigDecimal {
            if (eat('-')) return power().negate()
            if (eat('+')) return power()
            var v = atom()
            lastWasPercent = false
            while (eat('%')) {
                v = v.divide(BigDecimal(100), mc)
                lastWasPercent = true
            }
            if (eat('^')) {
                val e = power().intValueExact()
                require(e in -999..999)
                v = v.pow(e, mc)
                lastWasPercent = false
            }
            return v
        }

        private fun atom(): BigDecimal {
            if (eat('(')) return sum().also { require(eat(')')) }
            val from = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return BigDecimal(s.substring(from, i))
        }
    }
}
