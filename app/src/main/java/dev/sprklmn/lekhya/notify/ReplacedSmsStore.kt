package dev.sprklmn.lekhya.notify

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The SMS Lekhya replaced in the last [Replacement.RETENTION_MILLIS], in the app's private preferences. The
 * live receiver and the notification listener may run apart (the listener can connect after the receiver's
 * work is done, or in a restarted process), so this is how the listener learns what it may dismiss.
 */
class ReplacedSmsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun add(sms: ReplacedSms, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        write(Replacement.recent(read(), now) + sms)
    }

    fun recent(now: Long = System.currentTimeMillis()): List<ReplacedSms> = synchronized(lock) {
        Replacement.recent(read(), now)
    }

    fun clear() = synchronized(lock) { prefs.edit { remove(KEY) } }

    private fun read(): List<ReplacedSms> {
        val json = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                ReplacedSms(o.getString("sender"), o.getString("body"), o.getLong("receivedAt"), o.getLong("sentAt"))
            }
        }.getOrDefault(emptyList())
    }

    private fun write(list: List<ReplacedSms>) {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject()
                    .put("sender", it.sender)
                    .put("body", it.body)
                    .put("receivedAt", it.receivedAt)
                    .put("sentAt", it.sentAt),
            )
        }
        prefs.edit { putString(KEY, array.toString()) }
    }

    private companion object {
        const val PREFS = "lekhya_replaced_sms"
        const val KEY = "replaced"
        val lock = Any()
    }
}
