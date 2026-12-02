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
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper() || transaction.get()!=null ||
            !ExtraSurfaceMiniBackend.permitsHostTransfer(engine))return false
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
              snapshot:NativeVideoHostBridge.Snapshot,plan:Plan,
              current:()->Boolean={true},prepare:()->Boolean={true},commit:()->Boolean={true}):Boolean {
        if(!InAppMiniPlayer.binding(owner,engine) || !NativeVideoHostBridge.baselineCurrent(snapshot,wrapper,engine) ||
            (plan.requiresFixed && plan.fixedSize==null))return false
        return mutate(engine) {
            if(!current() || !InAppMiniPlayer.binding(owner,engine) || !prepare() || !current() ||
                !InAppMiniPlayer.binding(owner,engine) || !NativeVideoHostBridge.baselineCurrent(snapshot,wrapper,engine))return@mutate false
            NativeVideoHostBridge.mount(wrapper,engine,from,host,
                fixedOriginal=snapshot.takeIf { plan.requiresFixed }) && current() &&
                NativeVideoHostBridge.bound(wrapper,engine,host) && commit() && current() &&
                NativeVideoHostBridge.bound(wrapper,engine,host)
        }
    }
    fun recover(wrapper:Any,engine:Any,snapshot:NativeVideoHostBridge.Snapshot)=
        mutate(engine) { NativeVideoHostBridge.recover(wrapper,engine,snapshot) }
    fun restore(wrapper:Any,engine:Any,from:FrameLayout?,snapshot:NativeVideoHostBridge.Snapshot,
                current:()->Boolean={true},prepare:()->Boolean={true},detached:()->Boolean={true})=
        mutate(engine) {
            current() && prepare() && current() && NativeVideoHostBridge.restore(wrapper,engine,from,snapshot) &&
                NativeVideoHostBridge.bound(wrapper,engine,snapshot.host) && detached()
        }
    /** Common success/verification transaction. The adapter retains its
     * native rollback and fallback policy; this layer owns display state. */
    fun mountedMini(cycle:VideoPresentationCoordinator.Cycle,wrapper:Any,engine:Any,host:FrameLayout?,
                    label:String,plan:Plan,snapshot:NativeVideoHostBridge.Snapshot,
                    current:()->Boolean,failed:()->Unit) {
        val valid=guardedCurrent(engine,current)
        if(host==null) { if(valid())failed();return }
        verifyMini(wrapper,engine,host,label,plan,snapshot,valid) { ready->
            if(!valid())return@verifyMini
            InAppMiniPlayer.describeTransferred(engine,label+"-host-check")
            if(ready) {
                cycle.mounted()
                if(cycle.state==VideoPresentationCoordinator.State.MINI)InAppAudioBar.videoMounted(engine)
            } else failed()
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
