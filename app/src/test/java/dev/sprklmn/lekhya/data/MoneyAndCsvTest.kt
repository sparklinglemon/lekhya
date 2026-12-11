package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.CategorySource
import dev.sprklmn.lekhya.categorize.Categorized
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class MoneyAndCsvTest {
    @Test
    fun formatsWithIndianGrouping() {
        assertEquals("₹0.00", formatRupees(0))
        assertEquals("₹450.00", formatRupees(45_000))
        assertEquals("₹2,499.00", formatRupees(249_900))
        assertEquals("₹50,000.00", formatRupees(5_000_000))
        assertEquals("₹1,23,456.78", formatRupees(12_345_678))
        assertEquals("₹1,00,00,000.05", formatRupees(1_000_000_005))
        assertEquals("2499.00", plainRupees(249_900))
    }

    @Test
    fun csvQuotesAndGuardsFormulas() {
        assertEquals("plain", CsvExport.escape("plain"))
        assertEquals("\"Rs 12,340.50\"", CsvExport.escape("Rs 12,340.50"))
        assertEquals("\"say \"\"hi\"\"\"", CsvExport.escape("say \"hi\""))
        assertEquals("'=HYPERLINK(1)", CsvExport.escape("=HYPERLINK(1)"))
        assertEquals("-12.50", CsvExport.escape("-12.50"))
    }

    @Test
    fun csvHasHeaderAndOneRowPerTransaction() {
        val csv = CsvExport.write(listOf(txn(id = 7, merchant = "Swiggy", ref = "427512345678", date = 0)), ZoneId.of("Asia/Kolkata"))
        val lines = csv.trimEnd().split("\r\n")
        assertEquals(CsvExport.HEADER.joinToString(","), lines[0])
        assertEquals(2, lines.size)
        assertTrue(lines[1].startsWith("7,1970-01-01T05:30:00+05:30,DEBIT,450.00,1234,Swiggy,427512345678,HDFCBK,COUNTED,"))
        assertTrue(lines[1].endsWith(",body,,,,,,,,,,,,"))
    }

    @Test
    fun csvSaysWhyAPaymentIsExcluded() {
        // Existing columns keep their positions.
        assertEquals(13, CsvExport.HEADER.indexOf("raw_body"))
        assertEquals(14, CsvExport.HEADER.indexOf("excluded_by"))
        val rows = listOf(
            txn(id = 1),
            txn(id = 2, status = TxnStatus.EXCLUDED),
            txn(id = 3),
        )
        val reasons = mapOf(2L to ExclusionSource.CARD_BILL, 3L to ExclusionSource.USER)
        val lines = CsvExport.write(rows, ZoneId.of("Asia/Kolkata")) { t ->
            reasons[t.id]?.let { Payment(t, listOf(t.smsHash), counted = false, exclusion = it, userMode = null) }
        }.trimEnd().split("\r\n")
        assertEquals(listOf("", "card_bill", "user"), lines.drop(1).map { it.split(",")[14] })
    }

    @Test
    fun csvHasThePayeeKeyThenTheCategoryAndWhereItCameFrom() {
        assertEquals(listOf("payee_key", "category", "category_source"), CsvExport.HEADER.subList(15, 18))
        val selfTransfer = CategoryEntity(id = 9, name = "Self transfer", color = 0, kind = "BOTH", excludes = true, sortOrder = 1, createdAt = 0)
        val rows = listOf(txn(id = 1).copy(payeeKey = "vpa:me@okaxis"), txn(id = 2))
        val lines = CsvExport.write(rows, ZoneId.of("Asia/Kolkata")) { t ->
            if (t.id != 1L) return@write null
            Payment(
                t, listOf(t.smsHash), counted = false, exclusion = ExclusionSource.CATEGORY, userMode = null,
                category = Categorized(selfTransfer, CategorySource.RULE),
            )
        }.trimEnd().split("\r\n")
        assertEquals(listOf("category,vpa:me@okaxis,Self transfer,rule", ",,,"), lines.drop(1).map { it.split(",").subList(14, 18).joinToString(",") })
    }

    @Test
    fun csvHasTheGroup() {
        assertEquals(18, CsvExport.HEADER.indexOf("group"))
        val trip = GroupEntity(id = 3, name = "Goa trip", createdAt = 0)
        val rows = listOf(txn(id = 1), txn(id = 2))
        val lines = CsvExport.write(rows, ZoneId.of("Asia/Kolkata")) { t ->
            Payment(t, listOf(t.smsHash), counted = true, exclusion = null, userMode = null, group = trip.takeIf { t.id == 1L })
        }.trimEnd().split("\r\n")
        assertEquals(listOf("Goa trip", ""), lines.drop(1).map { it.split(",")[18] })
    }

    @Test
    fun csvEndsWithWhatEachPaymentCountsAndItsMoneyBack() {
        assertEquals(listOf("counted_amount", "money_back", "money_back_for"), CsvExport.HEADER.subList(19, 22))
        val purchase = txn(id = 1, amountPaise = 350_000)
        val refund = txn(id = 2, type = "CREDIT", amountPaise = 150_000, date = 2_000_000)
        val salary = txn(id = 3, type = "CREDIT", amountPaise = 100_000)
        val bill = txn(id = 4, status = TxnStatus.EXCLUDED)
        val dup = txn(id = 5, amountPaise = 350_000, status = TxnStatus.DUPLICATE).copy(duplicateOf = 1)
        val all = listOf(purchase, refund, salary, bill, dup)
        val payments = PaymentResolver.resolve(all, emptyMap(), moneyBack = book(refund(1, refund, purchase, 120_000))).associateBy { it.txn.id }
        val lines = CsvExport.write(all, ZoneId.of("Asia/Kolkata")) { payments[it.id] }.trimEnd().split("\r\n")
        assertEquals(
            listOf("2300.00,1200.00,2", "300.00,1200.00,1", "1000.00,,", "0.00,,", ",,"),
            lines.drop(1).map { it.split(",").subList(19, 22).joinToString(",") },
        )
    }

    @Test
    fun rupeesAreReadAsTheUserTypesThem() {
        assertEquals(120_000L, parseRupees("1,200"))
        assertEquals(120_050L, parseRupees("₹1,200.5"))
        assertEquals(9_999L, parseRupees("Rs 99.99"))
        assertEquals(9_999L, parseRupees("Rs. 99.99"))
        assertEquals(120_000L, parseRupees(" 1200. "))
        for (bad in listOf("", "abc", "1.234", "-5", "1 200", ".5")) assertEquals(bad, null, parseRupees(bad))
    }
}
