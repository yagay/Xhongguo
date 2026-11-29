package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class AlbumEpisodeLabelTest {
 @Test fun preservesAlbumAndSeriesSuffix() {
   assertEquals("第17集 · 农村恐怖故事 · 更新至105集",SeriesEpisodeLabelPolicy.replace("合集 · 农村恐怖故事 · 更新至105集",17))
   assertEquals("第17集·更新至第105集",SeriesEpisodeLabelPolicy.replace("合集·更新至第105集",17))
   assertEquals("第1集 · 已完结 · 全118集",SeriesEpisodeLabelPolicy.replace("选集 · 已完结 · 全118集",1))
   assertTrue(SeriesEpisodeLabelPolicy.hasDetail("合集·更新至第105集"))
   assertNull(SeriesEpisodeLabelPolicy.current("第106集","合集·更新至第105集"))
   assertFalse(SeriesEpisodeLabelPolicy.album("合集故事"))
 }
}
