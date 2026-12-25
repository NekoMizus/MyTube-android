package io.github.nekomizus.mytube

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import android.net.Uri
import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.receiverMedia
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IncomingLinkTest {
    private val instance = Instance.parse("https://tube.example:8443/prefix")
    private fun share(text: String) = IncomingLink.from(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    )!!
    private fun open(text: String) = IncomingLink.from(Intent(Intent.ACTION_VIEW, Uri.parse(text)))!!

    @Test fun waitsForTheConfiguredOriginAndPreservesClipAndTime() {
        val pending = share("Video\nhttps://tube.example:8443/prefix/watch?v=nv:sm9&clip=a_b&t=12")
        assertNull(pending.resolve(Instance.parse("https://tube.example/prefix")))
        assertNull(pending.resolve(Instance.parse("https://tube.example:8443/different")))
        assertEquals(WatchLink("nv:sm9", "a_b", 12000), pending.resolve(instance))
        assertEquals(WatchLink("nv:sm9"), open("https://nico.ms/sm9").resolve(instance))
        assertEquals(WatchLink("abcdefghijk"), share("Title https://youtu.be/abcdefghijk").resolve(instance))
    }

    @Test fun rejectsAmbiguousSharesAndUntrustedOrigins() {
        for (url in listOf("file:///watch?v=abcdefghijk", "https://nico.ms.evil/sm9",
            "https://nico.ms:9999/sm9", "https://bad@nico.ms/sm9", "https://youtu.be/a",
            "https://nico.ms/sm9 https://nico.ms/sm10")) {
            assertNull(share(url).resolve(instance))
            assertNull(open(url).resolve(instance))
        }
    }

    @Test fun deniedPermissionAndRepeatPollsDoNotPost() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(UploadAlerts.enable(app, "session"))
        assertFalse(UploadAlerts.enabled(app, "session"))
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)
        val prefs = app.getSharedPreferences("uploads", 0)
        prefs.edit().putString("active", "session").apply()
        val uploads = listOf(Upload("nv:sm9", 12, "New"))
        UploadAlerts.post(app, "old", instance, uploads)
        assertEquals(0, manager.activeNotifications.size)
        UploadAlerts.post(app, "session", instance, uploads)
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        UploadAlerts.post(app, "session", instance, uploads)
        assertEquals(0, manager.activeNotifications.size)
        prefs.edit().clear().apply()
    }

    @Test fun receiverGetsOnlySignedMedia() {
        val media = "/api/v1/media/abc/abc.mp4?ticket=signed"
        assertEquals(instance.address + media, instance.receiverMedia(media)?.contentId)
        assertNull(instance.receiverMedia(media + "&token=other"))
        assertNull(instance.receiverMedia(media.substringBefore('?')))
        assertNull(instance.receiverMedia("https://evil.example$media"))
        assertNull(Instance.parse("127.0.0.1").receiverMedia(media))
    }
}
