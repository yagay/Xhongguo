package com.yagay.xhongguo.hooks

import android.view.View
import android.widget.TextView
import java.util.IdentityHashMap

/** Read only for one right-control scan, before visibility/layout mutations. */
internal class RightControlSnapshot(val root:View,val nodes:List<View>,private val index:UiTraversalEngine) {
    private val typed=HashMap<String,List<View>>()
    private fun label(v:View)=index.labels(v)
    fun text(v:View)=label(v).text
    fun matches(v:View,values:Set<String>):Boolean=label(v).let { it.text in values || it.description in values }
    fun type(v:View,name:String)=NativeMetadataAccess.extendsType(v.javaClass,name)
    fun typed(name:String)=typed.getOrPut(name) { nodes.filter { type(it,name) } }
    fun subtree(v:View)=index.children(v)
    fun unique(values:Set<String>)=nodes.asSequence().filter { matches(it,values) }.take(2).toList().singleOrNull()
    val authorBinding by lazy { NativeRightControls.authorBinding(root) }
    val actionBindings by lazy { NativeRightControls.actionBindings(root) }
}
