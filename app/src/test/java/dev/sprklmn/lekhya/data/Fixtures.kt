package dev.sprklmn.lekhya.data

internal fun txn(
    id: Long = 0,
    type: String = "DEBIT",
    amountPaise: Long = 45_000,
    account: String? = "1234",
    merchant: String? = null,
    ref: String? = null,
    bank: String? = "HDFCBK",
    date: Long = 1_000_000L,
    status: TxnStatus = TxnStatus.COUNTED,
) = TransactionEntity(
    id = id,
    smsId = null,
    smsHash = "hash-$id-$date",
    type = type,
    amountPaise = amountPaise,
    accountLast4 = account,
    merchant = merchant,
    refNo = ref,
    bank = bank,
    date = date,
    sender = "AX-HDFCBK-S",
    rawBody = "body",
    status = status.name,
)

/** [t] as one side of a money link reads it (see [MoneyLinkDao.rows]). */
internal fun linked(t: TransactionEntity) = LinkedMessage(
    kept = t.duplicateOf ?: t.id,
    amountPaise = t.amountPaise,
    date = t.date,
    merchant = t.merchant,
    payeeKey = t.payeeKey,
    bank = t.bank,
    sender = t.sender,
)

/**
 * A refund link [id] of [amountPaise] from the message [credit] to the message [purchase], as [MoneyLinkDao.rows]
 * reads it; a side that is not [creditRead] or [purchaseRead] is a message no longer read as a payment.
 */
internal fun refund(
    id: Long,
    credit: TransactionEntity,
    purchase: TransactionEntity,
    amountPaise: Long,
    at: Long = id,
    creditRead: Boolean = true,
    purchaseRead: Boolean = true,
) = MoneyLinkRow(
    MoneyLinkEntity(id = id, smsHash = credit.smsHash, kind = MoneyLinkKind.REFUND.name, targetHash = purchase.smsHash, amountPaise = amountPaise, createdAt = at),
    credit.takeIf { creditRead }?.let(::linked),
    purchase.takeIf { purchaseRead }?.let(::linked),
)

internal fun book(vararg rows: MoneyLinkRow, dismissals: List<LinkDismissalEntity> = emptyList()) = MoneyBackBook(rows.toList(), dismissals)

/**
 * The field [column] of a CSV export row. Counted from the end, because the raw body before the last columns may hold
 * commas; the fields after it in these tests have none.
 */
internal fun csvField(row: String, column: String): String {
    val fields = row.split(",")
    return fields[fields.size - (CsvExport.HEADER.size - CsvExport.HEADER.indexOf(column))]
}

/** A [GroupBook] whose [members] are refund-group members. */
fun refundBook(groups: List<GroupEntity>, members: List<GroupMemberEntity>) = GroupBook(groups, emptyList(), members)
