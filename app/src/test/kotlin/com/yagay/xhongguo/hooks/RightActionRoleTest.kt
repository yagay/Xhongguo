package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.PlayerControlPolicy.Item
import org.junit.Assert.*
import org.junit.Test

class RightActionRoleTest {
    @Test fun exactActionAndCombinedCountAreOneRole() {
        assertEquals(Item.LIKE,RightActionRole.label("点赞 1.2万"))
        assertEquals(Item.COLLECT,RightActionRole.label("取消收藏"))
        assertEquals(Item.COMMENT,RightActionRole.label("评论：128"))
        assertEquals(Item.SHARE,RightActionRole.label("分享"))
        assertNull(RightActionRole.label("128"))
        assertNull(RightActionRole.label("打开评论列表的帮助"))
    }
    @Test fun semanticNativeNamespaceDoesNotDependOnObfuscatedLeafName() {
        val prefix="com.dragon.read.component.shortvideo.ssbiz."
        assertEquals(Item.LIKE,RightActionRole.nativeClass(prefix+"like.ui.b"))
        assertEquals(Item.LIKE,RightActionRole.nativeClass(prefix+"like.ui.changed"))
        assertEquals(Item.COLLECT,RightActionRole.nativeClass(prefix+"collect.ui.x"))
        assertEquals(Item.COMMENT,RightActionRole.nativeClass(prefix+"comment.ui.x"))
        assertEquals(Item.SHARE,RightActionRole.nativeClass(prefix+"share.ui.x"))
        assertNull(RightActionRole.nativeClass(prefix+"like.model.b"))
        assertNull(RightActionRole.nativeClass("qg5.n"))
    }
    @Test fun semanticResourceNamesDoNotGuessUnknownOrMixedRoles() {
        assertEquals(Item.LIKE,RightActionRole.resource("short_video_digg_count"))
        assertEquals(Item.COLLECT,RightActionRole.resource("collectButton"))
        assertEquals(Item.COMMENT,RightActionRole.resource("comment_icon"))
        assertNull(RightActionRole.resource("a9_"))
        assertNull(RightActionRole.resource("like_comment"))
        assertNull(RightActionRole.resource("dislike_icon"))
        assertNull(RightActionRole.resource("hot_comment"))
    }
}
