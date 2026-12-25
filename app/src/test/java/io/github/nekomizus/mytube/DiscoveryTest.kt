package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DiscoveryTest {
    @get:Rule val server = MockWebServer()
    private val api by lazy { Api(Instance.parse(server.url("/").toString()), "test") }
    private val viewer = Viewer(1, "viewer", setOf("session", "library:read"))

    @Test fun topicHistoryAndExplicitOrderAreAppliedBeforePaging() {
        val signals = Signals(listOf("watched"), emptySet(), setOf("channel"), emptySet(), emptyMap())
        fun item(id: String, views: Long, day: String, topic: String = "Film") = Candidate(
            Video(id, id, Channel("channel", "Studio"), true, views = views, uploadDate = day),
            JSONObject().put("topic", topic))
        val ranked = listOf(item("watched", 100, "20240301"), item("popular", 99, "20230101"),
            item("other", 70, "20230301", "Music"), item("hidden", 50, "20230302"), item("new", 10, "20240201"))
        val blocks = JSONObject("""{"block_subscriptions":{"label":"Subscribed","mode":"home"}}""")
        fun feed(order: HomeOrder) = homeFeed(ranked, blocks, signals, setOf("hidden"), "Film", order, true)
        val ids = listOf("popular", "new")
        assertEquals(ids, feed(HomeOrder.RANKED).blocks.single().items.map { it.id })
        assertTrue(feed(HomeOrder.RANKED).regular.isEmpty())
        assertEquals(ids, feed(HomeOrder.VIEWS).regular.map { it.id })
        assertEquals(ids.reversed(), feed(HomeOrder.UPLOAD_DATE).regular.map { it.id })
        assertEquals("watched", homeFeed(ranked, blocks, signals.copy(history = emptyList()), emptySet(),
            null, HomeOrder.VIEWS, true).regular.first().id)
    }

    @Test fun filteredPagesKeepOriginalOffsetsEvenWithMissingRowsAndPreviews() = runBlocking {
        val ids = List(49) { "item$it" }
        val first = Video("item0", "Saved", Channel(null, ""), false)
        val last = first.copy(id = ids.last(), short = true)
        val offsets = mutableListOf<Int>()
        for (id in listOf(ids.first(),ids[24],ids.last())) {
            server.enqueue(MockResponse().setBody("""{"items":[{"requested_id":"$id","video":null}]}"""))
        }
        val page = matchingPage(0, MediaFilter.SHORTS) {
            offsets += it
            api.resolve(ids, it, mapOf(first.id to first, last.id to last))
        }
        assertEquals(listOf(0,24,48), offsets)
        assertEquals(listOf(last), page.items)
        assertNull(page.next)
        assertTrue(MediaFilter.VIDEOS.accepts(first))
        assertFalse(MediaFilter.VIDEOS.accepts(last))
        repeat(3) { server.takeRequest() }
        for (filter in MediaFilter.entries) {
            server.enqueue(MockResponse().setBody("""{"items":[]}"""))
            api.videos(24, Filter.DOWNLOADED, filter.short)
            val url = server.takeRequest().requestUrl!!
            assertEquals("24", url.queryParameter("offset"))
            assertEquals("true", url.queryParameter("downloaded"))
            assertEquals(filter.short?.toString(), url.queryParameter("short"))
        }
    }

    @Test fun patchLeavesUnchangedModesRevertedValuesAndDisabledRulesAlone() {
        val original = JSONObject("""{"display":{"availability":"both"},"rules":{
            "infinite_scroll":{"enabled":true,"value":1,"minimum":0,"maximum":1},
            "locked":{"enabled":false,"value":0},
            "block":{"enabled":true,"value":1,"minimum":0,"maximum":1,"mode":"home","modes":{"home":"","popular":""}}
        }}""")
        val drafts = mapOf("infinite_scroll" to JSONObject("""{"value":1}"""),
            "locked" to JSONObject("""{"value":1}"""), "block" to JSONObject("""{"value":1,"mode":"home"}"""))
        assertEquals(0, recommendationPatch(original, drafts, "both").length())
        drafts.getValue("block").put("mode", "popular")
        val patch = recommendationPatch(original, drafts, "disabled")
        assertEquals("""{"block":{"mode":"popular"}}""", patch.getJSONObject("rules").toString())
        assertEquals("""{"availability":"disabled"}""", patch.getJSONObject("display").toString())
        drafts.getValue("infinite_scroll").put("value", 2)
        assertTrue(runCatching { recommendationPatch(original, drafts, null) }.isFailure)
    }

    @Test fun duplicateReportsUseSavedPagesOfTheSameKindAndRequireAViewerSession() = runBlocking {
        val scoped = viewer.copy(scopes = setOf("library:read"))
        assertTrue(runCatching { api.savedPages(scoped, ReportKind.CHANNEL) }.isFailure)
        server.enqueue(MockResponse().setBody("""{"channels":[{"channel_id":"a","channel":"A"},
            {"channel_id":"b","channel":"B","uploader_id":"@studio"},{"channel":"unknown"}]}"""))
        val (a, b) = api.savedPages(viewer, ReportKind.CHANNEL)
        assertTrue(b.matches("@Studio"))
        assertEquals("/api/v1/navigation", server.takeRequest().path)
        assertTrue(runCatching { api.report(viewer, a, a) }.isFailure)
        assertTrue(runCatching { api.report(viewer, a, b.copy(kind = ReportKind.VIDEO)) }.isFailure)
        assertTrue(runCatching { api.report(scoped, a, b) }.isFailure)
        assertEquals(1, server.requestCount)
        for (reported in listOf(true, false)) {
            server.enqueue(MockResponse().setBody("""{"reported":$reported}"""))
            assertEquals(reported, api.report(viewer, a, b))
            val request = server.takeRequest()
            assertEquals("/api/v1/duplicates", request.path)
            assertEquals("POST", request.method)
            val body = JSONObject(request.body.readUtf8())
            assertEquals("channel", body.getString("kind"))
            assertEquals("a", body.getString("first_id"))
            assertEquals("b", body.getString("second_id"))
        }
    }

    @Test fun originalChannelAndWatchLinksResolveWithoutChangingThePlayingUpload() = runBlocking {
        val instance = api.instance
        assertEquals("old", instance.channelLink(server.url("/?channel=old").toString()))
        assertNull(instance.channelLink(server.url("/?channel=..").toString()))
        assertEquals("@studio", instance.channelLink("https://www.youtube.com/@studio/videos"))
        assertEquals("nv:42", instance.channelLink("https://www.nicovideo.jp/user/42"))
        val sources = listOf(Channel("main","Studio"), Channel("old","Other"))
        server.enqueue(MockResponse().setBody("""{"videos":[{"id":"a","channel_id":"old"}],"channel":"main","source":"old"}"""))
        val uploads = api.channelUploads(sources.first().copy(sources = sources), viewer, "@studio")
        assertEquals("old", uploads.source)
        assertEquals("@studio", server.takeRequest().requestUrl!!.queryParameter("channel"))
        server.enqueue(MockResponse().setBody("""{"video":{"id":"kept","title":"First","local":true},
            "alternates":[{"id":"old","title":"Other","description":"Earlier","tags":["Demo"],"like_count":25}],
            "related":[],"settings":{"weights":{}}}"""))
        val snapshot = api.snapshot("watch", "old")
        assertEquals("kept", snapshot.current?.id)
        assertEquals("kept", snapshot.aliases.video("old"))
        assertEquals(listOf("kept","old"), snapshot.uploads.map { it.video.id })
        val alternate = snapshot.uploads.last()
        assertEquals("Earlier", alternate.video.description)
        assertEquals(listOf("Demo"), alternate.tags)
        assertEquals(25L, alternate.likes)
    }
}
