package dev.sprklmn.lekhya.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CashFlowTest {
    private fun rupees(vararg amounts: Long) = amounts.map { it * 100 }

    @Test
    fun ordinaryWeeksScaleToTheBiggestWeek() {
        assertEquals(8_000L * 100, chartScale(rupees(4_000, 8_000, 5_000, 0, 6_000)))
    }

    @Test
    fun rentAndSalaryWeeksBreakAboveTheBiggestOrdinaryWeek() {
        val scale = chartScale(rupees(8_000, 30_000, 5_000, 6_000, 2_000, 80_000, 1_000))
        assertEquals(10_000L * 100, scale)
    }

    @Test
    fun anEmptyMonthHasAScaleAboveZero() {
        assertEquals(1L, chartScale(listOf(0L, 0L)))
    }

    @Test
    fun shortRupeesStayWithinAFewCharacters() {
        assertEquals("₹840", formatShortRupees(840_00))
        assertEquals("₹8.4k", formatShortRupees(8_400_00))
        assertEquals("₹42k", formatShortRupees(42_000_00))
        assertEquals("₹1.2L", formatShortRupees(1_20_000_00))
        assertEquals("₹35L", formatShortRupees(35_00_000_00))
        assertEquals("₹3.5Cr", formatShortRupees(3_50_00_000_00))
        assertEquals("₹1L", formatShortRupees(99_950_00))
        assertEquals("₹1k", formatShortRupees(999_60))
        assertEquals("₹999", formatShortRupees(999_00))
        assertEquals("₹1Cr", formatShortRupees(99_99_999_00))
    }
}
