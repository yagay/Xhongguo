package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DownloadQualityPolicyTest {
    private data class Item(val quality:String)
    @Test fun highestIsNotCappedAt1080() {
        val original=Item("720p")
        val full=Item("ExtremelyHigh")
        val four=Item("4k")
        val eight=Item("EightK")
        assertSame(eight,DownloadQualityPolicy.choose(original,listOf(listOf(original,full,four,eight))) { it.quality })
        assertSame(four,DownloadQualityPolicy.choose(original,listOf(listOf(original,full,four))) { it.quality })
    }
    @Test fun unknownOrDifferentEpisodeDoesNotReplaceOriginal() {
        val original=Item("720p")
        val clone=Item("720p")
        val higher=Item("4k")
        assertSame(original,DownloadQualityPolicy.choose(original,listOf(listOf(clone,higher))) { it.quality })
        assertSame(original,DownloadQualityPolicy.choose(original,listOf(listOf(original),listOf(original,higher))) { it.quality })
        assertSame(original,DownloadQualityPolicy.choose(original,listOf(listOf(original,Item("Auto")))) { it.quality })
        assertSame(original,DownloadQualityPolicy.choose(original,listOf(listOf(original,Item("SuperHigh")))) { it.quality })
    }
    @Test fun verifiedLabelsAndEnumsAreRankedWithoutOrdinals() {
        assertEquals(1440,DownloadQualityPolicy.rank("2k HDR"))
        assertEquals(2160,DownloadQualityPolicy.rank("FourK_60F"))
        assertEquals(1080,DownloadQualityPolicy.rank("1080p 60fps"))
        assertEquals(540,DownloadQualityPolicy.rank("H_High"))
        assertEquals(-1,DownloadQualityPolicy.rank("Auto"))
    }
}
