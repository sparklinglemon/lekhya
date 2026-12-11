package dev.sprklmn.lekhya.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.notify.TxnNotifier
import dev.sprklmn.lekhya.parser.RawSms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Catches new SMS as they arrive, even when the app is closed. Registered in the manifest for
 * SMS_RECEIVED and guarded by BROADCAST_SMS, so only the system can deliver to it. A new payment may get
 * Lekhya's own notification (see [TxnNotifier]).
 */
class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val sms = fromIntent(intent) ?: return
        val repository = Repository.get(context)
        // Database writes must not run on the main thread; goAsync keeps the receiver alive until done.
        val pending = goAsync()
        scope.launch {
            try {
                TxnNotifier.ingestLive(context, repository, sms)
            } catch (e: Exception) {
                Log.e(TAG, "Could not store incoming SMS", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "SmsReceiver"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Joins a multipart message into one [RawSms]. A broadcast can only carry one sender's parts. */
        fun fromIntent(intent: Intent): RawSms? {
            val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
            val first = parts.firstOrNull() ?: return null
            val sender = first.originatingAddress ?: return null
            val body = parts.joinToString("") { it.messageBody.orEmpty() }
            return RawSms(
                id = null,
                sender = sender,
                body = body,
                date = System.currentTimeMillis(),
                dateSent = first.timestampMillis,
            )
        }
    }
}
