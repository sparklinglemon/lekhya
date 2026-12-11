package dev.sprklmn.lekhya.sms

import android.content.Context
import android.provider.Telephony
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.parser.RawSms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads past SMS from the inbox and feeds them to [Repository.ingest]. Needs READ_SMS. */
class InboxScanner(private val context: Context, private val repository: Repository) {

    /**
     * Scans the whole inbox, as far back as the phone keeps SMS. Messages stored before are skipped by
     * duplicate rule 1. Rows are read one at a time from the open cursor, so a large inbox is never held in memory.
     */
    suspend fun scan(): Repository.ScanSummary = withContext(Dispatchers.IO) {
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.DATE_SENT),
            null,
            null,
            "${Telephony.Sms.DATE} DESC",
        )?.use { cursor ->
            repository.ingestAll(
                generateSequence { if (cursor.moveToNext()) cursor else null }.mapNotNull {
                    val sender = it.getString(1) ?: return@mapNotNull null
                    val body = it.getString(2) ?: return@mapNotNull null
                    val date = it.getLong(3)
                    val dateSent = it.getLong(4).takeIf { sent -> sent > 0 } ?: date
                    RawSms(it.getLong(0), sender, body, date, dateSent)
                },
            )
        } ?: repository.ingestAll(emptySequence())
    }
}
