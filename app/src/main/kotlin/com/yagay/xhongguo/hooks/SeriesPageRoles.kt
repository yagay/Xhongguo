package com.yagay.xhongguo.hooks

/** Symbolic page role evidence, independent of DEX partition and obfuscated names. */
internal object SeriesPageRoles {
    data class ActivityEvidence(val presenterField:String,val presenter:String)
    data class PresenterEvidence(val presenter:String,val pagerField:String,val pager:String,
        val adapterField:String,val adapter:String,val key:String,val reverse:String,val fragment:String)
    data class ListenerEvidence(val listener:String,val presenterField:String,val presenter:String,
        val adapterField:String,val adapter:String,val key:String,val fragment:String,val detailPause:DetailPause?=null)
    data class DetailPause(val owner:String,val method:String)
    data class Listener(val owner:String,val presenterField:String,val detailPause:DetailPause?=null)
    data class Evidence(val activities:List<ActivityEvidence>,val presenters:List<PresenterEvidence>,
        val listeners:List<ListenerEvidence> = emptyList(),val listenersComplete:Boolean=true)
    data class Match(val presenterField:String,val presenter:String,val pagerField:String,val pager:String,
        val adapterField:String,val adapter:String,val key:String,val reverse:String,val fragment:String,
        val listener:Listener?=null) {
        fun encode()=(listOf(presenterField,presenter,pagerField,pager,adapterField,adapter,key,reverse,fragment)+
            (listener?.let { listOf(it.owner,it.presenterField) } ?: emptyList())+
            (listener?.detailPause?.let { listOf(it.owner,it.method) } ?: emptyList())).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size !in setOf(9,11,13) || p.any { it.isBlank() || it.length>512 } || p[2]==p[4] || p[3]==p[5])return null
                val detailPause=if(p.size==13)DetailPause(p[11],p[12]) else null
                val listener=if(p.size>=11)Listener(p[9],p[10],detailPause) else null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],listener)
            }
        }
    }
    fun join(activities:Collection<ActivityEvidence>,presenters:Collection<PresenterEvidence>,
        listeners:Collection<ListenerEvidence> = emptyList()):List<Match> =
        activities.flatMap { a->presenters.filter { it.presenter==a.presenter }.map { p->
            val listener=listeners.asSequence().filter {
                it.presenter==p.presenter && it.adapterField==p.adapterField && it.adapter==p.adapter &&
                    it.key==p.key && it.fragment==p.fragment
            }.map { Listener(it.listener,it.presenterField,it.detailPause) }.distinct().toList().singleOrNull()
            Match(a.presenterField,a.presenter,p.pagerField,p.pager,p.adapterField,p.adapter,p.key,p.reverse,p.fragment,listener)
        } }.distinct()
}
