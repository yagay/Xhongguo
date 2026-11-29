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
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** One verified native host transaction for both page and manager ownership.
 * Never invent a decoder, reuse a stale Surface holder, or mutate page layout. */
internal object NativeVideoHostBridge {
    private val main = Handler(Looper.getMainLooper())
    private data class Contract(val engine: Method,val host: Method,val bind: Method,
        val holder: Field,val getView: Method,val available: Method,val setMode: Method?,
        val surfaceHelper: Field?,val textureHelper: Field?,val oldMode: Field?,
        val newModeConfig: Field?,val configMode: Field?,val customMode: Field?,
        val configExtra: Field?,val configRatio: Field?,val configCtor: Constructor<*>?,val setVideoSize: Method,
        val modern:Boolean=false)
    private var contract: Contract? = null
    private data class Args(val host: WeakReference<FrameLayout>,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val mode: Int?)
    private val observed = WeakHashMap<Any,Args>()
    private data class AttachMode(val host:WeakReference<FrameLayout>,val engine:WeakReference<Any>,val mode:Int)
    private val modernAttach=WeakHashMap<Any,AttachMode>()
    private val modernEngine=WeakHashMap<Any,WeakReference<Any>>()
    private val internal = ThreadLocal<Boolean>()
    data class RenderConfig(val mode:Int,val extra:Int?,val ratio:Float)
    data class RendererSnapshot(val type:Class<*>,val hostWidth:Int,val hostHeight:Int,
        val width:Int,val height:Int,val layout:FrameLayout.LayoutParams?,val matrix:Matrix?,
        val scaleX:Float,val scaleY:Float,val translationX:Float,val translationY:Float,
        val videoSize:Size?,val config:RenderConfig?,val videoId:String?,
        val parentWidth:Int=0,val parentHeight:Int=0,val measureWidth:Int?=null,val measureHeight:Int?=null)
    data class Snapshot(val host: FrameLayout,val mode: Int?,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val observedArgs: Boolean,
        val renderer:RendererSnapshot?)
    private class FrameWatch(var count:Int=0)
    private val frameWatches=WeakHashMap<View,FrameWatch>()
    private val verifications=java.util.IdentityHashMap<Any,()->Unit>()
    fun cancelVerification(engine:Any) {
        if(Looper.myLooper()==Looper.getMainLooper())verifications.remove(engine)?.invoke()
    }
    private var frameHook=false
    private data class Measure(val parent:WeakReference<View>,val width:Int,val height:Int)
    private val measures=WeakHashMap<View,Measure>()
    private data class NormalGeometry(val id:String?,val snapshot:RendererSnapshot)
    private val normalGeometry=WeakHashMap<Any,NormalGeometry>()
    private fun log(s: String) = LogUtil.info("V3 统一视频宿主: $s")
    fun install(module: MainHook,loader: ClassLoader,pkg: String,version: String?,audit: HookBindingAudit) {
        if (pkg != TargetNames.CN_PACKAGE) return
        if(NativeRuntimeProfile.modern(loader)) {
            installModern(module,loader,audit)
            ExtraSurfaceMiniBackend.install(module,loader,audit)
            return
        }
        if(!NativeRuntimeProfile.reference(loader))return
        try {
            fun load(n:String) = Class.forName(n,false,loader)
            fun field(t:Class<*>,n:String,type:Class<*>) = t.getDeclaredField(n).apply {
                require(this.type == type); isAccessible=true
            }
            fun method(t:Class<*>,n:String,type:Class<*>,vararg args:Class<*>) =
                t.getDeclaredMethod(n,*args).apply { require(returnType==type); isAccessible=true }
            val core=ReferenceHostContract.resolve(loader)
            val holder=core.holder;val b=Boolean::class.javaPrimitiveType!!
            val i=Int::class.javaPrimitiveType!!;val helper=load("q65.v");val config=load("m65.q")
            val c=Contract(core.engine,core.host,core.bind,ReferenceHostContract.holderField(core),method(holder,"getView",View::class.java),
                method(holder,"isSurfaceAvailable",b),method(holder,"a",Void.TYPE,i),
                field(load("q65.p"),"a",helper),field(load("q65.s"),"a",helper),
                field(load("q65.u"),"j",i),field(load("q65.x"),"j",config),
                field(config,"a",i),field(load("q65.h"),"m",i),
                field(config,"b",java.lang.Integer::class.java),field(config,"c",Float::class.javaPrimitiveType!!),
                config.getDeclaredConstructor(i,java.lang.Integer::class.java,Float::class.javaPrimitiveType!!).apply { isAccessible=true },
                method(holder,"setVideoSize",Void.TYPE,i,i))
            val ok=audit.attempt("unified-native-host-observe",c.bind.toGenericString()) {
                module.hook(c.bind).setId("unified-native-host-observe")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        val w0=chain.thisObject
                        val target=chain.getArg(0) as? FrameLayout
                        val own=internal.get()==true
                        val a=chain.getArg(2) as? Boolean
                        val b0=chain.getArg(3) as? Boolean
                        val d=chain.getArg(4) as? Boolean
                        val mode=chain.getArg(5) as? Int
                        val result=chain.proceed()
                        if (!own && Looper.myLooper()==Looper.getMainLooper() && w0!=null &&
                            target!=null && a!=null && b0!=null && d!=null) runCatching {
                            if (c.host.invoke(w0)===target) observed[w0]=Args(WeakReference(target),a,b0,d,mode)
                        }
                        result
                    })
            }
            if (ok) {
                contract=c
                log("已绑定官方宿主及完整原生显示模式读取合同")
                // APK m65.i.b is the exact q65.s renderer. Observe the native
                // listener; do not replace it or consume SurfaceTexture.
                runCatching {
                    val listener=load("m65.i")
                    val render=field(listener,"b",load("q65.s"))
                    val updated=method(listener,"onSurfaceTextureUpdated",Void.TYPE,android.graphics.SurfaceTexture::class.java)
                    frameHook=audit.attempt("native-mini-frame-observe",updated.toGenericString()) {
                        module.hook(updated).setId("native-mini-frame-observe")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                                val result=chain.proceed()
                                if (Looper.myLooper()==Looper.getMainLooper() && frameWatches.isNotEmpty())
                                    runCatching { (render.get(chain.thisObject) as? View)?.let { frameWatches[it]?.let { watch -> watch.count++ } } }
                                result
                            })
                    }
                }.onFailure { LogUtil.warn("小窗帧监听不可用 "+it.javaClass.simpleName) }
            }
        } catch(e:Throwable) { LogUtil.error("统一视频宿主合同绑定失败",e) }
    }
    /** 74767 e(FrameLayout, xc5.a, ZZZ, Integer) resolves a new
     * holder through a0(host). Preserve the actual official call's flags,
     * never reuse a holder or fabricate a display mode. */
    private fun installModern(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        runCatching {
            val d=NativeHostContractResolver.resolve(loader) ?: error("dynamic host")
            require(d.wrapper.name=="sc5.y")
            val holder=d.holder.type
            val engine=d.wrapper.getDeclaredMethod("F").apply {
                require(returnType==d.engine.type);isAccessible=true
            }
            val host=d.wrapper.getDeclaredMethod("z").apply {
                require(returnType==FrameLayout::class.java);isAccessible=true
            }
            // 74767 q/t share xc5.w. Legacy helper v.j is the mode;
            // modern helper y.j is immutable tc5.q(mode, extra, ratio).
            fun load(name:String)=Class.forName(name,false,loader)
            fun field(owner:Class<*>,name:String,type:Class<*>)=owner.getDeclaredField(name).apply {
                require(this.type==type);isAccessible=true
            }
            val q=load("xc5.q");val t=load("xc5.t");val helper=load("xc5.w")
            require(android.view.SurfaceView::class.java.isAssignableFrom(q) && TextureView::class.java.isAssignableFrom(t))
            val oldHelper=load("xc5.v");val newHelper=load("xc5.y");val cfg=load("tc5.q")
            val i=Integer.TYPE;val f=java.lang.Float.TYPE
            val modeSetter=holder.getMethod("a",i).apply { require(returnType==Void.TYPE) }
            val c=Contract(engine,host,d.bind,d.holder,d.nativeView,holder.getMethod("isSurfaceAvailable"),
                modeSetter,field(q,"a",helper),field(t,"a",helper),field(oldHelper,"j",i),
                field(newHelper,"j",cfg),field(cfg,"a",i),null,
                field(cfg,"b",java.lang.Integer::class.java),field(cfg,"c",f),
                cfg.getDeclaredConstructor(i,java.lang.Integer::class.java,f).apply { isAccessible=true },
                holder.getMethod("setVideoSize",i,i),true)
            val ok=audit.attempt("unified-native-host-modern",c.bind.toGenericString()) {
                module.hook(c.bind).setId("xh_unified_native_host_modern")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        val w=chain.thisObject
                        val target=chain.getArg(0) as? FrameLayout
                        val first=chain.getArg(2) as? Boolean
                        val second=chain.getArg(3) as? Boolean
                        val delayed=chain.getArg(4) as? Boolean
                        val mode=chain.getArg(5) as? Int
                        val result=chain.proceed()
                        if(internal.get()!=true && Looper.myLooper()==Looper.getMainLooper() &&
                            w!=null && target!=null && first!=null && second!=null && delayed!=null)runCatching {
                            val live=c.engine.invoke(w)
                            if(c.host.invoke(w)===target && live!=null) {
                                observed[w]=Args(WeakReference(target),first,second,delayed,mode)
                                modernEngine[w]=WeakReference(live)
                                modernAttach.remove(w)
                                log("74767 原生共享宿主参数已采集 mode=$mode")
                            }
                        }
                        result
                    })
            }
            if(ok) {
                contract=c
                // Observe real onMeasure inputs, not a guessed full-screen
                // rectangle. Save them only for the exact current parent.
                for(type in listOf(q,t)) runCatching {
                    val measure=type.getDeclaredMethod("onMeasure",i,i)
                    audit.attempt("render-measure-"+type.simpleName,measure.toGenericString()) {
                        module.hook(measure).setId("xh_render_measure_"+type.simpleName)
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                                val view=chain.thisObject as? View
                                val width=chain.getArg(0) as? Int;val height=chain.getArg(1) as? Int
                                val result=chain.proceed()
                                if(Looper.myLooper()==Looper.getMainLooper() && view!=null && width!=null && height!=null) {
                                    val parent=view.parent as? View
                                    if(parent!=null && View.MeasureSpec.getSize(width)>0 && View.MeasureSpec.getSize(height)>0)
                                        measures[view]=Measure(WeakReference(parent),width,height)
                                }
                                result
                            })
                    }
                }
                runCatching {
                    val listener=load("tc5.i")
                    val render=field(listener,"b",t)
                    val updated=listener.getDeclaredMethod("onSurfaceTextureUpdated",android.graphics.SurfaceTexture::class.java)
                    frameHook=audit.attempt("modern-mini-frame-observe",updated.toGenericString()) {
                        module.hook(updated).setId("xh_modern_mini_frame_observe")
                            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                                val result=chain.proceed()
                                if(Looper.myLooper()==Looper.getMainLooper() && frameWatches.isNotEmpty())runCatching {
                                    (render.get(chain.thisObject) as? View)?.let { frameWatches[it]?.let { watch->watch.count++ } }
                                }
                                result
                            })
                    }
                }.onFailure { LogUtil.warn("74767 首帧观察不可用 "+it.javaClass.simpleName) }
                // DEX A(host,mode,model): iput A; a0(host); holder.a(mode);
                // wc5.i.k(holder,mode). This is the normal attach/pre-attach
                // entry, not the shared-host change e() used on exit.
                val model=Class.forName(NativeHookContract.VIDEO,false,loader)
                val attach=d.wrapper.getDeclaredMethod("A",FrameLayout::class.java,Integer.TYPE,model).apply {
                    require(returnType==Void.TYPE);isAccessible=true
                }
                val modeField=d.wrapper.getDeclaredField("A").apply { require(type==Integer.TYPE);isAccessible=true }
                fun captureAttach(w:Any,e:Any,host:FrameLayout,mode:Int) {
                    if(c.engine.invoke(w)!==e || c.host.invoke(w)!==host || modeField.getInt(w)!=mode)return
                    val view=renderer(c,w) ?: return
                    if(!within(view,host))return
                    val shared=observed[w]
                    if(shared?.host?.get()===host && modernEngine[w]?.get()===e)return
                    modernAttach[w]=AttachMode(WeakReference(host),WeakReference(e),mode)
                    log("74767 正常播放宿主参数已采集 mode=$mode renderer="+view.javaClass.simpleName)
                }
                val attached=audit.attempt("unified-native-host-normal-attach",attach.toGenericString()) {
                    module.hook(attach).setId("xh_unified_native_host_normal_attach")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                            val w=chain.thisObject;val target=chain.getArg(0) as? FrameLayout
                            val mode=chain.getArg(1) as? Int
                            val result=chain.proceed()
                            if(w!=null && target!=null && mode!=null && Looper.myLooper()==Looper.getMainLooper())
                                FeatureFaultGuard.run("native-normal-host-capture") {
                                    observed.remove(w);modernEngine.remove(w)
                                    val live=c.engine.invoke(w)
                                    if(live!=null)captureAttach(w,live,target,mode)
                                }
                            result
                        })
                }
                // The SDK callback is distinct from synthetic onRenderStart and Surface creation.
                runCatching {
                    val first=d.wrapper.getDeclaredMethod("OnFirstFrameAfterSurfaceChange",d.engine.type).apply {
                        require(returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
                    }
                    audit.attempt("native-series-surface-first-frame",first.toGenericString()) {
                        module.hook(first).setId("xh_series_surface_first_frame").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(Hooker { chain ->
                                val w=chain.thisObject;val e=chain.getArg(0)
                                val result=chain.proceed()
                                if(w!=null && e!=null) {
                                    val work=Runnable { FeatureFaultGuard.run("native-series-surface-first-frame") {
                                        if(c.engine.invoke(w)===e) {
                                            val h=c.host.invoke(w) as? FrameLayout
                                            val r=renderer(c,w)
                                            if(h!=null && r!=null && within(r,h) && r.isAttachedToWindow)
                                                UiWorkBudget.surfaceFirstFrame(e,h)
                                        }
                                    } }
                                    if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                                }
                                result
                            })
                    }
                }.onFailure { LogUtil.warn("全集真实首帧观察不可用 "+it.javaClass.simpleName) }
                // If the initial attach ran off main or before decoder
                // creation, read its actual stored mode on the confirmed frame.
                val render=d.wrapper.getDeclaredMethod("onRenderStart",d.engine.type)
                val rendered=audit.attempt("unified-native-host-render-mode",render.toGenericString()) {
                    module.hook(render).setId("xh_unified_native_host_render_mode")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                            val w=chain.thisObject;val e=chain.getArg(0)
                            val result=chain.proceed()
                            if(w!=null && e!=null) {
                                val work=Runnable {
                                    FeatureFaultGuard.run("native-render-host-capture") {
                                        val actual=c.host.invoke(w) as? FrameLayout ?: return@run
                                        captureAttach(w,e,actual,modeField.getInt(w))
                                    }
                                }
                                if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                            }
                            result
                        })
                }
                log("74767 原生宿主合同 normalAttach=$attached render=$rendered shared=$ok")
            }
        }.onFailure { LogUtil.error("74767 视频宿主验证失败",it) }
    }
    fun available()=contract!=null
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
        if(!within(view,host))return false
        val holder=c.holder.get(w) ?: return false
        val same=r!=null && geometryCompatible(r,host,view,engine)
        if(nativeMode!=null)c.setMode?.invoke(holder,nativeMode)
        if(r!=null && sameVideo(r,view,engine)) {
            val helper=helper(c,view)
            val q=r.config
            // Reuse the original immutable display config only when the
            // original host geometry still matches. Rotation uses native mode.
            if(same && q!=null && helper!=null && c.newModeConfig?.declaringClass?.isInstance(helper)==true)
                c.newModeConfig.set(helper,c.configCtor?.newInstance(q.mode,q.extra,q.ratio) ?: return false)
            if(same) {
                val lp=r.layout
                if(lp!=null && view.parent===host && view.layoutParams is FrameLayout.LayoutParams)
                    view.layoutParams=FrameLayout.LayoutParams(lp)
                view.scaleX=r.scaleX;view.scaleY=r.scaleY
                view.translationX=r.translationX;view.translationY=r.translationY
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
            val sz=r.videoSize
            if(sz!=null && sz.width>0 && sz.height>0)c.setVideoSize.invoke(holder,sz.width,sz.height)
            // Force the native onMeasure implementation to recompute its
            // helper state even when setVideoSize() sees the same video size.
            if(recovery && same && view.parent===host && r.measureWidth!=null && r.measureHeight!=null) {
                view.forceLayout()
                view.measure(r.measureWidth,r.measureHeight)
                log("原生渲染恢复测量 specs="+View.MeasureSpec.getSize(r.measureWidth)+"x"+View.MeasureSpec.getSize(r.measureHeight))
            }
        }
        view.forceLayout();view.requestLayout()
        val parent=view.parent as? View
        if(parent!==host)parent?.requestLayout()
        host.requestLayout()
        return true
    }
    private fun restoreRenderer(c:Contract,w:Any,engine:Any,original:Snapshot):Boolean =
        applyRenderer(c,w,engine,original.host,original.renderer,original.mode,true)
    fun recover(w:Any,engine:Any,original:Snapshot):Boolean = runCatching {
        val c=contract ?: return@runCatching false
        if(!bound(w,engine,original.host))return@runCatching false
        restoreRenderer(c,w,engine,original)
    }.onFailure { LogUtil.error("恢复原生渲染测量失败",it) }.getOrDefault(false)
    fun priorNormalSize(engine:Any):FixedHostGeometry.Size? {
        val r=normalGeometry[engine]?.takeIf { it.id==NativePlaybackSession.videoId(engine) }?.snapshot ?: return null
        return FixedHostGeometry.size(r.hostWidth,r.hostHeight)
    }
    fun snapshot(w:Any,engine:Any,expected:FrameLayout):Snapshot? {
        val c=contract ?: return null
        return runCatching {
            if(c.engine.invoke(w)!==engine || c.host.invoke(w)!==expected) return@runCatching null
            val shared=observed[w]?.takeIf { it.host.get()===expected &&
                (!c.modern || modernEngine[w]?.get()===engine) }
            val normal=if(c.modern)modernAttach[w]?.takeIf { it.host.get()===expected && it.engine.get()===engine } else null
            // With an explicit mode e() bypasses the first/second boolean
            // mode calculation. false delayed avoids global old-Surface
            // bookkeeping; the native command binds the new holder.
            val args=shared ?: normal?.let { Args(it.host,false,false,false,it.mode) }
            val actual=if(c.modern)args?.mode ?: mode(c,w) else mode(c,w) ?: args?.mode
            if((c.modern && args==null) || (actual==null && args==null)) {
                log("原生显示参数尚未验证，跳过小窗 engine="+System.identityHashCode(engine))
                return@runCatching null
            }
            log("保存原生宿主 mode=$actual observed="+(args!=null)+" host="+System.identityHashCode(expected))
            val render=capture(c,w,engine,expected)
            if(render!=null && render.hostWidth>0 && render.hostHeight>0 &&
                render.width>0 && render.height>0 && !InAppMiniPlayer.isMiniHost(expected))
                normalGeometry[engine]=NormalGeometry(render.videoId,render)
            log("原生渲染快照 renderer="+render?.type?.simpleName+" size="+render?.width+"x"+render?.height+
                " video="+render?.videoSize+" config="+render?.config)
            Snapshot(expected,actual,args?.first?:false,args?.second?:false,args?.delayed?:false,args!=null,render)
        }.onFailure { LogUtil.error("保存原生宿主失败",it) }.getOrNull()
    }
    private fun transfer(w:Any,engine:Any,from:FrameLayout?,target:FrameLayout,
                         first:Boolean,second:Boolean,delayed:Boolean,mode:Int?):Boolean {
        val c=contract ?: return false
        if(Looper.myLooper()!=Looper.getMainLooper()) return false
        return runCatching {
            if(c.engine.invoke(w)!==engine || NativeMetadataAccess.call(engine,"isReleased")==true)
                return@runCatching false
            val current=c.host.invoke(w)
            if(current!==target && current!==from) return@runCatching false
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
                if(c.host.invoke(w)!==target) return@runCatching false
                // Modern e() already applies the mode to the new holder.
                if(mode!=null && !c.modern)c.holder.get(w)?.let { c.setMode?.invoke(it,mode) }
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
        if(bound(w,engine,target)) {
            val view=renderer(backend,w) ?: return false
            return if(backend.modern) (view is TextureView)==(fixedOriginal!=null) else true
        }
        if(backend.modern) {
            val args=observed[w]?.takeIf { modernEngine[w]?.get()===engine }
                ?: modernAttach[w]?.takeIf { it.engine.get()===engine }?.let { Args(it.host,false,false,false,it.mode) }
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
        if(!transfer(w,engine,from,target,false,false,false,fixedOriginal?.mode ?: 0)) return false
        if(fixedOriginal==null) return true
        val c=contract ?: return false
        return runCatching {
            val view=renderer(c,w) as? TextureView ?: return@runCatching false
            if(!within(view,target)) return@runCatching false
            val q=fixedOriginal.renderer?.config
            val helper=helper(c,view)
            if(q!=null && helper!=null && c.newModeConfig?.declaringClass?.isInstance(helper)==true)
                c.newModeConfig.set(helper,c.configCtor?.newInstance(q.mode,q.extra,q.ratio) ?: return false)
            view.requestLayout()
            target.requestLayout()
            log("固定尺寸宿主绑定，沿用原生模式="+fixedOriginal.mode)
            true
        }.onFailure { LogUtil.error("固定宿主配置失败",it) }.getOrDefault(false)
    }
    fun restore(w:Any,engine:Any,from:FrameLayout?,original:Snapshot):Boolean {
        if(!transfer(w,engine,from,original.host,original.first,original.second,
                if(contract?.modern==true)false else original.delayed,original.mode)) return false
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
        cancelVerification(engine)
        val watch=FrameWatch()
        var watched:View?=null
        var pending:Runnable?=null
        fun stopWatch() {
            watched?.let { if(frameWatches[it]===watch) frameWatches.remove(it) }
        }
        val cancel:()->Unit={
            pending?.let { main.removeCallbacks(it) }
            pending=null
            stopWatch()
        }
        verifications[engine]=cancel
        fun finish() {
            if(verifications[engine]===cancel)verifications.remove(engine)
            cancel()
        }
        fun inspect(attempt:Int) {
            val task=Runnable {
                pending=null
                if(!runCatching(stillCurrent).getOrDefault(false)) { finish();return@Runnable }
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
                    if(watched!==view) {
                        stopWatch()
                        watched=view
                        watch.count=0
                        if(frameHook && view is TextureView) frameWatches[view]=watch
                    }
                    val bounds=Rect(); val visible=view.getGlobalVisibleRect(bounds)
                    val hostBounds=Rect(); val hostVisible=host.getGlobalVisibleRect(hostBounds)
                    val baseline=(original ?: fixedOriginal)?.renderer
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
                    val expectedMatrix=original?.renderer?.takeIf { geometryCompatible(it,host,view,engine) }?.matrix
                    geometry=stableSize && normalCoverage && view.isAttachedToWindow && visible && hostVisible &&
                        view.width>0 && view.height>0 && bounds.width()>0 && bounds.height()>0 &&
                        Rect.intersects(bounds,hostBounds) &&
                        RendererGeometry.matches(view.width,view.height,expectedW,expectedH) &&
                        (expectedMatrix==null || matrix==expectedMatrix)
                    surface=c.available.invoke(holder)==true
                    val needsFrame=frameHook && view is TextureView && NativePlaybackSession.playing(engine)
                    frameReady=!needsFrame || watch.count>0
                    detail="renderer="+view.javaClass.simpleName+" size="+view.width+"x"+view.height+
                        " expected="+expectedW+"x"+expectedH+" measured="+measured+" parent="+parentSize+
                        " bounds="+bounds.toShortString()+" hostBounds="+hostBounds.toShortString()+
                        " matrix="+matrix+" config="+configuration(c,view)+" frames="+watch.count+
                        " frameRequired="+needsFrame+" fixed="+fixed+" stableSize="+stableSize+" normalCoverage="+normalCoverage
                    geometry && surface && frameReady
                }.onFailure { detail+=" error="+it.javaClass.simpleName }.getOrDefault(false)
                if(ready || attempt>=7) {
                    finish()
                    log("宿主渲染验证 label=$label ready=$ready geometry=$geometry surface=$surface frame=$frameReady "+
                        "host="+host.width+"x"+host.height+" "+detail)
                    done(ready)
                } else {
                    // Reapply the original full config only to the exact
                    // bound renderer when geometry is wrong, at most twice.
                    if(original!=null && !geometry && attempt in setOf(1,3,5) && c!=null && bound(w,engine,host))
                        runCatching { restoreRenderer(c,w,engine,original) }
                    inspect(attempt+1)
                }
            }
            pending=task
            main.postDelayed(task,if(attempt==0)100L else 250L)
        }
        inspect(0)
    }
}
