package com.yagay.xhongguo.hooks

/** Independent subtree masks preserve the old per-rule stop-at-parent
 * semantics while avoiding repeated visits to the same children. */
internal object LegacyUiRules {
    const val QUICK=1
    const val TOOLBAR=2
    const val PROGRESS=4
    const val REFRESH=8
    private data class Pending<T>(val node:T,val mask:Int)
    fun <T:Any> walkIndexed(root:T,mask:Int,count:(T)->Int,child:(T,Int)->T?,apply:(T,Int)->Int) {
        if(mask==0)return
        val stack=java.util.ArrayDeque<Pending<T>>()
        stack.push(Pending(root,mask))
        while(stack.isNotEmpty()) {
            val item=stack.pop()
            val left=item.mask and apply(item.node,item.mask).inv()
            if(left==0)continue
            for(i in count(item.node)-1 downTo 0)child(item.node,i)?.let { stack.push(Pending(it,left)) }
        }
    }
    fun <T:Any> walk(root:T,mask:Int,children:(T)->List<T>,apply:(T,Int)->Int) {
        val stack=java.util.ArrayDeque<Pending<T>>()
        stack.push(Pending(root,mask))
        while(stack.isNotEmpty()) {
            val item=stack.pop()
            if(item.mask==0)continue
            val left=item.mask and apply(item.node,item.mask).inv()
            if(left==0)continue
            val list=children(item.node)
            for(i in list.indices.reversed())stack.push(Pending(list[i],left))
        }
    }
}
