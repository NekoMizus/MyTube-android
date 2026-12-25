package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.Api
import io.github.nekomizus.mytube.data.ApiError
import io.github.nekomizus.mytube.data.Filter
import io.github.nekomizus.mytube.data.Instance
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ApiTest {
    @get:Rule val server = MockWebServer()
    private val instance by lazy { Instance.parse(server.url("/tube/").toString()) }
    private val api by lazy { Api(instance, "test-only") }
    private val video = """{"id":"nv:sm9","title":"Sky","downloaded":true,"channel":{"name":"Test","id":null},
        "thumbnail":"/api/v1/media/nv:sm9/thumb.jpg?ticket=x","is_short":false,"duration":12.5}"""

    private fun enqueue(text: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(text).setHeader("Content-Type", "application/json"))
    }

    @Test fun alertInboxAcknowledgesOnlyOnOpenAndBellUsesChannelId() = runBlocking {
        val alerts = io.github.nekomizus.mytube.ui.Alerts(api)
        enqueue("""{"channels":["abc"],"unread":2}""")
        alerts.refresh()
        assertEquals(2, alerts.unread)
        assertEquals(setOf("abc"), alerts.bells)
        assertEquals("/tube/api/v1/notifications", server.takeRequest().path)
        enqueue("""{"channels":["abc"],"unread":0,"videos":[{"id":"nv:sm9","title":"Demo","local":true}]}""")
        assertTrue(alerts.inbox().items.single().downloaded)
        assertEquals(0, alerts.unread)
        val read = server.takeRequest()
        assertEquals("POST", read.method)
        assertEquals("/tube/api/v1/notifications/read", read.path)
        enqueue("""{"channels":[],"unread":0}""")
        alerts.toggle("abc", false)
        val bell = server.takeRequest()
        assertEquals("PUT", bell.method)
        assertEquals("/tube/api/v1/channels/abc/notifications", bell.path)
        assertFalse(JSONObject(bell.body.readUtf8()).getBoolean("enabled"))
        assertTrue(alerts.bells.isEmpty())
    }

    @Test fun confirmsInstanceBeforeSendingCredentials() = runBlocking {
        enqueue("""{"server":"MyTube","api_version":"v1","version":"1.3.0","signup":"closed","providers":["nico"]}""")
        enqueue("""{"token":"test-only","restored":false}""")
        enqueue("""{"id":42,"username":"viewer","scopes":["library:read"]}""")
        val client = Api(instance)
        assertEquals(listOf("nico"), client.info().providers)
        val login = client.authenticate(" viewer ", " pass ")
        val user = Api(instance, login.token).me()
        assertTrue(user.canWatch)
        assertFalse(user.canDownload)
        assertFalse(user.canEditPlaylists)
        assertFalse(user.canSearch)
        assertFalse(user.canComment)
        val info = server.takeRequest()
        assertEquals("/tube/api/v1/info", info.path)
        assertNull(info.getHeader("Authorization"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/tube/api/v1/auth/login", request.path)
        assertNull(request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("viewer", body.getString("username"))
        assertEquals(" pass ", body.getString("password"))
        assertEquals("MyTube for Android", body.getString("device"))
        val me = server.takeRequest()
        assertEquals("/tube/api/v1/me", me.path)
        assertEquals("Bearer test-only", me.getHeader("Authorization"))
        assertNull(me.getHeader("Cookie"))
    }

    @Test fun rejectsUnrelatedOrIncompatibleServers() {
        listOf("<html/>", """{"server":"Other","api_version":"v1"}""",
            """{"server":"MyTube","api_version":"v2"}""").forEach {
            enqueue(it)
            assertThrows(ApiError::class.java) { runBlocking { Api(instance).info() } }
        }
    }

    @Test fun neverFollowsRedirectsWithSecrets() {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/other")))
        enqueue("{}")
        val e = assertThrows(ApiError::class.java) { runBlocking { api.me() } }
        assertEquals(307, e.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun approvalDoesNotCreateASession() = runBlocking {
        enqueue("""{"pending":true}""", 202)
        val result = Api(instance).authenticate("user", "password", "approval", "password")
        assertNull(result.token)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("approval", body.getString("mode"))
        assertFalse(body.has("invite"))
    }

    @Test fun pagingAndFilteringUseActualResponseSize() = runBlocking {
        enqueue("""{"items":[$video,$video],"pagination":{"offset":24,"more":true,"limit":24}}""")
        val page = api.videos(24, Filter.DOWNLOADED)
        assertEquals(26, page.next)
        assertEquals("nv:sm9", page.items.first().id)
        assertNull(page.items.first().channel.id)
        assertEquals(server.url("/tube/api/v1/media/nv:sm9/thumb.jpg?ticket=x").toString(), page.items.first().thumbnail)
        val url = server.takeRequest().requestUrl!!
        assertEquals("24", url.queryParameter("offset"))
        assertEquals("true", url.queryParameter("downloaded"))
    }

    @Test fun queryStringsAndProviderRequestsStaySeparate() = runBlocking {
        val query = "bikes & buses + 空?"
        enqueue("""{"items":[]}""")
        enqueue("""{"items":[$video]}""")
        api.search(query, null, 0)
        api.search(query, "nico", 0)
        val local = server.takeRequest()
        assertEquals(query, local.requestUrl!!.queryParameter("q"))
        val remote = server.takeRequest()
        assertEquals("POST", remote.method)
        assertEquals("/tube/api/v1/search/nico", remote.path)
        assertEquals(query, JSONObject(remote.body.readUtf8()).getString("q"))
    }

    @Test fun resolvesEveryOccurrenceAndSkipsUnavailableVideos() = runBlocking {
        enqueue("""{"items":[{"video":$video},{"video":null},{"video":$video}]}""")
        val ids = listOf("nv:sm9", "11111111111", "nv:sm9")
        val page = api.resolve(ids, 0)
        assertEquals(listOf("nv:sm9", "nv:sm9"), page.items.map { it.id })
        assertNull(page.next)
        assertEquals(3, JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("ids").length())
    }

    @Test fun playbackOnlyUsesSignedLinksForThisServer() = runBlocking {
        enqueue("""{"sources":[{"height":null,"url":"/api/v1/media/nv:sm9/film.webm?ticket=video"},
            {"height":480,"url":"https://unrelated.example/asset"}],
            "tracks":[{"url":"/api/v1/media/nv:sm9/en.vtt?ticket=captions","lang":"en","dub":false}],
            "audio":[{"url":"/api/v1/media/nv:sm9/ja.mp3?ticket=dub","lang":"ja"}]}""")
        val links = api.playback("nv:sm9")
        assertEquals("/tube/api/v1/videos/nv:sm9/playback", server.takeRequest().path)
        assertEquals(server.url("/tube/api/v1/media/nv:sm9/film.webm?ticket=video").toString(), links.sources.single().url)
        assertNull(links.sources.single().height)
        assertEquals("en", links.captions.single().language)
        assertEquals("ja", links.audio.single().language)
    }

    @Test fun cachedQueuedRunningAndFailedDownloads() = runBlocking {
        enqueue("""{"cached":true}""")
        assertNull(api.download("nv:sm9").jobId)
        server.enqueue(MockResponse().setResponseCode(202).setHeader("Retry-After", "3")
            .setBody("""{"id":54,"url":"https://another.example/job"}"""))
        val request = api.download("nv:sm9")
        assertEquals(54L, request.jobId)
        assertEquals(3L, request.retrySeconds)
        enqueue("""{"state":"running","id":54,"kind":"video","video_id":"nv:sm9","downloaded":true}""")
        assertTrue(api.job(54).ready)
        enqueue("""{"state":"failed","id":54,"kind":"video","error":{"message":"Not found"}}""")
        assertEquals("Not found", api.job(54).error)
        val queued = server.takeRequest()
        assertEquals("/tube/api/v1/downloads", queued.path)
        assertEquals("video", JSONObject(queued.body.readUtf8()).getString("kind"))
        server.takeRequest()
        assertEquals("/tube/api/v1/jobs/54", server.takeRequest().path)
    }

    @Test fun repeatedPlaylistEntriesUseTheirOwnIds() = runBlocking {
        val row = video.dropLast(1)
        enqueue("""{"id":"local-1","title":"Demo","total":2,"editable":true,
            "items":[$row,"entry_id":31},$row,"entry_id":32}]}""")
        enqueue("", 204)
        val page = api.playlist("local-1", 0)
        assertTrue(page.playlist!!.editable)
        api.removeVideo("local-1", page.items.last().entryId!!)
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/tube/api/v1/playlists/local-1/items/32", request.path)
    }

    @Test fun expiryIsSeparateFromAccessDenialsAndThrottling() {
        var expired = false
        val authenticated = Api(instance, "test") { expired = true }
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "40"))
        val limited = assertThrows(ApiError::class.java) { runBlocking { authenticated.me() } }
        assertEquals(40L, limited.retrySeconds)
        enqueue("""{"error":{"message":"No access"}}""", 403)
        val denied = assertThrows(ApiError::class.java) { runBlocking { authenticated.me() } }
        assertEquals("No access", denied.detail)
        assertFalse(expired)
        enqueue("{}", 401)
        assertThrows(ApiError::class.java) { runBlocking { authenticated.me() } }
        assertTrue(expired)
    }
}
