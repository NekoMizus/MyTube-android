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
        // Bring the whole account section above the bottom bar and any transient messages.
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Sign out"))
        compose.onNodeWithText("Sign out").performScrollTo()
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
        val me = """{"id":1,"admin":true,"username":"Reader","scopes":["library:read"]}"""
        server.enqueue(MockResponse().setBody(me))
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
        server.enqueue(MockResponse().setBody(me))
        tap("You")
        waitFor("Settings")
        tap("Settings")
        waitFor("Appearance")
        for (entry in listOf("App tokens", "Change password", "Server administration", "Download queue"))
            compose.onNodeWithText(entry).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        changeInstance()
        compose.onNodeWithText("This removes the token", substring = true).assertExists()
        confirmSignOut()
        assertNull(store.load())
        assertEquals(4, server.requestCount)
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

    @Test fun playlistChangesReloadConflictsAndKeepDuplicateEntriesAcrossPages() {
        val orders = CopyOnWriteArrayList<JSONObject>()
        val copied = CopyOnWriteArrayList<String>()
        val storage = CopyOnWriteArrayList<String>()
        val refreshes = CopyOnWriteArrayList<String>()
        val media = "11111111111"
        val row = """{"id":"$media","title":"Repeat","channel":{"name":"Studio"},"downloaded":false"""
        val card = """{"id":"$media","title":"Repeat","local":false"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val response = MockResponse()
                val revision = if (orders.isEmpty()) 1 else 2
                val header = """"id":"ytPL1","title":"Demo queue","total":2,"revision":$revision,"source":"yt","can_set_default":true"""
                return response.setBody(when (url.encodedPath.removePrefix("/api/v1/")) {
                    "info" -> """{"server":"MyTube","version":"1.5","api_version":"v1","providers":["youtube"],"signup":"closed"}"""
                    "auth/login" -> """{"token":"$token"}"""
                    "auth/logout" -> return response.setResponseCode(204)
                    "me" -> """{"id":1,"username":"admin","admin":true,"scopes":["library:read","session","playlists:write","downloads:write"]}"""
                    "playlists" -> """{"items":[]}"""
                    "downloads" -> {
                        val body = JSONObject(request.body.readUtf8())
                        refreshes.add(body.getString("action"))
                        """{"cached":true,"result":{"id":"${body.getString("playlist_id")}"}}"""
                    }
                    "playlists/ytPL1" -> if (url.queryParameter("offset") == "0")
                        """{$header,"items":[$row,"entry_id":7}],"pagination":{"offset":0,"more":true}}"""
                        else """{$header,"items":[$row,"entry_id":9}]}"""
                    "playlists/ytPL1/snapshot" -> """{$header,"shared_order":[7,9],"playback_order":[7,9],
                        "items":[$card,"entry_id":7},$card,"entry_id":9}]}"""
                    "playlists/ytPL1/order" -> {
                        orders.add(JSONObject(request.body.readUtf8()))
                        return response.setResponseCode(if (orders.size == 1) 409 else 204)
                    }
                    "me/playlists" -> """{"playlists":[{"id":"local-1","title":"Destination"}]}"""
                    "playlists/local-1/items" -> {
                        copied.add(JSONObject(request.body.readUtf8()).getJSONArray("video_ids").toString())
                        """{"entry_ids":[31,32]}"""
                    }
                    "admin/storage/selection/options" -> """{"total":1,"current":0,"locations":[{"id":3,"label":"Archive"}]}"""
                    "jobs/17" -> """{"id":17,"kind":"storage","state":"done","result":{"processed":1}}"""
                    "admin/storage/selection" -> {
                        storage.add(JSONObject(request.body.readUtf8()).getJSONArray("video_ids").toString())
                        """{"id":17}"""
                    }
                    "videos/$media" -> "$row}"
                    "jobs/availability" -> """{"user":1,"videos":{}}"""
                    else -> return response.setResponseCode(404)
                })
            }
        }

        fun icon(label: String) {
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription(label).performClick()
        }
        fun choose(label: String) {
            waitFor(label)
            tap(label)
        }
        enterAddress(server.port)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("admin")
        fields[1].performTextReplacement("test password")
        fields[1].performImeAction()
        choose("Playlists")
        icon("Import playlist")
        compose.onNode(hasSetTextAction()).performTextReplacement("https://youtube.com/playlist?list=PL1")
        tap("Import playlist")
        for (label in listOf("Update metadata", "Update video list")) {
            icon("Playlist actions")
            choose(label)
            compose.waitUntil(5000) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        }
        assertEquals(listOf("discover", "metadata", "videos"), refreshes)
        choose("Order")
        icon("Move down from position 1")
        waitFor("Custom order")
        tap("Save order")
        waitFor("This playlist changed. Review the latest order and make your changes again.")
        waitFor("1 · Original position 1")
        icon("Move up from position 2")
        waitFor("1 · Original position 2")
        compose.activityRule.scenario.recreate()
        waitFor("Custom order")
        tap("Save order")
        waitFor("Play all")
        assertEquals(listOf(1,2), orders.map { it.getInt("revision") })
        assertTrue(orders.all { it.getString("scope") == "mine" && it.getJSONArray("entries").toString() == "[9,7]" })

        choose("Select videos")
        compose.onAllNodes(hasText("Repeat") and isToggleable())[0].performClick()
        waitFor("1 selected")
        compose.onAllNodes(hasText("Repeat") and isToggleable())[1].performClick()
        waitFor("2 selected")
        icon("Selection actions")
        choose("Copy to playlist")
        choose("Destination")
        choose("Select videos")
        assertEquals("""["$media","$media"]""", copied.single())
        icon("Selection actions")
        choose("Select all entries")
        waitFor("2 selected")
        icon("Selection actions")
        choose("Set storage")
        choose("Archive")
        tap("Set storage")
        waitFor("Storage updated for 1 video.")
        choose("Complete")
        choose("Play all")
        assertEquals("""["$media"]""", storage.single())
        waitFor("1 of 2")
        choose("Skip")
        waitFor("2 of 2")
        waitFor("End of playlist")
        icon("Previous in playlist")
        waitFor("1 of 2")
        icon("Playlist queue")
        waitFor("Close queue")
        compose.onAllNodes(hasText("Repeat") and hasAnyAncestor(isDialog()))[1].performClick()
        waitFor("2 of 2")
        icon("Back")
        waitFor("Play all")
        icon("Back")
        waitFor("No playlists yet")
        changeInstance()
        confirmSignOut()
    }

    @Test fun autoplaySeesLatePagesAndLeavingAPendingDownloadKeepsTheNewEntry() = playAcrossPages(true)

    @Test fun aReadOnlyTokenCanSkipButCannotDownloadTheNextEntry() = playAcrossPages(false)

    private fun playAcrossPages(canDownload: Boolean) {
        val opened = java.util.concurrent.CountDownLatch(1)
        val status = java.util.concurrent.atomic.AtomicReference("running")
        val downloads = CopyOnWriteArrayList<String>()
        val first = """{"id":"first","title":"First","entry_id":7,"channel":{},"downloaded":true}"""
        val second = """{"id":"second","title":"Second","entry_id":8,"channel":{},"downloaded":false}"""
        val last = """{"id":"last","title":"Last","entry_id":9,"channel":{},"downloaded":false}"""
        val header = """"id":"local-1","title":"Late pages","total":3,"revision":2"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = MockResponse()
                val url = request.requestUrl!!
                return response.setBody(when (url.encodedPath.removePrefix("/api/v1/")) {
                    "info" -> """{"server":"MyTube","version":"1.5","api_version":"v1","providers":["youtube"],"signup":"closed"}"""
                    "me" -> if (canDownload) """{"id":1,"username":"viewer","scopes":["library:read","downloads:write"]}"""
                        else """{"id":1,"username":"viewer","scopes":["library:read"]}"""
                    "videos" -> """{"items":[]}"""
                    "playlists" -> """{"items":[{$header}]}"""
                    "playlists/local-1" -> if (url.queryParameter("offset") == "0")
                        """{$header,"items":[$first],"pagination":{"more":true,"offset":0}}"""
                        else {
                            // The player is already attached when the next occurrence becomes known.
                            if (!opened.await(20, java.util.concurrent.TimeUnit.SECONDS)) return response.setResponseCode(408)
                            """{$header,"items":[$second,$last]}"""
                        }
                    "videos/first" -> first
                    "videos/second" -> second
                    "videos/last" -> last
                    "videos/first/playback" -> """{"sources":[{"url":"/api/v1/silence.wav"}]}"""
                    "silence.wav" -> {
                        opened.countDown()
                        // One second of silent 8 kHz mono audio exercises the real Media3 end event.
                        val pcm = okio.Buffer().writeUtf8("RIFF").writeIntLe(16036).writeUtf8("WAVEfmt ")
                            .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(8000).writeIntLe(16000)
                            .writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(16000).write(ByteArray(16000))
                        return response.setHeader("Content-Type", "audio/wav").setBody(pcm)
                    }
                    "jobs/availability" -> """{"user":1,"videos":{"second":"${status.get()}"}}"""
                    "downloads" -> {
                        downloads.add(JSONObject(request.body.readUtf8()).getString("video_id"))
                        response.setResponseCode(202).setHeader("Retry-After", "1")
                        """{"id":9}"""
                    }
                    "jobs/9" -> """{"id":9,"state":"done","kind":"video","video_id":"second","downloaded":true}"""
                    else -> return response.setResponseCode(404)
                })
            }
        }
        enterAddress(server.port)
        compose.onNodeWithText("Use app token").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("mt_" + "t".repeat(43))
        compose.onNode(hasSetTextAction()).performImeAction()
        waitFor("Playlists")
        tap("Playlists")
        waitFor("Late pages")
        tap("Late pages")
        waitFor("Play all")
        tap("Play all")
        waitFor("1 of 3")
        compose.waitUntil(18000) { compose.onAllNodesWithText("2 of 3").fetchSemanticsNodes().isNotEmpty() }
        if (canDownload) {
            waitFor("Downloading to the server…")
            assertTrue(downloads.isEmpty())
            status.set("failed")
            waitFor("Retry download")
            tap("Retry download")
            compose.waitUntil(5000) { downloads.isNotEmpty() }
        } else {
            waitFor("Ask someone with download access to add this video.")
            compose.onNodeWithText("Download to server").assertDoesNotExist()
        }
        tap("Skip")
        waitFor("3 of 3")
        waitFor("End of playlist")
        compose.activityRule.scenario.recreate()
        waitFor("3 of 3")
        assertEquals(if (canDownload) listOf("second") else emptyList(), downloads)
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Play all")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Late pages")
        changeInstance()
        confirmSignOut()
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
    @Test fun discoveryKeepsPagesAcrossSourceAndLayoutChanges() {
        val calls = CopyOnWriteArrayList<String>()
        val reports = CopyOnWriteArrayList<JSONObject>()
        val patches = CopyOnWriteArrayList<JSONObject>()
        val layouts = CopyOnWriteArrayList<String>()
        val first = "11111111111"
        val other = "22222222222"
        val a = """{"id":"$first","title":"First result","channel":{},"downloaded":true}"""
        val b = """{"id":"$other","title":"Second result","channel":{},"downloaded":true,"is_short":true}"""
        val cards = """[{"id":"$first","title":"One","local":true,"topic":"Film","view_count":1},
            {"id":"$other","title":"Two","local":true,"topic":"Film","view_count":50}]"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val response = MockResponse()
                val path = url.encodedPath.removePrefix("/api/v1/")
                calls.add(path)
                return response.setBody(when (path) {
                    "info" -> """{"server":"MyTube","version":"1.5","api_version":"v1","providers":["youtube","nico"],"signup":"closed"}"""
                    "auth/login" -> """{"token":"$token"}"""
                    "auth/logout" -> return response.setResponseCode(204)
                    "me" -> """{"id":1,"username":"viewer","scopes":["library:read","session","search:remote"]}"""
                    "me/recommendations" -> {
                        if (request.method == "PATCH") {
                            patches.add(JSONObject(request.body.readUtf8()))
                            return response.setResponseCode(204)
                        }
                        val availability = if (patches.isEmpty()) "undownloaded" else "both"
                        """{"display":{"availability":"$availability"},"groups":{"options":["infinite_scroll"],"blocks":[],"basic":[]},
                            "rules":{"page_size":{"value":1},"infinite_scroll":{"value":0,"label":"Infinite scroll",
                            "minimum":0,"maximum":1,"step":1,"enabled":true}}}"""
                    }
                    "home" -> """{"videos":$cards,"settings":{"blocks":{},"infinite_scroll":false,"weights":{"page_size":1}}}"""
                    "library/choices" -> """{"videos":$cards}"""
                    "duplicates" -> {
                        reports.add(JSONObject(request.body.readUtf8()))
                        """{"reported":${reports.size == 1}}"""
                    }
                    "me/search" -> {
                        if (request.method == "PUT") {
                            layouts.add(JSONObject(request.body.readUtf8()).getString("layout"))
                            return response.setResponseCode(204)
                        }
                        """{"layout":"${layouts.lastOrNull() ?: "tabbed"}"}"""
                    }
                    "search" -> when {
                        url.queryParameter("offset") == "0" -> """{"items":[$a],"pagination":{"more":true,"offset":0}}"""
                        calls.count { it == "search" } == 2 -> return response.setResponseCode(503)
                        else -> """{"items":[$a,$b]}"""
                    }
                    "search/youtube", "search/nico" -> """{"items":[{"id":"$other","title":"From $path","channel":{},"downloaded":false}]}"""
                    "videos" -> if (url.queryParameter("short") == "true") """{"items":[$b]}""" else """{"items":[$a,$b]}"""
                    else -> return response.setResponseCode(404)
                })
            }
        }
        fun choose(label: String) {
            waitFor(label)
            tap(label)
        }
        fun icon(name: String) = compose.onNodeWithContentDescription(name).performClick()
        enterAddress(server.port)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("viewer")
        fields[1].performTextReplacement("test password")
        fields[1].performImeAction()
        choose("Film")
        choose("Unwatched")
        choose("Ranked")
        choose("Views")
        waitFor("Two")
        compose.onNodeWithText("One").assertDoesNotExist()
        icon("Recommendations")
        choose("Both")
        choose("Save")
        waitFor("Preferences saved")
        assertEquals("""{"display":{"availability":"both"}}""", patches.single().toString())
        icon("Back")
        waitFor("Two")
        compose.onNodeWithText("Views").assertExists()
        compose.onNodeWithText("Film").assertIsSelected()
        compose.onNodeWithText("Unwatched").assertIsSelected()
        compose.onNodeWithContentDescription("Ready on server").assertExists()
        repeat(2) { count ->
            icon("More options")
            choose("Report as duplicate")
            choose("One")
            choose("Send report")
            waitFor(if (count == 0) "Report sent for review" else "This pair was already reported")
        }
        assertEquals(listOf(other, other), reports.map { it.getString("first_id") })
        assertTrue(reports.all { it.getString("second_id") == first && it.getString("kind") == "video" })
        choose("Load more")
        waitFor("One")
        choose("On server")
        waitFor("First result")
        compose.onNode(hasText("Shorts") and hasAnySibling(hasText("Videos"))).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("First result").fetchSemanticsNodes().isEmpty() }
        waitFor("Second result")
        icon("Search")
        waitFor("Search MyTube")
        fields[0].performTextReplacement("sample")
        fields[0].performImeAction()
        waitFor("Load more")
        assertFalse(calls.any { it.startsWith("search/") })
        assertEquals(1, calls.count { it == "search" })
        choose("Load more")
        choose("Retry")
        waitFor("End of list")
        compose.onAllNodesWithText("First result").assertCountEquals(1)
        choose("YouTube")
        waitFor("From search/youtube")
        choose("Nico")
        waitFor("From search/nico")
        choose("Local")
        waitFor("Second result")
        choose("Layout · All tabbed")
        choose("Sequential")
        waitFor("Online sources")
        choose("Local")
        waitFor("From search/youtube")
        choose("Layout · Sequential")
        choose("Side-by-side")
        waitFor("First result")
        assertEquals(listOf("sequential","side-by-side"), layouts)
        assertEquals(3, calls.count { it == "search" })
        assertEquals(1, calls.count { it == "search/youtube" })
        assertEquals(1, calls.count { it == "search/nico" })
        icon("Back")
        changeInstance()
        confirmSignOut()
    }
private fun signInForSettings() {
        enterAddress(server.port)
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("member")
        fields[1].performTextReplacement("test password")
        fields[1].performImeAction()
        waitFor("You")
        tap("You")
        waitFor("Settings")
        tap("Settings")
        waitFor("App tokens")
    }

    private fun dialogTap(label: String) = compose.onNode(
        hasText(label) and hasClickAction() and hasAnyAncestor(isDialog())
    ).performClick()

    @Test fun memberSeesTokenOnceAndPasswordChangeClearsTheSavedSession() {
        var issued = false
        var revokedToken = false
        var changed = false
        val secret = "mt_" + "z".repeat(43)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.substringAfter("/api/v1/")
                val response = MockResponse()
                return response.setBody(when (path) {
                    "info" -> """{"server":"MyTube","version":"1.5","api_version":"v1","providers":[],"signup":"closed"}"""
                    "auth/login" -> """{"token":"$token"}"""
                    "me" -> """{"id":2,"username":"member","scopes":["library:read","session"]}"""
                    "videos" -> """{"items":[]}"""
                    "me/tokens" -> if (request.method == "POST") {
                        issued = true
                        """{"token":"$secret"}"""
                    } else {
                        val item = if (issued && !revokedToken) """{"id":9,"name":"Tablet","scopes":["library:read"]}""" else ""
                        """{"items":[$item],"labels":{"library:read":"Library"},"available":["library:read"]}"""
                    }
                    "me/tokens/9" -> {
                        revokedToken = request.method == "DELETE"
                        return response.setResponseCode(204)
                    }
                    "me/password" -> {
                        changed = request.method == "PUT"
                        return response.setResponseCode(204)
                    }
                    else -> return response.setResponseCode(404)
                })
            }
        }
        signInForSettings()
        compose.onNodeWithText("Server administration").assertDoesNotExist()
        tap("App tokens")
        waitFor("Create token")
        tap("Create token")
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Tablet")
        dialogTap("Create token")
        waitFor(secret)
        compose.activityRule.scenario.recreate()
        waitFor("Tablet")
        compose.onNodeWithText(secret).assertDoesNotExist()
        tap("Tablet")
        dialogTap("Revoke")
        waitFor("Nothing to show")
        assertTrue(revokedToken)
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Change password")
        tap("Change password")
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("test password")
        fields[1].performTextReplacement("replacement password")
        fields[2].performTextReplacement("replacement password")
        dialogTap("Change password")
        waitFor("Password changed. Sign in again with your new password.")
        assertTrue(changed)
        assertNull(SessionStore(compose.activity).load())
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Connect to MyTube")
    }

    @Test fun permissionChangeWhileEditingStopsTheWriteAndRemovesAdminControls() {
        val writes = CopyOnWriteArrayList<String>()
        val admin = java.util.concurrent.atomic.AtomicBoolean(true)
        val signup = java.util.concurrent.atomic.AtomicReference("closed")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.substringAfter("/api/v1/")
                if (path.startsWith("admin/") && request.method != "GET") writes.add(path)
                val response = MockResponse()
                return response.setBody(when (path) {
                    "info" -> """{"server":"MyTube","version":"1.5","api_version":"v1","providers":[],"signup":"closed"}"""
                    "auth/login" -> """{"token":"$token"}"""
                    "me" -> """{"id":1,"username":"owner","admin":${admin.get()},"scopes":["library:read","session"]}"""
                    "videos" -> """{"items":[]}"""
                    "admin/invites" -> """{"items":[]}"""
                    "admin/signups" -> {
                        if (request.method == "PUT") {
                            val data = JSONObject(request.body.readUtf8())
                            if (data.getInt("default_category") != 1) return response.setResponseCode(400)
                            signup.set(data.getString("signup"))
                            return response.setResponseCode(204)
                        }
                        """{"signup":"${signup.get()}","default_category":1,"modes":{
                            "closed":{"name":"Closed","description":"Only administrators can add users."},
                            "invite":{"name":"Invite only","description":"Invite members."}}}"""
                    }
                    "admin/categories" -> """{"items":[{"id":1,"name":"Members"}]}"""
                    "auth/logout" -> return response.setResponseCode(204)
                    else -> return response.setResponseCode(404)
                })
            }
        }
        signInForSettings()
        compose.onNodeWithText("Change password").assertDoesNotExist()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Signups"))
        tap("Signups")
        waitFor("Closed")
        tap("Closed")
        dialogTap("Signup mode")
        tap("Invite only")
        dialogTap("Save")
        waitFor("Invitations")
        assertEquals("invite", signup.get())
        tap("Invitations")
        waitFor("Create invitation")
        tap("Create invitation")
        admin.set(false)
        dialogTap("Create code")
        waitFor("Your permissions changed. Settings and library access have been refreshed.")
        assertEquals(listOf("admin/signups"), writes)
        tap("You")
        waitFor("Settings")
        tap("Settings")
        waitFor("App tokens")
        compose.onNodeWithText("Server administration").assertDoesNotExist()
        tap("Sign out")
        dialogTap("Sign out")
        waitFor("Create account")
        compose.onNodeWithText("Create account").performScrollTo().performClick()
        waitFor("Invite code")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Connect to MyTube")
    }
}
