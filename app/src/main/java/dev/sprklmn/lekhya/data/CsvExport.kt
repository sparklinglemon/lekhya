package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.categorize.CategorySource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Parsed transactions as CSV, for comparing against other tracker apps. New columns go at the end, so the
 * positions of existing ones never move.
 */
object CsvExport {
    val HEADER = listOf(
        "id", "date", "type", "amount", "account_last4", "merchant", "ref_no", "bank", "status",
        "duplicate_of", "duplicate_rule", "sms_id", "sender", "raw_body", "excluded_by",
        "payee_key", "category", "category_source", "group", "counted_amount", "money_back", "money_back_for", "split",
        "description", "refund_group", "parent_category",
    )

    /**
     * [payment] is the payment a kept transaction stands for, and says why it is left out of the totals
     * (`card_bill`, `user` or `category`, empty when it counts), its category's name and where that came from
     * (`user`, `rule`, `hint` or `dictionary`), the name of its group, what it adds to Spent or Received
     * (`counted_amount`: 0.00 when left out; a split payment's is the user's share), its money back (`money_back`: the
     * part of a credit linked as a refund or a repayment, or what was refunded on a purchase or returned from it to a
     * friend), what is on the other side of those links (`money_back_for`: the ids of the transactions, separated by
     * spaces, then each repayment's or return's group, separated by "; ") and whether its refund group has others owing
     * (`split`: `owed`, empty when it has none; version 7's per-payment values are gone), then the user's
     * `description` of it and the name of its `refund_group` (`group` is only its plain group), and for a category that
     * is a subcategory, its `parent_category`. A duplicate has
     * none: it never counts on its own, as its status says.
     */
    fun write(txns: List<TransactionEntity>, zone: ZoneId, payment: (TransactionEntity) -> Payment? = { null }): String {
        val dateFormat = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(zone)
        return buildString {
            appendRow(HEADER)
            for (t in txns) {
                val p = payment(t)
                appendRow(
                    listOf(
                        t.id.toString(),
                        dateFormat.format(Instant.ofEpochMilli(t.date)),
                        t.type,
                        plainRupees(t.amountPaise),
                        t.accountLast4.orEmpty(),
                        t.merchant.orEmpty(),
                        t.refNo.orEmpty(),
                        t.bank.orEmpty(),
                        t.status,
                        t.duplicateOf?.toString().orEmpty(),
                        t.duplicateRule.orEmpty(),
                        t.smsId?.toString().orEmpty(),
                        t.sender,
                        t.rawBody,
                        p?.exclusion?.csvName.orEmpty(),
                        t.payeeKey.orEmpty(),
                        p?.category?.category?.name.orEmpty(),
                        p?.category?.source?.csvName.orEmpty(),
                        p?.group?.name.orEmpty(),
                        p?.let { plainRupees(it.countedPaise) }.orEmpty(),
                        p?.moneyBackPaise?.takeIf { it > 0 }?.let(::plainRupees).orEmpty(),
                        p?.let(::moneyBackFor).orEmpty(),
                        p?.refundGroup?.takeIf { p.txn.type == "DEBIT" }?.csvSplit.orEmpty(),
                        p?.description.orEmpty(),
                        p?.refundGroup?.name.orEmpty(),
                        p?.category?.parent?.name.orEmpty(),
                    ),
                )
            }
        }
    }

    private fun moneyBackFor(p: Payment): String {
        val live = p.moneyBack.filter { it.paise > 0 }
        val ids = live.filter { !it.withFriend }.mapNotNull { it.other?.kept }.distinct().joinToString(" ")
        val repayments = live.filter { it.withFriend }.map { it.group?.name.orEmpty() }.distinct()
        return (listOf(ids).filter { it.isNotEmpty() } + repayments).joinToString("; ")
    }

    private val GroupEntity.csvSplit: String get() = if (owedPaise > 0) "owed" else ""

    private val ExclusionSource.csvName: String
        get() = when (this) {
            ExclusionSource.CARD_BILL -> "card_bill"
            ExclusionSource.USER -> "user"
            ExclusionSource.CATEGORY -> "category"
        }

    private val CategorySource.csvName: String get() = name.lowercase()

    private fun StringBuilder.appendRow(fields: List<String>) {
        fields.joinTo(this, ",") { escape(it) }
        append("\r\n")
    }

    /** RFC 4180 quoting. A leading =, +, - or @ is prefixed with ' so spreadsheets don't run it as a formula. */
    fun escape(field: String): String {
        val safe = if (field.isNotEmpty() && field[0] in "=+-@" && field.toBigDecimalOrNull() == null) "'$field" else field
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else {
            safe
        }
    }
}
