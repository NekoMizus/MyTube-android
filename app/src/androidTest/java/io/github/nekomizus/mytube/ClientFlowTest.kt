package io.github.nekomizus.mytube

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nekomizus.mytube.data.SessionStore
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run on a disposable emulator with an unconfigured debug install. All requests stay on loopback. */
@RunWith(AndroidJUnit4::class)
class ClientFlowTest {
    @get:Rule(order = 0) val server = MockWebServer()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    private val token = "ms_" + "t".repeat(43)
    @Volatile private var revoked = false
    @Volatile private var expired = false

    private fun waitFor(label: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(label: String) = compose.onNode(hasText(label) and hasClickAction()).performClick()

    private fun enterAddress(port: Int) {
        waitFor("Connect to MyTube")
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("127.0.0.1")
        fields[1].performTextReplacement(port.toString())
        fields[1].performImeAction()
        waitFor("Username")
        compose.onNodeWithText("http://127.0.0.1:$port").assertExists()
    }

    private fun changeInstance() {
        tap("You")
        waitFor("History")
        compose.waitUntil(10000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().size == 1 }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Change instance"))
        tap("Change instance")
    }

    private fun confirmSignOut() {
        compose.onNode(hasText("Sign out") and hasAnyAncestor(isDialog())).performClick()
        waitFor("Connect to MyTube")
    }

    @Test fun appTokenIsBoundToTheChosenPortAndRemovedLocally() {
        val info = """{"server":"MyTube","version":"1.3.0","api_version":"v1","providers":["nico"],"signup":"closed"}"""
        val secondAddress = "http://127.0.0.1:${server.port}"
        val firstAddress = MockWebServer().use { first ->
            first.start()
            first.enqueue(MockResponse().setBody(info))
            enterAddress(first.port)
            assertNull(first.takeRequest().getHeader("Authorization"))
            compose.onNodeWithContentDescription("Back").performClick()
            "http://127.0.0.1:${first.port}"
        }

        server.enqueue(MockResponse().setBody(info))
        server.enqueue(MockResponse().setBody("""{"id":2,"username":"Reader","scopes":["library:read"]}"""))
        server.enqueue(MockResponse().setBody("""{"items":[{"id":"nv:sm9","title":"Read only",
            "channel":{"name":"Studio"},"downloaded":true}]}"""))
        enterAddress(server.port)
        compose.onNodeWithText("Use app token").performScrollTo().performClick()
        val tokenField = compose.onNode(hasSetTextAction())
        tokenField.performTextReplacement("mt_short")
        tokenField.performImeAction()
        waitFor("Enter a MyTube app token beginning with mt_.")
        val appToken = "mt_" + "x".repeat(43)
        tokenField.performTextReplacement(appToken)
        tokenField.performImeAction()
        waitFor("Read only")
        assertNull(server.takeRequest().getHeader("Authorization"))
        for (path in listOf("/api/v1/me", "/api/v1/videos")) {
            val request = server.takeRequest()
            assertEquals(path, request.requestUrl?.encodedPath)
            assertEquals("Bearer $appToken", request.getHeader("Authorization"))
        }
        val store = SessionStore(compose.activity)
        assertEquals(secondAddress, store.load()?.instance?.address)
        compose.onNodeWithContentDescription("Downloads").assertDoesNotExist()
        changeInstance()
        compose.onNodeWithText("This removes the token", substring = true).assertExists()
        confirmSignOut()
        assertNull(store.load())
        assertEquals(3, server.requestCount)
        assertEquals(listOf(secondAddress, firstAddress), store.recent.take(2))

        compose.onNodeWithContentDescription("Recent instances").performClick()
        compose.onNodeWithContentDescription("Forget $firstAddress").performClick()
        compose.waitUntil(5000) { firstAddress !in store.recent }
        assertTrue(secondAddress in store.recent)
    }

    @Test fun customPortSignInSearchAndSignOut() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath
                val auth = request.getHeader("Authorization")
                val response = MockResponse().setHeader("Content-Type", "application/json")
                if (path in listOf("/api/v1/info", "/api/v1/auth/login")) {
                    if (auth != null) return response.setResponseCode(400)
                } else if (auth != "Bearer $token" || expired) {
                    return response.setResponseCode(401)
                }
                return when (path) {
                    "/api/v1/info" -> response.setBody(
                        """{"server":"MyTube","version":"1.3.0","api_version":"v1","providers":["nico"],"signup":"closed"}"""
                    )
                    "/api/v1/auth/login" -> response.setBody("""{"token":"$token"}""")
                    "/api/v1/me" -> response.setBody("""{"id":1,"username":"viewer","scopes":["library:read","session"]}""")
                    "/api/v1/videos" -> response.setBody("""{"items":[{"id":"nv:sm9","title":"First video",
                        "channel":{"name":"Studio"},"downloaded":true}]}""")
                    "/api/v1/search" -> response.setBody("""{"items":[]}""")
                    "/api/v1/auth/logout" -> {
                        revoked = request.method == "POST"
                        response.setResponseCode(204)
                    }
                    else -> response.setResponseCode(404)
                }
            }
        }

        enterAddress(server.port)
        val fields = compose.onAllNodes(hasSetTextAction())
        fun login() {
            fields[0].performTextReplacement("viewer")
            fields[1].performTextReplacement("test-only password")
            fields[1].performImeAction()
            waitFor("First video")
        }
        login()
        val store = SessionStore(compose.activity)
        assertEquals(token, store.load()?.token)
        val persisted = File(compose.activity.noBackupFilesDir, "session").readBytes().decodeToString()
        assertFalse(persisted.contains(token))
        assertFalse(persisted.contains("test-only password"))
        compose.activityRule.scenario.recreate()
        waitFor("First video")
        compose.onNodeWithContentDescription("Downloads").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search").performClick()
        waitFor("Search MyTube")
        fields[0].performTextInput("local")
        fields[0].performImeAction()
        waitFor("No results")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("First video")
        changeInstance()
        compose.onNodeWithText("Sign out of this instance and connect to another one?").assertExists()
        confirmSignOut()
        assertTrue(revoked)
        assertNull(store.load())

        compose.onNodeWithText("Connect").performScrollTo().performClick()
        waitFor("Username")
        login()
        expired = true
        tap("Shorts")
        waitFor("Your session expired or was revoked. Sign in again.")
        assertNull(store.load())
    }

    @Test fun importsCreatorsAndStopsAfterTheAcceptedBatchPrefix() {
        val youtube = "UCaaaaaaaaaaaaaaaaaaaaaa"
        val nico = "https://www.nicovideo.jp/user/42"
        val requests = CopyOnWriteArrayList<JSONObject>()
        val batches = CopyOnWriteArrayList<JSONObject>()
        val video = """{"id":"11111111111","title":"First upload","channel":{"id":"$youtube"},"downloaded":false}"""
        val short = """{"id":"22222222222","title":"A short","channel":{"id":"$youtube"},"is_short":true,"downloaded":false}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val response = MockResponse()
                val path = url.encodedPath.removePrefix("/api/v1/")
                return response.setBody(when (path) {
                    "info" -> """{"server":"MyTube","version":"1.3","api_version":"v1","providers":["nico","youtube"],"signup":"closed"}"""
                    "me" -> """{"id":1,"username":"viewer","scopes":["library:read","downloads:write"]}"""
                    "videos", "channels", "channels/nv:42/videos" -> """{"items":[]}"""
                    "channels/nv:42" -> """{"id":"nv:42","name":"Nico creator"}"""
                    "channels/$youtube" -> """{"id":"$youtube","name":"Studio","layout":"combined","sources":[
                        {"id":"$youtube","name":"Studio","handle":"@studio"},{"id":"nv:42","name":"Other"}]}"""
                    "channels/$youtube/videos" -> if (url.queryParameter("offset") == "0")
                        """{"items":[$video,$video],"pagination":{"offset":0,"more":true}}"""
                        else """{"items":[$short]}"""
                    "channels/$youtube/playlists" -> """{"items":[{"id":"ytPL123","title":"Series","imported":false}]}"""
                    "downloads" -> {
                        val job = JSONObject(request.body.readUtf8())
                        requests.add(job)
                        val id = if (job.optString("channel") in listOf(nico, "nv:42")) "nv:42" else youtube
                        if (job.optString("kind") == "subtitles" && requests.count { it.optString("kind") == "subtitles" } > 1) {
                            """{"cached":true,"result":{"video_id":"11111111111"}}"""
                        } else if (job.optString("kind") == "subtitles" || job.optString("channel") == "@studio") {
                            response.setResponseCode(202).setHeader("Retry-After", "1")
                            """{"id":${if (job.optString("kind") == "subtitles") 8 else 7}}"""
                        } else """{"cached":true,"result":{"channel_id":"$id"}}"""
                    }
                    "jobs/7" -> """{"id":7,"kind":"channel","state":"done","result":{"channel_id":"$youtube"}}"""
                    "jobs/8" -> """{"id":8,"kind":"subtitles","state":"failed","error":{"message":"No such track"}}"""
                    "downloads/batch" -> {
                        batches.add(JSONObject(request.body.readUtf8()))
                        """{"processed":1,"retry_after":60,"message":"Full"}"""
                    }
                    "jobs/availability" -> if (batches.isEmpty()) """{"user":1,"videos":{}}"""
                        else """{"user":1,"videos":{"11111111111":"queued"}}"""
                    "jobs" -> """{"items":[{"id":9,"kind":"video","video_id":"11111111111","state":"queued"}]}"""
                    else -> return response.setResponseCode(404)
                })
            }
        }

        fun icon(description: String) = compose.onNodeWithContentDescription(description).performClick()
        fun add(target: String) {
            waitFor("Subscription uploads")
            icon("Add a channel")
            compose.onNode(hasSetTextAction()).performTextReplacement(target)
            tap("Add a channel")
            waitFor("Select videos")
        }
        fun refresh(label: String, source: String? = null) {
            val count = requests.size
            icon("Channel actions")
            tap(label)
            if (source != null) tap(source)
            compose.waitUntil(5000) { requests.size > count && compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        }
        enterAddress(server.port)
        compose.onNodeWithText("Use app token").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("mt_" + "t".repeat(43))
        compose.onNode(hasSetTextAction()).performImeAction()
        waitFor("Channels")
        tap("Channels")
        add(nico)
        waitFor("Nico creator")
        refresh("Update metadata")
        refresh("Update video list")
        icon("Back")
        add("@studio")
        refresh("Update metadata", "YouTube · Studio · @studio")
        refresh("Update video list", "Nico · Other · nv:42")
        tap("Playlists")
        waitFor("Import playlist")
        tap("Get playlists")
        tap("YouTube · Studio · @studio")
        compose.waitUntil(5000) { requests.size == 7 }
        tap("Shorts")
        tap("Get Shorts")
        compose.waitUntil(5000) { requests.size == 8 }
        assertEquals(listOf("add","metadata","videos","add","metadata","videos","playlists","shorts"),
            requests.map { it.getString("action") })
        assertTrue(requests.all { it.getString("kind") == "channel" })
        assertEquals(nico, requests[0].getString("channel"))
        assertEquals("@studio", requests[3].getString("channel"))
        assertEquals(youtube, requests[4].getString("channel"))
        assertEquals("nv:42", requests[5].getString("channel"))
        assertTrue(batches.isEmpty())

        tap("Download all")
        waitFor("2 missing videos")
        tap("Cancel")
        tap("Select videos")
        icon("Select all in this tab")
        waitFor("1 selected")
        tap("Videos")
        tap("Latest")
        tap("Popular")
        icon("Select all in this tab")
        waitFor("2 selected")
        compose.activityRule.scenario.recreate()
        waitFor("2 selected")
        icon("Download selected")
        waitFor("2 missing videos")
        tap("Download to server")
        waitFor("Processed 1 of 2")
        tap("Stop submitting")
        waitFor("1 selected")
        icon("Downloads")
        waitFor("video · Queued")
        icon("Back")
        waitFor("1 selected")
        icon("Exit selection")
        compose.onNodeWithContentDescription("More options").performScrollTo().performClick()
        tap("Update video assets")
        compose.onNodeWithText("Update comments").assertDoesNotExist()
        tap("Get subtitles")
        compose.onNode(hasSetTextAction()).performTextReplacement("es")
        tap("Get subtitles")
        waitFor("No such track")
        tap("Retry")
        compose.waitUntil(5000) { requests.size == 10 && compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        assertEquals("es", requests.last().getString("language"))
        assertEquals("""["11111111111","22222222222"]""", batches.single().getJSONArray("video_ids").toString())
        icon("Back")
        waitFor("Subscription uploads")
        changeInstance()
        confirmSignOut()
    }
}
