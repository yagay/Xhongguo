package com.yagay.xhongguo.hooks

import android.content.res.Resources
import java.util.WeakHashMap

/** Resource IDs are scoped to the actual Resources and package. Negative
 * results are not cached because split resources may become available later. */
internal object ResourceNameIndex {
    private val values=WeakHashMap<Resources,MutableMap<String,Int>>()
    @Synchronized fun id(resources:Resources,pkg:String,name:String):Int {
        val bucket=values.getOrPut(resources) { HashMap() }
        val key="$pkg:$name"
        return bucket[key] ?: resources.getIdentifier(name,"id",pkg).also { if(it>0 && bucket.size<2048)bucket[key]=it }
    }
}
