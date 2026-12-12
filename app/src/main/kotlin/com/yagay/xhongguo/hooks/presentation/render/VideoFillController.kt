package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.VideoFillPolicy
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

/** The native renderer's own measure and final geometry are the authority.
 * No confirmed playback session, active-engine ownership, background state,
 * continuity mode or system media switch is required to apply a size.
 * Only the smart portrait exemption needs the renderer's own video model.
 * Never write SDK dimensions, native mode fields, Surface or layout params. */
internal object VideoFillController {
    private const val ROUTE="native-video-fill"
    private data class Options(val master:Boolean,val portrait:Int,val landscape:Int)
    @Volatile private var options=Options(false,0,0)
    @Volatile private var foreground:()->Activity?={null}
    private val main=Handler(Looper.getMainLooper())
    private val hooked=mutableSetOf<Method>()
    private val rendererTypes=mutableSetOf<Class<*>>()
    private data class Measured(val width:Int,val height:Int,var mode:Int=0)
    private val measured=WeakIdentityStore<View,Measured>()
    private val watched=WeakIdentityStore<View,Unit>()
    private val pendingMeasure=WeakIdentityStore<View,Unit>()
    private class PlacementProbe(val tree:android.view.ViewTreeObserver,val listener:android.view.ViewTreeObserver.OnPreDrawListener)
    private val probes=WeakIdentityStore<View,PlacementProbe>()
    private var refreshPending=false
    private var forceRefresh=false
    private var refreshReason="event"
    private var resumedOwner=WeakReference<Activity>(null)
    private data class Pass(val owner:Activity,val view:View,val helper:Any,val key:String,val mode:Int,
        val width:Int,val height:Int,var expected:VideoFillPolicy.Size?=null)
    private val pass=ThreadLocal<Pass>()

