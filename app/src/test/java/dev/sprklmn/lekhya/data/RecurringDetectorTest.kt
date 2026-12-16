package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.TxnHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Which debits recur, at what cadence, and when they are next due. */
class RecurringDetectorTest {
    private val zone = ZoneOffset.UTC
    private var nextId = 1L

    private fun on(date: String) = LocalDate.parse(date).atTime(10, 0).toInstant(zone).toEpochMilli()

    private fun debit(payeeKey: String, date: String, amount: Long = 64_900, hint: TxnHint? = null, type: String = "DEBIT") =
        txn(id = nextId++, type = type, amountPaise = amount, date = on(date)).copy(payeeKey = payeeKey, hint = hint?.name)

    private fun detect(
        rows: List<TransactionEntity>,
        today: String,
        choices: Map<String, RecurringMode> = emptyMap(),
        excluded: List<TransactionEntity> = emptyList(),
    ): RecurringOverview {
        val payments = PaymentResolver.resolve(rows, excluded.associate { it.smsHash to ExclusionEntity(it.smsHash, ExclusionMode.EXCLUDE.name, 1) })
        val stored = choices.mapValues { (key, mode) -> RecurringChoiceEntity(key, mode.name, 1) }
        return RecurringDetector.detect(payments, stored, LocalDate.parse(today), zone)
    }

    private val netflix = "vpa:netflix@icici"

    @Test
    fun threeMonthlyPaymentsOfAboutTheSameAmountRecur() {
        val rows = listOf(debit(netflix, "2026-08-05"), debit(netflix, "2026-09-05"), debit(netflix, "2026-10-06", amount = 69_900))
        val overview = detect(rows, today = "2026-10-20")
        val series = overview.active.single()
        assertEquals(Cadence.MONTHLY, series.cadence)
        assertEquals(RecurringSource.PATTERN, series.source)
        assertEquals(LocalDate.parse("2026-11-06"), series.nextDate)
        assertEquals(69_900L, series.amountPaise)
        assertEquals(69_900L, overview.monthlyPaise)
        assertEquals(series, overview.seriesOf(PaymentResolver.resolve(listOf(rows[1]), emptyMap()).single()))
    }

    @Test
    fun twoMonthlyPaymentsAreNotEnoughWithoutAMandate() {
        assertTrue(detect(listOf(debit(netflix, "2026-09-05"), debit(netflix, "2026-10-05")), today = "2026-10-20").active.isEmpty())
        val autoPay = detect(
            listOf(debit(netflix, "2026-09-05", hint = TxnHint.MANDATE), debit(netflix, "2026-10-05")),
            today = "2026-10-20",
        ).active.single()
        assertEquals(Cadence.MONTHLY, autoPay.cadence)
        assertEquals(RecurringSource.MANDATE, autoPay.source)
    }

    @Test
    fun aSingleAutoPayRecursWithNoCadenceYet() {
        val series = detect(listOf(debit(netflix, "2026-10-05", hint = TxnHint.MANDATE)), today = "2026-10-20").active.single()
        assertNull(series.cadence)
        assertNull(series.nextDate)
        assertTrue(detect(listOf(debit(netflix, "2026-06-05", hint = TxnHint.MANDATE)), today = "2026-10-20").active.isEmpty())
    }

    @Test
    fun weeklyNeedsFourPaymentsAndIrregularGapsDoNotRecur() {
        val milk = "vpa:milkman@okaxis"
        val three = listOf("2026-10-01", "2026-10-08", "2026-10-15").map { debit(milk, it, amount = 50_000) }
        assertTrue(detect(three, today = "2026-10-16").active.isEmpty())
        val four = three + debit(milk, "2026-10-22", amount = 50_000)
        assertEquals(Cadence.WEEKLY, detect(four, today = "2026-10-23").active.single().cadence)
        val irregular = listOf("2026-07-01", "2026-07-19", "2026-08-30", "2026-09-04").map { debit(milk, it, amount = 50_000) }
        assertTrue(detect(irregular, today = "2026-09-05").active.isEmpty())
    }

    @Test
    fun rentIsToldApartFromSmallTransfersToTheSamePerson() {
        val landlord = "vpa:ramesh@okaxis"
        val rows = listOf(
            debit(landlord, "2026-08-01", amount = 2_500_000),
            debit(landlord, "2026-08-14", amount = 30_000),
            debit(landlord, "2026-09-01", amount = 2_500_000),
            debit(landlord, "2026-09-20", amount = 45_000),
            debit(landlord, "2026-10-02", amount = 2_500_000),
        )
        val series = detect(rows, today = "2026-10-10").active.single()
        assertEquals(3, series.payments.size)
        assertTrue(series.payments.all { it.txn.amountPaise == 2_500_000L })
    }

