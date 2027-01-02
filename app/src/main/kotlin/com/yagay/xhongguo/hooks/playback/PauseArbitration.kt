package com.yagay.xhongguo.hooks

/** Pure, lazy priority policy. No native calls or settings are mutated here. */
internal object PauseArbitration {
    enum class Result { ALLOW, IN_APP, MINI, BACKGROUND }
    fun choose(hardAllow: Boolean, inApp: () -> Boolean, mini: () -> Boolean,
               background: () -> Boolean): Result {
        if (hardAllow) return Result.ALLOW
        if (inApp()) return Result.IN_APP
        if (mini()) return Result.MINI
        if (background()) return Result.BACKGROUND
        return Result.ALLOW
    }
}

/** Pure stop permission rules. Only verified navigation leases may protect playback.
 * Never suppress cleanup, explicit transport, audio interruption or a real
 * episode change. Unknown stop() is opt-in, release is never protected. */
/** Lazy evidence belongs to one synchronous native invocation only. */
internal class PauseCallEvidence {
    val stack:Array<StackTraceElement> by lazy(LazyThreadSafetyMode.NONE) { Thread.currentThread().stackTrace }
}

internal data class PauseDecisionContext(val evidence:PlaybackStopPolicy.Evidence,
    val permission:PlaybackStopPolicy.Decision,val generation:Long)

internal object PlaybackStopPolicy {
    private val cleanupMethods=setOf("onCompletion","onError","release","releaseAsync","playNext","playPrevious")
    private val gestureMethods=setOf("onClick","performClick","onSingleTapUp","onSingleTapConfirmed","onMediaButtonEvent")
    enum class Operation { PAUSE, STOP, RELEASE }
    enum class Reason { DISABLED, CLEANUP, TRANSITION, TRANSPORT, AUDIO, USER_GESTURE, UNVERIFIED, BACKGROUND, LIFECYCLE, DEFAULT_PROTECTION, NATIVE }
    data class Evidence(
        val operation:Operation, val active:Boolean, val verified:Boolean,
        val foreground:Boolean, val transition:Boolean=false, val transport:Boolean=false,
        val audio:Boolean=false, val cleanup:Boolean=false, val userGesture:Boolean=false,
        val lifecycle:Boolean=false, val defaultPause:Boolean=true,val defaultStop:Boolean=false, val navigationLease:Boolean=false
    )
    data class Decision(val protect:Boolean,val reason:Reason)
    /** Shared mandatory-allow priority, independent of which optional
     * protection backend is enabled. */
    fun hardReason(operation:Operation,cleanup:Boolean,transition:Boolean,transport:Boolean,
                   audio:Boolean,gesture:Boolean,lifecycle:Boolean):Reason?=when {
        operation==Operation.RELEASE || cleanup->Reason.CLEANUP
        transition->Reason.TRANSITION
        transport->Reason.TRANSPORT
        audio->Reason.AUDIO
        gesture && !lifecycle->Reason.USER_GESTURE
        else->null
    }
    fun decide(e:Evidence):Decision {
        if(!e.active)return Decision(false,Reason.DISABLED)
        hardReason(e.operation,e.cleanup,e.transition,e.transport,e.audio,e.userGesture,e.lifecycle)
            ?.let { return Decision(false,it) }
        return when {
        !e.verified -> Decision(false,Reason.UNVERIFIED)
        !e.foreground -> Decision(false,Reason.BACKGROUND)
        !e.navigationLease || !e.lifecycle -> Decision(false,Reason.NATIVE)
        e.operation==Operation.STOP -> if(e.defaultStop) Decision(true,Reason.LIFECYCLE) else Decision(false,Reason.NATIVE)
        e.defaultPause -> Decision(true,Reason.LIFECYCLE)
        else -> Decision(false,Reason.NATIVE)
        }
    }
    /** An inner ViewPager2 selection is a video transition; an outer
     * ViewPager scroll-state change is only UI navigation. */
    // Scoped to the synchronous dialog animation callback. No persistent lease.
    fun catalogExpansion(op:Operation,stack:Array<StackTraceElement>):Boolean {
        if(op!=Operation.PAUSE || userGesture(stack) || episodeSelection(stack) || cleanup(stack,op))return false
        val prefix="com.dragon.read.component.shortvideo.impl."
        val adapter=stack.indexOfFirst { it.className.startsWith(prefix+"v2.view.adapter.") }
        val dialog=stack.indexOfFirst { it.className==prefix+"catalogdialog.v2.ShortSeriesEpisodesDialogV2" }
        return adapter>=0 && dialog>adapter && stack.drop(dialog+1).any { it.methodName=="onAnimationEnd" }
    }
    fun episodeSelection(stack:Array<StackTraceElement>) = stack.any {
        it.methodName=="onPageSelected" && (it.className.startsWith("androidx.viewpager2.") ||
            it.className.startsWith("com.dragon.read.component.shortvideo.impl.v2.view.adapter."))
    }
    fun cleanup(stack:Array<StackTraceElement>,op:Operation) = stack.any {
        it.methodName in cleanupMethods ||
            (op==Operation.PAUSE && it.methodName=="stop")
    }
    fun userGesture(stack:Array<StackTraceElement>) = stack.any {
        it.methodName in gestureMethods
    }
}


/** Pending task departure is not confirmed background. Only an exact playing
 * session and lifecycle evidence can suppress a pause during the handoff. */
