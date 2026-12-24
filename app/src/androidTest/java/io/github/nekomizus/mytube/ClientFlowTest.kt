package io.github.nekomizus.mytube

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nekomizus.mytube.data.SessionStore
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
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
}
