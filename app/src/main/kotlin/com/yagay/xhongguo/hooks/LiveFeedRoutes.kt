package com.yagay.xhongguo.hooks

/** Semantic DEX anchors shared by discovery, runtime signature validation and tests.
 * A matching name is an output, never a query input. */
internal object LiveFeedRoutes {
    const val OWNER="com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl"
    data class Role(val id:String,val marker:String,val descriptors:List<String>,val listArg:Int,val selectedArg:Int?)
    val roles=listOf(
        Role("liveFirstData","[onFirstDataLoaded] tabType=",listOf("Ljava/lang/Integer;","Ljava/util/List;"),1,0),
        Role("liveMoreData","onMoreDataLoaded it.detailModels is empty",listOf("Ljava/util/List;"),0,null),
        Role("liveRefreshData","onRefreshDataLoaded: follow feed has no new content, reqType=",
            listOf("Ljava/util/List;","Lcom/dragon/read/component/shortvideo/data/saas/rpcmodel/SaasClientReqType;","I","Lkotlin/jvm/functions/Function0;"),0,null)
    )
    fun descriptor(type:Class<*>):String=if(type.isPrimitive)when(type) {
        Integer.TYPE->"I"
        Void.TYPE->"V"
        java.lang.Boolean.TYPE->"Z"
        else->type.name
    }else if(type.isArray)type.name.replace('.','/') else "L"+type.name.replace('.','/')+";"
    data class Match(val role:String,val method:String) {
        fun encode()=role+"|"+method
        companion object {
            fun decode(value:String):Match? {
                val parts=value.split('|')
                if(parts.size!=2 || parts[1].isBlank() || roles.none { it.id==parts[0] })return null
                return Match(parts[0],parts[1])
            }
        }
    }
    fun unique(matches:Collection<Match>):List<Match> = roles.mapNotNull { role->
        matches.filter { it.role==role.id }.distinct().singleOrNull()
    }
}
