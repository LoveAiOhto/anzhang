package cn.anzuo.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyTest {
    @Test
    fun parsesDecimalAndChineseFullWidth() {
        assertEquals(12_345L, Money.parse("１２３.４５"))
        assertEquals(123_456L, Money.parse("1,234.56"))
    }

    @Test
    fun rejectsAmbiguousOrTooLargeValues() {
        assertThrows(IllegalArgumentException::class.java) { Money.parse("1.234") }
        assertEquals(0L, Money.parse("0"))
        assertThrows(IllegalArgumentException::class.java) { Money.parse("-1") }
        assertThrows(IllegalArgumentException::class.java) { Money.parse("123456789.00") }
    }

    @Test
    fun formatsCents() {
        assertEquals("¥1,234.56", Money.format(123_456L))
    }
}
