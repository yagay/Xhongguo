package com.yagay.xhongguo.hooks

import android.content.res.Resources
import android.view.View
import java.util.WeakHashMap

/** Resource names are stable for a Resources instance, not for an arbitrary
 * package or resource number. Cache successful names only. */
internal object ResourceNameIndex {
    private val names=WeakHashMap<Resources,MutableMap<Int,String>>()
    fun entry(view:View?):String {
        if(view==null || view.id<=0)return ""
        return runCatching {
            val res=view.resources;val id=view.id
            synchronized(names) {
                val cache=names.getOrPut(res) { HashMap() }
                if(cache.size>=4096)cache.clear()
                cache[id] ?: res.getResourceEntryName(id).also { cache[id]=it }
            }
        }.getOrDefault("")
    }
    private val values=WeakHashMap<Resources,MutableMap<String,Int>>()
    @Synchronized fun id(resources:Resources,pkg:String,name:String):Int {
        val bucket=values.getOrPut(resources) { HashMap() }
        val key="$pkg:$name"
        return bucket[key] ?: resources.getIdentifier(name,"id",pkg).also { if(it>0 && bucket.size<2048)bucket[key]=it }
    }
}