    @Test
    fun aSeriesWellOverdueHasEnded() {
        val rows = listOf(debit(netflix, "2026-05-05"), debit(netflix, "2026-06-05"), debit(netflix, "2026-07-05"))
        val overview = detect(rows, today = "2026-10-20")
        assertTrue(overview.active.isEmpty())
        assertFalse(overview.ended.single().active)
        assertEquals(0L, overview.monthlyPaise)
    }

    @Test
    fun theUsersCallBeatsWhatLekhyaSpots() {
        val rows = listOf(debit(netflix, "2026-08-05"), debit(netflix, "2026-09-05"), debit(netflix, "2026-10-05"))
        val dismissed = detect(rows, today = "2026-10-20", choices = mapOf(netflix to RecurringMode.NOT_RECURRING))
        assertTrue(dismissed.active.isEmpty())
        assertEquals(listOf(netflix), dismissed.notRecurring.map { it.payeeKey })

        val gym = "vpa:gym@okaxis"
        val marked = detect(
            listOf(debit(gym, "2026-09-01", amount = 150_000), debit(gym, "2026-10-03", amount = 120_000)),
            today = "2026-10-20",
            choices = mapOf(gym to RecurringMode.RECURRING),
        ).active.single()
        assertEquals(RecurringSource.USER, marked.source)
        assertEquals(Cadence.MONTHLY, marked.cadence)
        assertEquals(2, marked.payments.size)
    }

    @Test
    fun onlyCountedDebitsToAPayeeThatIsNotAGatewayRecur() {
        val dates = listOf("2026-08-05", "2026-09-05", "2026-10-05")
        val credits = dates.map { debit("vpa:employer@hdfc", it, type = "CREDIT") }
        val gateway = dates.map { debit("vpa:razorpay@icici", it) }
        val leftOut = dates.map { debit(netflix, it) }
        assertTrue(detect(credits + gateway + leftOut, today = "2026-10-20", excluded = leftOut).active.isEmpty())
        // A mandate through a gateway is a subscription all the same.
        val autoPay = dates.map { debit("vpa:razorpay@icici", it, hint = TxnHint.MANDATE) }
        assertEquals(1, detect(autoPay, today = "2026-10-20").active.size)
    }

    @Test
    fun onePayeeCanBillTwoSubscriptions() {
        val googlePlay = "name:GOOGLE PLAY"
        val youtube = listOf("2026-08-20", "2026-09-20", "2026-10-20").map { debit(googlePlay, it, amount = 17_900, hint = TxnHint.MANDATE) }
        val storage = listOf("2026-08-03", "2026-09-03", "2026-10-03").map { debit(googlePlay, it, amount = 13_000, hint = TxnHint.MANDATE) }
        val overview = detect(youtube + storage, today = "2026-10-25")
        assertEquals(listOf(13_000L, 17_900L), overview.active.map { it.amountPaise })
        assertTrue(overview.active.all { it.payeeKey == googlePlay && it.source == RecurringSource.MANDATE })
        assertEquals(2, overview.active.map { it.id }.distinct().size)
        assertEquals(30_900L, overview.monthlyPaise)
    }

    @Test
    fun onePayeeCanBillTwoSubscriptionsAtSimilarPrices() {
        val payee = "name:GOOGLE PLAY"
        val rows = (8..10).flatMap { month ->
            val prefix = "2026-" + month.toString().padStart(2, '0')
            listOf(
                debit(payee, "$prefix-03", amount = 14_900, hint = TxnHint.MANDATE),
                debit(payee, "$prefix-20", amount = 17_900, hint = TxnHint.MANDATE),
            )
        }

        val overview = detect(rows, today = "2026-10-25")

        assertEquals(listOf(14_900L, 17_900L), overview.active.map { it.amountPaise })
        assertTrue(overview.active.all { it.cadence == Cadence.MONTHLY && it.payments.size == 3 })
        assertEquals(32_800L, overview.monthlyPaise)
    }

    @Test
    fun aOneOffPurchaseFromAnAutoPayPayeeIsNotASeries() {
        val googlePlay = "name:GOOGLE PLAY"
        val rows = listOf("2026-08-20", "2026-09-20", "2026-10-20").map { debit(googlePlay, it, amount = 17_900, hint = TxnHint.MANDATE) } +
            debit(googlePlay, "2026-09-11", amount = 9_900)
        assertEquals(listOf(17_900L), detect(rows, today = "2026-10-25").active.map { it.amountPaise })
    }

    @Test
    fun aWeeklyAmountIsSpreadOverTheMonth() {
        assertEquals(43_333L, Cadence.WEEKLY.perMonth(10_000))
        assertEquals(10_000L, Cadence.YEARLY.perMonth(120_000))
        assertEquals(LocalDate.parse("2026-02-28"), Cadence.MONTHLY.next(LocalDate.parse("2026-01-31")))
    }
}
