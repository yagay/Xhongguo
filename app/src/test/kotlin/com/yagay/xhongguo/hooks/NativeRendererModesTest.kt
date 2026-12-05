package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeRendererModesTest {
    private val match=NativeRendererModes.Match("Lfixture/Holder;","Lfixture/Surface;","displayHelper",
        "Lfixture/Texture;","textureHelper","Lfixture/Helper;","Lfixture/Prior;","modeValue",
        "Lfixture/Current;","configuration","Lfixture/Config;","mode","extra","ratio","Lfixture/Custom;","displayMode")

    @Test fun cachedBindingPreservesSymbolicRolesWithoutVersionSpecificNames() {
        assertEquals(match,NativeRendererModes.Match.decode(match.encode()))
    }

    @Test fun rejectsAliasedHelperTypesAndConfigurationFields() {
        assertNull(NativeRendererModes.Match.decode(match.copy(newHelper=match.oldHelper).encode()))
        assertNull(NativeRendererModes.Match.decode(match.copy(ratio=match.extra).encode()))
    }
}
