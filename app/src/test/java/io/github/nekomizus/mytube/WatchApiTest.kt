package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WatchApiTest {
    @get:Rule val server = MockWebServer()
    private val api by lazy { Api(Instance.parse(server.url("/").toString()), "secret") }
    private val writer = Viewer(1, "me", setOf("library:read", "downloads:write"))
    private fun video(id: String) = Video(id, id, Channel(null, ""), false)
    private fun reply(json: String) { server.enqueue(MockResponse().setBody(json)) }

    @Test fun disabledOrDeniedNeverSubmitsAndSkippedSponsorLookupMakesNoRequest() = runBlocking {
        val next = video("next")
        for ((viewer, limit) in listOf(writer to 0, writer.copy(scopes = setOf("library:read")) to 1,
                writer.copy(permissions = setOf("watch")) to 1)) {
            api.queueWatch(viewer, "current", next, listOf(video("other")), limit, mutableSetOf())
        }
        assertTrue(api.sponsors("11111111111", false).isEmpty())
        assertTrue(api.sponsors("nv:sm9", true).isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test fun priorityAndPartialBatchRespectCommittedPrefixAndWindow() = runBlocking {
        val submitted = mutableSetOf<String>()
        val ranked = listOf(video("a"), video("b"), video("a"), video("current"),
            video("local").copy(downloaded = true), video("outside"))
        reply("""{"processed":1,"message":"Busy","retry_after":3}""")
        reply("""{"processed":2}""")
        api.queueWatch(writer, "current", video("playlist"), ranked, 5, submitted) { assertEquals(3000L, it) }
        api.queueWatch(writer, "current", video("playlist"), ranked, 5, submitted)
        assertEquals(2, server.requestCount)
        val first = server.takeRequest()
        assertEquals("POST", first.method)
        assertEquals("/api/v1/downloads/batch", first.path)
        val body = JSONObject(first.body.readUtf8())
        assertEquals("up_next", body.getString("mode"))
        assertEquals(listOf("playlist", "a", "b"), body.strings("video_ids"))
        val rest = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("background", rest.getString("mode"))
        assertEquals(listOf("a", "b"), rest.strings("video_ids"))
    }

    @Test fun timedCommentsDoNotUsePostingTime() = runBlocking {
        reply("""{"items":[{"text":"hi","timestamp":1000,"playback_time":0.1},{"timestamp":23}]}""")
        assertEquals(listOf(100L, null), api.comments("nv:sm9", 0).items.map { it.playbackMs })
        reply("""{"items":[{"time":123.45,"text":"hi"}]}""")
        assertEquals(TimedText(123450, "hi"), api.chat("v", 120).single())
    }

    @Test fun selectedFilesNeverForwardMediaTicketsToStats() = runBlocking {
        reply("""{"video":"av1","size":912}""")
        val stats = api.stats("v", Source("https://test/a%20b.mp4?ticket=123", 720),
            Track("https://test/dub.m4a?ticket=456", "en"))
        assertEquals("av1", stats.video)
        assertEquals("/api/v1/videos/v/stats?file=a%20b.mp4&dub=dub.m4a", server.takeRequest().path)
    }

    @Test fun missingTracksDoNotPreventPlayback() = runBlocking {
        reply("""{"sources":[{"url":"/api/v1/media/video/movie.mp4?ticket=signed"}]}""")
        val playback = api.playback("video")
        assertEquals(1, playback.sources.size)
        assertTrue(playback.captions.isEmpty())
        assertTrue(playback.audio.isEmpty())
    }

    @Test fun clipLifecycleUsesOwnerEndpointsAndRevalidatesTheSharedLink() = runBlocking {
        val item = """{"id":"token","video_id":"v","name":"Beat","start_ms":1,"end_ms":101}"""
        reply(item)
        reply("""{"items":[$item]}""")
        reply(item)
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(404))
        val saved = api.saveClip("v", " Beat ", Segment(1, 101))
        assertEquals(saved, api.clips(0).items.single())
        assertEquals(saved, api.openClip(saved.id))
        api.deleteClip(saved.id)
        val failure = runCatching { api.openClip(saved.id) }.exceptionOrNull()
        assertEquals(404, (failure as ApiError).status)
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("/api/v1/clips", create.path)
        assertEquals("Beat", JSONObject(create.body.readUtf8()).getString("name"))
        assertEquals("/api/v1/clips", server.takeRequest().requestUrl?.encodedPath)
        for (method in listOf("GET", "DELETE", "GET")) {
            val request = server.takeRequest()
            assertEquals(method, request.method)
            assertEquals("/api/v1/clips/token", request.path)
        }
    }
}
