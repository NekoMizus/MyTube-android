package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.seekTarget
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class DeviceIntegrationsTest {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val server = MockWebServer()

    private val instance by lazy { Instance.parse(server.url("/tube/").toString()) }
    private val api by lazy { Api(instance, "test-token") }
    private val login by lazy { Login(instance, "test-token", 7) }
    private val files by lazy { DeviceFiles(temporary.root, login.deviceKey!!) }
    private val video = Video("nv:sm9", "Offline", Channel(null, ""), true)

    private fun playback(ticket: String) {
        server.enqueue(MockResponse().setBody(
            """{"sources":[{"url":"/api/v1/media/nv:sm9/original.mp4?ticket=$ticket"}]}"""))
    }

    @Test fun renewsOnlyThroughApiAndOpensOnlyForOriginalLogin() = runBlocking {
        playback("old")
        server.enqueue(MockResponse().setResponseCode(403))
        playback("fresh")
        server.enqueue(MockResponse().setBody("video"))
        files.save(api, video, 0) { _, _ -> }
        for (ticket in listOf("old", "fresh")) {
            val request = server.takeRequest()
            assertEquals("Bearer test-token", request.getHeader("Authorization"))
            assertEquals("/tube/api/v1/videos/nv:sm9/playback", request.path)
            val media = server.takeRequest()
            assertNull(media.getHeader("Authorization"))
            assertEquals("/tube/api/v1/media/nv:sm9/original.mp4?ticket=$ticket", media.path)
        }

        fun restart(login: Login) = DeviceFiles(temporary.root, login.deviceKey!!).read()
        assertEquals("video", restart(login).single().file.readText())
        assertTrue(restart(Login(instance, "other", 8, login.session)).isEmpty())
        assertTrue(restart(Login(Instance.parse(server.url("/other/").toString()), "other", 7, login.session)).isEmpty())
        assertTrue(restart(Login(instance, "test-token", 7)).isEmpty())
        assertTrue(files.remove(video.id))
        assertTrue(restart(login).isEmpty())
    }

    @Test fun insufficientSpaceNeverPublishesPartialFile() = runBlocking {
        playback("large")
        server.enqueue(MockResponse().setBody("short").setHeader("Content-Length", Long.MAX_VALUE))
        val failure = runCatching { files.save(api, video, 0) { _, _ -> } }.exceptionOrNull()
        assertTrue(failure is LowSpace)
        assertFalse(temporary.root.walk().any { it.isFile || it.name.endsWith(".part") })
    }

    @Test fun cancellingAnActiveTransferCleansStaging() = runBlocking {
        playback("slow")
        server.enqueue(MockResponse().setBody("x".repeat(16384)).throttleBody(128, 1, TimeUnit.SECONDS))
        val started = CompletableDeferred<Unit>()
        val job = launch { files.save(api, video, 0) { _, _ -> started.complete(Unit) } }
        withTimeout(5000) { started.await(); job.cancelAndJoin() }
        assertFalse(temporary.root.walk().any { it.isFile || it.name.endsWith(".part") })
    }

    @Test fun previewIsReadOnlyAndDeduplicatesUnreadEvents() = runBlocking {
        val row = """{"id":"a","timestamp":23,"title":"Test","unread":true}"""
        val response = """{"user":7,"videos":[$row,$row,{"unread":false}]}"""
        server.enqueue(MockResponse().setBody(response))
        val current = api.previewUploads(7)
        assertEquals(listOf(Upload("a", 23, "Test")), current)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/tube/api/v1/notifications/inbox", request.path)
        server.enqueue(MockResponse().setBody(response))
        assertTrue(runCatching { api.previewUploads(8) }.exceptionOrNull() is ApiError)
    }

    @Test fun seeksStayInsideVideo() {
        assertEquals(0L, seekTarget(4000, 5000, false))
        assertEquals(5000L, seekTarget(4000, 5000, true))
        assertEquals(10000L, seekTarget(20000, 50000, false))
        assertEquals(30000L, seekTarget(20000, 50000, true))
        assertEquals(0L, seekTarget(12, -1, true))
    }

    @Test fun unavailableReleasesCanBeRetried() = runBlocking {
        assertTrue(checkRelease("1.0.0") { throw ApiError(503) }.contains("Try again"))
        assertEquals("Up to date", checkRelease("1.0.0") { JSONObject().put("tag_name", "v1.0.0") })
    }

    @Test fun comparesNumericStableTagsWithoutDowngrading() {
        fun status(version: String, tag: String, preview: Boolean = false) = releaseStatus(version,
            JSONObject().put("tag_name", tag).put("prerelease", preview))
        assertEquals("Up to date", status("1.2.3", "v1.2.3"))
        assertTrue(status("1.2.3", "v1.10.0").startsWith("Update available"))
        assertTrue(status("1.2.3", "v1.0.0").startsWith("Ahead"))
        assertTrue(status("1.2.3-dev", "v1.0.0").startsWith("Development"))
        assertEquals("No stable release found", status("1.2.3", "v2.0.0", true))
        assertEquals("Unrecognized release version", status("1.2.3", "v2.0.0-beta"))
    }
}
