package com.yagay.xhongguo.hooks
import android.media.session.PlaybackState
import org.junit.Assert.*
import org.junit.Test
class MediaPlaybackStateFactoryTest {
    @Test fun actionMaskOnlyIncludesAvailableControls() {
        val base=MediaPlaybackStateFactory.actions(false,false,false)
        assertEquals(0L,base and PlaybackState.ACTION_SEEK_TO)
        assertEquals(0L,base and PlaybackState.ACTION_SKIP_TO_NEXT)
        val all=MediaPlaybackStateFactory.actions(true,true,true)
        assertTrue(all and PlaybackState.ACTION_SEEK_TO!=0L)
        assertTrue(all and PlaybackState.ACTION_SKIP_TO_PREVIOUS!=0L)
        assertTrue(all and PlaybackState.ACTION_SKIP_TO_NEXT!=0L)
    }
}
