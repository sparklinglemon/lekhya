package dev.sprklmn.lekhya.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The SMS notification check stays small and on the phone: the last 20 sweeps of the past day, newest first. */
// SDK 35: the SDK 36+ sandboxes need JDK internals (jdk.internal.access) the test JVM does not open.
@Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class NotificationCheckStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val start = 1_790_000_000_000L
    private val hour = 60 * 60 * 1000L

    private fun sweep(n: Int, body: String = "Rs.$n.00 debited", time: Long = start + n) = Sweep(
        time = time,
        trigger = "payment stored #$n",
        listenerConnected = true,
        smsPackage = "com.google.android.apps.messaging",
        notifications = emptyList(),
        replaced = listOf(ReplacedSms("AX-HDFCBK-S", body, 0, 0)),
        cancelled = emptyList(),
    )

    @Test
    fun keepsOnlyTheLastTwentySweepsNewestFirst() {
        val store = NotificationCheckStore(context)
        repeat(25) { store.add(sweep(it), now = start + 25) }
        val sweeps = store.sweeps(now = start + 25)
        assertEquals(20, sweeps.size)
        assertTrue(sweeps.first(), sweeps.first().contains("payment stored #24"))
        assertTrue(sweeps.last(), sweeps.last().contains("payment stored #5"))

        store.clear()
        assertEquals(emptyList<String>(), store.sweeps(now = start + 25))
    }

    @Test
    fun sweepsExpireAfterADay() {
        val store = NotificationCheckStore(context)
        store.add(sweep(1, time = start), now = start)
        store.add(sweep(2, time = start + 20 * hour), now = start + 20 * hour)

        assertEquals(2, store.sweeps(now = start + 23 * hour).size)
        val later = store.sweeps(now = start + 25 * hour)
        assertEquals(1, later.size)
        assertTrue(later.single(), later.single().contains("payment stored #2"))

        // Pruning at launch deletes them from storage even when nothing reads them.
        store.prune(now = start + 45 * hour)
        assertEquals(emptyList<String>(), store.sweeps(now = start + 20 * hour))
    }

    @Test
    fun sweepsStoredWithoutATimeAreDropped() {
        context.getSharedPreferences("lekhya_notification_check", Context.MODE_PRIVATE).edit()
            .putString("sweeps", "[\"— an old sweep with a replaced SMS body\"]").commit()
        val store = NotificationCheckStore(context)
        assertEquals(emptyList<String>(), store.sweeps(now = start))
    }

    @Test
    fun aHugeSweepIsCutShort() {
        val store = NotificationCheckStore(context)
        store.add(sweep(1).copy(replaced = List(40) { ReplacedSms("AX-HDFCBK-S", "x".repeat(500), 0, 0) }), now = start)
        val kept = store.sweeps(now = start).single()
        assertTrue(kept.length <= 12_000 + 20)
        assertTrue(kept.endsWith("(cut short)"))
    }
}
