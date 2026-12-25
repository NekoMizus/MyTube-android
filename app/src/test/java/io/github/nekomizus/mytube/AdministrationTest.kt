package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AdministrationTest {
    @get:Rule val server = MockWebServer()
    private val instance by lazy { Instance.parse(server.url("/media/").toString()) }
    private val api by lazy { Api(instance, "ms_test") }
    private val owner = Viewer(1, "owner", setOf("session", "library:read"), admin = true)
    private val member = Viewer(2, "user", owner.scopes)
    private val access by lazy { SettingsAccess(api, owner) {} }

    private fun reply(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }
    private fun me(viewer: Viewer = owner) {
        reply("""{"id":${viewer.id},"username":"${viewer.username}","admin":${viewer.admin},
            "scopes":["session","library:read"]}""")
    }
    private fun request(path: String, method: String = "GET"): JSONObject {
        val request = server.takeRequest()
        assertEquals("/media/api/v1/$path", request.path)
        assertEquals(method, request.method)
        return if (request.body.size == 0L) JSONObject() else JSONObject(request.body.readUtf8())
    }

    @Test fun credentialsLimitEvenAnAdminClaimAndLockedUserCannotBeEdited() = runBlocking {
        val scoped = Api(instance, "mt_test")
        me()
        val app = scoped.me()
        assertFalse(app.fullSession)
        assertFalse(app.administrator)
        assertFalse(Section.entries.any { it.visible(app) })
        for (section in Section.entries) {
            assertTrue(runCatching { SettingsAccess(scoped, owner) {}.load(section) }.isFailure)
            if (section !in listOf(Section.TOKENS, Section.QUEUE))
                assertTrue(runCatching { SettingsAccess(api, member) {}.load(section) }.isFailure)
        }
        assertFalse(owner.canChangePassword)
        assertFalse(owner.copy(admin = false).canChangePassword)
        assertTrue(member.canChangePassword)
        assertTrue(runCatching { access.password("x", "new password", "new password") }.isFailure)
        assertTrue(runCatching { access.admin(Section.USERS, "PATCH", JSONObject(), "users", "1") }.isFailure)
        assertEquals(1, server.requestCount)
    }

    @Test fun staleFormCannotWriteAndRejectionRechecksWithoutRepeatingSubmission() = runBlocking {
        var changed: Viewer? = null
        val login = SettingsAccess(api, owner) { changed = it }
        val demoted = owner.copy(admin = false)
        me(demoted)
        assertTrue(runCatching { login.admin(Section.INVITES, "POST", JSONObject(), "invites") }.isFailure)
        assertEquals(demoted, changed)
        assertEquals(1, server.requestCount)
        request("me")
        me()
        reply("{}", 403)
        me(demoted)
        changed = null
        val error = runCatching { login.admin(Section.REQUESTS, "POST", JSONObject().put("decision", "approve"),
            "requests", "9") }.exceptionOrNull()
        assertEquals(403, (error as ApiError).status)
        assertEquals(demoted, changed)
        request("me")
        assertEquals("approve", request("admin/requests/9", "POST").getString("decision"))
        request("me")
        assertEquals(4, server.requestCount)
    }

    @Test fun memberTokenAndPasswordUseSessionRoutesAndBodyOnly() = runBlocking {
        val login = SettingsAccess(api, member) {}
        val scopes = setOf("library:read")
        assertTrue(runCatching { login.issue("TV", "1", scopes + "downloads:write", scopes) }.isFailure)
        assertTrue(runCatching { login.issue("TV", "0", scopes, scopes) }.isFailure)
        assertEquals(0, server.requestCount)
        me(member)
        reply("""{"token":"issued-once"}""", 201)
        assertEquals("issued-once", login.issue("TV", "", scopes, scopes))
        request("me")
        val token = request("me/tokens", "POST")
        assertFalse(token.has("days"))
        assertEquals(scopes, token.strings("scopes").toSet())
        me(member)
        reply("", 204)
        login.revoke(15)
        request("me")
        request("me/tokens/15", "DELETE")
        me(member)
        reply("", 204)
        login.password("previous", "new password", "new password")
        request("me")
        assertEquals("previous", request("me/password", "PUT").getString("current"))
        assertFalse(validPassword("too short", "too short"))
        assertFalse(validPassword("long enough!", "different"))
    }

    @Test fun categoriesPageIndependentlyAndOverridesOnlyPatchChanges() = runBlocking {
        me()
        reply("""{"items":[],"pagination":{"more":false}}""")
        reply("""{"signup":"approval","default_category":5}""")
        reply("""{"items":[{"id":1,"name":"A"}],"pagination":{"more":true}}""")
        reply("""{"items":[{"id":5,"name":"Z"}],"pagination":{"more":false}}""")
        val page = access.load(Section.USERS, 24)
        assertEquals("Z", page.choices[page.defaultCategory])
        request("me")
        request("admin/users?offset=24&limit=24")
        request("admin/signups")
        request("admin/categories?offset=0&limit=24")
        request("admin/categories?offset=1&limit=24")
        val row = JSONObject("""{"id":3,"category_id":1,"overrides":{"watch":"allow","comments":"deny"}}""")
        val change = memberPatch(row, 1, mapOf("watch" to "allow", "comments" to "inherit"))
        assertFalse(change.has("category_id"))
        assertEquals("""{"comments":"inherit"}""", change.getJSONObject("overrides").toString())
    }

    @Test fun effectiveOptionsUseParentAndDefaultAndResetEncodesJsonNull() {
        val config = JSONObject("""{"fields":{"delay":{"default":"4","minimum":1,"maximum":6}},
            "extra":{"ip":{"default":"auto","choices":{"auto":"Automatic","6":"IPv6"}}},
            "values":{"delay":"2"},"inherited":{"delay":"5"}}""")
        val (delay, ip) = profileOptions(config)
        assertEquals("2", delay.effective)
        assertEquals("5", delay.fallback)
        assertEquals("auto", ip.effective)
        assertFalse(ip.valid("4"))
        assertFalse(delay.valid("7"))
        assertFalse(delay.valid("1.2"))
        assertTrue(delay.valid("6"))
        val patch = profilePatch(config, mapOf("delay" to null, "ip" to "6"))
        assertTrue(patch.has("delay") && patch.isNull("delay"))
        assertEquals("6", patch.getString("ip"))
        assertEquals(0, profilePatch(config, mapOf("delay" to "2")).length())
        config.getJSONObject("values").remove("delay")
        assertEquals("5", profileOptions(config).first().effective)
    }

    @Test fun allFourLimitWindowsDistinguishBlockedAndUnlimited() {
        val values = mapOf("hourly" to "0", "daily" to "", "weekly" to "23", "monthly" to "1000000000")
        val body = limitBody("category", 1, values)
        assertEquals(0, body.getInt("hourly"))
        assertTrue(body.has("daily") && body.isNull("daily"))
        assertEquals(1, body.getInt("category_id"))
        assertFalse(body.has("user_id"))
        assertFalse(validLimit("-1"))
        assertFalse(validLimit("1000000001"))
        assertTrue(runCatching { limitBody("user", 1, values) }.isFailure)
        assertTrue(runCatching { limitBody("user", 2, values - "weekly") }.isFailure)
    }

    @Test fun movesUsePreviewedScopeAndKeepPartialFailureOrProcessedCount() = runBlocking {
        assertEquals("Science", ruleBody("topic", " Science ", 0).getString("topic"))
        assertFalse(ruleBody("stage", "", 2).has("topic"))
        for (scope in listOf("video", "channel", "playlist")) {
            val target = StorageTarget(scope, "nv:123")
            me()
            reply("""{"locations":[],"total":2,"current":null}""")
            assertNull(target.options(access).current)
            me()
            reply("""{"id":42}""", 202)
            val accepted = target.assign(access, 0)
            request("me")
            request("admin/storage/$scope/nv:123")
            request("me")
            assertEquals(0, request("admin/storage/$scope/nv:123", "POST").getInt("id"))
            reply("""{"id":42,"kind":"storage","state":"running","progress":{"completed":1,"total":2}}""")
            reply("""{"id":42,"kind":"storage","state":"failed","error":{"message":"Failed for 1 of 2"}}""")
            val states = mutableListOf<Job>()
            val failure = runCatching { api.follow(accepted, {}) { states.add(it) } }.exceptionOrNull()
            assertEquals("Failed for 1 of 2", (failure as ApiError).detail)
            assertEquals("1 / 2", states.first().progress)
            request("jobs/42")
            request("jobs/42")
            reply("""{"id":42,"kind":"storage","state":"done","result":{"processed":2}}""")
            assertEquals(2L, api.job(42).processed)
            request("jobs/42")
        }
    }

    @Test fun duplicateDecisionMustRetainOneOfTheComparedPagesAndUseCorrectLayout() {
        val report = JSONObject("""{"kind":"channel","first_id":"a","second_id":"b"}""")
        assertEquals("b", reviewBody(report, "combined", "b").getString("keep"))
        assertFalse(reviewBody(report, "dismiss", null).has("keep"))
        assertTrue(runCatching { reviewBody(report, "tabs", "c") }.isFailure)
        assertTrue(runCatching { reviewBody(report, "merge", "b") }.isFailure)
        report.put("kind", "video")
        assertTrue(runCatching { reviewBody(report, "tabs", "a") }.isFailure)
        assertEquals("a", reviewBody(report, "merge", "a").getString("keep"))
    }
}
