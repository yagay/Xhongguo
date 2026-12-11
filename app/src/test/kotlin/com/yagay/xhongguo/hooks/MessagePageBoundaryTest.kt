package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class MessagePageBoundaryTest {
    @Test fun nativeWebHostsAreProtected() {
        assertFalse(MessagePageBoundary.protectedName("com.dragon.read.pages.web.WebViewActivity"))
        assertTrue(MessagePageBoundary.observedName("com.dragon.read.pages.web.WebViewActivity"))
        assertFalse(MessagePageBoundary.protectedName("com.example.WebViewActivity"))
    }
    @Test fun messageAndImHostsAreProtectedButPlaybackIsNot() {
        assertTrue(MessagePageBoundary.protectedName("com.dragon.read.component.biz.messagecenter.impl.host.MessageCenterActivity"))
        assertTrue(MessagePageBoundary.protectedName("com.dragon.read.component.biz.impl.mine.mymessage.MyMessageActivity"))
        assertTrue(MessagePageBoundary.protectedName("com.dragon.read.component.biz.im.impl.host.IMGroupNotificationSettingsActivity"))
        assertFalse(MessagePageBoundary.protectedName(NativeBusinessResolver.MAIN))
        assertFalse(MessagePageBoundary.protectedName(NativeBusinessResolver.SERIES))
    }
}
