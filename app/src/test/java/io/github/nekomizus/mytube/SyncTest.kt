package io.github.nekomizus.mytube

import androidx.test.core.app.ApplicationProvider
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncTest {
    @get:Rule val server = MockWebServer()
    private val instance by lazy { Instance.parse(server.url("/tube/").toString()) }
    private val api by lazy { Api(instance, "test-only") }
    private fun store(session: Boolean = true) = ActivityStore(ApplicationProvider.getApplicationContext(), instance,
        Viewer(7, "me", if (session) setOf("session","library:read","comments:read") else setOf("library:read")))
    private fun reply(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }
    private val enabled = """{"user":7,"generation":"one"}"""
    private val empty = """{"user":7,"generation":"one","revision":"r","next":null,"items":[]}"""

    @Test fun consentImportAndDisconnectKeepLocalActivityIsolated() = runBlocking {
        val phone = store()
        phone.searched("cats")
        phone.toggleLike("nv:sm9")
        phone.comment("nv:sm9", "test")
        phone.refresh(api)
        assertEquals(0, server.requestCount)
        reply(enabled)
        reply("""{"revision":"second"}""")
        reply("""{"user":7,"generation":"one","revision":"r","next":15,"items":[
            {"kind":"rating","video_id":"nv:sm9","value":-1},{"kind":"watch","video_id":"nv:sm9"}]}""")
        reply("""{"user":7,"generation":"one","revision":"r","next":null,"items":[
            {"kind":"progress","video_id":"nv:sm9","seconds":2.75},{"kind":"subscription","channel":"test"}]}""")
        phone.connect(api, true)
        assertEquals("PUT",server.takeRequest().method)
        val request = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(request.getBoolean("merge"))
        assertEquals(3,request.getJSONArray("changes").length())
        assertEquals("/tube/api/v1/me/sync",server.takeRequest().path)
        assertEquals("/tube/api/v1/me/sync?after=15",server.takeRequest().path)
        assertEquals(listOf("nv:sm9"), phone.disliked)
        assertEquals(listOf("test"),phone.subscriptions)
        assertEquals(2750L,phone.position("nv:sm9"))
        assertFalse(store(false).connected)
        assertTrue(store(false).notes.isEmpty())
        phone.clearHistory()
        assertEquals(2750L,phone.position("nv:sm9"))
        phone.disconnect(api,false)
        assertEquals(listOf("cats"),phone.searches)
        assertEquals(listOf("nv:sm9"),phone.liked)
        assertEquals("test",phone.notes.single().text)
        assertFalse(store().connected)
    }

    @Test fun retryPreservesReceiptAndConflictStopsOldDevice() = runBlocking {
        val phone = store()
        reply(enabled)
        reply(empty)
        phone.connect(api,false)
        server.takeRequest()
        assertEquals("GET",server.takeRequest().method)
        phone.toggleSaved("nv:sm9")
        reply("{}",503)
        try { phone.refresh(api); fail() } catch (e: ApiError) { assertEquals(503,e.status) }
        val restarted = store()
        assertEquals(1,restarted.pending)
        reply("{}",409)
        restarted.refresh(api)
        assertEquals(server.takeRequest().body.readUtf8(),server.takeRequest().body.readUtf8())
        assertFalse(store().connected)
        assertEquals(0,restarted.pending)
        assertTrue(restarted.saved.isEmpty())
    }

    @Test fun restartTornPagesAndRespectNoChanges() = runBlocking {
        val phone = store()
        reply(enabled)
        reply(empty.replace("null","1").replace("[]","""[{"kind":"search","query":"old"}]"""))
        reply(empty.replace("\"r\"","\"new\""))
        reply(empty)
        phone.connect(api,false)
        assertTrue(phone.searches.isEmpty())
        assertEquals(4,server.requestCount)
        repeat(4) { server.takeRequest() }
        reply("",204)
        phone.refresh(api)
        assertEquals("/tube/api/v1/me/sync?since=r",server.takeRequest().path)
    }

    @Test fun saveRemotePreviewNeverCopiesMediaLinks() = runBlocking {
        val phone = store()
        phone.toggleSaved("nv:sm9", Video("nv:sm9","Title",Channel("ab","Channel"),false,
            thumbnail = "https://example.org/art?ticket=secret"))
        reply(enabled)
        reply("""{"revision":"second"}""")
        reply(empty)
        phone.connect(api,true)
        server.takeRequest()
        val body = server.takeRequest().body.readUtf8()
        assertFalse(body.contains("secret"))
        assertEquals("Title", JSONObject(body).getJSONArray("changes").getJSONObject(0)
            .getJSONObject("preview").getString("title"))
        phone.disconnect(api,false)
        assertEquals("Title",phone.previews.getValue("nv:sm9").title)
    }

    @Test fun eraseRequiresCurrentGenerationAndResumesLocalData() = runBlocking {
        val phone = store()
        phone.toggleDislike("nv:sm9")
        reply(enabled)
        reply(empty)
        phone.connect(api,false)
        assertTrue(phone.disliked.isEmpty())
        reply("",204)
        phone.disconnect(api,true)
        server.takeRequest()
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("DELETE",request.method)
        assertEquals("one",JSONObject(request.body.readUtf8()).getString("generation"))
        assertEquals(listOf("nv:sm9"),store().disliked)
    }

    @Test fun deletingPrivateThreadKeepsOtherVideosAndSearchPauseIsIndependent() {
        val phone = store()
        phone.comment("a","parent",id="one")
        phone.comment("a","nested","one","two")
        phone.comment("a","reply","two","three")
        phone.comment("b","other",id="two")
        phone.delete(phone.notes.first())
        assertEquals("other",store().notes.single().text)
        phone.pauseSearch(true)
        phone.searched("query")
        phone.played("a")
        assertTrue(store().searches.isEmpty())
        assertEquals(listOf("a"),store().history)
    }
}
