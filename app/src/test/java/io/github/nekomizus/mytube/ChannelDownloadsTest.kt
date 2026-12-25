package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.ui.reviewDownloads
import io.github.nekomizus.mytube.ui.visible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChannelDownloadsTest {
    @get:Rule val server = MockWebServer()
    private val api by lazy { Api(Instance.parse(server.url("/").toString()), "test") }
    private val viewer = Viewer(1, "user", setOf("library:read", "downloads:write"))
    private val providers = listOf("nico", "youtube")
    private val youtube = "UCaaaaaaaaaaaaaaaaaaaaaa"

    private fun reply(json: String, code: Int = 200, retry: Int = 2) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(json).setHeader("Retry-After", retry))
    }

    private fun body(): JSONObject {
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer test", request.getHeader("Authorization"))
        return JSONObject(request.body.readUtf8())
    }

    @Test fun channelAndPlaylistResultsUseOnlyTheSignedInServerAndRespectRetryHeaders() = runBlocking {
        reply("""{"id":31,"url":"https://example.org/leak"}""", 202, 3)
        reply("""{"id":31,"kind":"channel","state":"running","progress":{"stage":"Saving","completed":2,"total":3}}""", retry = 7)
        reply("""{"id":31,"kind":"channel","state":"done","result":{"channel_id":"$youtube"}}""")
        val ticket = api.submit(addChannel(" @example "))
        val waits = mutableListOf<Long>()
        val states = mutableListOf<Job>()
        assertEquals(youtube, api.follow(ticket, { waits += it }) { states += it })
        assertEquals(listOf(3000L, 7000L), waits)
        assertEquals("Saving · 2 / 3", states.first().progress)
        val channel = body()
        assertEquals("channel", channel.getString("kind"))
        assertEquals("@example", channel.getString("channel"))
        assertEquals("add", channel.getString("action"))
        repeat(2) { assertEquals("/api/v1/jobs/31", server.takeRequest().path) }

        val url = "https://www.nicovideo.jp/user/419948"
        reply("""{"cached":true,"result":{"channel_id":"nv:419948"}}""")
        assertEquals("nv:419948", api.follow(api.submit(addChannel(url))) { fail() })
        assertEquals(url, body().getString("channel"))
        assertEquals("nv:ch123", addChannel("ch123").target)
        assertEquals("nv:419948", addChannel("419948").target)
        reply("""{"cached":true,"result":{"id":"ytPL1"}}""")
        val list = api.submit(DownloadRequest("playlist", "ytPL1", "discover"))
        assertEquals("ytPL1", list.resultId)
        assertEquals("ytPL1", body().getString("playlist_id"))
    }

    @Test fun sessionFiltersOtherCreatorsAndOrdersTheEntireMergedSnapshot() = runBlocking {
        reply("""{"id":"$youtube","name":"Test","layout":"tabs","sources":[
            {"id":"$youtube","name":"One"},{"id":"nv:1","name":"Two"}]}""")
        val channel = api.channel(youtube)
        assertEquals("tabs", channel.layout)
        assertEquals(2, channel.sources.size)
        reply("""{"videos":[
            {"id":"b","channel_id":"nv:1","upload_date":"20220102","view_count":2},
            {"id":"a","channel_id":"$youtube","timestamp":100,"view_count":5},
            {"id":"a","channel_id":"$youtube","timestamp":100,"view_count":5,"local":true},
            {"id":"s","channel_id":"$youtube","timestamp":200,"is_short":true},
            {"id":"other","channel_id":"nv:invalid","view_count":500}]}""")
        val uploads = api.channelUploads(channel, viewer.copy(scopes = viewer.scopes + "session"), youtube).videos
        server.takeRequest()
        assertEquals("/api/v1/home?channel=$youtube", server.takeRequest().path)
        val orders = sortedUploads(uploads)
        assertEquals(listOf("b", "s", "a"), orders.getValue(UploadSort.LATEST).map { it.id })
        assertEquals(listOf("a","s","b"), orders.getValue(UploadSort.OLDEST).map { it.id })
        assertEquals(listOf("a","b","s"), orders.getValue(UploadSort.POPULAR).map { it.id })
        assertEquals(listOf("b","s"), reviewDownloads(uploads, null, emptyMap(), providers).ids)
        assertEquals(listOf("s"), reviewDownloads(uploads, setOf("a","s"), emptyMap(), providers).ids)
        assertTrue(uploads.single { it.id == "s" }.short)
    }

    @Test fun scopedTokenReadsUnloadedPagesAndDirectoryWithoutUsingHome() = runBlocking {
        val item = """{"id":"11111111111","title":"1","channel":{"id":"$youtube"},"downloaded":false}"""
        val other = item.replace("11111111111","22222222222")
        reply("""{"items":[$item,$item],"pagination":{"offset":0,"more":true}}""")
        reply("""{"items":[$other]}""")
        val list = api.channelUploads(Channel(youtube, "Test"), viewer, youtube).videos
        assertEquals(listOf("11111111111","22222222222"), list.map { it.id })
        for (offset in listOf("0", "2")) {
            val url = server.takeRequest().requestUrl!!
            assertEquals("/api/v1/channels/$youtube/videos", url.encodedPath)
            assertEquals(offset, url.queryParameter("offset"))
        }
        reply("""{"items":[{"id":"nv1","title":"Nico","imported":false},{"id":"nv2","title":"Saved","imported":true}]}""")
        assertEquals(listOf(false,true), api.creatorPlaylists(youtube, "nv:1", 0).items.map { it.imported })
        assertEquals("nv:1", server.takeRequest().requestUrl!!.queryParameter("source"))
    }

    @Test fun chunksResumeAtCommittedPrefixUntilAHardLimit() = runBlocking {
        val ids = (1..510).map { "nv:sm$it" }
        reply("""{"processed":250}""")
        reply("""{"processed":4,"retry_after":7,"message":"Busy"}""")
        reply("""{"processed":0,"retry_after":3}""")
        reply("""{"processed":1,"message":"Daily limit"}""")
        val waits = mutableListOf<Long>()
        val results = mutableListOf<BatchProgress>()
        api.queueBatch(viewer, ids, wait = { waits += it }) { results += it }
        assertEquals(listOf(7000L,3000L), waits)
        assertEquals(listOf(250,254,254,255), results.map { it.processed })
        assertEquals("Daily limit", results.last().message)
        for (index in listOf(0,250,254,254)) {
            val body = body()
            assertEquals("normal", body.getString("mode"))
            assertEquals(ids.drop(index).take(250), body.strings("video_ids"))
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun stoppingBetweenBatchesRetainsAcceptedJobs() = runBlocking {
        reply("""{"processed":1,"retry_after":60}""")
        var count = 0
        val error = runCatching {
            api.queueBatch(viewer, listOf("a","b"), wait = { throw CancellationException() }) { count = it.processed }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(1, count)
        assertEquals(1, server.requestCount)
    }

    @Test fun deniedScopesAndMissingProvidersDoNotSubmit() = runBlocking {
        for (denied in listOf(viewer.copy(permissions = setOf("watch")), viewer.copy(scopes = setOf("library:read")))) {
            assertFalse(addChannel("@creator").allowed(denied, providers))
            assertTrue(api.availability(denied).isEmpty())
            assertTrue(runCatching { api.queueBatch(denied, listOf("v")) }.isFailure)
        }
        assertFalse(addChannel("https://ch.nicovideo.jp/ch123/video").allowed(viewer, listOf("youtube")))
        assertFalse(DownloadRequest("channel", "nv:1", "shorts").allowed(viewer, providers))
        assertFalse(DownloadRequest("channel", "nv:ch1", "playlists").allowed(viewer, providers))
        val comments = DownloadRequest("comments", "nv:sm9")
        assertFalse(comments.allowed(viewer, providers))
        val reader = viewer.copy(scopes = viewer.scopes + "comments:read")
        assertTrue(comments.allowed(reader, providers))
        assertFalse(comments.allowed(reader.copy(permissions = setOf("watch","download")), providers))
        assertEquals(0, server.requestCount)
    }

    @Test fun subtitleFailureKeepsTheServerMessageAndLanguage() = runBlocking {
        val request = DownloadRequest("subtitles", "nv:sm9", language = "pt-BR")
        assertTrue(request.allowed(viewer, providers))
        for (invalid in listOf("all","es,fr","z","")) assertFalse(validLanguage(invalid))
        reply("""{"id":9}""", 202)
        reply("""{"id":9,"kind":"subtitles","state":"failed","error":{"message":"Missing track"}}""")
        val failure = runCatching { api.follow(api.submit(request), {}) {} }.exceptionOrNull()
        assertEquals("Missing track", (failure as ApiError).detail)
        assertEquals("pt-BR", body().getString("language"))
    }

    @Test fun indicatorPreferencesOnlyFilterPresentation() {
        for (state in MediaState.entries) {
            assertTrue(state.visible("both"))
            assertFalse(state.visible("disabled"))
            assertEquals(state == MediaState.READY, state.visible("downloaded"))
            assertEquals(state != MediaState.READY, state.visible("undownloaded"))
        }
    }

    @Test fun localFilesWinOverStaleJobReports() = runBlocking {
        reply("""{"user":1,"videos":{"q":"queued","r":"running","f":"failed","d":"downloaded"}}""")
        val states = api.availability(viewer)
        val items = listOf("m","q","r","f","d").map { Video(it, it, Channel(null,""), false) }
        assertEquals(MediaState.entries.toList(), items.map { it.mediaState(states) })
        assertEquals(MediaState.READY, items[3].copy(downloaded = true).mediaState(states))
        assertEquals(listOf("m","q","r","f"), reviewDownloads(items, null, states, providers).ids)
        assertEquals("/api/v1/jobs/availability", server.takeRequest().path)
    }
}
