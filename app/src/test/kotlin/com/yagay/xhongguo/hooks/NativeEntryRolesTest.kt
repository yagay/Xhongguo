package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class NativeEntryRolesTest {
    @Test fun joinsOnlyExactCurrentPlayerAndSharedCache() {
        val a=NativeEntryRoles.Access("E3","f","Lsc5/f;")
        val e=NativeEntryRoles.Entry("I2","n","a3",a,"l")
        val adapter=NativeEntryRoles.Adapter("n","a3","Y4",a)
        val match=NativeEntryRoles.join(listOf(e),listOf(adapter)).single()
        assertEquals(match,NativeEntryRoles.Match.decode(match.encode()))
        assertTrue(NativeEntryRoles.join(listOf(e),listOf(adapter.copy(access=a.copy(current="g")))).isEmpty())
        assertTrue(NativeEntryRoles.join(listOf(e),listOf(adapter.copy(cache="other"))).isEmpty())
        assertNull(NativeEntryRoles.join(listOf(e),listOf(adapter,adapter.copy(restore="other"))).singleOrNull())
    }
}
