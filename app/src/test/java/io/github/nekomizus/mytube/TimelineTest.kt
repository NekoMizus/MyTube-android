package io.github.nekomizus.mytube

import io.github.nekomizus.mytube.data.*
import io.github.nekomizus.mytube.player.*
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val video = Video("v", "Title", Channel(null, ""), true)

    @Test fun millisecondsAndBoundaries() {
        assertEquals(3_723_004L, parseTime("1:02:03.004"))
        assertEquals(120_100L, parseTime("120.1"))
        assertEquals(0L, parseTime("0:00"))
        for (text in listOf("1:60", "-1", "NaN", "1.00.1", "00:00:00.0001")) assertNull(parseTime(text))
        assertFalse(Segment(1, 1).valid(100))
        assertFalse(Segment(90, 101).valid(100))
        assertFalse(Segment(10, 109).valid(110, 100))
        assertTrue(Segment(10, 110).valid(110, 100))
        assertTrue(10L in Segment(10, 110))
        assertFalse(110L in Segment(10, 110))
    }

    @Test fun timerCountsOnlyRealPlayingTimeAcrossTracksAndExpiresOnce() {
        val timer = SleepTimer()
        timer.set(1, 0)
        timer.update(100, true)
        timer.update(10100, false)
        timer.update(130000, false)
        assertEquals(50000, timer.remaining)
        timer.update(200000, true)
        assertFalse(timer.update(249999, true))
        assertTrue(timer.update(250000, true))
        assertFalse(timer.update(250001, false))
        timer.set(1440, 300000)
        timer.update(310000, true)
        timer.set(0, 320000)
        assertFalse(timer.update(900000000, false))
    }

    @Test fun countdownIsSingleShotAndCancelledOnLoopOrManualCancel() {
        val timeline = Timeline()
        val played = mutableListOf<Video>()
        timeline.start(video, 50)
        timeline.start(video, 400)
        timeline.advance(5049, played::add)
        assertEquals(1, timeline.countdown?.seconds)
        timeline.advance(5050, played::add)
        timeline.advance(8000, played::add)
        assertEquals(listOf(video), played)
        timeline.start(video, 9000)
        timeline.cancel()
        timeline.advance(14000, played::add)
        timeline.start(video, 15000)
        timeline.repeat(Loop(Segment(0, 1), "A–B"))
        timeline.start(video, 16000)
        timeline.advance(22000, played::add)
        assertEquals(listOf(video), played)
    }

    @Test fun originalTimingWinsAndLanesAreBounded() {
        assertEquals(listOf(TimedText(800, "0:12 hi")), timedText("0:12 hi", 800))
        assertEquals(listOf(TimedText(12000, "Opening"), TimedText(3723000, "Solo")),
            timedText("0:12 Opening 1:02:03 Solo"))
        val lines = lanes(List(100) { TimedText(5, "same") } + TimedText(6005, "next"), 3)
        assertEquals(listOf(0, 1, 2, 0), lines.map { it.lane })
    }

    @Test fun linksKeepProxyPrefixAndOnlyAllowInstanceClips() {
        val instance = Instance.parse("https://example.org:444/a")
        val url = instance.shareLink("nv:sm9", startMs = 12678)
        assertEquals("https://example.org:444/a/watch?v=nv%3Asm9&t=12", url)
        assertEquals(WatchLink("nv:sm9", startMs = 12000), instance.watchLink(url))
        val shared = instance.shareLink("11111111111", "clip-1")
        assertEquals(WatchLink("11111111111", "clip-1"), instance.watchLink("$shared&ticket=secret"))
        assertNull(instance.watchLink(shared.replace("clip-1", "..")))
        assertNull(instance.watchLink("https://youtu.be/11111111111?clip=x")!!.clip)
    }
}
