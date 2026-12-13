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

/** Pure stop permission rules. Lifecycle evidence is only required by the
 * compatibility mode; the default mode protects a verified active session.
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
        val lifecycle:Boolean=false, val defaultPause:Boolean=true,val defaultStop:Boolean=false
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
        e.operation==Operation.STOP -> if(e.defaultStop) Decision(true,Reason.DEFAULT_PROTECTION) else Decision(false,Reason.NATIVE)
        e.lifecycle -> Decision(true,Reason.LIFECYCLE)
        e.defaultPause -> Decision(true,Reason.DEFAULT_PROTECTION)
        else -> Decision(false,Reason.NATIVE)
        }
    }
    /** An inner ViewPager2 selection is a video transition; an outer
     * ViewPager scroll-state change is only UI navigation. */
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

/** Exact synchronous native invocation; nested callbacks restore the prior
 * ticket, and no delayed blanket exemption can leak to a new episode. */
internal object SeriesExitContext {
    data class Ticket(val owner:android.app.Activity,val engine:Any?,val generation:Long)
    private val local=ThreadLocal<Ticket>()
    fun enter(owner:android.app.Activity,engine:Any?,generation:Long):Ticket? {
        val prior=local.get()
        local.set(Ticket(owner,engine,generation))
        return prior
    }
    fun leave(prior:Ticket?) { if(prior==null)local.remove() else local.set(prior) }
    fun matches(owner:android.app.Activity,engine:Any,generation:Long):Boolean =
        local.get()?.let { it.owner===owner && it.engine===engine && it.generation==generation }==true
    fun resumed(owner:android.app.Activity) {
        if(local.get()?.owner?.let { it!==owner }==true)local.remove()
    }
    fun allows(engine:Any?,stack:Array<StackTraceElement>):Boolean {
        if(engine==null || android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())return false
        val owner=NativePlaybackSession.owner() ?: return false
        return SeriesExitPolicy.allows(NativePlaybackSession.engine()===engine,SeriesExitPolicy.isSeries(owner.javaClass),
            owner.isFinishing,SeriesExitPolicy.explicitStack(stack),matches(owner,engine,NativePlaybackSession.generation()))
    }
}
