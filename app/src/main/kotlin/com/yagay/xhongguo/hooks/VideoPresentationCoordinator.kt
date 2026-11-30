package com.yagay.xhongguo.hooks

/** Shared state policy for the two native ownership adapters. The adapters
 * still own their exact native lease and never adopt an unverified engine. */
internal object VideoPresentationCoordinator {
    /** Identity-based lease, never equals() on a native wrapper or adapter. */
    fun canReplace(current:Any?,requested:Any)=current==null || current===requested
    enum class State { NORMAL,ENTERING_MINI,MINI,RESTORING,AUDIO_ONLY,FAILED }
    class Cycle {
        var state=State.NORMAL
            private set
        private var wantsMini=false
        private var suppressed=false
        var userDismissed=false
            private set
        val returning get()=state==State.RESTORING
        fun clearDismissal() { userDismissed=false }
        fun leaveNormal() {
            wantsMini=true
            if(state==State.NORMAL || state==State.FAILED) {
                suppressed=false
                state=State.ENTERING_MINI
            }
        }
        fun requestMini():Boolean {
            if(suppressed || state==State.FAILED) return false
            wantsMini=true
            if(state==State.RESTORING) return false
            if(state!=State.MINI) state=State.ENTERING_MINI
            return true
        }
        fun mounted() { if(state==State.ENTERING_MINI && wantsMini && !suppressed) state=State.MINI }
        fun requestNormal() { wantsMini=false; suppressed=false }
        fun beginRestore() { state=State.RESTORING }
        fun finishRestore(ready:Boolean):Boolean {
            val again=ready && wantsMini && !suppressed
            if(!ready)wantsMini=false
            state=if(again) State.ENTERING_MINI else if(ready) State.NORMAL else State.FAILED
            return again
        }
        fun normal() { wantsMini=false; suppressed=false; state=State.NORMAL }
        fun cancelUncommitted() { if(state==State.ENTERING_MINI)normal() }
        fun dismiss() { wantsMini=false; suppressed=true;userDismissed=true; state=State.AUDIO_ONLY }
        fun fail() { wantsMini=false; state=State.FAILED }
    }
}
internal object RendererGeometry {
    /** Compare to an actual baseline, not an invented full-screen aspect.
     * Unknown baselines are verified by native bounds and frame evidence. */
    fun matches(width:Int,height:Int,expectedW:Int,expectedH:Int):Boolean =
        width>0 && height>0 &&
            (expectedW<=0 || width.toLong()*100 >= expectedW.toLong()*80 && width.toLong()*100 <= expectedW.toLong()*125) &&
            (expectedH<=0 || height.toLong()*100 >= expectedH.toLong()*80 && height.toLong()*100 <= expectedH.toLong()*125)
}

/** Main-thread reservation of the native display mount, including callbacks
 * before the overlay is published. Identity, not native equals(), is used. */
internal class PresentationMountGuard {
    private var owner:Any?=null
    private var engine:Any?=null
    fun enter(existingOwner:Any?,requestedOwner:Any,requestedEngine:Any):Boolean {
        if(owner!=null || !VideoPresentationCoordinator.canReplace(existingOwner,requestedOwner))return false
        owner=requestedOwner;engine=requestedEngine;return true
    }
    fun owns(requestedOwner:Any,requestedEngine:Any)=owner===requestedOwner && engine===requestedEngine
    fun exit(requestedOwner:Any,requestedEngine:Any) {
        if(owns(requestedOwner,requestedEngine)) { owner=null;engine=null }
    }
}


/** A terminal native event must retire a returning lease, not be swallowed
 * by the normal-return guard. Other presentation requests wait for verification. */
internal object PresentationExitPolicy {
    private val interrupting=setOf("native-exit","activity-destroy","session-replaced",
        "native-player-launch","new-engine","new-page-session","owner-invalid","background","audio-mode",
        "native-stop","native-release","native-releaseAsync")
    fun interruptsReturn(reason:String)=reason in interrupting
}
