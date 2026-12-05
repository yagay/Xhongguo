package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class NativeControlMigrationTest {
    @Test fun rightManagerFieldMustBeUnique() {
        class Root
        class Holder(val value:Root)
        class Ambiguous(val a:Root,val b:Root)
        val value=Root()
        assertSame(value,ContractResolver.typedField(Holder::class.java,Root::class.java)?.get(Holder(value)))
        assertNull(ContractResolver.typedField(Ambiguous::class.java,Root::class.java))
    }
}