    fun configure(master:Boolean,portrait:Int,landscape:Int,current:()->Activity?) {
        foreground=current
        val next=Options(master,VideoFillPolicy.normalize(portrait),VideoFillPolicy.normalize(landscape))
        if(options!=next) { options=next;refreshLater("settings",force=true) }
    }
    private fun mainThread()=Looper.myLooper()==Looper.getMainLooper()
    private fun landscape(owner:Activity)=owner.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
    private fun configuredMode(owner:Activity):Int {
        val o=options
        return if(!o.master)0 else if(landscape(owner))o.landscape else o.portrait
    }
    private fun selected(owner:Activity,view:View):Int {
        val mode=configuredMode(owner)
        return if(!landscape(owner) && mode==VideoFillPolicy.STRETCH)
            VideoFillPolicy.effectiveMode(false,mode,NativeLandscapeCapability.forRenderer(owner,view))
        else mode
    }
    /** Exact renderer type, real native playback window and substantial
     * viewport. A small card/preview/PiP cannot opt in by using the SDK. */
    private fun ownerOf(view:View):Activity? {
        val owner=MessagePageBoundary.activity(view.context) ?:return null
        if(owner.isDestroyed || owner.isFinishing || owner.isInPictureInPictureMode ||
            MessagePageBoundary.protected(owner))return null
        val type=owner.javaClass
        if(NativeBusinessResolver.knownPage(type)==NativeBusinessResolver.Page.UNKNOWN &&
            !NativeBusinessResolver.isLandscapePage(type) &&
            !NativeMetadataAccess.extendsType(type,NativeBusinessResolver.SERIES_DETAIL) &&
            !NativeBusinessResolver.isAlbumDetail(type))return null
        val decor=owner.window.peekDecorView() ?:return null
        if(!view.isAttachedToWindow || view.rootView!==decor.rootView || !view.isShown)return null
        return owner
    }
    private fun scope(view:View,width:Int,height:Int):Activity? {
        val owner=ownerOf(view) ?:return null
        val root=owner.window.peekDecorView() ?:return null
        val rw=root.width.takeIf { it>0 } ?:root.measuredWidth
        val rh=root.height.takeIf { it>0 } ?:root.measuredHeight
        // During rotation, the old decor dimensions can still be present.
        // Use the window's current bounds only if its orientation disagrees.
        val land=landscape(owner)
        val bounds=if(rw<=0 || rh<=0 || (rw>rh)!=land)
            runCatching { owner.windowManager.currentWindowMetrics.bounds }.getOrNull() else null
        val windowWidth=bounds?.width() ?:rw
        val windowHeight=bounds?.height() ?:rh
        if(!VideoFillPolicy.fullPlaybackViewport(land,width,height,windowWidth,windowHeight))return null
        return owner
    }
    private fun watchRenderer(view:View) {
        if(watched[view]!=null)return
        watched[view]=Unit
        view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) { requestFor(v,"renderer-attached") }
            override fun onViewDetachedFromWindow(v:View) { clearProbe(v) }
        })
        if(view is android.view.SurfaceView)view.holder.addCallback(object:android.view.SurfaceHolder.Callback {
            private val ref=WeakReference(view)
            private var awaitingFirstSize=false
            override fun surfaceCreated(holder:android.view.SurfaceHolder) {
                awaitingFirstSize=true
                ref.get()?.let { requestFor(it,"surface-created") }
            }
            override fun surfaceChanged(holder:android.view.SurfaceHolder,format:Int,width:Int,height:Int) {
                if(!awaitingFirstSize || width<=0 || height<=0)return
                awaitingFirstSize=false
                ref.get()?.let { requestFor(it,"surface-size-ready") }
            }
            override fun surfaceDestroyed(holder:android.view.SurfaceHolder) { awaitingFirstSize=false }
        })
    }
    private fun requestFor(view:View,reason:String) {
        if(!mainThread()) { main.post { requestFor(view,reason) };return }
        if(pendingMeasure[view]!=null)return
        pendingMeasure[view]=Unit
        val ref=WeakReference(view)
        main.post {
            val v=ref.get() ?:return@post
            pendingMeasure.remove(v)
            val owner=ownerOf(v) ?:return@post
            val sample=measured[v]
            if(owner!==foreground() || (configuredMode(owner)==0 && (sample?.mode ?:0)==0))return@post
            if(sample!=null && scope(v,sample.width,sample.height)!==owner)return@post
            invalidateMeasure(v)
            LogUtil.info("视频比例: renderer measure invalidated reason="+reason)
        }
    }
    private fun invalidateMeasure(view:View) {
        // Native surface callbacks and focus recovery may coincide. A pending
        // layout already owns the next measure; do not restart it.
        if(view.isLayoutRequested)return
        view.forceLayout()
        view.requestLayout()
    }
    fun windowFocused(owner:Activity) {
        if(!mainThread() || owner!==foreground() || configuredMode(owner)==0)return
        refreshLater("window-focus-ready",force=true)
    }
    fun resumed(owner:Activity) {
        if(!mainThread())return
        resumedOwner=WeakReference(owner)
        refreshLater("activity-resume",force=true)
    }
    fun left(owner:Activity) {
        if(!mainThread() || resumedOwner.get()!==owner)return
        resumedOwner.clear()
        // Geometry itself is independent of this notification.
    }
    /** Native host callbacks accelerate one layout, not authorize geometry. */
    fun nativeRendererReady(view:View,changed:Boolean) {
        if(!mainThread() || !changed)return
        val owner=ownerOf(view) ?:return
        if(configuredMode(owner)==0 || owner!==foreground())return
        if(rendererTypes.any { it.isInstance(view) }) {
            watchRenderer(view);requestFor(view,"native-host-bound")
        } else refreshLater("native-host-bound",force=true)
    }
    fun capabilityChanged(owner:Activity) {
        if(owner===foreground() && !landscape(owner) && configuredMode(owner)==VideoFillPolicy.STRETCH)
            refreshLater("native-video-capability")
    }
    fun refreshLater(reason:String="event",force:Boolean=false) {
        if(!mainThread()) { main.post { refreshLater(reason,force) };return }
        if(force) { forceRefresh=true;refreshReason=reason }
        if(refreshPending)return
        refreshPending=true
        main.post {
            refreshPending=false
            val forced=forceRefresh;val why=refreshReason
            forceRefresh=false;refreshReason="event"
            FeatureFaultGuard.run(ROUTE) {
                val current=foreground() ?:return@run
                for((view,sample) in measured.snapshot()) {
                    val owner=scope(view,sample.width,sample.height) ?:continue
                    if(owner!==current)continue
                    val mode=selected(owner,view)
                    if(mode!=sample.mode || (forced && mode!=0)) {
                        invalidateMeasure(view)
                        if(forced)LogUtil.info("视频比例: refresh reason="+why+" mode="+mode+" renderer="+view.javaClass.simpleName)
                    }
                }
            }
        }
    }

    private fun concrete(m:Method)=!Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
    @Synchronized fun ready(loader:ClassLoader)=NativeRendererGeometry.resolve(loader)?.renderers
        ?.all { it.declaringClass in rendererTypes }==true
    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val binding=NativeRendererGeometry.resolve(loader) ?:return
        val registrar=NativeHookRegistrar(module,audit)
        for(field in binding.renderers) {
            runCatching {
                val renderer=field.declaringClass
                require(View::class.java.isAssignableFrom(renderer))
                val measure=renderer.getDeclaredMethod("onMeasure",Integer.TYPE,Integer.TYPE)
                require(concrete(measure) && measure.returnType==Void.TYPE)
                val valid=binding.helpers.mapNotNull { if(bindGeometry(it,binding,registrar))it.type else null }.toSet()
                require(valid.isNotEmpty())
                if(measure !in hooked && registrar.exact(measure,ROUTE,"xh_fill_measure_"+renderer.name) { chain->
                    var sample:Measured?=null
                    val candidate=FeatureFaultGuard.prepare(ROUTE) {
                        if(!mainThread())return@prepare null
                        val view=chain.thisObject as? View ?:return@prepare null
                        val w=chain.getArg(0) as? Int ?:return@prepare null
                        val h=chain.getArg(1) as? Int ?:return@prepare null
                        if(View.MeasureSpec.getMode(w)==View.MeasureSpec.UNSPECIFIED || View.MeasureSpec.getMode(h)==View.MeasureSpec.UNSPECIFIED)return@prepare null
                        val width=View.MeasureSpec.getSize(w);val height=View.MeasureSpec.getSize(h)
                        if(width<=0 || height<=0)return@prepare null
                        val previous=measured[view]
                        val record=previous?.takeIf { it.width==width && it.height==height }
                            ?:Measured(width,height,previous?.mode ?:0).also { measured[view]=it;measured.trimOldest(128) }
                        sample=record
                        if(options.master && (options.portrait!=0 || options.landscape!=0))watchRenderer(view)
                        val owner=scope(view,width,height) ?:return@prepare null
                        val mode=selected(owner,view)
                        if(mode==0)return@prepare null
                        val parent=view.parent as? ViewGroup ?:return@prepare null
                        if(mode==VideoFillPolicy.CROP && !parent.clipChildren)return@prepare null
                        val helper=field.get(view) ?:return@prepare null
                        if(helper.javaClass !in valid)return@prepare null
                        Pass(owner,view,helper,VideoFillPolicy.key(landscape(owner)),mode,width,height)
                    }
                    val prior=pass.get()
                    if(candidate==null)pass.remove() else pass.set(candidate)
                    try {
                        val result=chain.proceed()
                        val priorMode=sample?.mode ?:0
                        sample?.mode=0
                        if(candidate!=null) {
                            val wanted=candidate.expected
                            val sampleNow=sample
                            val v=candidate.view
                            if(wanted!=null && sampleNow!=null && v.measuredWidth==wanted.width && v.measuredHeight==wanted.height) {
                                sampleNow.mode=candidate.mode
                                if(priorMode!=candidate.mode || v.width!=wanted.width || v.height!=wanted.height)
                                    verifyPlaced(candidate.owner,v,sampleNow,candidate.key,wanted)
                            } else FeatureTrace.featureBatched(candidate.key,FeatureTrace.Stage.OBSERVED,
                                if(wanted==null)"native measure produced no replacement"
                                else "native measured size differed from replacement",ROUTE)
                        }
                        result
                    } finally { if(prior==null)pass.remove() else pass.set(prior) }
                }) { hooked.add(measure);rendererTypes.add(renderer) }
            }.onFailure { LogUtil.warn("视频比例: renderer contract missing "+it.javaClass.simpleName) }
        }
        if(rendererTypes.isNotEmpty()) {
            VideoFillPolicy.keys.forEach { FeatureTrace.feature(it,FeatureTrace.Stage.REGISTERED,"renderer-local geometry contract",ROUTE) }
            refreshLater("hook-installed",force=true)
        }
    }
    private fun clearProbe(view:View) {
        val probe=probes.remove(view) ?:return
        (if(probe.tree.isAlive)probe.tree else view.viewTreeObserver)
            .takeIf { it.isAlive }?.removeOnPreDrawListener(probe.listener)
    }
    private fun verifyPlaced(owner:Activity,view:View,sample:Measured,key:String,size:VideoFillPolicy.Size) {
        clearProbe(view)
        val watcher=view.viewTreeObserver
        if(!watcher.isAlive)return
        val ref=WeakReference(view)
        val activity=WeakReference(owner)
        val listener=object:android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw():Boolean {
                val v=ref.get()
                (if(watcher.isAlive)watcher else v?.viewTreeObserver)?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                if(v!=null && probes[v]?.listener===this)probes.remove(v)
                if(v!=null && measured[v]===sample && sample.mode!=0 && ownerOf(v)===activity.get()) {
                    val placed=v.width==size.width && v.height==size.height
                    FeatureTrace.featureBatched(key,if(placed)FeatureTrace.Stage.APPLIED else FeatureTrace.Stage.OBSERVED,
                        "native layout "+v.width+"x"+v.height+" expected="+size.width+"x"+size.height,ROUTE)
                }
                return true
            }
        }
        probes[view]=PlacementProbe(watcher,listener)
        watcher.addOnPreDrawListener(listener)
    }
    private fun bindGeometry(helper:NativeRendererGeometry.Helper,binding:NativeRendererGeometry.Binding,
        registrar:NativeHookRegistrar):Boolean=runCatching {
        val geometry=helper.geometry
        if(geometry !in hooked) {
            require(registrar.exact(geometry,ROUTE,"xh_fill_geometry_"+helper.type.name) { chain->
                val original=chain.proceed()
                FeatureFaultGuard.prepare(ROUTE) {
                    val p=pass.get() ?:return@prepare null
                    if(chain.thisObject!==p.helper || original==null || original.javaClass!=binding.result ||
                        helper.view.get(p.helper)!==p.view)return@prepare null
                    val source=if(p.mode==VideoFillPolicy.CROP) {
                        val reader=helper.video
                        if(reader!=null)reader.invoke(p.helper) as? Size
                        else binding.rendererVideo[p.view.javaClass]?.invoke(p.view) as? Size
                    } else null
                    val size=VideoFillPolicy.size(p.mode,p.width,p.height,source?.width ?:0,source?.height ?:0)
                    if(size==null) {
                        FeatureTrace.featureBatched(p.key,FeatureTrace.Stage.OBSERVED,"native source geometry unavailable",ROUTE)
                        return@prepare null
                    }
                    // The native calculation already made the placement decision.
                    // Do not change the host's top-placement versus centering branch.
                    val placement=binding.placement.getInt(original)
                    val replacement=binding.constructor.newInstance(size.width,size.height,placement)
                    p.expected=size
                    FeatureTrace.featureBatched(p.key,FeatureTrace.Stage.TRIGGERED,"renderer-local geometry override mode="+p.mode,ROUTE)
                    replacement
                } ?:original
            })
            hooked.add(geometry)
        }
        true
    }.onFailure { LogUtil.warn("视频比例: geometry contract missing "+helper.type.name+" "+it.javaClass.simpleName) }.getOrDefault(false)
}
