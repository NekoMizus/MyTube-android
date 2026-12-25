package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.ui.QueueCursor
import io.github.nekomizus.mytube.ui.pickKey
import io.github.nekomizus.mytube.ui.reviewDownloads
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlaylistTest {
    @get:Rule val server = MockWebServer()
    private val api by lazy { Api(Instance.parse(server.url("/tube/").toString()), "test") }
    private val viewer = Viewer(1, "owner", setOf("library:read", "downloads:write", "playlists:write", "session"))
    private val providers = listOf("youtube", "nico")
    private val header = """"id":"local-1","title":"Mix","source":"local","editable":true,"can_set_default":true"""
    private val snapshot = """{$header,"revision":8,"mine":"custom","shared":"source",
        "items":[{"id":"a","local":false,"entry_id":31,"timestamp":10,"view_count":10},
        {"id":"b","local":true,"entry_id":32,"timestamp":20,"view_count":2},
        {"id":"a","local":false,"entry_id":33,"timestamp":10,"view_count":10},
        {"id":"c","local":false,"entry_id":34}],
        "shared_order":[31,32,33,34],"playback_order":[33,32,31,34]}"""

    private fun reply(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }

    private fun video(id: String, entry: Long, local: Boolean = false) =
        """{"id":"$id","title":"$id","entry_id":$entry,"downloaded":$local,"channel":{"name":"Demo"}}"""

    @Test fun parsesOnlyProviderKeysAndKnownOrigins() {
        val instance = Instance.parse("https://tube.example/prefix")
        listOf(" PL_12-a ", "ytPL_12-a", "https://music.youtube.com/playlist?list=PL_12-a&si=tracking",
            "https://youtu.be/abc?list=PL_12-a", "https://www.youtube.com/watch?v=abc&list=PL_12-a",
            "https://tube.example/prefix/playlist?p=ytPL_12-a").forEach {
            assertEquals("ytPL_12-a", instance.playlistKey(it))
        }
        listOf("nv42", "42", "nv:42", "https://www.nicovideo.jp/user/12/mylist/42?ref=foo",
            "https://nico.ms/mylist/42", "https://tube.example/prefix/playlist/nico/42").forEach {
            assertEquals("nv42", instance.playlistKey(it))
        }
        listOf("", "https://youtube.com.invalid/playlist?list=PL1", "https://a@youtube.com/?list=PL1",
            "nv:foo", "nv" + "1".repeat(19), "a".repeat(129), "local-abc", "https://nico.ms/watch/sm123",
            "https://tube.example/playlist?yt=PL1", "https://youtube.com/watch?v=abc").forEach {
            assertNull(it, instance.playlistKey(it))
        }
        for (action in listOf("discover", "metadata", "videos")) {
            val request = DownloadRequest("playlist", "nv42", action)
            assertTrue(request.allowed(viewer, providers))
            assertFalse(request.allowed(viewer, listOf("youtube")))
            assertFalse(request.allowed(viewer.copy(permissions = setOf("watch")), providers))
            assertEquals(action, request.body().getString("action"))
            assertEquals("nv42", request.body().getString("playlist_id"))
        }
    }

    @Test fun editorUsesOccurrenceIdsStableTiesAndRevision() = runBlocking {
        reply(snapshot)
        val order = api.playlistOrder("local-1", viewer)
        assertEquals("/tube/api/v1/playlists/local-1/snapshot", server.takeRequest().path)
        fun ids(mode: String) = order.preview(mode, false).map { it.entry }
        assertEquals(listOf(33L,32L,31L,34L), ids("custom"))
        assertEquals(listOf(31L,32L,33L,34L), ids("inherit"))
        assertEquals(listOf(32L,31L,33L,34L), ids("latest"))
        assertEquals(listOf(31L,33L,32L,34L), ids("oldest"))
        assertEquals(listOf(31L,33L,32L,34L), ids("popular"))
        val moved = order.playback.toMutableList().apply { add(1, removeAt(2)) }
        reply("", 204)
        api.saveOrder(order, true, "custom", moved)
        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        val body = JSONObject(request.body.readUtf8())
        assertEquals(8L, body.getLong("revision"))
        assertEquals("shared", body.getString("scope"))
        assertEquals("[33,31,32,34]", body.getJSONArray("entries").toString())
        reply("", 204)
        api.saveOrder(order, false, "inherit", order.shared)
        val reset = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(reset.has("entries"))
        assertEquals("inherit", reset.getString("mode"))
        assertEquals("mine", reset.getString("scope"))
        assertTrue(runCatching { api.saveOrder(order, false, "custom", moved.drop(1)) }.isFailure)
        assertEquals(3, server.requestCount)
    }

    @Test fun appTokensUsePagesAndRejectMixedRevisions() = runBlocking {
        val token = viewer.copy(scopes = viewer.scopes - "session")
        fun page(id: Long, revision: Int = 6) = """{$header,"revision":$revision,"total":2,
            "items":[${video("a", id)}],"pagination":{"more":${id == 31L},"offset":${id - 31}}}"""
        repeat(2) { reply(page(31)); reply(page(32)) }
        assertEquals(listOf(31L,32L), api.playlistOrder("local-1", token).playback.map { it.entry })
        for (order in listOf("source", "shared")) repeat(2) { offset ->
            val url = server.takeRequest().requestUrl!!
            assertEquals("/tube/api/v1/playlists/local-1", url.encodedPath)
            assertEquals(order, url.queryParameter("order"))
            assertEquals(offset.toString(), url.queryParameter("offset"))
        }
        reply(page(31))
        reply(page(32, 7))
        val failure = runCatching { api.playlistOrder("local-1", token) }.exceptionOrNull()
        assertEquals(409, (failure as ApiError).status)
        assertTrue(runCatching { api.playlistOrder("local-1", viewer.copy(scopes = setOf("library:read"))) }.isFailure)
        assertEquals(6, server.requestCount)
    }

    @Test fun editingPreservesLargeCountsAndAllowsClearingOptionalDetails() = runBlocking {
        val views = "9007199254740993"
        reply("""{$header,"creator":"Owner","creator_id":"@studio","view_count":"$views","items":[]}""")
        val list = api.playlist("local-1", 0).playlist!!
        server.takeRequest()
        assertEquals(views.toLong(), list.views)
        assertEquals("@studio", list.creatorId)
        val edit = PlaylistDetails(" New title ", "Studio", "Demo", "", "")
        assertFalse(edit.copy(views = "9223372036854775808").valid)
        assertFalse(edit.copy(title = " ").valid)
        reply("", 204)
        api.editPlaylist(list.id, edit)
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("New title", body.getString("title"))
        assertEquals("Studio", body.getString("creator"))
        assertEquals("Demo", body.getString("description"))
        assertEquals("", body.getString("creator_id"))
        assertEquals("", body.getString("view_count"))
        reply("", 204)
        api.deletePlaylist(list.id)
        val deletion = server.takeRequest()
        assertEquals("DELETE", deletion.method)
        assertEquals("/tube/api/v1/playlists/local-1", deletion.path)
    }

    @Test fun copiesKeepRepeatsButJobsUseDistinctMediaAndAdminSessions() = runBlocking {
        reply(snapshot)
        val items = api.playlistOrder("local-1", viewer).playback
        server.takeRequest()
        val keys = setOf(items[0].pickKey, items[2].pickKey)
        assertEquals(2, keys.size)
        val selected = items.filter { it.pickKey in keys }.map { it.id }
        val review = reviewDownloads(items, keys, emptyMap(), providers)
        assertEquals(listOf("a"), review.ids)
        assertEquals(keys, review.picks.getValue("a").toSet())
        reply("""{"entry_ids":[51,52]}""", 201)
        api.copyVideos("target", selected)
        assertEquals("""["a","a"]""", JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("video_ids").toString())
        val admin = viewer.copy(admin = true)
        val selection = StorageTarget("selection", ids = selected)
        fun access(user: Viewer) = SettingsAccess(api, user) {}
        assertTrue(runCatching { selection.options(access(viewer)) }.isFailure)
        assertTrue(runCatching { selection.assign(access(admin.copy(scopes = admin.scopes - "session")), 1) }.isFailure)
        val me = """{"id":1,"username":"owner","admin":true,"scopes":["library:read","downloads:write","playlists:write","session"]}"""
        reply(me)
        reply("""{"total":1,"current":0,"locations":[{"id":3,"label":"Archive"}]}""")
        assertEquals("Archive", selection.options(access(admin)).locations[3])
        reply(me)
        reply("""{"id":91}""", 202)
        assertEquals(91L, selection.assign(access(admin), 3).jobId)
        for (suffix in listOf("/options", "")) {
            assertEquals("/tube/api/v1/me", server.takeRequest().path)
            val request = server.takeRequest()
            assertEquals("/tube/api/v1/admin/storage/selection$suffix", request.path)
            val data = JSONObject(request.body.readUtf8())
            assertEquals("""["a"]""", data.getJSONArray("video_ids").toString())
            if (suffix.isEmpty()) assertEquals(3, data.getInt("id"))
        }
    }

    @Test fun queueWaitsForNextPageAndStopsAtLastOccurrence() {
        val a = Video("same", "First", Channel(null,""), true, entryId = 12)
        val b = a.copy(entryId = 13)
        val c = a.copy(id = "remote", downloaded = false, entryId = 14)
        val boundary = QueueCursor(listOf(a,b), 13, true, true)
        assertTrue(boundary.pending)
        assertNull(boundary.next)
        val entries = listOf(a,b,c)
        val loaded = QueueCursor(entries, 13, false, false)
        assertEquals(a, loaded.previous)
        assertEquals(c, loaded.next)
        assertNull(QueueCursor(entries, 14, false, false).next)
        assertEquals(a, QueueCursor(entries, 14, false, true).next)
        assertNull(QueueCursor(listOf(a,c), 13, false, true).next)
        assertEquals(c, QueueCursor(listOf(b,c), 13, false, false).next)
    }

    @Test fun existingJobsResumeWithoutPostingAndCancelOnNavigation() = runBlocking {
        val item = Video("remote", "Remote", Channel(null,""), false, entryId = 51)
        fun state(status: String) = reply("""{"user":1,"videos":{"remote":"$status"}}""")
        val denied = viewer.copy(scopes = viewer.scopes - "downloads:write")
        assertEquals(item, api.awaitPlaylistMedia(item, denied) { fail() })
        assertEquals(0, server.requestCount)
        state("queued")
        state("running")
        state("downloaded")
        reply(video("remote", 51, true))
        val states = mutableListOf<String>()
        assertTrue(api.awaitPlaylistMedia(item, viewer, {}) { states += it }.downloaded)
        assertEquals(listOf("queued", "running"), states)
        state("failed")
        assertEquals(item, api.awaitPlaylistMedia(item, viewer) { assertEquals("failed", it) })
        state("running")
        val polling = CompletableDeferred<Unit>()
        val leaving = launch {
            api.awaitPlaylistMedia(item, viewer, { polling.complete(Unit); awaitCancellation() }) {}
            fail("Left the queue")
        }
        polling.await()
        leaving.cancelAndJoin()
        assertEquals(6, server.requestCount)
        repeat(6) { assertEquals("GET", server.takeRequest().method) }
    }
}
