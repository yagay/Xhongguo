package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Bounded structural lookup. Names of intermediate business classes are not
 * search keys. Never invoke methods, inspect static objects, or walk View graphs. */
internal object TypedFieldPath {
    fun unique(root:Class<*>,target:Class<*>,maxDepth:Int=3,maxEdges:Int=512,
               intermediate:(Class<*>)->Boolean):List<Field>? {
        require(maxDepth in 1..4 && maxEdges in 1..4096)
        val matches=ArrayList<List<Field>>(2)
        var edges=0
        var exhausted=false
        fun search(owner:Class<*>,path:List<Field>,seen:Set<Class<*>>) {
            if(matches.size>1 || exhausted || path.size>=maxDepth)return
            val fields=owner.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            for(f in fields) {
                if(++edges>maxEdges) { exhausted=true;return }
                val next=f.type
                if(target.isAssignableFrom(next))matches.add(path+f)
                else if(path.size+1<maxDepth && next !in seen && intermediate(next))
                    search(next,path+f,seen+next)
                if(matches.size>1 || exhausted)return
            }
        }
        return runCatching {
            search(root,emptyList(),setOf(root))
            if(exhausted)null else matches.singleOrNull()?.onEach { it.isAccessible=true }
        }.getOrNull()
    }
    fun parent(root:Any,path:List<Field>):Any? {
        var value:Any=root
        for(field in path.dropLast(1)) {
            if(!field.declaringClass.isInstance(value))return null
            value=field.get(value) ?: return null
        }
        return value.takeIf { path.lastOrNull()?.declaringClass?.isInstance(it)==true }
    }
}
