package dev.sprklmn.lekhya.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.sprklmn.lekhya.R
import dev.sprklmn.lekhya.data.Repository
import dev.sprklmn.lekhya.data.TransactionEntity
import dev.sprklmn.lekhya.parser.RawSms
import dev.sprklmn.lekhya.ui.MainActivity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lekhya's own payment notifications. The live receiver stores each SMS through [ingestLive]; a new counted
 * payment gets a notification, and the SMS is recorded as replaced so [SmsNotificationListener] can dismiss
 * the SMS app's notification for it. Inbox scans never notify.
 */
object TxnNotifier {
    private const val TAG = "TxnNotifier"
    private const val CHANNEL_ID = "payments"
    private const val NOTIFICATION_TAG_PREFIX = "txn-"
    private const val NOTIFICATION_ID = 1

    /** Carries the notified message's hash to [MainActivity], which opens its transaction. */
    const val EXTRA_SMS_HASH = "dev.sprklmn.lekhya.extra.SMS_HASH"

    // One live SMS at a time, so a duplicate sees the notification posted for the message before it.
    private val mutex = Mutex()

    suspend fun ingestLive(context: Context, repository: Repository, sms: RawSms) = mutex.withLock {
        val ingested = repository.ingestMessage(sms)
        if (!NotificationSettings(context).enabled) return@withLock
        // The message is stored by now; a notification problem must not look like a storage one.
        try {
            // Read through the same rules as the app, so a payee the user taught shows its category.
            val category = ingested.transaction?.let { repository.payment(it.smsHash) }?.category?.category?.label
            notify(context, sms, ingested, category)
        } catch (e: Exception) {
            Log.e(TAG, "Could not notify about a stored SMS", e)
        }
    }

    private fun notify(context: Context, sms: RawSms, ingested: Repository.Ingested, category: String?) {
        val replaced = when (val action = Replacement.decide(ingested, activeTxnIds(context))) {
            is LiveAction.Notify -> post(context, action.transaction, category)
            LiveAction.Covered -> true
            LiveAction.None -> false
        }
        // The SMS app's notification goes only when Lekhya's own one is showing in its place.
        if (replaced) {
            ReplacedSmsStore(context).add(ReplacedSms(sms.sender, sms.body, sms.date, sms.dateSent))
            SmsNotificationListener.sweepSoon(context)
        }
    }

    /** Whether Lekhya's notifications can show: allowed for the app (POST_NOTIFICATIONS on 13+) and the channel. */
    fun canPost(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        // The channel is made with the first notification; until then nothing has turned it off.
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Ids of the transactions whose Lekhya notification is still showing. */
    private fun activeTxnIds(context: Context): Set<Long> =
        runCatching { context.getSystemService(NotificationManager::class.java).activeNotifications }
            .getOrDefault(emptyArray())
            .mapNotNullTo(HashSet()) { sbn ->
                sbn.tag?.takeIf { it.startsWith(NOTIFICATION_TAG_PREFIX) }?.removePrefix(NOTIFICATION_TAG_PREFIX)?.toLongOrNull()
            }

    /** Posts the notification for [txn], with its [category] if it has one; false when it could not show. */
    @SuppressLint("MissingPermission") // canPost checks POST_NOTIFICATIONS.
    private fun post(context: Context, txn: TransactionEntity, category: String?): Boolean {
        ensureChannel(context)
        if (!canPost(context)) return false
        val open = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_SMS_HASH, txn.smsHash)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // The request code keeps each transaction's intent apart; extras alone do not.
        val pending = PendingIntent.getActivity(
            context,
            txn.id.toInt(),
            open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(Replacement.title(txn))
            .setContentText(Replacement.text(txn, category))
            .setWhen(txn.date)
            .setShowWhen(true)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify("$NOTIFICATION_TAG_PREFIX${txn.id}", NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission was withdrawn", e)
            false
        }
    }

    /**
     * Quiet on purpose: the SMS app's notification has already alerted for the message, and Lekhya's takes its
     * place in the shade. The user can raise it in the system's channel settings.
     */
    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Payments", NotificationManager.IMPORTANCE_LOW).apply {
                description = "One notification for each payment Lekhya reads from a bank SMS"
            },
        )
    }
}
