package com.yagay.xhongguo.hooks
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.PlayerControlPolicy.Item
import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.ui.SettingsSchema
import org.junit.Assert.*
import org.junit.Test
class AlbumControlTextTest {
    private fun remove(s:String,r:List<IntRange>):String {
        var v=s
        for(range in r.sortedByDescending { it.first })v=v.removeRange(range)
        return v.trimEnd()
    }
    @Test fun albumTextPreservesUnselectedComponents() {
        val s="合集 · 农村恐怖故事 · 更新至105集"
        assertEquals("合集 · 更新至105集",remove(s,AlbumControlText.albumRemoval(s,setOf(Item.ALBUM_NAME))))
        assertEquals("合集 · 农村恐怖故事",remove(s,AlbumControlText.albumRemoval(s,setOf(Item.ALBUM_COUNT))))
        assertEquals("合集",remove(s,AlbumControlText.albumRemoval(s,setOf(Item.ALBUM_NAME,Item.ALBUM_COUNT))))
        assertNull(AlbumControlText.album("我喜欢这个合集 · 更新至105集"))
    }
    @Test fun combinedDescriptionIsIndependentlyCleanable() {
        val s="第17集 | 以前的山村天一黑就锁门"
        assertEquals("以前的山村天一黑就锁门",remove(s,AlbumControlText.episodeRemoval(s,setOf(Item.EPISODE))))
        assertEquals("第17集",remove(s,AlbumControlText.episodeRemoval(s,setOf(Item.DESCRIPTION))))
        assertTrue(AiDeclarationPolicy.matches("疑似AI生成"))
        assertFalse(AiDeclarationPolicy.matches("这个视频疑似AI生成吗"))
    }
    @Test fun settingsAreOptInAndSharedAcrossScopes() {
        val items=setOf(Item.AUTHOR_CARD,Item.AUTHOR_AVATAR,Item.AUTHOR_FOLLOW,Item.AUTHOR_NAME,Item.SHARE_LABEL,Item.ALBUM_ENTRY,Item.ALBUM_ICON,Item.ALBUM_NAME,Item.ALBUM_COUNT,Item.ALBUM_ARROW)
        for(scope in PlayerControlPolicy.Scope.entries)for(item in items) {
            val key=PlayerControlPolicy.Option(scope,item).key
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            assertTrue(SettingsSchema.items.any { it.key==key && it.group==scope.title+" · "+item.group })
        }
        assertTrue(PlayerControlPolicy.options.any { it.item==Item.ALBUM_TAB && it.scope==PlayerControlPolicy.Scope.HOME })
        assertFalse(PlayerControlPolicy.options.any { it.item==Item.ALBUM_TAB && it.scope==PlayerControlPolicy.Scope.SERIES })
    }
}
