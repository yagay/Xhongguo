package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import java.util.IdentityHashMap

/** Scan-local only. Repeated subtree queries reuse the same bounded traversal.
 * Never retain a hierarchy across a native bind, layout or Activity change. */
internal class UiTraversalEngine {
    private val cached=IdentityHashMap<View,List<View>>()
    fun children(root:View):List<View> {
        cached[root]?.let { return it }
        return collect(root).also { if(cached.size<64)cached[root]=it }
    }
    companion object {
        fun collect(root:View,limit:Int=6000):List<View> {
            val out=ArrayList<View>()
            val queue=java.util.ArrayDeque<View>()
            queue.add(root)
            while(queue.isNotEmpty() && out.size<limit) {
                val node=queue.removeFirst()
                out.add(node)
                if(node is ViewGroup)for(i in 0 until node.childCount) {
                    if(out.size+queue.size>=limit)break
                    node.getChildAt(i)?.let(queue::addLast)
                }
            }
            return out
        }
    }
}