internal object BackgroundPausePolicy {
    const val HANDOFF_MS=3500L
    fun inHandoff(now:Long,armedAt:Long)=now-armedAt in 0L..HANDOFF_MS
    fun callback(stack:Array<StackTraceElement>):Boolean =
        stack.any { it.className=="com.ss.ttvideoengine.ListenerCompact" &&
            it.methodName=="onPlaybackStateChanged" }
    fun permits(operation:PlaybackStopPolicy.Operation,matching:Boolean,playing:Boolean,
                lifecycle:Boolean,callback:Boolean,previousLifecycle:Boolean,gesture:Boolean):Boolean =
        operation==PlaybackStopPolicy.Operation.PAUSE && matching && playing && !gesture &&
            (lifecycle || (callback && previousLifecycle))
}

/** Navigation is independent of playback continuity. Back/finish may need
 * the native pause callback to complete before the Activity can exit. */
internal object SeriesExitPolicy {
    fun isSeries(type:Class<*>?):Boolean=NativeBusinessResolver.knownPage(type)==NativeBusinessResolver.Page.SERIES ||
        NativeBusinessResolver.isLandscapePage(type)
    fun explicitStack(stack:Array<StackTraceElement>):Boolean = stack.any {
        it.methodName in setOf("onBackPressed","onBackInvoked","handleOnBackPressed","finish","finishAfterTransition") &&
            (it.className.startsWith("com.dragon.read.") || it.className.startsWith("androidx.activity.") ||
                it.className=="android.app.Activity")
    }
    fun allows(sameEngine:Boolean,seriesOwner:Boolean,finishing:Boolean,explicit:Boolean,scoped:Boolean):Boolean =
        sameEngine && seriesOwner && (finishing || explicit || scoped)
}

/** Exact owner, decoder and generation, with a synchronous Back scope and
 * a committed finish record. Back may merely dismiss a panel. */
internal class NavigationPlaybackCore<O:Any,E:Any> {
    enum class Phase { BACK, FINISH }
    class Ticket<O:Any,E:Any>(owner:O,engine:E?,val generation:Long,val phase:Phase) {
        private val owner=java.lang.ref.WeakReference(owner)
        private val engine=java.lang.ref.WeakReference(engine)
        fun ownerIs(value:O)=owner.get()===value
        fun matches(value:O,candidate:E,generation:Long)=ownerIs(value) &&
            engine.get()===candidate && this.generation==generation
    }
    @Volatile private var finishing:Ticket<O,E>?=null
    private val scoped=ThreadLocal<Ticket<O,E>>()
    fun enter(owner:O,engine:E?,generation:Long,phase:Phase):Ticket<O,E>? {
        val prior=scoped.get()
        scoped.set(Ticket(owner,engine,generation,phase))
        return prior
    }
    fun leave(prior:Ticket<O,E>?) {
        if(prior==null)scoped.remove() else scoped.set(prior)
    }
    fun commitFinish(owner:O,engine:E?,generation:Long) {
        finishing=Ticket(owner,engine,generation,Phase.FINISH)
    }
    fun exiting(owner:O,engine:E,generation:Long):Boolean =
        scoped.get()?.matches(owner,engine,generation)==true ||
            finishing?.matches(owner,engine,generation)==true
    fun finishing(owner:O)=finishing?.ownerIs(owner)==true ||
        scoped.get()?.let { it.phase==Phase.FINISH && it.ownerIs(owner) }==true
    fun resumed(owner:O) { finishing=null }
    fun destroyed(owner:O) { if(finishing?.ownerIs(owner)==true)finishing=null }
    fun sessionChanged(owner:O?,engine:E,generation:Long) {
        if(owner==null || finishing?.matches(owner,engine,generation)!=true)finishing=null
    }
}
internal object SeriesExitContext {
    private val core=NavigationPlaybackCore<android.app.Activity,Any>()
    fun enter(owner:android.app.Activity,engine:Any?,generation:Long)=
        core.enter(owner,engine,generation,NavigationPlaybackCore.Phase.BACK)
    fun enterFinish(owner:android.app.Activity,engine:Any?,generation:Long)=
        core.enter(owner,engine,generation,NavigationPlaybackCore.Phase.FINISH)
    fun leave(prior:NavigationPlaybackCore.Ticket<android.app.Activity,Any>?)=core.leave(prior)
    fun commitFinish(owner:android.app.Activity,engine:Any?,generation:Long) {
        // A successful native transfer may have changed ownership/generation
        // before finish unwinds. Never republish the departing owner's ticket.
        val identity=engine?.let(NativePlaybackSession::identity) ?: return
        if(identity.owner===owner && identity.generation==generation)core.commitFinish(owner,engine,generation)
    }
    fun matches(owner:android.app.Activity,engine:Any,generation:Long)=core.exiting(owner,engine,generation)
    fun finishing(owner:android.app.Activity)=owner.isFinishing || core.finishing(owner)
    fun resumed(owner:android.app.Activity)=core.resumed(owner)
    fun destroyed(owner:android.app.Activity)=core.destroyed(owner)
    fun playback(event:PlaybackEvent) {
        if(event.kind==PlaybackEventKind.PLAY)core.sessionChanged(event.owner,event.engine,event.generation)
    }
    fun allows(engine:Any?,stack:Array<StackTraceElement>):Boolean {
        if(engine==null || android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())return false
        // owner() filters finishing Activities. Read the committed identity.
        val identity=NativePlaybackSession.identity(engine) ?: return false
        val owner=identity.owner ?: return false
        return SeriesExitPolicy.allows(true,SeriesExitPolicy.isSeries(owner.javaClass),finishing(owner),
            SeriesExitPolicy.explicitStack(stack),matches(owner,engine,identity.generation))
    }
}
