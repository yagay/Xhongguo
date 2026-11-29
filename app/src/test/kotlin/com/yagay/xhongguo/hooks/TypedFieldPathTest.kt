package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class TypedFieldPathTest {
    class Target
    class RenamedDelegate { @JvmField val q=Target() }
    class RenamedAssembly { @JvmField val p=RenamedDelegate() }
    class Owner { @JvmField val x=RenamedAssembly() }
    class Ambiguous { @JvmField val first=Target(); @JvmField val second=Target() }
    @Test fun discoversRenamedIntermediateFieldsWithoutInvokingGetters() {
        val path=TypedFieldPath.unique(Owner::class.java,Target::class.java) { true }!!
        assertEquals(listOf("x","p","q"),path.map { it.name })
        val owner=Owner()
        val parent=TypedFieldPath.parent(owner,path)
        assertSame(owner.x.p.q,path.last().get(parent))
    }
    @Test fun rejectsAmbiguityAndExhaustedBudget() {
        assertNull(TypedFieldPath.unique(Ambiguous::class.java,Target::class.java) { true })
        assertNull(TypedFieldPath.unique(Owner::class.java,Target::class.java,maxEdges=1) { true })
    }
}
