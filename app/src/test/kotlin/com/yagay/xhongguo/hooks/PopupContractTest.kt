package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PopupContractTest {
 @Test fun cacheRoundTrip() {
   val p=DexSignatureIndex.Popup("tv2.a","K","v","com.dragon.community.kmp_video_danmaku.core.c0","com.dragon.community.kmp_video_danmaku.core.e0")
   assertEquals(p,DexSignatureIndex.Popup.decode(p.encode()))
   assertNull(DexSignatureIndex.Popup.decode("invalid"))
 }
 @Test fun badDexFailsClosed() {
   assertTrue(runCatching { DexSignatureIndex.popup(ByteArray(112)) }.isFailure)
 }
}
