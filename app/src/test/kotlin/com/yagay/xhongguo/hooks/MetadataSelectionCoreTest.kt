package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class MetadataSelectionCoreTest {
    private val empty=MetadataSelectionCore.Candidate()
    @Test fun competingSeriesCannotSupplyArtworkOrEpisode() {
        val full=MetadataSelectionCore.Candidate(title="A",seriesId="a",source="full")
        val other=MetadataSelectionCore.Candidate(episode="第8集",artwork="old",seriesId="b",source="observed")
        val result=MetadataSelectionCore.select(true,full,empty,other,empty,empty)
        assertEquals("A",result.title);assertEquals("a",result.seriesId)
        assertNull(result.episode);assertNull(result.artwork)
    }
    @Test fun sameSeriesFillsMissingFieldsAndPreservesPriority() {
        val home=MetadataSelectionCore.Candidate(title="A",seriesId="a",source="home")
        val observed=MetadataSelectionCore.Candidate(title="B",artwork="cover",seriesId="a",source="observed")
        val result=MetadataSelectionCore.select(false,empty,home,observed,empty,empty)
        assertEquals("A",result.title);assertEquals("cover",result.artwork);assertEquals("home",result.source)
    }
    @Test fun actualEpisodeTakesPriorityOverTotal() {
        assertEquals("第5集 · 全80集",MetadataSelectionCore.episode("全80集","第5集"))
        assertEquals("第4集",MetadataSelectionCore.episode("第4集","第5集"))
    }
}
