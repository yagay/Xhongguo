package com.yagay.xhongguo.hooks

/** Symbolic page role evidence, independent of DEX partition and obfuscated names. */
internal object SeriesPageRoles {
    data class ActivityEvidence(val presenterField:String,val presenter:String)
    data class PresenterEvidence(val presenter:String,val pagerField:String,val pager:String,
        val adapterField:String,val adapter:String,val key:String,val reverse:String,val fragment:String)
    data class Evidence(val activities:List<ActivityEvidence>,val presenters:List<PresenterEvidence>)
    data class Match(val presenterField:String,val presenter:String,val pagerField:String,val pager:String,
        val adapterField:String,val adapter:String,val key:String,val reverse:String,val fragment:String) {
        fun encode()=listOf(presenterField,presenter,pagerField,pager,adapterField,adapter,key,reverse,fragment).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=9 || p.any { it.isBlank() || it.length>512 } || p[2]==p[4] || p[3]==p[5])return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8])
            }
        }
    }
    fun join(activities:Collection<ActivityEvidence>,presenters:Collection<PresenterEvidence>):List<Match> =
        activities.flatMap { a->presenters.filter { it.presenter==a.presenter }.map { p->
            Match(a.presenterField,a.presenter,p.pagerField,p.pager,p.adapterField,p.adapter,p.key,p.reverse,p.fragment)
        } }.distinct()
}
