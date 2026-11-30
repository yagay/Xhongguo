package com.yagay.xhongguo.hooks

/** Independent subtree masks preserve the old per-rule stop-at-parent
 * semantics while avoiding repeated visits to the same children. */
internal object LegacyUiRules {
    const val QUICK=1
    const val TOOLBAR=2
    const val PROGRESS=4
    const val REFRESH=8
    const val TOOLBAR_GUARD=16
    private data class Pending<T>(val node:T,val mask:Int)
    private inline fun <T:Any> traverse(root:T,mask:Int,limit:Int,stillCurrent:()->Boolean,apply:(T,Int)->Int,
                                            pushChildren:(T,Int,java.util.ArrayDeque<Pending<T>>)->Unit):Boolean {
        if(mask==0)return true
        var visited=0
        val stack=java.util.ArrayDeque<Pending<T>>()
        stack.push(Pending(root,mask))
        while(stack.isNotEmpty()) {
            if(visited++>=limit || !stillCurrent())return false
            val item=stack.pop()
            val left=item.mask and apply(item.node,item.mask).inv()
            if(!stillCurrent())return false
            if(left!=0)pushChildren(item.node,left,stack)
        }
        return true
    }
    fun <T:Any> walkIndexed(root:T,mask:Int,count:(T)->Int,child:(T,Int)->T?,limit:Int=Int.MAX_VALUE,
        stillCurrent:()->Boolean={true},apply:(T,Int)->Int):Boolean =
        traverse(root,mask,limit,stillCurrent,apply) { node,left,stack->
            for(i in count(node)-1 downTo 0)child(node,i)?.let { stack.push(Pending(it,left)) }
        }
    fun <T:Any> walk(root:T,mask:Int,children:(T)->List<T>,apply:(T,Int)->Int) {
        walkChildren(root,mask,children,Int.MAX_VALUE,apply=apply)
    }
    fun <T:Any> walkChildren(root:T,mask:Int,children:(T)->List<T>,limit:Int,
        stillCurrent:()->Boolean={true},apply:(T,Int)->Int):Boolean =
        traverse(root,mask,limit,stillCurrent,apply) { node,left,stack->
            val list=children(node)
            for(i in list.indices.reversed())stack.push(Pending(list[i],left))
        }
}
