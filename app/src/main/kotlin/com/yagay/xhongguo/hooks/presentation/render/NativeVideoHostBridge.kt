package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.TextureView
import android.graphics.Matrix
import android.graphics.Rect
import android.util.Size
import java.lang.reflect.Constructor
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method

/** One verified native host transaction for both page and manager ownership.
 * Never invent a decoder, reuse a stale Surface holder, or mutate page layout. */
internal object NativeVideoHostBridge {
    private val main = Handler(Looper.getMainLooper())
    private data class Contract(val engine: NativeHostRead,val host: NativeHostRead,val bind: Method,
        val holder: Field,val getView: Method,val available: Method,val setMode: Method?,
        val surfaceHelper: Field?,val textureHelper: Field?,val oldMode: Field?,
        val newModeConfig: Field?,val configMode: Field?,val customMode: Field?,
        val configExtra: Field?,val configRatio: Field?,val configCtor: Constructor<*>?,val setVideoSize: Method)
    @Volatile private var contract: Contract? = null
    private data class Args(val host: WeakReference<FrameLayout>,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val mode: Int?,val identity:RenderBaselineIdentity,
        val revision:NativeHostBindRevision.Ticket?)
    private val observed = WeakIdentityStore<Any,Args>()
    private val bindRevision=NativeHostBindRevision()
    // One latest host observation per wrapper; shared binding and normal
    // attach are alternative native evidence, never competing caches.
    private val internal = ThreadLocal<Boolean>()
    data class RenderConfig(val mode:Int,val extra:Int?,val ratio:Float)
    data class RendererSnapshot(val type:Class<*>,val hostWidth:Int,val hostHeight:Int,
        val width:Int,val height:Int,val layout:FrameLayout.LayoutParams?,val matrix:Matrix?,
        val scaleX:Float,val scaleY:Float,val translationX:Float,val translationY:Float,
        val videoSize:Size?,val config:RenderConfig?,val videoId:String?,
        val parentWidth:Int=0,val parentHeight:Int=0,val measureWidth:Int?=null,val measureHeight:Int?=null)
    data class Snapshot(val host: FrameLayout,val mode: Int?,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val observedArgs: Boolean,
        val renderer:RendererSnapshot?,val identity:RenderBaselineIdentity)
    private val verification=RenderVerificationController(main)
    fun cancelVerification(engine:Any)=verification.cancel(engine)
    @Volatile private var rendererObservers:NativeRendererObservers?=null
    private data class Measure(val parent:WeakReference<View>,val width:Int,val height:Int)
    private val measures=WeakIdentityStore<View,Measure>()
    private data class NormalGeometry(val id:String?,val generation:Long,val snapshot:RendererSnapshot)
    private val normalGeometry=WeakIdentityStore<Any,NormalGeometry>()
    private fun log(s: String) = LogUtil.info("V3 统一视频宿主: $s")
    private fun discoveredRenderContract(loader:ClassLoader,host:NativeHostContractResolver.Contract):Contract {
        fun method(name:String,type:Class<*>,vararg args:Class<*>):Method=host.holder.type.getMethod(name,*args).apply {
            require(returnType==type && !java.lang.reflect.Modifier.isStatic(modifiers))
        }
        val modes=NativeRendererModes.resolve(loader)
        val attach=NativeRenderAttachContract.verified(loader)
        return Contract(host.engineRead(),host.hostRead(),host.bind,host.holder,method("getView",View::class.java),
            method("isSurfaceAvailable",java.lang.Boolean.TYPE),attach?.setter,modes?.surfaceHelper,modes?.textureHelper,
            modes?.oldMode,modes?.newModeConfig,modes?.configMode,modes?.customMode,modes?.configExtra,modes?.configRatio,modes?.configCtor,
            method("setVideoSize",Void.TYPE,Integer.TYPE,Integer.TYPE))
    }
    private fun observeNativeBind(module:MainHook,audit:HookBindingAudit,registered:Contract,route:String):Boolean =
        audit.observers.observe(module,registered.bind,route) { chain ->
            if(internal.get()==true)return@observe null
            val wrapper=chain.thisObject ?: return@observe null
            val target=chain.getArg(0) as? FrameLayout ?: return@observe null
            val first=chain.getArg(2) as? Boolean ?: return@observe null
            val second=chain.getArg(3) as? Boolean ?: return@observe null
            val delayed=chain.getArg(4) as? Boolean ?: return@observe null
            val mode=chain.getArg(5) as? Int
            val ticket=bindRevision.begin(wrapper)
            fun publish() {
                if(Looper.myLooper()!=Looper.getMainLooper())return
                // Discovery may complete after this observer was installed. Reuse
                // only the matching physical binding; do not keep partial roles.
                val c=contract?.takeIf { it.bind==registered.bind } ?: return
                if(!bindRevision.current(wrapper,ticket))return
                val engine=c.engine.invoke(wrapper) ?: return
                val identity=identity(wrapper,engine)
                if(c.host.invoke(wrapper)!==target || c.engine.invoke(wrapper)!==engine ||
                    !bindRevision.commit(wrapper,ticket))return
                observed[wrapper]=Args(WeakReference(target),first,second,delayed,mode,identity,ticket)
                renderer(c,wrapper)?.takeIf { within(it,target) }?.let { rendererObservers?.observeMeasure(it) }
                log("原生共享宿主参数已采集 mode=$mode")
            }
            ::publish
        }
    @Synchronized fun install(module: MainHook,loader: ClassLoader,pkg: String,version: String?,audit: HookBindingAudit) {
        if (pkg != TargetNames.CN_PACKAGE) return
        if(rendererObservers==null)rendererObservers=NativeRendererObservers(module,audit,{ view,parent,width,height ->
            measures[view]=Measure(WeakReference(parent),width,height)
        },verification::watching,verification::frame)
        installDiscovered(module,loader,audit)
        ExtraSurfaceMiniBackend.install(module,loader,audit)
    }
    /** Record the flags from the native bind before reusing them in a transfer.
     * The rendering roles are required before a snapshot or mount can proceed. */
    private fun installDiscovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        runCatching {
            val d=NativeHostContractResolver.resolve(loader) ?: return
            val candidate=discoveredRenderContract(loader,d)
            val existing=contract
            if(existing!=null && existing.bind!=candidate.bind)return@runCatching
            val c=if(existing==null || candidate.configCtor!=null && candidate.setMode!=null)candidate else existing
            val ok=existing!=null || observeNativeBind(module,audit,c,"unified-native-host-modern")
            if(ok) {
                contract=c
                VideoFillController.install(module,loader,audit)
                // The SDK callback is distinct from synthetic onRenderStart and Surface creation.
                runCatching {
                    val first=d.wrapper.getDeclaredMethod("OnFirstFrameAfterSurfaceChange",d.engine.type).apply {
                        require(returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
                    }
                    audit.observers.observeAfter(module,first,"native-series-surface-first-frame","xh_series_surface_first_frame") { chain,_->
                        val wrapper=chain.thisObject ?: return@observeAfter
                        val engine=chain.getArg(0) ?: return@observeAfter
                        val current=contract?.takeIf { it.bind==c.bind } ?: return@observeAfter
                        if(current.engine.invoke(wrapper)!==engine)return@observeAfter
                        val host=current.host.invoke(wrapper) as? FrameLayout ?: return@observeAfter
                        val snapshot=identity(wrapper,engine)
                        val revision=bindRevision.stamp(wrapper)
                        val wrapperRef=WeakReference(wrapper)
                        val engineRef=WeakReference(engine)
                        val hostRef=WeakReference(host)
                        val work=Runnable { FeatureFaultGuard.run("native-series-surface-first-frame") {
                            val w=wrapperRef.get() ?: return@run
                            val e=engineRef.get() ?: return@run
                            val h=hostRef.get() ?: return@run
                            if(!snapshot.matchesDeferred(w,e,NativePlaybackSession.videoId(e),
                                    NativePlaybackSession.identity(e)?.generation) ||
                                !bindRevision.current(w,revision) || current.engine.invoke(w)!==e || current.host.invoke(w)!==h || contract?.bind!=current.bind)return@run
                            val r=renderer(current,w)
                            if(r!=null && within(r,h) && r.isAttachedToWindow)UiWorkBudget.surfaceFirstFrame(e,h)
                        } }
                        if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                    }
                }.onFailure { LogUtil.warn("全集真实首帧观察不可用 "+it.javaClass.simpleName) }
                installNormalObservation(module,loader,audit)
                log("动态原生宿主合同 shared=$ok")
            }
        }.onFailure { LogUtil.error("动态视频宿主验证失败",it) }
    }
    private var normalBinding:NativeRenderAttachContract.Binding?=null
    @Synchronized fun installNormalObservation(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val c=contract ?: return
        val d=NativeHostContractResolver.resolve(loader) ?: return
        val roles=NativeRenderAttachContract.verified(loader) ?: return
        if(roles.setter!=c.setMode || d.bind!=c.bind)return
        if(normalBinding!=null && normalBinding!=roles) {
            LogUtil.warn("正常宿主动态合同与已注册合同冲突，保留原合同")
            return
        }
        fun liveContract()=contract?.takeIf { it.bind==c.bind && it.setMode==roles.setter }
        fun captureAttach(w:Any,e:Any,host:FrameLayout,mode:Int,revision:NativeHostBindRevision.Ticket?,normalAttach:Boolean) {
            val live=liveContract() ?: return
            if(!bindRevision.settled(w,revision) || live.engine.invoke(w)!==e || live.host.invoke(w)!==host || roles.mode.getInt(w)!=mode)return
            val view=renderer(live,w) ?: return
            if(!within(view,host))return
            rendererObservers?.observeMeasure(view)
            // A frame callback alone cannot prove the shared bind boolean arguments.
            // Only an observed normal attach authorizes the default flag set.
            if(!normalAttach)return
            if(!bindRevision.current(w,revision) || live.engine.invoke(w)!==e || live.host.invoke(w)!==host)return
            // An actual normal attach supersedes the previous shared-bind flags.
            observed[w]=Args(WeakReference(host),false,false,false,mode,identity(w,e),revision)
            log("正常播放宿主参数已采集 mode=$mode renderer="+view.javaClass.simpleName)
        }
        val attached=audit.observers.observe(module,roles.attach,"unified-native-host-normal-attach") { chain->
            val w=chain.thisObject;val target=chain.getArg(0) as? FrameLayout;val mode=chain.getArg(1) as? Int
            if(w==null || target==null || mode==null || internal.get()==true)null else {
                val revision=bindRevision.begin(w)
                ({
                    FeatureFaultGuard.run("native-normal-host-capture") {
                        if(Looper.myLooper()!=Looper.getMainLooper() || !bindRevision.current(w,revision))return@run
                        val live=liveContract()?.engine?.invoke(w)
                        if(live!=null && liveContract()?.host?.invoke(w)===target && roles.mode.getInt(w)==mode &&
                            bindRevision.commit(w,revision))captureAttach(w,live,target,mode,revision,true)
                    }
                    Unit
                })
            }
        }
        val rendered=runCatching {
            val render=d.wrapper.getDeclaredMethod("onRenderStart",d.engine.type)
            audit.observers.observe(module,render,"unified-native-host-render-mode") { chain->
                val w=chain.thisObject;val e=chain.getArg(0)
                if(w==null || e==null || internal.get()==true)null else {
                    val expected=identity(w,e)
                    val host=liveContract()?.host?.observe(w) as? NativeHostRead.Observation.Known
                    val target=host?.value as? FrameLayout
                    val revision=bindRevision.stamp(w)
                    if(target==null)null else ({
                        val work=Runnable {
                            FeatureFaultGuard.run("native-render-host-capture") {
                                if(!expected.matchesDeferred(w,e,NativePlaybackSession.videoId(e),NativePlaybackSession.identity(e)?.generation) ||
                                    !bindRevision.current(w,revision) || liveContract()?.host?.invoke(w)!==target)return@run
                                captureAttach(w,e,target,roles.mode.getInt(w),revision,false)
                            }
                        }
                        if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                        Unit
                    })
                }
            }
        }.getOrDefault(false)
        if(attached || rendered)normalBinding=roles
        log("原生正常宿主合同 attach=$attached render=$rendered")
    }
    /** A read-only observation contract is not a presentation capability. */
    private fun canTransfer(c:Contract,loader:ClassLoader):Boolean =
        c.configCtor!=null && NativeRenderAttachContract.authorizes(loader,c.bind,c.setMode)
    fun available():Boolean {
        val c=contract ?: return false
        val loader=c.bind.declaringClass.classLoader ?: return false
        return canTransfer(c,loader)
    }
    private fun identity(w:Any,e:Any)=RenderBaselineIdentity(w,e,NativePlaybackSession.videoId(e),NativePlaybackSession.identity(e)?.generation)
    private fun matches(id:RenderBaselineIdentity,w:Any,e:Any)=id.matches(w,e,NativePlaybackSession.videoId(e),NativePlaybackSession.identity(e)?.generation)
    fun baselineCurrent(snapshot:Snapshot,w:Any,e:Any)=matches(snapshot.identity,w,e)
    private fun arguments(w:Any,e:Any,host:FrameLayout?):Args?=observed[w]?.takeIf {
        it.host.get()===host && matches(it.identity,w,e) && bindRevision.settled(w,it.revision)
    }
    private fun mode(c:Contract,w:Any):Int? = runCatching {
        val holder=c.holder.get(w) ?: return@runCatching null
        val view=c.getView.invoke(holder) ?: return@runCatching null
        if (c.customMode?.declaringClass?.isInstance(view)==true) return@runCatching c.customMode.getInt(view)
        val helper=when {
            c.surfaceHelper?.declaringClass?.isInstance(view)==true -> c.surfaceHelper.get(view)
            c.textureHelper?.declaringClass?.isInstance(view)==true -> c.textureHelper.get(view)
            else -> null
        } ?: return@runCatching null
        when {
            c.oldMode?.declaringClass?.isInstance(helper)==true -> c.oldMode.getInt(helper)
            c.newModeConfig?.declaringClass?.isInstance(helper)==true -> c.newModeConfig.get(helper)?.let { c.configMode?.getInt(it) }
            else -> null
        }
    }.getOrNull()
    private fun renderer(c:Contract,w:Any):View? =
        c.holder.get(w)?.let { c.getView.invoke(it) as? View }
    private fun helper(c:Contract,view:View):Any? = when {
        c.surfaceHelper?.declaringClass?.isInstance(view)==true->c.surfaceHelper.get(view)
        c.textureHelper?.declaringClass?.isInstance(view)==true->c.textureHelper.get(view)
        else->null
    }
    private fun configuration(c:Contract,view:View):RenderConfig? {
        val h=helper(c,view) ?: return null
        if(c.newModeConfig?.declaringClass?.isInstance(h)!=true) return null
        val q=c.newModeConfig.get(h) ?: return null
        return RenderConfig(c.configMode?.getInt(q) ?: return null,c.configExtra?.get(q) as? Int,c.configRatio?.getFloat(q) ?: return null)
    }
    private fun capture(c:Contract,w:Any,engine:Any,host:FrameLayout):RendererSnapshot? {
        val view=renderer(c,w) ?: return null
        if(!within(view,host)) return null
        val lp=(view.layoutParams as? FrameLayout.LayoutParams)?.let { FrameLayout.LayoutParams(it) }
        val parent=view.parent as? View
        val measure=measures[view]?.takeIf { it.parent.get()===parent }
        return RendererSnapshot(view.javaClass,host.width,host.height,view.width,view.height,lp,
            (view as? TextureView)?.getTransform(Matrix()),view.scaleX,view.scaleY,view.translationX,view.translationY,
            NativeMetadataAccess.call(view,"getVideoSize") as? Size,configuration(c,view),NativePlaybackSession.videoId(engine),
            parent?.width ?: 0,parent?.height ?: 0,measure?.width,measure?.height)
    }
    private fun sameVideo(r:RendererSnapshot,view:View,engine:Any)=
        r.type==view.javaClass && r.videoId!=null && r.videoId==NativePlaybackSession.videoId(engine)
    private fun geometryCompatible(r:RendererSnapshot,host:FrameLayout,view:View,engine:Any):Boolean =
        sameVideo(r,view,engine) && VideoRenderPolicy.sameHost(r.hostWidth,r.hostHeight,host.width,host.height)
    private fun applyRenderer(c:Contract,w:Any,engine:Any,host:FrameLayout,r:RendererSnapshot?,
                              nativeMode:Int?,recovery:Boolean):Boolean {
        val view=renderer(c,w) ?: return false
        val baseline=identity(w,engine)
        val holder=c.holder.get(w) ?: return false
        val revision=bindRevision.stamp(w)
        fun current()=bindRevision.settled(w,revision) && matches(baseline,w,engine) && bound(w,engine,host) &&
            c.holder.get(w)===holder && renderer(c,w)===view && within(view,host)
        if(!current())return false
        val same=r!=null && geometryCompatible(r,host,view,engine)
        if(nativeMode!=null)c.setMode?.invoke(holder,nativeMode)
        if(!current())return false
        if(r!=null && sameVideo(r,view,engine)) {
            val helper=helper(c,view)
            val q=r.config
            // Reuse the original immutable display config only when the
            // original host geometry still matches. Rotation uses native mode.
            if(same && q!=null && helper!=null && c.newModeConfig?.declaringClass?.isInstance(helper)==true)
                c.newModeConfig.set(helper,c.configCtor?.newInstance(q.mode,q.extra,q.ratio) ?: return false)
            if(!current())return false
            if(same) {
                val lp=r.layout
                if(lp!=null && view.parent===host && view.layoutParams is FrameLayout.LayoutParams)
                    view.layoutParams=FrameLayout.LayoutParams(lp)
                if(!current())return false
                view.scaleX=r.scaleX
                if(!current())return false
                view.scaleY=r.scaleY
                if(!current())return false
                view.translationX=r.translationX
                if(!current())return false
                view.translationY=r.translationY
                if(!current())return false
                if(view is TextureView && r.matrix!=null)view.setTransform(Matrix(r.matrix))
            } else if(recovery && view.parent===host && view.layoutParams is FrameLayout.LayoutParams) {
                // Never restore portrait pixel dimensions into landscape.
                // Reset only stale mini-size explicit dimensions on the
                // actual renderer, not unrelated children or the page.
                val lp=view.layoutParams as FrameLayout.LayoutParams
                if(VideoRenderPolicy.staleSmall(lp.width,lp.height,host.width,host.height)) {
                    view.layoutParams=FrameLayout.LayoutParams(lp).apply {
                        width=ViewGroup.LayoutParams.MATCH_PARENT;height=ViewGroup.LayoutParams.MATCH_PARENT
                    }
                }
            }
            if(!current())return false
            val sz=r.videoSize
            if(sz!=null && sz.width>0 && sz.height>0)c.setVideoSize.invoke(holder,sz.width,sz.height)
            if(!current())return false
            // Force the native onMeasure implementation to recompute its
            // helper state even when setVideoSize() sees the same video size.
            if(recovery && same && view.parent===host && r.measureWidth!=null && r.measureHeight!=null) {
                view.forceLayout()
                view.measure(r.measureWidth,r.measureHeight)
                log("原生渲染恢复测量 specs="+View.MeasureSpec.getSize(r.measureWidth)+"x"+View.MeasureSpec.getSize(r.measureHeight))
            }
        }
        if(!current())return false
        view.forceLayout();view.requestLayout()
        val parent=view.parent as? View
        if(parent!==host)parent?.requestLayout()
        host.requestLayout()
        return true
    }
    private fun restoreRenderer(c:Contract,w:Any,engine:Any,original:Snapshot):Boolean =
        if(baselineCurrent(original,w,engine))applyRenderer(c,w,engine,original.host,original.renderer,original.mode,true) else false
    fun recover(w:Any,engine:Any,original:Snapshot):Boolean = runCatching {
        val c=contract ?: return@runCatching false
        if(!bound(w,engine,original.host))return@runCatching false
        restoreRenderer(c,w,engine,original)
    }.onFailure { LogUtil.error("恢复原生渲染测量失败",it) }.getOrDefault(false)
    fun priorNormalSize(engine:Any):FixedHostGeometry.Size? {
        val identity=NativePlaybackSession.identity(engine) ?: return null
        val r=normalGeometry[engine]?.takeIf { it.id==identity.videoId && it.generation==identity.generation }?.snapshot ?: return null
        return FixedHostGeometry.size(r.hostWidth,r.hostHeight)
    }
    fun snapshot(w:Any,engine:Any,expected:FrameLayout):Snapshot? {
        val c=contract ?: return null
        val loader=w.javaClass.classLoader ?: return null
        if(!canTransfer(c,loader))return null
        return runCatching {
            if(c.engine.invoke(w)!==engine || c.host.invoke(w)!==expected) return@runCatching null
            val baseline=identity(w,engine)
            val revision=bindRevision.stamp(w)
            val args=arguments(w,engine,expected)
            // A normal attach stores explicit mode and false booleans. The
            // native command still manages the holder and Surface lifetime.
            val actual=args?.mode ?: mode(c,w)
            if(args==null) {
                log("原生显示参数尚未验证，跳过小窗 engine="+System.identityHashCode(engine))
                return@runCatching null
            }
            log("保存原生宿主 mode=$actual observed="+(args!=null)+" host="+System.identityHashCode(expected))
            val render=capture(c,w,engine,expected)
            if(render!=null && render.hostWidth>0 && render.hostHeight>0 &&
                render.width>0 && render.height>0 && !InAppMiniPlayer.isMiniHost(expected))
                NativePlaybackSession.identity(engine)?.let {
                    normalGeometry[engine]=NormalGeometry(render.videoId,it.generation,render)
                }
            log("原生渲染快照 renderer="+render?.type?.simpleName+" size="+render?.width+"x"+render?.height+
                " video="+render?.videoSize+" config="+render?.config)
            if(!bound(w,engine,expected) || !matches(baseline,w,engine) || !bindRevision.settled(w,revision))return@runCatching null
            Snapshot(expected,actual,args?.first?:false,args?.second?:false,args?.delayed?:false,args!=null,render,baseline)
        }.onFailure { LogUtil.error("保存原生宿主失败",it) }.getOrNull()
    }
    private fun transfer(w:Any,engine:Any,from:FrameLayout?,target:FrameLayout,
                         first:Boolean,second:Boolean,delayed:Boolean,mode:Int?):Boolean {
        val c=contract ?: return false
        if(Looper.myLooper()!=Looper.getMainLooper()) return false
        val loader=w.javaClass.classLoader ?: return false
        // Read-only host discovery alone is never permission to reparent a
        // renderer. Require joined factory/host/holder evidence and verified
        // native mode storage. No historical mutation fallback.
        if(!canTransfer(c,loader))return false
        return runCatching {
            if(c.engine.invoke(w)!==engine || NativeMetadataAccess.call(engine,"isReleased")==true)
                return@runCatching false
            val hostObservation=c.host.observe(w) as? NativeHostRead.Observation.Known ?: return@runCatching false
            val current=hostObservation.value
            if(current!==target && current!==from) return@runCatching false
            val baseline=identity(w,engine)
            val existingArgs=arguments(w,engine,target)
            val revision=if(current===target)bindRevision.stamp(w) else bindRevision.begin(w)
            if(current===target && !bindRevision.settled(w,revision))return@runCatching false
            val prior=internal.get()
            internal.set(true)
            try {
                // APK z() resolves a fresh native holder from target itself.
                // Its holder argument is NOT a reusable original Surface.
                if(current!==target) {
                    val started=android.os.SystemClock.uptimeMillis()
                    UiWorkBudget.renderWork()
                    try { c.bind.invoke(w,target,null,first,second,delayed,mode) }
                    finally { UiWorkBudget.record("native-host-bind",started) }
                }
                fun isCurrent()=bindRevision.current(w,revision) && matches(baseline,w,engine) &&
                    c.host.invoke(w)===target && c.engine.invoke(w)===engine
                if(!isCurrent())return@runCatching false
                // Both audited shared binds dispatch a supplied mode to the new holder.
                // Do not invoke the native mode setter twice after a real bind.
                if(current===target && mode!=null && NativeVideoHostBridge.mode(c,w)!=mode)
                    c.holder.get(w)?.let { c.setMode?.invoke(it,mode) }
                if(!isCurrent())return@runCatching false
                // Our own bind bypasses the observer. Publish its actual host
                // only after native ownership and media identity are confirmed.
                if(current!==target) {
                    if(revision==null || !bindRevision.commit(w,revision))return@runCatching false
                    observed[w]=Args(WeakReference(target),first,second,delayed,mode,baseline,revision)
                }
                else if(existingArgs!=null && mode!=null)observed[w]=existingArgs.copy(mode=mode)
                log("原生宿主切换 engine="+System.identityHashCode(engine)+" target="+
                    System.identityHashCode(target)+" mode=$mode")
                true
            } finally { if(prior==null) internal.remove() else internal.set(prior) }
        }.onFailure { LogUtil.error("统一宿主切换失败",it) }.getOrDefault(false)
    }
    fun videoSize(engine:Any):FixedHostGeometry.Size? {
        val w=(NativeMetadataAccess.call(engine,"getVideoWidth") as? Number)?.toInt() ?: return null
        val h=(NativeMetadataAccess.call(engine,"getVideoHeight") as? Number)?.toInt() ?: return null
        return FixedHostGeometry.size(w,h)
    }
    fun fixedSize(original:Snapshot):FixedHostGeometry.Size? {
        val r=original.renderer ?: return null
        // TextureView participates in ordinary View transforms. Do not
        // assume identical clipping/compositing behavior for SurfaceView.
        if(!TextureView::class.java.isAssignableFrom(r.type) || original.mode==null ||
            r.width<=0 || r.height<=0) return null
        return FixedHostGeometry.size(r.hostWidth,r.hostHeight)
    }
    fun mount(w:Any,engine:Any,from:FrameLayout?,target:FrameLayout,
              fixedOriginal:Snapshot?=null):Boolean {
        val backend=contract ?: return false
        val loader=w.javaClass.classLoader ?: return false
        if(!canTransfer(backend,loader))return false
        if(fixedOriginal!=null && !baselineCurrent(fixedOriginal,w,engine))return false
        if(bound(w,engine,target)) {
            val view=renderer(backend,w) ?: return false
            return (view is TextureView)==(fixedOriginal!=null)
        }
        run {
            val args=arguments(w,engine,from)
                ?: return false
            if(!transfer(w,engine,from,target,args.first,args.second,false,args.mode))return false
            // A native holder factory can choose a different renderer on
            // transfer. Never let an unplanned TextureView shrink to mini size.
            if(fixedOriginal==null && renderer(backend,w) is TextureView)return false
            if(fixedOriginal!=null) {
                val view=renderer(backend,w) ?: return false
                if(view !is TextureView || !within(view,target))return false
                return applyRenderer(backend,w,engine,target,fixedOriginal.renderer,args.mode,false)
            }
            return true
        }
    }
    fun restore(w:Any,engine:Any,from:FrameLayout?,original:Snapshot):Boolean {
        // Restore the leased host only for the exact wrapper/decoder. If the
        // decoder has advanced, do not replay the previous video's geometry.
        if(!original.identity.owns(w,engine))return false
        val same=baselineCurrent(original,w,engine)
        val latest=if(same)null else arguments(w,engine,from)
        if(!same && latest==null)return false
        if(!transfer(w,engine,from,original.host,latest?.first ?: original.first,latest?.second ?: original.second,
                false,
                if(same)original.mode else latest?.mode ?: contract?.let { mode(it,w) })) return false
        val c=contract ?: return false
        // The native binding already succeeded; a renderer not yet attached
        // is handled by bounded verification rather than retaining the old host.
        runCatching { restoreRenderer(c,w,engine,original) }
            .onFailure { LogUtil.error("恢复原生渲染配置失败",it) }
        return true
    }
    fun bound(w:Any,engine:Any,host:FrameLayout):Boolean = runCatching {
        val c=contract ?: return@runCatching false
        c.engine.invoke(w)===engine && c.host.invoke(w)===host
    }.getOrDefault(false)
    private fun within(view:View,host:FrameLayout):Boolean {
        var node:View?=view
        repeat(16) {
            if(node===host) return true
            node=node?.parent as? View
        }
        return false
    }
    /** Verify the exact holder, actual measured/visible renderer geometry and
     * native frame callback where available. No Surface recreation or listener replacement. */
    fun verify(w:Any,engine:Any,host:FrameLayout,label:String,stillCurrent:()->Boolean,
               done:(Boolean)->Unit,original:Snapshot?=null,
               fixedOriginal:Snapshot?=null,expectedFixed:FixedHostGeometry.Size?=null) {
        val session=verification.begin(engine)
        fun inspect(attempt:Int,waitingForFrame:Boolean=false) {
            session.schedule(if(attempt==0)100L else 250L,waitingForFrame) {
                if(!session.current() || !runCatching(stillCurrent).getOrDefault(false)) {
                    session.finish();return@schedule
                }
                val c=contract
                var detail="unbound"
                var geometry=false
                var surface=false
                var frameReady=false
                val ready=runCatching {
                    if(c==null || !bound(w,engine,host)) return@runCatching false
                    val holder=c.holder.get(w) ?: return@runCatching false
                    val view=c.getView.invoke(holder) as? View ?: return@runCatching false
                    if(!within(view,host)) return@runCatching false
                    val texture=view as? TextureView
                    rendererObservers?.observeMeasure(view)
                    val source=texture?.let { rendererObservers?.observeFrames(it) }
                    session.watch(view,source)
                    val bounds=Rect(); val visible=view.getGlobalVisibleRect(bounds)
                    val hostBounds=Rect(); val hostVisible=host.getGlobalVisibleRect(hostBounds)
                    val baseline=(original ?: fixedOriginal)?.takeIf { baselineCurrent(it,w,engine) }?.renderer
                    val expectedW=baseline?.takeIf { geometryCompatible(it,host,view,engine) }?.width ?: 0
                    val expectedH=baseline?.takeIf { geometryCompatible(it,host,view,engine) }?.height ?: 0
                    val fixed=expectedFixed ?: fixedOriginal?.let { fixedSize(it) }
                    val normalCoverage=original==null || baseline==null || baseline.videoId!=NativePlaybackSession.videoId(engine) ||
                        baseline.width<=0 || baseline.height<=0 ||
                        VideoRenderPolicy.coverage(view.width,view.height,host.width,host.height,
                            baseline.width,baseline.height,baseline.hostWidth,baseline.hostHeight)
                    val stableSize=fixed==null || (view is TextureView &&
                        host.width==fixed.width && host.height==fixed.height)
                    val measured=NativeMetadataAccess.call(view,"getRenderViewSize") as? Size
                    val parentSize=NativeMetadataAccess.call(view,"getOriginalParentSize") as? Size
                    val matrix=(view as? TextureView)?.getTransform(Matrix())
                    val expectedMatrix=original?.takeIf { baselineCurrent(it,w,engine) }?.renderer?.takeIf { geometryCompatible(it,host,view,engine) }?.matrix
                    geometry=stableSize && normalCoverage && view.isAttachedToWindow && visible && hostVisible &&
                        view.width>0 && view.height>0 && bounds.width()>0 && bounds.height()>0 &&
                        Rect.intersects(bounds,hostBounds) &&
                        RendererGeometry.matches(view.width,view.height,expectedW,expectedH) &&
                        (expectedMatrix==null || matrix==expectedMatrix)
                    surface=c.available.invoke(holder)==true && (texture==null || texture.isAvailable)
                    val needsFrame=source!=null && NativePlaybackSession.playing(engine)
                    frameReady=!needsFrame || session.frames>0
                    detail="renderer="+view.javaClass.simpleName+" size="+view.width+"x"+view.height+
                        " expected="+expectedW+"x"+expectedH+" measured="+measured+" parent="+parentSize+
                        " bounds="+bounds.toShortString()+" hostBounds="+hostBounds.toShortString()+
                        " matrix="+matrix+" config="+configuration(c,view)+" frames="+session.frames+
                        " frameRequired="+needsFrame+" fixed="+fixed+" stableSize="+stableSize+" normalCoverage="+normalCoverage
                    geometry && surface && frameReady
                }.onFailure { detail+=" error="+it.javaClass.simpleName }.getOrDefault(false)
                if(ready || attempt>=7) {
                    session.finish()
                    log("宿主渲染验证 label=$label ready=$ready geometry=$geometry surface=$surface frame=$frameReady "+
                        "host="+host.width+"x"+host.height+" "+detail)
                    done(ready)
                } else {
                    // Reapply the original full config only to the exact
                    // bound renderer when geometry is wrong, at most twice.
                    if(original!=null && !geometry && attempt in setOf(1,3,5) && c!=null && bound(w,engine,host))
                        runCatching { restoreRenderer(c,w,engine,original) }
                    inspect(attempt+1,geometry && surface && !frameReady)
                }
            }
        }
        inspect(0)
    }
}
