package com.yagay.xhongguo.hooks

/** Manager ownership, native restoration baseline and mounted host are
 * distinct revisions. A decoder replacement cannot borrow the prior
 * decoder's baseline or detach a host still held by native code. */
internal class ManagerHostLeaseCore<H:Any,S:Any>(wrapper:Any,engine:Any) {
    class Owner(val wrapper:Any,val engine:Any)
    data class Baseline<H:Any,S:Any>(val owner:Owner,val host:H,val snapshot:S?)
    data class Visible<H:Any>(val owner:Owner,val host:H)
    data class Change<H:Any>(val ownerChanged:Boolean,val detached:Visible<H>?,val usable:Boolean)
    var owner=Owner(wrapper,engine)
        private set
    var baseline:Baseline<H,S>?=null
        private set
    var visible:Visible<H>?=null
        private set
    private var candidate:Visible<H>?=null
    fun mountPending()=candidate!=null
    fun owns(value:Owner)=owner===value
    fun observe(wrapper:Any,engine:Any,host:H?,oldVisibleStillBound:Boolean,miniHost:Boolean):Change<H> {
        val changed=owner.wrapper!==wrapper || owner.engine!==engine
        if(changed) { owner=Owner(wrapper,engine);baseline=null }
        if(candidate!=null)return Change(changed,null,false)
        val old=visible
        if(old!=null && (host===old.host || oldVisibleStillBound)) {
            return Change(changed,null,old.owner===owner && baseline!=null && host===old.host)
        }
        if(old!=null)visible=null
        if(host==null || miniHost) {
            baseline=null
            return Change(changed,old,false)
        }
        if(baseline?.host!==host || baseline?.owner!==owner)baseline=Baseline(owner,host,null)
        return Change(changed,old,true)
    }
    fun capture(wrapper:Any,engine:Any,host:H,snapshot:S?):Boolean {
        val current=baseline ?: return false
        if(owner.wrapper!==wrapper || owner.engine!==engine || current.owner!==owner ||
            current.host!==host || visible!=null)return false
        baseline=current.copy(snapshot=snapshot)
        return snapshot!=null
    }
    fun reserve(expected:Owner,host:H):Visible<H>? {
        if(candidate!=null || owner!==expected || baseline?.owner!==expected || baseline?.snapshot==null || visible!=null)return null
        return Visible(expected,host).also { candidate=it }
    }
    fun settle(expected:Visible<H>,held:Boolean):Boolean {
        if(candidate!==expected)return false
        candidate=null
        // A partially bound or unknown native host is retained for
        // explicit restoration even if the owner changed during bind.
        if(held)visible=expected
        return held && expected.owner===owner
    }
    fun mount(expected:Owner,host:H):Boolean {
        val ticket=reserve(expected,host) ?: return false
        return settle(ticket,true)
    }
    fun clearVisible(expected:Visible<H>):Boolean {
        if(visible!==expected)return false
        visible=null;return true
    }
}
