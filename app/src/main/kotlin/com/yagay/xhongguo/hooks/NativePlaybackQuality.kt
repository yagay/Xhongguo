package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

/** Highest prefers the verified native pre-prepare transaction.
 * Other model binds use main's SDK boundary; smooth is an exclusive
 * cache-choice strategy. Never invoke the manual quality UI or force retry. */
internal object NativePlaybackQuality {
    const val OFFICIAL=0
    const val HIGHEST=1
    const val SMOOTH=2
    @Volatile private var mode=OFFICIAL
    @Volatile private var bound=false
    @Volatile private var boundSelector:DexSignatureIndex.QualitySelector?=null
    @Volatile private var controllerArmed=false
    @Volatile private var modelHooks=0
    private data class NativeScope(val owner:Any,val engine:Any,val model:Any,val field:java.lang.reflect.Field,
        var selecting:Boolean=false)
    private val nativeScope=ThreadLocal<NativeScope>()
    private data class Controller(val engine:java.lang.reflect.Field,val model:Method,val prepare:Method)
    private fun descriptor(t:Class<*>):String=when {
        t.isArray->t.name.replace('.','/')
        t.isPrimitive->when(t) {
            Void.TYPE->"V";Boolean::class.javaPrimitiveType->"Z";Byte::class.javaPrimitiveType->"B"
            Char::class.javaPrimitiveType->"C";Short::class.javaPrimitiveType->"S"
            Int::class.javaPrimitiveType->"I";Long::class.javaPrimitiveType->"J"
            Float::class.javaPrimitiveType->"F";Double::class.javaPrimitiveType->"D"
            else->error("unknown primitive")
        }
        else->"L"+t.name.replace('.','/')+";"
    }
    private fun resolveController(loader:ClassLoader,entry:DexSignatureIndex.QualityController,
                                  selector:DexSignatureIndex.QualitySelector):Controller?=runCatching {
        require(entry.selectorOwner==selector.owner && entry.selector==selector.play)
        val owner=Class.forName(entry.owner,false,loader)
        val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
        val model=Class.forName("com.ss.ttvideoengine.model.VideoModel",false,loader)
        require(!owner.isInterface && !Modifier.isAbstract(owner.modifiers))
        require(owner.methods.any { it.name=="setPlaySpeed" && !Modifier.isStatic(it.modifiers) })
        val field=owner.getDeclaredField(entry.field).apply {
            require(type==engine && !Modifier.isStatic(modifiers));isAccessible=true
        }
        fun valid(m:Method)=m.returnType==Void.TYPE && !Modifier.isStatic(m.modifiers) &&
            !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
        val config=owner.getDeclaredMethod(entry.model,model).apply { require(valid(this));isAccessible=true }
        val prepare=owner.declaredMethods.single {
            it.name==entry.prepare && valid(it) && it.parameterTypes.firstOrNull()==model &&
                it.parameterTypes.map(::descriptor)==entry.parameters
        }.apply { isAccessible=true }
        require(config!=prepare)
        Controller(field,config,prepare)
    }.getOrNull()
    fun validateController(loader:ClassLoader,entry:DexSignatureIndex.QualityController,
                           selector:DexSignatureIndex.QualitySelector)=resolveController(loader,entry,selector)!=null
    @Synchronized fun installController(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                                        entry:DexSignatureIndex.QualityController,
                                        selector:DexSignatureIndex.QualitySelector):Boolean {
        if(controllerArmed)return true
        // The same exact selector must already be registered, not just a
        // reflection-compatible but unrelated fast-path selector.
        if(!bound || boundSelector!=selector)return false
        val c=resolveController(loader,entry,selector) ?: return false
        val prepare=audit.attempt("quality-controller-prepare",c.prepare.toGenericString()) {
            module.hook(c.prepare).setId("xh_quality_controller_prepare")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val owner=chain.thisObject
                    val model=chain.getArg(0)
                    if(!controllerArmed || mode!=HIGHEST || owner==null || model==null)return@Hooker chain.proceed()
                    val engine=runCatching { c.engine.get(owner) }.getOrNull() ?: return@Hooker chain.proceed()
                    if(NativePlaybackSession.engine()===engine && NativePlaybackSession.playing(engine))return@Hooker chain.proceed()
                    val prior=nativeScope.get()
                    val scope=NativeScope(owner,engine,model,c.engine)
                    nativeScope.set(scope)
                    try { chain.proceed() }
                    finally { if(prior==null)nativeScope.remove() else nativeScope.set(prior) }
                })
        }
        val configure=audit.attempt("quality-controller-model",c.model.toGenericString()) {
            module.hook(c.model).setId("xh_quality_controller_model")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val scope=nativeScope.get()
                    if(!controllerArmed || mode!=HIGHEST || scope==null || scope.owner!==chain.thisObject ||
                        scope.model!==chain.getArg(0))return@Hooker chain.proceed()
                    val before=scope.selecting
                    scope.selecting=true
                    try { chain.proceed() } finally { scope.selecting=before }
                })
        }
        controllerArmed=prepare && configure
        LogUtil.info("画质原生合同: owner="+entry.owner+" prepare=$prepare model=$configure armed=$controllerArmed")
        return controllerArmed
    }
    private val bindingDepth=ThreadLocal.withInitial { java.util.IdentityHashMap<Any,Int>() }
    private val main=Handler(Looper.getMainLooper())
    private var lastEngine=WeakReference<Any>(null)
    private var lastModel=WeakReference<Any>(null)
    private var lastCurrent:Any?=null
    private var lastGeneration=-1L
    private var lastVideoId:String?=null
    fun configure(master:Boolean,highest:Boolean,smooth:Boolean) {
        mode=if(!master)OFFICIAL else if(smooth)SMOOTH else if(highest)HIGHEST else OFFICIAL
    }
    fun installed()=modelHooks>0
    fun modelBindingCount()=modelHooks
    private data class Offline(val service:Method,val resolution:Method)
    private fun offlineContract(loader:ClassLoader):Offline?=runCatching {
        val type=Class.forName("com.dragon.read.component.seriessdk.download.api.ISeriesOfflinePlayService",false,loader)
        val model=Class.forName("com.ss.ttvideoengine.model.VideoModel",false,loader)
        val companion=type.getField("Companion").type
        val service=companion.declaredMethods.single {
            Modifier.isStatic(it.modifiers) && it.parameterCount==0 && it.returnType==type
        }.apply { isAccessible=true }
        val resolution=type.getMethod("getOfflineResolution",model).apply {
            require(returnType.name==NativeHookContract.RESOLUTION)
        }
        Offline(service,resolution)
    }.getOrNull()

    /** Main branch 34d40b2: read the model after setVideoModel, select the
     * actual maximum, then call configResolution before the native prepare
     * flow continues. No active-session prerequisite, so prebound engines
     * are covered too. Nested SDK overloads only apply once. */
    @Synchronized fun installModelBinding(module:MainHook,loader:ClassLoader,audit:HookBindingAudit):Int {
        if(modelHooks>0)return modelHooks
        val engine=runCatching { Class.forName(NativeHookContract.ENGINE,false,loader) }.getOrNull() ?: return 0
        val contract=PlaybackSdkContract.quality(engine) ?: return 0
        val offline=offlineContract(loader)
        val methods=engine.declaredMethods.filter {
            it.name=="setVideoModel" && it.returnType==Void.TYPE && it.parameterCount==1 &&
                it.parameterTypes[0].name in setOf("com.ss.ttvideoengine.model.IVideoModel","com.ss.ttvideoengine.model.VideoModel") &&
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic
        }
        for((index,method) in methods.withIndex()) {
            if(audit.attempt("quality-sdk-model-binding",method.toGenericString()) {
                module.hook(method).setId("xh_quality_main_model_"+index)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val candidate=chain.thisObject
                        if(mode!=HIGHEST || candidate==null)return@Hooker chain.proceed()
                        val native=nativeScope.get()
                        if(native!=null && native.engine===candidate && native.model===chain.getArg(0))
                            return@Hooker chain.proceed()
                        val depth=bindingDepth.get()
                        val prior=depth[candidate] ?: 0
                        depth[candidate]=prior+1
                        try {
                            val result=chain.proceed()
                            if(prior==0 && mode==HIGHEST) {
                                FeatureFaultGuard.run("quality-sdk-model-binding") {
                                    val supplied=chain.getArg(0) ?: return@run
                                    val model=contract.model.invoke(candidate) ?: return@run
                                    if(model!==supplied)return@run
                                    // Do not reconfigure an already running active decoder.
                                    if(NativePlaybackSession.engine()===candidate && NativePlaybackSession.playing(candidate))return@run
                                    if(offline!=null && offline.resolution.parameterTypes[0].isInstance(model)) {
                                        val service=offline.service.invoke(null) ?: return@run
                                        if(offline.resolution.invoke(service,model)!=null)return@run
                                    }
                                    val supported=contract.supported.invoke(model) as? Array<*> ?: return@run
                                    val highest=ResolutionPolicy.highest(supported) ?: return@run
                                    if(!contract.config.parameterTypes[0].isInstance(highest))return@run
                                    val current=contract.current.invoke(candidate)
                                    if(current===highest)return@run
                                    // No cached resolution from another video/engine, and
                                    // no later forced configResolution when playback starts.
                                    if(mode!=HIGHEST || contract.model.invoke(candidate)!==model)return@run
                                    contract.config.invoke(candidate,highest)
                                    LogUtil.info("画质SDK备用: model-bound current=$current target=$highest")
                                    LogUtil.incr("maxQualityApply")
                                }
                            }
                            result
                        } finally {
                            if(prior==0)depth.remove(candidate) else depth[candidate]=prior
                            if(depth.isEmpty())bindingDepth.remove()
                        }
                    })
            })modelHooks++
        }
        LogUtil.info("画质Main: SDK setVideoModel hooks=$modelHooks offlineGuard="+(offline!=null))
        return modelHooks
    }
    @Synchronized fun reset() {
        lastEngine.clear();lastModel.clear();lastCurrent=null;lastGeneration=-1L;lastVideoId=null
    }
    private data class Contract(val play:Method,val preload:Method,val allowed:Method,
        val offline:Method,val service:Method,val cache:Method?,val modelSupported:Method)
    private fun resolve(loader:ClassLoader,selector:DexSignatureIndex.QualitySelector):Contract?=runCatching {
        fun load(n:String)=Class.forName(n,false,loader)
        val owner=load(selector.owner)
        val model=load("com.ss.ttvideoengine.model.VideoModel")
        val resolution=load(NativeHookContract.RESOLUTION)
        val array=java.lang.reflect.Array.newInstance(resolution,0).javaClass
        require(resolution.isEnum)
        fun select(name:String)=owner.getDeclaredMethod(name,model,array,String::class.java,Integer.TYPE).apply {
            require(returnType==resolution && Modifier.isStatic(modifiers) && !isSynthetic && !isBridge)
            isAccessible=true
        }
        val play=select(selector.play);val preload=select(selector.preload)
        require(play!=preload)
        val allowed=owner.declaredMethods.single {
            Modifier.isStatic(it.modifiers) && it.parameterCount==0 && it.returnType==List::class.java &&
                !it.isSynthetic && !it.isBridge
        }.apply { isAccessible=true }
        val offlineType=load("com.dragon.read.component.seriessdk.download.api.ISeriesOfflinePlayService")
        val companion=offlineType.getField("Companion").type
        val service=companion.declaredMethods.single {
            Modifier.isStatic(it.modifiers) && it.parameterCount==0 && it.returnType==offlineType
        }.apply { isAccessible=true }
        val offline=offlineType.getMethod("getOfflineResolution",model).apply { require(returnType==resolution) }
        val iface=load("com.ss.ttvideoengine.model.IVideoModel")
        require(iface.isAssignableFrom(model))
        val modelSupported=iface.getMethod("getSupportResolutions").apply { require(returnType==array) }
        val cache=runCatching {
            load(NativeHookContract.ENGINE).getMethod("getCacheFileSize",iface,resolution).apply {
                require(Modifier.isStatic(modifiers) && returnType==java.lang.Long.TYPE)
            }
        }.getOrNull()
        Contract(play,preload,allowed,offline,service,cache,modelSupported)
    }.getOrNull()
    fun validate(loader:ClassLoader,selector:DexSignatureIndex.QualitySelector)=resolve(loader,selector)!=null
    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,selector:DexSignatureIndex.QualitySelector):Boolean {
        if(bound)return boundSelector==selector
        val c=resolve(loader,selector) ?: return false
        // Arm the pair atomically. A partially installed pair is read-only.
        val installed=java.util.concurrent.atomic.AtomicBoolean(false)
        fun hook(m:Method,preload:Boolean)=audit.attempt(if(preload)"quality-native-preload" else "quality-native-play",m.toGenericString()) {
            module.hook(m).setId(if(preload)"xh_quality_preload" else "xh_quality_play")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val original=chain.proceed()
                    val policy=mode
                    if(!installed.get() || policy==OFFICIAL || preload || original==null)return@Hooker original
                    val scope=if(policy==HIGHEST)nativeScope.get() else null
                    if(policy==HIGHEST && (!controllerArmed || scope==null || !scope.selecting ||
                        scope.model!==chain.getArg(0)))return@Hooker original
                    FeatureFaultGuard.prepare("native-quality-selector") {
                        val model=chain.getArg(0) ?: return@prepare null
                        if(scope!=null && (scope.field.get(scope.owner)!==scope.engine ||
                            NativePlaybackSession.engine()===scope.engine && NativePlaybackSession.playing(scope.engine)))
                            return@prepare null
                        val supplied=chain.getArg(1) as? Array<*> ?: return@prepare null
                        val actual=c.modelSupported.invoke(model) as? Array<*> ?: return@prepare null
                        val allowed=c.allowed.invoke(null) as? List<*> ?: return@prepare null
                        if(allowed.isEmpty() || supplied.isEmpty() || actual.isEmpty())return@prepare null
                        val candidates=supplied.filterNotNull().filter { r->
                            actual.any { it===r } && allowed.any { it===r } &&
                                ResolutionPolicy.rank((r as? Enum<*>)?.name)>0
                        }.distinct()
                        if(candidates.isEmpty() || candidates.none { it===original })return@prepare null
                        // Retain the official offline choice, including downloaded
                        // sources that do not have the highest online resolution.
                        val service=c.service.invoke(null) ?: return@prepare null
                        if(c.offline.invoke(service,model)!=null)return@prepare null
                        val chosen=when(policy) {
                            HIGHEST->ResolutionPolicy.highest(candidates.toTypedArray())
                            SMOOTH->{
                                if(c.cache==null)return@prepare null
                                val sizes=candidates.map { r->r to ((c.cache.invoke(null,model,r) as? Number)?.toLong() ?: 0L) }
                                val cached=sizes.filter { it.second>0L }.maxWithOrNull(
                                    compareBy<Pair<Any,Long>> { it.second }.thenBy { ResolutionPolicy.rank((it.first as? Enum<*>)?.name) })
                                cached?.first
                            }
                            else->null
                        } ?: return@prepare null
                        if(chosen!==original) {
                            LogUtil.incr(if(preload)"qualityNativePreloadSelected" else "qualityNativePlaySelected")
                            LogUtil.info((if(policy==HIGHEST)"画质原生准备" else "画质流畅优先")+": original=$original selected=$chosen")
                        }
                        chosen
                    } ?: original
                })
        }
        val a=hook(c.play,false);val b=hook(c.preload,true)
        if(a&&b)boundSelector=selector
        installed.set(a&&b);bound=a&&b
        LogUtil.info("画质选择合同: native selectors owner="+selector.owner+" play=$a preload=$b cache="+(c.cache!=null))
        return bound
    }
    /** Observe actual SDK state only; no configResolution/play/seek calls. */
    @Synchronized fun observe(engine:Any?):Boolean {
        if(mode==OFFICIAL || engine==null || NativePlaybackSession.engine()!==engine)return false
        return runCatching {
            val c=PlaybackSdkContract.quality(engine.javaClass) ?: return false
            val model=c.model.invoke(engine) ?: return false
            val current=c.current.invoke(engine) ?: return false
            val highest=ResolutionPolicy.highest(c.supported.invoke(model) as? Array<*> ?: return false)
            val gen=NativePlaybackSession.generation()
            val vid=NativePlaybackSession.videoId(engine)
            if(lastEngine.get()!==engine || lastModel.get()!==model || lastCurrent!==current || lastGeneration!=gen || lastVideoId!=vid) {
                lastEngine=WeakReference(engine);lastModel=WeakReference(model);lastCurrent=current;lastGeneration=gen;lastVideoId=vid
                LogUtil.info("画质实际值: policy=$mode current=$current sourceHighest=$highest generation=$gen")
                if(current===highest)LogUtil.incr("maxQualityVerified")
            }
            current===highest
        }.getOrDefault(false)
    }
    fun onRender(engine:Any) {
        if(Looper.myLooper()==Looper.getMainLooper())observe(engine)
        else main.post { observe(engine) }
    }
    fun apply()=observe(NativePlaybackSession.engine())
}
