package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.Instance
import io.github.nekomizus.mytube.data.videoId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoLinkTest {
    private val instance = Instance.parse("https://tube.example:8443/prefix")
    private val id = "a_BcD-34567"

    @Test fun youtubeAndShortsIgnoreTrackingAndTime() {
        for (url in listOf(
            "https://www.youtube.com/watch?list=test&v=$id&t=1",
            "https://youtu.be/$id?si=test",
            "https://m.youtube.com/shorts/$id/",
            "https://youtube.com/live/$id#time",
            "https://www.youtube.com/embed/$id"
        )) assertEquals(id, instance.videoId(url))
    }

    @Test fun nicoLinksIncludeTheServerPrefix() {
        assertEquals("nv:sm9", instance.videoId("https://www.nicovideo.jp/watch/sm9?from=test"))
        assertEquals("nv:so123", instance.videoId("https://nico.ms/so123"))
        assertEquals("nv:123456", instance.videoId("https://sp.nicovideo.jp/watch/123456"))
    }

    @Test fun currentSiteMustMatchThePortAndProxyPrefix() {
        val base = instance.address
        assertEquals(id, instance.videoId("$base/watch?v=$id"))
        assertEquals(id, instance.videoId("$base/shorts/$id"))
        assertEquals("nv:sm9", instance.videoId("$base/watch?v=nv%3Asm9"))
        assertEquals("nv:sm9", instance.videoId("$base/watch?nv=sm9"))
        assertNull(instance.videoId("https://tube.example/prefix/watch?v=$id"))
        assertNull(instance.videoId("https://tube.example:8443/other/watch?v=$id"))
    }

    @Test fun ignoresLookalikesUnrecognizedPathsAndInvalidIds() {
        for (url in listOf(
            "https://youtube.com.example/watch?v=$id",
            "https://username@youtu.be/$id",
            "https://www.youtube.com/playlist?list=$id",
            "https://youtu.be/too-short",
            "https://youtu.be/$id/extra",
            "https://nico.ms/nv:sm9",
            "https://www.nicovideo.jp/watch/invalid",
            "file:///watch?v=$id",
            "ordinary words",
        )) assertNull(url, instance.videoId(url))
    }
}
