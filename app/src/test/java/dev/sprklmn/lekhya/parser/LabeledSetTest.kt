package dev.sprklmn.lekhya.parser

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The labeled-set harness: parses every row of `fixtures/sms_samples.csv` (plus any files passed with
 * `-PsmsSamples=a.csv,b.csv`) and reports per-field accuracy against the plan's targets.
 *
 * Columns: sender, body, expected_type, expected_amount, expected_account, expected_merchant, expected_ref, and
 * optionally expected_payee_key. expected_type is DEBIT, CREDIT, REJECTED, or REJECTED:<reason> (e.g.
 * REJECTED:OTP). The amount is in rupees ("2499.00"); empty account, merchant, ref or payee key means "none". The
 * payee key is checked only in files that have its column. See README, "Adding labeled SMS".
 *
 * The report prints to the test output and to app/build/reports/sms-accuracy/report.txt. The test fails when
 * a target is missed, unless run with -PaccuracyReportOnly=true.
 */
class LabeledSetTest {

    private data class Row(val source: String, val line: Int, val cells: Map<String, String>) {
        operator fun get(column: String) = cells[column].orEmpty().trim()
    }

    private class Ratio(val label: String, val target: String? = null, val pass: (Double) -> Boolean = { true }) {
        var hits = 0
        var total = 0
        fun add(hit: Boolean) { total++; if (hit) hits++ }
        val value get() = if (total == 0) Double.NaN else hits.toDouble() / total
        val ok get() = total == 0 || pass(value)
        override fun toString(): String {
            val pct = if (total == 0) "   n/a" else "%6.2f%%".format(value * 100)
            return "%-42s %s  (%d/%d)%s".format(label, pct, hits, total, target?.let { "  target $it" } ?: "")
        }
    }

    @Test
    fun labeledSetMeetsAccuracyTargets() {
        val rows = loadRows()
        assertTrue("No labeled rows found", rows.isNotEmpty())
        val parser = SmsParser()

        val amount = Ratio("Amount correct on parsed transactions", ">= 99%") { it >= 0.99 }
        val direction = Ratio("Debit/credit direction correct", ">= 99%") { it >= 0.99 }
        val missed = Ratio("Real transactions missed", "<= 2%") { it <= 0.02 }
        val falsePositive = Ratio("Non-transactions counted", "<= 1%") { it <= 0.01 }
        val balanceAsAmount = Ratio("Balance or limit read as the amount", "0") { it == 0.0 }
        val account = Ratio("Account last 4 correct")
        val merchant = Ratio("Merchant correct")
        val ref = Ratio("Reference number correct")
        val payeeKey = Ratio("Payee key correct (where labeled)")
        val reason = Ratio("Rejection reason correct (where labeled)")
        val mismatches = mutableListOf<String>()

        for (row in rows) {
            val expectedType = row["expected_type"].uppercase()
            val result = parser.parse(RawSms(id = null, sender = row["sender"], body = row["body"], date = 0L))
            val where = "${row.source} row ${row.line}"
            if (expectedType.startsWith("REJECTED")) {
                falsePositive.add(result is ParseResult.Txn)
                if (result is ParseResult.Txn) mismatches += "$where expected $expectedType, parsed as ${result.type} ${result.amountPaise}"
                val wantReason = expectedType.substringAfter(':', "")
                if (wantReason.isNotEmpty() && result is ParseResult.Rejected) {
                    reason.add(result.reason.name == wantReason)
                    if (result.reason.name != wantReason) mismatches += "$where reason ${result.reason}, expected $wantReason"
                }
                continue
            }
            missed.add(result !is ParseResult.Txn)
            if (result !is ParseResult.Txn) {
                mismatches += "$where expected $expectedType, rejected: ${(result as ParseResult.Rejected).reason}"
                continue
            }
            fun check(ratio: Ratio, field: String, got: String?, want: String, same: (String, String) -> Boolean = String::equals) {
                val hit = same(got.orEmpty(), want)
                ratio.add(hit)
                if (!hit) mismatches += "$where $field: got '${got.orEmpty()}', expected '$want'"
            }
            check(direction, "type", result.type.name, expectedType)
            val wantPaise = SmsParser.parsePaise(row["expected_amount"])
            check(amount, "amount", result.amountPaise.toString(), wantPaise?.toString().orEmpty())
            balanceAsAmount.add(wantPaise != result.amountPaise && result.amountPaise in balanceAmounts(row["body"]))
            check(account, "account", result.accountLast4, row["expected_account"])
            check(merchant, "merchant", result.merchant, row["expected_merchant"]) { a, b -> a.equals(b, ignoreCase = true) }
            check(ref, "ref", result.refNo, row["expected_ref"])
            if ("expected_payee_key" in row.cells) check(payeeKey, "payee key", result.payeeKey, row["expected_payee_key"])
        }

        val targets = listOf(amount, direction, missed, falsePositive, balanceAsAmount)
        val report = buildString {
            appendLine("Labeled SMS accuracy: ${rows.size} rows from ${rows.map { it.source }.distinct().joinToString()}")
            (targets + listOf(account, merchant, ref, payeeKey, reason)).forEach { appendLine("  $it") }
            if (mismatches.isNotEmpty()) {
                appendLine("Mismatches:")
                mismatches.forEach { appendLine("  $it") }
            }
        }
        println(report)
        System.getProperty("accuracyReportDir")?.takeIf { it.isNotBlank() }?.let { dir ->
            File(dir).apply { mkdirs() }.resolve("report.txt").writeText(report)
        }
        if (System.getProperty("accuracyReportOnly") != "true") {
            val failed = targets.filterNot { it.ok }
            assertTrue("Accuracy targets missed:\n" + failed.joinToString("\n") + "\n\n" + report, failed.isEmpty())
        }
    }

    /** Amounts (in paise) that appear inside balance or limit phrases of [body]. */
    private fun balanceAmounts(body: String): Set<Long> {
        val text = SmsParser.normalize(body)
        return (Patterns.BALANCE.findAll(text) + Patterns.BARE_BALANCE.findAll(text))
            .flatMap { Regex("""[\d,]+(?:\.\d+)?""").findAll(it.value) }
            .mapNotNull { SmsParser.parsePaise(it.value) }
            .toSet()
    }

    private fun loadRows(): List<Row> {
        val sources = mutableListOf<Pair<String, String>>()
        val bundled = javaClass.getResource("/fixtures/sms_samples.csv") ?: error("fixtures/sms_samples.csv missing")
        sources += "sms_samples.csv" to bundled.readText()
        System.getProperty("smsSamples").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { path ->
            val file = File(path)
            require(file.isFile) { "smsSamples file not found: $path" }
            sources += file.name to file.readText()
        }
        return sources.flatMap { (name, text) ->
            val table = CsvReader.parse(text)
            val header = table.first().map { it.trim().lowercase() }
            require("body" in header && "expected_type" in header) { "$name: header must use the plan's column names" }
            table.drop(1).mapIndexed { i, cells -> Row(name, i + 1, header.zip(cells).toMap()) }
        }
    }
}
