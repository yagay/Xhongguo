package com.yagay.xhongguo.hooks

/** Shared state policy for the two native ownership adapters. The adapters
 * still own their exact native lease and never adopt an unverified engine. */
internal object VideoPresentationCoordinator {
    /** Identity-based lease, never equals() on a native wrapper or adapter. */
    fun canReplace(current:Any?,requested:Any)=current==null || current===requested
    /** One upper-level exit dispatch. Each native adapter remains responsible
     * for proving that its own resource can be released. Never skip the second
     * owner just because the first one's rollback is still pending. */
    fun retireDisplays(reason:String,hideAudio:Boolean=false):Boolean {
        val page=FeatureFaultGuard.test("display-page-retire") { PageMiniPresentation.hide(reason) }
        if(hideAudio)FeatureFaultGuard.run("display-audio-retire") { InAppAudioBar.hideWindow() }
        val manager=FeatureFaultGuard.test("display-manager-retire") { NativeSeriesMiniBridge.hideDisplay(reason) }
        return page && manager
    }
    /** A failure in one native retirement must not strand another display. */
    fun activityDestroyed(a:android.app.Activity) {
        FeatureFaultGuard.run("display-manager-destroy") { NativeSeriesMiniBridge.onDestroyed(a) }
        FeatureFaultGuard.run("display-continuity-destroy") { InAppPlaybackContinuity.onDestroyed(a) }
        FeatureFaultGuard.run("display-overlay-destroy") { InAppMiniPlayer.onActivityClosed(a) }
    }
    fun retirePageDisplays(a:android.app.Activity) {
        FeatureFaultGuard.run("display-visibility-destroy") { PlayerVisibilityController.destroyed(a) }
        FeatureFaultGuard.run("display-page-destroy") { PageMiniPresentation.onDestroyed(a) }
        FeatureFaultGuard.run("display-audio-destroy") { InAppAudioBar.onPageDestroyed(a) }
    }
    // One upper-level command gate for both native backends. Native resource
    // rollback retains its independent lease; reentrant UI commands cannot
    // start another transition before the original command returns.
    private var commandOwner:Any?=null
    fun command(owner:Any,identity:NativePlaybackSession.Identity,work:()->Unit) {
        if(commandOwner!=null || !PlaybackDisplaySnapshot.valid(identity))return
        commandOwner=owner
        try { work() } finally { if(commandOwner===owner)commandOwner=null }
    }
    enum class State { NORMAL,ENTERING_MINI,MINI,RESTORING,AUDIO_ONLY,FAILED }
    /** The shared display lease, rather than adapter-local intent, is the
     * authority for the exclusive video/audio presentation slot. */
    fun displayedState():State=when(InAppMiniPlayer.displayPhase()) {
        DisplayLeaseCore.Phase.RESERVED->State.ENTERING_MINI
        DisplayLeaseCore.Phase.ACTIVE->State.MINI
        DisplayLeaseCore.Phase.EMPTY->if(InAppAudioBar.visible())State.AUDIO_ONLY else State.NORMAL
    }
    fun audioSlotAvailable()=InAppMiniPlayer.displayPhase()==DisplayLeaseCore.Phase.EMPTY
    fun audioSlotAvailable(identity:NativePlaybackSession.Identity)=
        audioSlotAvailable() && PlaybackDisplaySnapshot.valid(identity)
    fun videoSlotAvailable(owner:Any,engine:Any):Boolean =
        NativePlaybackSession.identity(engine)?.let { PlaybackDisplaySnapshot.valid(it) }==true &&
            InAppMiniPlayer.mayMount(owner)

    /** The audio fallback belongs to the same presentation authority as the
     * video lease. It cannot survive a playback identity replacement. */
    class Fallback internal constructor(identity:NativePlaybackSession.Identity,presentationOwner:android.app.Activity?,val forced:Boolean) {
        val engine=java.lang.ref.WeakReference(identity.engine)
        val owner=java.lang.ref.WeakReference(presentationOwner)
        private val nativeOwner=java.lang.ref.WeakReference(identity.owner)
        private val generation=identity.generation
        private val video=identity.videoId
        private val ownership=identity.ownership
        fun current(candidate:Any?):Boolean {
            val expected=engine.get() ?: return false
            if(candidate!==expected)return false
            val live=NativePlaybackSession.identity(expected) ?: return false
            return live.generation==generation && live.videoId==video && live.ownership==ownership && live.owner===nativeOwner.get()
        }
    }
    private var fallback:Fallback?=null
    fun fallbackRecord()=fallback
    fun chooseAudioFallback(identity:NativePlaybackSession.Identity,owner:android.app.Activity?,forced:Boolean):Boolean {
        if(!InAppMiniPlayer.displayEnabled || !PlaybackDisplaySnapshot.valid(identity))return false
        val existing=fallback
        fallback=Fallback(identity,owner,forced || existing?.let { it.current(identity.engine) && it.forced }==true)
        return true
    }
    fun clearFallback(engine:Any?=null):Fallback? {
        val old=fallback ?: return null
        if(engine!=null && old.engine.get()!==engine)return null
        fallback=null;return old
    }
    fun isFallback(engine:Any?)=InAppMiniPlayer.displayEnabled && fallback?.current(engine)==true

    /** Local native rollback obligations may overlap, but a new video mount
     * must be authorized for the current session's backend, never by a stale
     * local Cycle. */
    fun authorizeVideo(engine:Any,manager:Boolean):Boolean {
        val identity=NativePlaybackSession.identity(engine) ?: return false
        if(!PlaybackDisplaySnapshot.valid(identity) || !InAppMiniPlayer.displayEnabled)return false
        return if(manager)NativeSeriesMiniBridge.ownsEngine(engine)
        else identity.ownership!=NativePlaybackSession.Ownership.AUDIO_MANAGER && !NativeSeriesMiniBridge.ownsEngine(engine)
    }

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
        fun beginReturn() { requestNormal();beginRestore() }
        fun completeReturn(failed:Boolean,resetDismissal:Boolean=false) {
            if(resetDismissal)clearDismissal()
            if(failed)fail() else normal()
        }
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
