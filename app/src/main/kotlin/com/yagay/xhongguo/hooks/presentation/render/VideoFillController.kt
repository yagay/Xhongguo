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
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

/** Override only the measured geometry returned by the confirmed native
 * renderer helper. Keep the original measure, layout callbacks, decoding,
 * host ownership and Surface lifecycle. Fail open for unknown contracts. */
internal object VideoFillController {
    private const val ROUTE="native-video-fill"
    private data class Options(val master:Boolean,val portrait:Int,val landscape:Int)
    @Volatile private var options=Options(false,0,0)
    @Volatile private var foreground:()->Activity?={null}
    private val main=Handler(Looper.getMainLooper())
    private var refreshPending=false
    private var lastView=WeakReference<View>(null)
    private var lastMode=0
    private var forceRefresh=false
    private var refreshReason="event"
    private val recovery=EpochTaskGroup(main)
    private var resumeOwner=WeakReference<Activity>(null)
    private val recoveryState=VideoFillRecoveryState<Activity>()
    private var focusTree:WeakReference<android.view.ViewTreeObserver>?=null
    private var focusListener:android.view.ViewTreeObserver.OnWindowFocusChangeListener?=null
    private val watched=WeakIdentityStore<View,Unit>()
    private var lastSkip=""
    private val hooked=mutableSetOf<Method>()
    private data class Pass(val owner:Activity,val view:View,val helper:Any,val key:String,val mode:Int,
        val width:Int,val height:Int,var expected:VideoFillPolicy.Size?=null)
    private val pass=ThreadLocal<Pass>()

