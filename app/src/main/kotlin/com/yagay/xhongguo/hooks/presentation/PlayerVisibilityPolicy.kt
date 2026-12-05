package com.yagay.xhongguo.hooks

/** Pure presentation policy. A pause request is deliberately not evidence.
 * UNKNOWN is non-destructive: do not move a decoder on missing evidence. */
internal object PlayerVisibilityPolicy {
    enum class State { NORMAL,HIDDEN,UNKNOWN }
    enum class Page { SERIES,FEED,OTHER }
    data class Evidence(val sameActivity:Boolean,val otherPlayer:Boolean,val page:Page,
        val selectedSeries:String?,val feedSelected:Boolean?,val visibleFraction:Double?,
        val hostAttached:Boolean)
    fun decide(e:Evidence):State {
        if(!e.sameActivity)return if(e.otherPlayer)State.UNKNOWN else State.HIDDEN
        if(e.page==Page.SERIES) {
            if(e.selectedSeries=="page_series")return State.NORMAL
            if(e.selectedSeries=="page_series_detail")return State.HIDDEN
        }
        if(e.page==Page.FEED && e.feedSelected==false)return State.HIDDEN
        val fraction=e.visibleFraction
        if(e.hostAttached && fraction!=null && fraction>=0.60)return State.NORMAL
        if(fraction!=null && fraction<=0.10)return State.HIDDEN
        if(e.page==Page.FEED && e.feedSelected==true && e.hostAttached)return State.NORMAL
        return State.UNKNOWN
    }
}
