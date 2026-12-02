package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import java.util.IdentityHashMap

/** A synchronous, scan-local hierarchy index. Never reused across layout/bind
 * callbacks. Visibility and text are read live after preceding mutations. */
internal class UiTraversalEngine {
    private val edges=IdentityHashMap<View,List<View>>()
    private val cached=IdentityHashMap<View,List<View>>()
    private val memoized=IdentityHashMap<View,MutableMap<String,Any>>()
    private val labels=IdentityHashMap<View,NodeLabels>()
    data class NodeLabels(val text:String,val description:String)
    fun labels(v:View):NodeLabels=labels.getOrPut(v) {
        readLabels(v)
    }
    fun direct(root:View):List<View> {
        if(root !is ViewGroup)return emptyList()
        edges[root]?.takeIf { it.size==root.childCount && it.indices.all { i->root.getChildAt(i)===it[i] } }?.let { return it }
        return (0 until root.childCount).mapNotNull { root.getChildAt(it) }.also {
            if(edges.size<6000)edges[root]=it
        }
    }
    /** Feature mutations can change hierarchy membership synchronously.
     * Keep only validated child edges across phases, not derived node lists. */
    fun nextPhase() { cached.clear();memoized.clear();labels.clear() }
    fun labelsChanged(view:View) { labels.remove(view);memoized.clear() }
    /** An actual hierarchy mutation invalidates flattened trees immediately.
     * Child edges are still checked against the live hierarchy. */
    fun structureChanged(parent:View?) {
        if(parent!=null)edges.remove(parent)
        nextPhase()
    }
    fun children(root:View):List<View> {
        cached[root]?.let { return it }
        return walk(root,6000).also { if(cached.size<64)cached[root]=it }
    }
    /** Keep per-feature pruning semantics while sharing native child lookups. */
    fun walk(root:View,limit:Int,accept:(View)->Boolean={true}):List<View> {
        val out=ArrayList<View>()
        val queue=java.util.ArrayDeque<View>()
        queue.add(root)
        var visited=0
        while(queue.isNotEmpty() && visited++<limit) {
            val node=queue.removeFirst()
            if(!accept(node))continue
            out.add(node)
            for(child in direct(node)) {
                if(visited+queue.size>=limit)break
                queue.addLast(child)
            }
        }
        return out
    }
    @Suppress("UNCHECKED_CAST")
    fun <T:Any> memo(root:View,key:String,build:()->T):T {
        memoized[root]?.get(key)?.let { return it as T }
        return build().also { if(memoized.size<128 || memoized.containsKey(root))
            memoized.getOrPut(root) { HashMap() }[key]=it }
    }
    companion object {
        private val local=ThreadLocal<UiTraversalEngine>()
        fun current():UiTraversalEngine?=local.get()
        /** Identity-based membership. The limit counts examined nodes including self. */
        fun ancestor(start:View?,limit:Int=Int.MAX_VALUE,match:(View)->Boolean):View? {
            var node=start
            var remaining=limit
            while(node!=null && remaining-->0) {
                if(match(node))return node
                node=node.parent as? View
            }
            return null
        }
        fun contains(root:View,child:View?,limit:Int=Int.MAX_VALUE):Boolean =
            ancestor(child,limit) { it===root }!=null
        private fun readLabels(v:View)=NodeLabels(
            (v as? android.widget.TextView)?.let { PlaybackTextCleanup.original(it).toString().trim() }.orEmpty(),
            v.contentDescription?.toString()?.trim().orEmpty())
        fun nodeLabels(v:View)=current()?.labels(v) ?: readLabels(v)
        fun <T> scoped(block:(UiTraversalEngine)->T):T {
            val prior=local.get()
            if(prior!=null)return block(prior)
            val index=UiTraversalEngine()
            local.set(index)
            try { return block(index) } finally { local.remove() }
        }
        fun collect(root:View,limit:Int=6000):List<View> {
            val index=current() ?: UiTraversalEngine()
            return if(limit==6000)index.children(root) else index.walk(root,limit)
        }
        fun childList(root:View):List<View> =
            current()?.direct(root) ?: if(root is ViewGroup)(0 until root.childCount).mapNotNull { root.getChildAt(it) } else emptyList()
    }
}
