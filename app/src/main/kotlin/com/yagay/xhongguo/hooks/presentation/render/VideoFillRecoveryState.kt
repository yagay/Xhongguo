package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** A foreground recovery ticket belongs to one Activity and one resume
 * epoch. A successful native measure ends the finite recovery window. */
internal class VideoFillRecoveryState<O:Any> {
    class Ticket<O:Any>(owner:O) {
        private val owner=WeakReference(owner)
        fun owns(value:O)=owner.get()===value
    }
    private var current:Ticket<O>?=null
    fun begin(owner:O)=Ticket(owner).also { current=it }
    fun pending(ticket:Ticket<O>,owner:O)=current===ticket && ticket.owns(owner)
    fun awaiting(owner:O)=current?.owns(owner)==true
    fun confirm(owner:O):Boolean {
        if(!awaiting(owner))return false
        current=null;return true
    }
    fun cancel(){current=null}
    companion object {
        fun shouldLayout(old:Any?,next:Any?,oldMode:Int,mode:Int,force:Boolean)=
            old!==next || oldMode!=mode || force && next!=null && mode!=0
    }
}
