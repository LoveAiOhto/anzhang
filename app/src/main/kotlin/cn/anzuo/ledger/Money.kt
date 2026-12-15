package cn.anzuo.ledger

import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

internal object Money {
    const val MAX_CENTS = 9_999_999_999L
    const val DECIMAL = "(?:[0-9]{1,3}(?:,[0-9]{3}){1,2}|[0-9]{1,8})(?:\\.[0-9]{1,2})?"
    private val valuePattern = Pattern.compile(DECIMAL)

    fun parse(value: String): Long {
        val normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
        require(valuePattern.matcher(normalized).matches()) { "金额最多八位整数、两位小数" }
        val cents = BigDecimal(normalized.replace(",", "")).movePointRight(2).longValueExact()
        require(cents <= MAX_CENTS) { "金额过大" }
        return cents
    }

    fun format(cents: Long): String = "¥" + String.format(Locale.CHINA, "%,d.%02d", cents / 100, cents % 100)

    fun input(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()
}
