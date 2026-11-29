package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTimelineProviderTest {
    @Test fun formatsSecondsAndHours() {
        assertEquals("00:00", PlaybackTimelineProvider.format(0))
        assertEquals("01:26", PlaybackTimelineProvider.format(86000))
        assertEquals("1:01:01", PlaybackTimelineProvider.format(3661000))
    }
    @Test fun previewClampsToDuration() {
        assertEquals(114000L, PlaybackTimelineProvider.target(228000, .5f))
        assertEquals(0L, PlaybackTimelineProvider.target(228000, -1f))
        assertEquals(228000L, PlaybackTimelineProvider.target(228000, 2f))
    }
}
