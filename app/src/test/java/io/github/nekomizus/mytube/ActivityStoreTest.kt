package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.ui.Preferences
import io.github.nekomizus.mytube.ui.Discovery
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import io.github.nekomizus.mytube.player.EndMode
import android.content.Context
import androidx.test.core.app.ApplicationProvider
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

    @Test fun bookmarksAndPlaybackModesAreAccountLocal() {
        val activity = store()
        val marks = List(10) { Bookmark("#$it", it * 800L) }
        activity.saveBookmarks("v", marks)
        assertEquals(marks, store().bookmarks("v"))
        assertTrue(store().bookmarks("other").isEmpty())
        assertTrue(store(uid = 2).bookmarks("v").isEmpty())
        assertTrue(store(5002).bookmarks("v").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { activity.saveBookmarks("v", marks + marks.first()) }
        Preferences(activity).setMode(false, EndMode.LOOP)
        assertEquals(EndMode.LOOP, Preferences(store()).ordinary)
        assertEquals(EndMode.AUTO, Preferences(store()).playlist)
    }

    @Test fun watchedMidpointsExcludeSeekGapsPausesAndClearedHistory() {
        val activity = store()
        activity.played("v")
        fun count(at: Long) = activity.replays("v", at, 4000).first
        activity.watched("v", 0, 500, 4000)
        activity.watched("v", 500, 700, 4000)
        activity.watched("v", 2200, 2700, 4000)
        assertEquals(1, count(0))
        assertEquals(0, count(1500))
        assertEquals(1, count(2500))
        activity.setHistoryPaused(true)
        activity.watched("v", 0, 1000, 4000)
        assertEquals(1, count(500))
        activity.setHistoryPaused(false)
        activity.watched("v", 0, 1000, 4000)
        assertEquals(2 to true, activity.replays("v", 500, 4000))
        activity.clearHistory()
        activity.watched("v", 0, 1000, 4000)
        assertEquals(0, count(500))
    }

    @Test fun webVttParserRespectsSettingsMarkupAndMilliseconds() {
        val data = "WEBVTT\n\n1\n00:00:01.005 --> 00:00:02.005 align:start\n<b>Hello</b>\n"
        assertEquals(Cue(Segment(1005, 2005), "Hello"), parseTranscript(data.encodeToByteArray()).single())
    }
    @Test fun navigationUnifiesOldHistoryAndSubscriptionsOnlyForThisAccount() {
        val activity = store()
        activity.played("kept")
        activity.played("old")
        activity.setPosition("old", 1234)
        activity.toggleSaved("old")
        activity.toggleLike("old")
        activity.toggleSubscription("@Other")
        val aliases = org.json.JSONObject("""{"redirects":{"old":"kept"},"channels":[
            {"channel_id":"studio","sources":[{"channel_id":"studio"},{"channel_id":"alt","uploader_id":"@other"}]}]}""").aliases()
        activity.resolveAliases(aliases)
        assertEquals(listOf("kept"), activity.history)
        assertEquals(1234L, activity.position("kept"))
        assertEquals(listOf("kept"), activity.liked)
        assertEquals(listOf("kept"), activity.saved)
        assertEquals(listOf("studio"), activity.subscriptions)
        assertTrue("alt" in activity.signals().subscriptions)
        assertEquals(listOf("studio"), store().subscriptions)
        assertTrue(store(uid = 2).history.isEmpty())
        activity.toggleSubscription(aliases.channel("alt"))
        assertTrue(activity.subscriptions.isEmpty())
    }
    @Test fun refreshedPolicyOverridesFeedDefaultsAndScopedTokensSkipAccountCalls() = runBlocking {
        MockWebServer().use { server ->
            val api = Api(Instance.parse(server.url("/").toString()))
            val prefs = Preferences(store())
            val scoped = Discovery(api, false, prefs)
            scoped.refresh()
            scoped.refreshLayout()
            scoped.chooseLayout(SearchLayout.SEQUENTIAL)
            assertTrue(scoped.infinite)
            assertEquals(0, server.requestCount)

            val session = Discovery(api, true, prefs)
            server.enqueue(MockResponse().setResponseCode(404))
            session.refresh()
            assertTrue(session.infinite)
            fun settings(enabled: Boolean, mode: String) = MockResponse().setBody("""
                {"display":{"availability":"$mode"},"rules":{"page_size":{"value":3},
                 "infinite_scroll":{"enabled":$enabled,"value":1}}}
            """.trimIndent())
            server.enqueue(settings(false, "disabled"))
            session.refresh()
            session.fallback(org.json.JSONObject("""{"infinite_scroll":true,"availability":"both"}"""))
            assertFalse(session.infinite)
            assertEquals("disabled", prefs.indicators)
            assertEquals(3, session.pageSize)
            server.enqueue(settings(true, "downloaded"))
            session.refresh()
            assertTrue(session.infinite)
            assertEquals("downloaded", prefs.indicators)
            repeat(3) { assertEquals("/api/v1/me/recommendations", server.takeRequest().path) }
        }
    }
}
