package com.yagay.xhongguo.hooks

/** Serialized, fingerprint-scoped semantic match, not a permission to mutate.
 * Reflection validation and native family policy remain independent. */
internal object SwipeReleaseRoles {
    const val ADAPTER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.a"
    const val HANDLER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.PlayerHandlerExt"
    const val CONFIG="com.dragon.read.component.shortvideo.api.config.ssconfig.ShortPlayerDelayReleaseV733"
    const val ADAPTER_DESC="Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/a;"
    const val HANDLER_DESC="Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/PlayerHandlerExt;"
    const val MODE_DESC="Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/PlayerHandlerExt\$PlayerReleaseMode;"
    const val CONFIG_DESC="Lcom/dragon/read/component/shortvideo/api/config/ssconfig/ShortPlayerDelayReleaseV733;"
    /** Compact symbolic evidence survives individual DEX readers. The
     * switch owner and descriptor are fixed by the inspected native call. */
    data class Reset(val reset:String,val switch:String,val player:String,val getter:String,
        val handlerLazy:String,val pending:String,val callback:String,val configLazy:String)
    data class Switch(val switch:String,val player:String,val current:String,val next:String,
        val lookupOwner:String,val lookup:String,val create:String)
    data class Evidence(val resets:List<Reset>,val switches:List<Switch>)
    fun join(resets:Collection<Reset>,switches:Collection<Switch>):List<Match> =
        resets.flatMap { r->switches.filter { s->s.switch==r.switch && s.player==r.player }.map { s->
            Match(r.reset,r.switch,r.getter,r.handlerLazy,s.current,s.next,r.pending,r.callback,
                r.configLazy,s.lookupOwner,s.lookup,s.create)
        } }.distinct()
    data class Match(val reset:String,val switch:String,val getter:String,val handlerLazy:String,
        val current:String,val next:String,val pending:String,val callback:String,val configLazy:String,
        val lookupOwner:String,val lookup:String,val create:String) {
        fun encode()=listOf(reset,switch,getter,handlerLazy,current,next,pending,callback,configLazy,lookupOwner,lookup,create).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=12 || p.any { it.isBlank() || it.length>512 } || p[4]==p[5] || p[6]==p[7])return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9],p[10],p[11])
            }
        }
    }
}