    fun configure(master:Boolean,portrait:Int,landscape:Int,current:()->Activity?) {
        foreground=current
        val next=Options(master,VideoFillPolicy.normalize(portrait),VideoFillPolicy.normalize(landscape))
        if(options!=next) { options=next; refreshLater() }
    }
    private fun mainThread()=Looper.myLooper()==Looper.getMainLooper()
    private fun selected(owner:Activity):Pair<String,Int> {
        val landscape=owner.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
        val o=options
        val configured=if(!o.master)0 else if(landscape)o.landscape else o.portrait
        val mode=if(!landscape && configured==VideoFillPolicy.STRETCH)
            VideoFillPolicy.effectiveMode(false,configured,NativeLandscapeCapability.forCurrent(owner))
        else configured
        return VideoFillPolicy.key(landscape) to mode
    }
    private fun active(owner:Activity):View? {
        if(owner.isDestroyed || owner.isFinishing || owner.isInPictureInPictureMode ||
            (PlaybackCoordinator.isAppBackground() && !owner.hasWindowFocus()))return null
        val engine=NativePlaybackSession.currentFor(owner)
        if(!LandscapePlaybackControls.isLandscape(owner) &&
            (engine==null || NativeBusinessResolver.page(owner,engine)==NativeBusinessResolver.Page.UNKNOWN))return null
        return NativeHostContractResolver.activeRenderer(owner)
    }
    private fun configured(owner:Activity):Boolean {
        val o=options
        return o.master && if(owner.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE)
            o.landscape!=0 else o.portrait!=0
    }
    private fun removeFocusListener() {
        val listener=focusListener
        val tree=focusTree?.get()
        if(listener!=null && tree?.isAlive==true)tree.removeOnWindowFocusChangeListener(listener)
        focusListener=null;focusTree=null
    }
    fun resumed(owner:Activity) {
        if(!mainThread())return
        recovery.cancel();recoveryState.cancel();removeFocusListener()
        resumeOwner=WeakReference(owner)
        if(!configured(owner))return
        val decor=owner.window.peekDecorView()
        if(decor!=null) {
            val ref=WeakReference(owner)
            val listener=android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused->
                val current=ref.get()
                if(focused && current!=null && resumeOwner.get()===current && foreground()===current && configured(current))
                    beginRecovery(current,"window-focus")
            }
            val tree=decor.viewTreeObserver
            if(tree.isAlive) {
                tree.addOnWindowFocusChangeListener(listener);focusTree=WeakReference(tree);focusListener=listener
            }
        }
        beginRecovery(owner,"activity-resume")
    }
    fun left(owner:Activity) {
        if(!mainThread() || resumeOwner.get()!==owner)return
        recovery.cancel();recoveryState.cancel();removeFocusListener();resumeOwner.clear()
        // The host may reuse the same renderer but restore its original size.
        // Preserve the weak last geometry reference so disabling the feature
        // while away can still restore the original mode on the next resume.
        forceRefresh=false
    }
    private fun beginRecovery(owner:Activity,reason:String) {
        if(!configured(owner) || foreground()!==owner || owner.isDestroyed || owner.isFinishing)return
        recovery.cancel()
        val ticket=recoveryState.begin(owner)
        val ref=WeakReference(owner)
        // A finite retry window, cancelled on pause, replacement or verified measure.
        for(delay in longArrayOf(0L,120L,400L,1000L,1800L))recovery.postDelayed({
            val current=ref.get() ?:return@postDelayed
            if(!recoveryState.pending(ticket,current) || resumeOwner.get()!==current ||
                foreground()!==current || current.isDestroyed || current.isFinishing || !configured(current))return@postDelayed
            if(current.hasWindowFocus())refreshLater(reason,force=true)
            if(delay==1800L) {
                if(recoveryState.pending(ticket,current))LogUtil.info("视频比例: recovery verification pending reason="+reason)
            }
        },delay)
    }
    /** Called after an observed native attach or render, never on every frame. */
    private fun watchRenderer(view:View) {
        if(watched[view]==null) {
            watched[view]=Unit
            view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v:View) { rendererRecreated(v,"renderer-attached") }
                override fun onViewDetachedFromWindow(v:View) {}
            })
            if(view is android.view.SurfaceView)view.holder.addCallback(object:android.view.SurfaceHolder.Callback {
                private val ref=WeakReference(view)
                override fun surfaceCreated(holder:android.view.SurfaceHolder) {
                    ref.get()?.let { rendererRecreated(it,"surface-created") }
                }
                override fun surfaceChanged(holder:android.view.SurfaceHolder,format:Int,width:Int,height:Int) {}
                override fun surfaceDestroyed(holder:android.view.SurfaceHolder) {}
            })
        }
    }
    fun nativeRendererReady(view:View,changed:Boolean) {
        if(!mainThread())return
        val owner=foreground() ?:return
        if(!configured(owner))return
        if(MessagePageBoundary.activity(view.context)===owner || view.rootView===owner.window.peekDecorView()?.rootView)
            watchRenderer(view)
        if(active(owner)!==view)return
        if(changed)refreshLater("native-host-bound",force=true)
        else if(recoveryState.awaiting(owner))refreshLater("native-render-ready",force=true)
    }
    private fun rendererRecreated(view:View,reason:String) {
        val ref=WeakReference(view)
        main.post {
            val v=ref.get() ?:return@post
            val owner=foreground() ?:return@post
            if(configured(owner) && active(owner)===v)refreshLater(reason,force=true)
        }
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
                val owner=foreground()
                val view=owner?.let(::active)
                val mode=owner?.let { selected(it).second } ?: 0
                val old=lastView.get()
                if(VideoFillRecoveryState.shouldLayout(old,view,lastMode,mode,forced)) {
                    if(old!==view && lastMode!=0 && old!=null && old.isAttachedToWindow &&
                        owner?.window?.peekDecorView()?.rootView===old.rootView)old.requestLayout()
                    if(view!=null && (mode!=0 || lastMode!=0)) {
                        if(mode!=0)watchRenderer(view)
                        view.requestLayout()
                        if(forced)LogUtil.info("视频比例: refresh reason="+why+" mode="+mode+" renderer="+view.javaClass.simpleName)
                    }
                    lastView=WeakReference(view)
                    lastMode=mode
                }
                if(forced && view==null && owner!=null && configured(owner)) {
                    val skip=owner.javaClass.simpleName+":"+why
                    if(lastSkip!=skip) { lastSkip=skip;LogUtil.info("视频比例: waiting verified renderer reason="+why) }
                } else if(view!=null)lastSkip=""
            }
        }
    }
    private fun concrete(m:Method)=!Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val binding=NativeRendererModes.resolve(loader) ?: return
        val registrar=NativeHookRegistrar(module,audit)
        for(field in listOf(binding.surfaceHelper,binding.textureHelper)) {
            runCatching {
                val renderer=field.declaringClass
                require(View::class.java.isAssignableFrom(renderer))
                val measure=renderer.getDeclaredMethod("onMeasure",Integer.TYPE,Integer.TYPE)
                require(concrete(measure) && measure.returnType==Void.TYPE)
                val implementations=listOf(binding.oldMode.declaringClass,binding.newModeConfig.declaringClass)
                    .distinct().filter { field.type.isAssignableFrom(it) }
                val valid=implementations.mapNotNull { type-> bindGeometry(type,registrar) }.toSet()
                require(valid.isNotEmpty())
                if(measure !in hooked && registrar.exact(measure,ROUTE,"xh_fill_measure_"+renderer.name) { chain ->
                    val candidate=FeatureFaultGuard.prepare(ROUTE) {
                        if(!mainThread() || !options.master || options.portrait==0 && options.landscape==0)return@prepare null
                        val owner=foreground() ?: return@prepare null
                        val view=chain.thisObject as? View ?: return@prepare null
                        if(active(owner)!==view)return@prepare null
                        val (key,mode)=selected(owner)
                        if(mode==0)return@prepare null
                        val parent=view.parent as? ViewGroup ?: return@prepare null
                        if(mode==VideoFillPolicy.CROP && !parent.clipChildren)return@prepare null
                        val w=chain.getArg(0) as? Int ?: return@prepare null
                        val h=chain.getArg(1) as? Int ?: return@prepare null
                        if(View.MeasureSpec.getMode(w)==View.MeasureSpec.UNSPECIFIED || View.MeasureSpec.getMode(h)==View.MeasureSpec.UNSPECIFIED)return@prepare null
                        val helper=field.get(view) ?: return@prepare null
                        if(helper.javaClass !in valid)return@prepare null
                        Pass(owner,view,helper,key,mode,View.MeasureSpec.getSize(w),View.MeasureSpec.getSize(h))
                    }
                    val prior=pass.get()
                    if(candidate==null)pass.remove() else pass.set(candidate)
                    try {
                        val result=chain.proceed()
                        candidate?.expected?.let { size->
                            if(candidate.view.measuredWidth==size.width && candidate.view.measuredHeight==size.height) {
                                val owner=foreground()
                                if(owner===candidate.owner && resumeOwner.get()===owner && recoveryState.confirm(candidate.owner)) {
                                    recovery.cancel()
                                    LogUtil.info("视频比例: recovery confirmed mode="+candidate.mode+" size="+size.width+"x"+size.height)
                                }
                                FeatureTrace.featureBatched(candidate.key,FeatureTrace.Stage.APPLIED,
                                    "native measured "+size.width+"x"+size.height+" viewport="+candidate.width+"x"+candidate.height+" mode="+candidate.mode,ROUTE)
                            }
                        }
                        result
                    } finally { if(prior==null)pass.remove() else pass.set(prior) }
                })hooked.add(measure)
            }.onFailure { LogUtil.warn("视频比例: renderer contract missing "+it.javaClass.simpleName) }
        }
        if(hooked.isNotEmpty()) {
            VideoFillPolicy.keys.forEach { FeatureTrace.feature(it,FeatureTrace.Stage.REGISTERED,"native geometry contract",ROUTE) }
            refreshLater()
        }
    }
    private fun bindGeometry(type:Class<*>,registrar:NativeHookRegistrar):Class<*>?=runCatching {
        val video=type.getMethod("getVideoSize").apply { require(returnType==Size::class.java && concrete(this)) }
        val parent=type.getMethod("getOriginalParentSize").apply { require(returnType==Size::class.java && concrete(this)) }
        // The APK's measure result is a three-int value object: width, height,
        // native vertical offset. The consumer reads width/height directly.
        fun constructor(result:Class<*>):Constructor<*>?=runCatching {
            require(result.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.let {
                it.size==3 && it.all { field->field.type==Integer.TYPE }
            })
            result.getDeclaredConstructor(Integer.TYPE,Integer.TYPE,Integer.TYPE).apply { isAccessible=true }
        }.getOrNull()
        val geometry=type.declaredMethods.filter { it.parameterCount==0 && concrete(it) && constructor(it.returnType)!=null }.single()
        val ctor=requireNotNull(constructor(geometry.returnType))
        if(geometry !in hooked) {
            require(registrar.exact(geometry,ROUTE,"xh_fill_geometry_"+type.name) { chain ->
                val original=chain.proceed()
                FeatureFaultGuard.prepare(ROUTE) {
                    val p=pass.get() ?: return@prepare null
                    if(chain.thisObject!==p.helper || original==null || original.javaClass!=geometry.returnType)return@prepare null
                    val source=video.invoke(p.helper) as? Size ?: return@prepare null
                    val viewport=parent.invoke(p.helper) as? Size
                    // Reject a constrained small host instead of inventing a screen size.
                    if(viewport!=null && viewport.width>0 && viewport.height>0 &&
                        (kotlin.math.abs(viewport.width-p.width)>8 || kotlin.math.abs(viewport.height-p.height)>8))return@prepare null
                    val size=VideoFillPolicy.size(p.mode,p.width,p.height,source.width,source.height) ?: return@prepare null
                    val replacement=ctor.newInstance(size.width,size.height,0)
                    p.expected=size
                    FeatureTrace.featureBatched(p.key,FeatureTrace.Stage.TRIGGERED,"native geometry override mode="+p.mode,ROUTE)
                    replacement
                } ?: original
            })
            hooked.add(geometry)
        }
        type
    }.onFailure { LogUtil.warn("视频比例: geometry contract missing "+type.name+" "+it.javaClass.simpleName) }.getOrNull()
}
