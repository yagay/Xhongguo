package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class SidebarModelContractTest {
    @Test fun retainsSemanticRolesUnderRenamedFields() {
        val match=SidebarModelContract.Match(SidebarModelContract.PREFIX+"renamed",
            listOf("z","p","j","k","m","c"))
        assertEquals(match,SidebarModelContract.Match.decode(match.encode()))
        assertEquals("cell_name",SidebarModelContract.elements[1])
        assertEquals("Ljava/lang/String;",SidebarModelContract.types[1])
        assertNull(SidebarModelContract.Match.decode("wrong|a|b|c|d|e|f"))
        assertNull(SidebarModelContract.Match.decode(SidebarModelContract.PREFIX+"m|a|a|c|d|e|f"))
    }
}
