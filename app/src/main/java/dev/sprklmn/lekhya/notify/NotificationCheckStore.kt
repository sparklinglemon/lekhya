package dev.sprklmn.lekhya.notify

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last [MAX_SWEEPS] sweeps written by [NotificationCheck] in the past [RETENTION_MILLIS], and when the
 * listener last connected, in the app's private preferences. Shown on the Debug screen so the user can see why
 * an SMS notification stayed; nothing here leaves the phone unless the user copies it. Older sweeps are
 * deleted: when a sweep is added, when they are read, and at launch ([prune]).
 */
class NotificationCheckStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun add(sweep: Sweep, now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val report = NotificationCheck.render(sweep).let { if (it.length > MAX_REPORT) it.take(MAX_REPORT) + "\n(cut short)" else it }
        write((fresh(now) + Recorded(sweep.time, report)).takeLast(MAX_SWEEPS))
    }

    /** The recorded sweeps of the past [RETENTION_MILLIS], newest first. */
    fun sweeps(now: Long = System.currentTimeMillis()): List<String> = synchronized(lock) {
        prune(now)
        read().map { it.report }.asReversed()
    }

    /** Deletes the sweeps older than [RETENTION_MILLIS]. */
    fun prune(now: Long = System.currentTimeMillis()) = synchronized(lock) {
        val all = read()
        val fresh = fresh(now)
        if (fresh.size != all.size) write(fresh)
    }

    fun clear() = synchronized(lock) { prefs.edit { remove(KEY_SWEEPS) } }

    /** When the listener last connected and disconnected (0 when never), and when it last saw an SMS app notification. */
    var lastConnected: Long
        get() = prefs.getLong(KEY_CONNECTED, 0)
        set(value) = prefs.edit { putLong(KEY_CONNECTED, value) }

    var lastDisconnected: Long
        get() = prefs.getLong(KEY_DISCONNECTED, 0)
        set(value) = prefs.edit { putLong(KEY_DISCONNECTED, value) }

    var lastSmsAppPost: Long
        get() = prefs.getLong(KEY_POSTED, 0)
        set(value) = prefs.edit { putLong(KEY_POSTED, value) }

    private data class Recorded(val time: Long, val report: String)

    private fun fresh(now: Long) = read().filter { now - it.time < RETENTION_MILLIS }

    /** Sweeps stored before they carried their time were bare strings; they read as expired. */
    private fun read(): List<Recorded> {
        val json = prefs.getString(KEY_SWEEPS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            List(array.length()) { i ->
                array.optJSONObject(i)?.let { Recorded(it.getLong("time"), it.getString("report")) } ?: Recorded(0, array.getString(i))
            }
        }.getOrDefault(emptyList())
    }

    private fun write(sweeps: List<Recorded>) {
        val array = JSONArray()
        sweeps.forEach { array.put(JSONObject().put("time", it.time).put("report", it.report)) }
        prefs.edit { putString(KEY_SWEEPS, array.toString()) }
    }

    companion object {
        /** How long a sweep is kept: a day. */
        const val RETENTION_MILLIS = 24 * 60 * 60 * 1000L

        private const val PREFS = "lekhya_notification_check"
        private const val KEY_SWEEPS = "sweeps"
        private const val KEY_CONNECTED = "listener_connected_at"
        private const val KEY_DISCONNECTED = "listener_disconnected_at"
        private const val KEY_POSTED = "sms_app_posted_at"
        private const val MAX_SWEEPS = 20
        private const val MAX_REPORT = 12_000
        private val lock = Any()
    }
}
