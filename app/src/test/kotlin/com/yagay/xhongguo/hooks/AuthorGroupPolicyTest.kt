package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.SettingsConsolidation
import org.junit.Assert.*
import org.junit.Test

class AuthorGroupPolicyTest {
    @Test fun recognisesOnlyTheRightSideNativeAuthorBadge() {
        assertTrue(AuthorGroupPolicy.isNativeSubscribe("com.dragon.read.component.shortvideo.impl.rightview.PugcSubscribeView"))
        assertFalse(AuthorGroupPolicy.isNativeSubscribe("com.dragon.read.component.shortvideo.impl.rightview.SeriesFollowUpdateView"))
        assertFalse(AuthorGroupPolicy.isNativeSubscribe("android.widget.ImageView"))
    }

    @Test fun authorGroupHasOnlyOneSettingPerScope() {
        for(scope in PlayerControlPolicy.Scope.entries) {
            val key=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.AUTHOR_CARD).key
            assertEquals(mapOf(key to false),SettingsConsolidation.booleanValues(key,false))
            val selected=PlayerControlPolicy.selected { it==key || it==PlayerControlPolicy.MASTER }
            assertEquals(setOf(key),selected.map { it.key }.toSet())
        }
    }
    @Test fun acceptsSmallBadgeOverlappingBottomOfAvatar() {
        assertTrue(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,36,33,54))
        assertTrue(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,48,33,66))
    }
    @Test fun rejectsIndependentActionOrUnmeasuredViews() {
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,0,64,48,112))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,90,33,108))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,36,15,36))
        assertFalse(AuthorGroupPolicy.overlapsBadge(0,0,48,48,15,0,33,18))
    }
}
