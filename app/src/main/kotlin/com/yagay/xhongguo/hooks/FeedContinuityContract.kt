package com.yagay.xhongguo.hooks

import java.lang.reflect.Method

/** Feed tab visibility and drawer states owned by separate native callback pairs. */
internal object FeedContinuityContract {
    data class Match(val hidden:String,val visible:String,val drawerOpen:String,val drawerClose:String) {
        fun encode()=listOf(hidden,visible,drawerOpen,drawerClose).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==4 && p.distinct().size==4 && p.all { it.isNotBlank() && it.length<=512 })
                    Match(p[0],p[1],p[2],p[3]) else null
            }
        }
    }
    data class Binding(val hidden:Method,val visible:Method,val drawerOpen:Method,val drawerClose:Method)
    private val key=NativeContractRegistry.Key("feed-continuity",Binding::class.java)

    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(Match.decode(match.encode())==match)
        val type=Class.forName(LiveFeedRoutes.OWNER,false,loader)
        fun method(name:String)=NativeMethodRole.concrete(type,name,Void.TYPE)
        NativeContractRegistry.put(loader,key,Binding(method(match.hidden),method(match.visible),
            method(match.drawerOpen),method(match.drawerClose)))
        true
    }.getOrDefault(false)

    fun resolve(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
}
