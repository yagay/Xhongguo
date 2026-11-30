package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class ContinuityNavigationEvidenceTest {
    @Test fun replacingDrawerReplacesBothOwnerAndEngine() {
        val e=ContinuityNavigationEvidence<Any>()
        val owner=Any();val engine=Any();val next=Any()
        e.openDrawer(owner,engine,100)
        assertSame(owner,e.drawerOwner())
        assertSame(engine,e.drawerEngine())
        e.openDrawer(next,null,200)
        assertSame(next,e.drawerOwner())
        assertNull(e.drawerEngine())
        e.openDetail(owner,engine)
        e.clearDrawer()
        assertNull(e.drawerOwner())
        assertSame(engine,e.detailEngine())
        e.clearDetail()
        assertNull(e.detailOwner())
    }
}
