package io.github.nekomizus.mytube

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.nekomizus.mytube.data.ActivityStore
import io.github.nekomizus.mytube.data.Instance
import io.github.nekomizus.mytube.data.Viewer
import io.github.nekomizus.mytube.data.SessionStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityStoreTest {
    private fun store(port: Int = 5001, uid: Long = 1) = ActivityStore(
        ApplicationProvider.getApplicationContext<Context>(),
        Instance.parse("192.168.1.25", port.toString()),
        Viewer(uid, "viewer", setOf("library:read")),
    )

    @Test fun remembersOnlyRecentDistinctServersAndSupportsRemoval() {
        val addresses = SessionStore(ApplicationProvider.getApplicationContext())
        val hosts = (1..6).map { "https://example.org:$it" }
        hosts.forEach(addresses::rememberAddress)
        assertEquals(hosts.reversed().take(5), addresses.recent)
        addresses.rememberAddress(hosts[3])
        assertEquals(5, addresses.recent.size)
        assertEquals(hosts[3], addresses.recent.first())
        addresses.forgetAddress(hosts[3])
        assertFalse(hosts[3] in addresses.recent)
    }

    @Test fun skipsInvalidRecentAddressesWithoutBlockingSetup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val data = context.getSharedPreferences("connection", Context.MODE_PRIVATE)
        val store = SessionStore(context)
        data.edit().putString("recent", """["http://:1","https://host.example","bad address"]""").apply()
        assertEquals(listOf("https://host.example"), store.recent)
        data.edit().putString("recent", "not JSON").apply()
        assertTrue(store.recent.isEmpty())
    }

    @Test fun separatesAccountsAndInstancesIncludingPorts() {
        val store = store()
        store.played("nv:sm9")
        store.setPosition("nv:sm9", 12400)
        store.toggleSaved("nv:sm9")
        store.toggleSubscription("channel")
        assertEquals(listOf("nv:sm9"), store().history)
        assertEquals(12400L, store().position("nv:sm9"))
        assertEquals(listOf("channel"), store().subscriptions)
        listOf(store(5042), store(uid = 2)).forEach { other ->
            assertTrue(other.history.isEmpty())
            assertTrue(other.saved.isEmpty())
            assertTrue(other.subscriptions.isEmpty())
            assertEquals(0L, other.position("nv:sm9"))
        }
    }

    @Test fun playingAgainPromotesWithoutDuplicationAndPauseAndClearAreDurable() {
        val store = store()
        store.played("a")
        store.played("b")
        store.played("a")
        store.setPosition("a", 9000)
        store.toggleLike("b")
        assertEquals(listOf("a", "b"), store.history)
        store.setHistoryPaused(true)
        store.setPosition("a", 20000)
        store.played("c")
        assertEquals(9000L, store().position("a"))
        assertEquals(listOf("a", "b"), store().history)
        store.clearHistory()
        assertTrue(store().paused)
        assertTrue(store().history.isEmpty())
        assertEquals(0L, store().position("a"))
        assertEquals(listOf("b"), store().liked)
    }
}
