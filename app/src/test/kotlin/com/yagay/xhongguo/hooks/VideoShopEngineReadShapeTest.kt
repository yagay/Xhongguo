package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class VideoShopEngineReadShapeTest {
    @Test fun delegatedSdkBodiesRequireExactRegistersAndNullBranch() {
        val context=listOf(0x1054,0x4fee,0x0038,0x0007,0x106e,0xc0c4,0,0x000c,0x0228,0x0012,0x0011)
        val patch=listOf(0x1054,0x51af,0x0038,0x0007,0x1072,0x0dc4,0,0x000c,0x0228,0x0012,0x0011)
        assertTrue(VideoShopEngineReadShape.delegated(context,false))
        assertTrue(VideoShopEngineReadShape.delegated(patch,true))
        assertFalse(VideoShopEngineReadShape.delegated(context,true))
        assertFalse(VideoShopEngineReadShape.delegated(context.toMutableList().apply { this[3]=8 },false))
        assertFalse(VideoShopEngineReadShape.delegated(patch.toMutableList().apply { this[6]=1 },true))
    }
    @Test fun directPairRequiresTheSameReceiverAndReturnRegister() {
        val words=listOf(0x1054,0x0252,0x0054,0x0266,0x0011)
        assertTrue(VideoShopEngineReadShape.directPair(words))
        assertFalse(VideoShopEngineReadShape.directPair(words.toMutableList().apply { this[2]=0x1054 }))
        assertFalse(VideoShopEngineReadShape.directPair(words.toMutableList().apply { this[4]=0x0111 }))
    }
    @Test fun cacheUsesIndependentRoleAndCompleteRecord() {
        val match=VideoShopEngineRead.Match("layerHostMediaLayout","videoController","bn8.j","bn8.k","l","bn8.m","b")
        assertEquals(match,VideoShopEngineRead.Match.decode(match.encode()))
        assertNull(VideoShopEngineRead.Match.decode("a|b|c|d|e|f"))
        assertTrue(VideoShopEngineRead.ROUTE in DexRoleCache.roles)
        val reused=DexRoleCache.reusable(DexRoleCache.roles,setOf(VideoShopEngineRead.ROUTE))
        assertEquals(setOf(VideoShopEngineRead.ROUTE),DexRoleCache.requested(reused,true,true))
    }
}
