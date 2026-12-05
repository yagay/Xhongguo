package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SurfaceFlagRolesTest {
    @Test fun aSetterThatWritesBothFieldsCannotPreserveDifferentBaselines() {
        assertTrue(SurfaceFlagRoles.reversibleBaseline(false,false))
        assertTrue(SurfaceFlagRoles.reversibleBaseline(true,true))
        assertFalse(SurfaceFlagRoles.reversibleBaseline(true,false))
        assertFalse(SurfaceFlagRoles.reversibleBaseline(false,true))
    }
    @Test fun exactPropagationRejectsChangedValueAndBranch() {
        val code=intArrayOf(0x125c,15,0x1054,16,0x0038,4,0x025c,17,0x000e)
        assertTrue(SurfaceFlagRoles.exactBody(3,2,code))
        assertFalse(SurfaceFlagRoles.exactBody(4,2,code))
        assertFalse(SurfaceFlagRoles.exactBody(3,2,code.copyOf().apply { this[5]=3 }))
        assertFalse(SurfaceFlagRoles.exactBody(3,2,code.copyOf().apply { this[6]=0x015c }))
        val match=SurfaceFlagRoles.Match("sc5.y","Z","U","f","Lxc5/e;","i")
        assertEquals(match,SurfaceFlagRoles.Match.decode(match.encode()))
    }
}
