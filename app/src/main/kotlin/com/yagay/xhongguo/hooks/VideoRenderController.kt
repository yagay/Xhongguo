package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.view.TextureView
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil

/** One rendering policy for both page and official manager leases.
 * Native playback owns decoding; this layer owns the presentation transaction.
 * A stable TextureView host is never deliberately shrunk to mini dimensions.
 * SurfaceView keeps the native attach path because its compositing differs. */
internal object VideoRenderController {
    data class Plan(val requiresFixed:Boolean,val fixedSize:FixedHostGeometry.Size?)
    // Both ownership adapters use a single synchronous mutation boundary.
    // A reentrant callback must not initiate another native transfer.
    private val transaction=ThreadLocal<Any>()
    private val hostTickets=PresentationTickets()
    private fun advance(engine:Any) {
        NativeVideoHostBridge.cancelVerification(engine)
        hostTickets.advance(engine)
    }
    private fun guardedCurrent(engine:Any,check:()->Boolean):()->Boolean {
        val ticket=hostTickets.ticket(engine)
        return { hostTickets.ticket(engine)==ticket && check() }
    }
    private fun mutate(engine:Any,block:()->Boolean):Boolean {
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper() || transaction.get()!=null)return false
        transaction.set(engine)
        try {
            // A partially completed native bind can already invalidate an
            // earlier verification even when the operation returns false.
            advance(engine)
            return block()
        } finally { transaction.remove() }
    }
    fun plan(snapshot:NativeVideoHostBridge.Snapshot,engine:Any,target:Activity):Plan {
        val texture=snapshot.renderer?.type?.let { TextureView::class.java.isAssignableFrom(it) }==true
        if(!texture)return Plan(false,null)
        val content=target.findViewById<View>(android.R.id.content)
        val size=NativeVideoHostBridge.fixedSize(snapshot)
            ?: NativeVideoHostBridge.priorNormalSize(engine)
            ?: content?.let { FixedHostGeometry.size(it.width,it.height) }
        LogUtil.info("统一渲染控制: texture fixed="+size)
        return Plan(true,size)
    }
    fun mount(owner:Any,wrapper:Any,engine:Any,from:FrameLayout?,host:FrameLayout,
              snapshot:NativeVideoHostBridge.Snapshot,plan:Plan):Boolean {
        if(!InAppMiniPlayer.binding(owner,engine) || !NativeVideoHostBridge.baselineCurrent(snapshot,wrapper,engine) ||
            (plan.requiresFixed && plan.fixedSize==null))return false
        return mutate(engine) { NativeVideoHostBridge.mount(wrapper,engine,from,host,
            fixedOriginal=snapshot.takeIf { plan.requiresFixed }) }
    }
    fun restore(wrapper:Any,engine:Any,from:FrameLayout?,snapshot:NativeVideoHostBridge.Snapshot)=
        mutate(engine) { NativeVideoHostBridge.restore(wrapper,engine,from,snapshot) }
    /** Common success/verification transaction. The adapter retains its
     * native rollback and fallback policy; this layer owns display state. */
    fun mountedMini(cycle:VideoPresentationCoordinator.Cycle,wrapper:Any,engine:Any,host:FrameLayout?,
                    label:String,plan:Plan,snapshot:NativeVideoHostBridge.Snapshot,
                    current:()->Boolean,failed:()->Unit) {
        InAppAudioBar.videoMounted(engine)
        cycle.mounted()
        if(host!=null)verifyMini(wrapper,engine,host,label,plan,snapshot,current) { ready->
            InAppMiniPlayer.describeTransferred(engine,label+"-host-check")
            if(!ready)failed()
        }
    }
    fun verifyNormal(wrapper:Any,engine:Any,snapshot:NativeVideoHostBridge.Snapshot,
                     current:()->Boolean,done:(Boolean)->Unit) =
        NativeVideoHostBridge.verify(wrapper,engine,snapshot.host,"normal-return",guardedCurrent(engine,current),done,original=snapshot)
    fun verifyMini(wrapper:Any,engine:Any,host:FrameLayout,label:String,plan:Plan,
                   snapshot:NativeVideoHostBridge.Snapshot,current:()->Boolean,done:(Boolean)->Unit) =
        NativeVideoHostBridge.verify(wrapper,engine,host,label,guardedCurrent(engine,current),done,
            fixedOriginal=snapshot.takeIf { plan.requiresFixed },expectedFixed=plan.fixedSize)
}
