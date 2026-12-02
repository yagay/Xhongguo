package com.yagay.xhongguo.hooks

/** Semantic DEX anchors shared by discovery, runtime signature validation and tests.
 * A matching name is an output, never a query input. */
internal object LiveFeedRoutes {
    const val OWNER="com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl"
    const val RAW_OWNER_PREFIX="com.dragon.read.component.biz.impl.bookmall.utils."
    const val RAW_ROUTE="liveRawData"
    const val RAW_MODEL="Lcom/dragon/read/feed/bookmall/subtab/model/VideoLiveModel;"
    const val DISPLAY_MODEL="Lcom/dragon/read/feed/bookmall/subtab/model/VideoTabSingleLiveModel;"
    const val ROOM="Lcom/dragon/read/rpc/model/LiveRoomData;"
    const val RESEARCH="Lcom/dragon/read/rpc/model/UserResearch;"
    data class Role(val id:String,val marker:String,val descriptors:List<String>,val listArg:Int,val selectedArg:Int?)
    val roles=listOf(
        Role("liveFirstData","[onFirstDataLoaded] tabType=",listOf("Ljava/lang/Integer;","Ljava/util/List;"),1,0),
        Role("liveMoreData","onMoreDataLoaded it.detailModels is empty",listOf("Ljava/util/List;"),0,null),
        Role("liveRefreshData","onRefreshDataLoaded: follow feed has no new content, reqType=",
            listOf("Ljava/util/List;","Lcom/dragon/read/component/shortvideo/data/saas/rpcmodel/SaasClientReqType;","I","Lkotlin/jvm/functions/Function0;"),0,null)
    )
    fun descriptor(type:Class<*>)=DexTypeDescriptor.of(type)
    data class Match(val role:String,val method:String,val owner:String=OWNER) {
        fun encode()=if(role==RAW_ROUTE)"$role|$method|$owner" else "$role|$method"
        companion object {
            fun decode(value:String):Match? {
                val parts=value.split('|')
                if(parts.size==3 && parts[0]==RAW_ROUTE && parts[1].isNotBlank() &&
                    parts[2].startsWith(RAW_OWNER_PREFIX) && parts[2].length<=512)
                    return Match(parts[0],parts[1],parts[2])
                if(parts.size!=2 || parts[1].isBlank() || roles.none { it.id==parts[0] })return null
                return Match(parts[0],parts[1])
            }
        }
    }
    fun unique(matches:Collection<Match>):List<Match> = roles.mapNotNull { role->
        matches.filter { it.role==role.id }.distinct().singleOrNull()
    }

    data class Register(val offset:Int,val value:Int)
    data class Read(val offset:Int,val value:Int,val receiver:Int)
    data class Invocation(val offset:Int,val args:List<Int>)

    fun hasRawConversion(branches:List<Int>,models:List<Register>,rooms:List<Read>,research:List<Read>,
                         copies:List<Invocation>,adds:List<Invocation>):Boolean = copies.any { copy ->
        if(copy.args.size!=3)return@any false
        val (model,room,userResearch)=copy.args
        if(adds.none { it.args.getOrNull(1)==model && it.offset in (copy.offset+1)..(copy.offset+48) })return@any false
        models.any { newModel ->
            val input=rooms.firstOrNull { r -> r.value==room && r.offset in (newModel.offset+1) until copy.offset }
            newModel.value==model && input!=null &&
                branches.any { it<newModel.offset && copy.offset-it<=64 } &&
                research.any { u -> u.value==userResearch && u.receiver==input.receiver &&
                    u.offset in (input.offset+1) until copy.offset }
        }
    }
}
