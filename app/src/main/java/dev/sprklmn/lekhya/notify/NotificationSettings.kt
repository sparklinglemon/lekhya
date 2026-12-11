package dev.sprklmn.lekhya.notify

import android.content.Context
import androidx.core.content.edit

/** The in-app switch for payment notifications, and whether Lekhya has offered them yet. */
class NotificationSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Off until the user turns it on: Lekhya posts and replaces nothing before that. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    /** The one-time offer on the Monthly screen was answered (turned on, or "Not now"). */
    var offerAnswered: Boolean
        get() = prefs.getBoolean(KEY_OFFER_ANSWERED, false)
        set(value) = prefs.edit { putBoolean(KEY_OFFER_ANSWERED, value) }

    /** Android 13+ shows the POST_NOTIFICATIONS dialog only so often; after the first ask, App settings it is. */
    var postPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_POST_ASKED, false)
        set(value) = prefs.edit { putBoolean(KEY_POST_ASKED, value) }

    private companion object {
        const val PREFS = "lekhya"
        const val KEY_ENABLED = "txn_notifications_enabled"
        const val KEY_OFFER_ANSWERED = "txn_notifications_offer_answered"
        const val KEY_POST_ASKED = "post_notifications_asked"
    }
}
