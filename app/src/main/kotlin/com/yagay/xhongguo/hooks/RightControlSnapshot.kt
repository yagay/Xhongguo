package com.yagay.xhongguo.hooks

import android.view.View
import android.widget.TextView
import java.util.IdentityHashMap

/** Read only for one right-control scan, before visibility/layout mutations. */
internal class RightControlSnapshot(val root:View,val nodes:List<View>,private val index:UiTraversalEngine) {
    private data class Label(val text:String,val description:String)
    private val labels=IdentityHashMap<View,Label>()
    private val typed=HashMap<String,List<View>>()
    private fun label(v:View)=labels.getOrPut(v) {
        Label((v as? TextView)?.let { PlaybackTextCleanup.original(it).toString().trim() }.orEmpty(),
            v.contentDescription?.toString()?.trim().orEmpty())
    }
    fun text(v:View)=label(v).text
    fun matches(v:View,values:Set<String>):Boolean=label(v).let { it.text in values || it.description in values }
    fun type(v:View,name:String)=NativeMetadataAccess.extendsType(v.javaClass,name)
    fun typed(name:String)=typed.getOrPut(name) { nodes.filter { type(it,name) } }
    fun subtree(v:View)=index.children(v)
    fun unique(values:Set<String>)=nodes.asSequence().filter { matches(it,values) }.take(2).toList().singleOrNull()
    val authorBinding by lazy { NativeRightControls.authorBinding(root) }
}
