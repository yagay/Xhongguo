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

/** Replace native selection, not the running decoder. The original selector
 * executes exactly once; offline and unsupported resolutions fail open. */
internal object NativePlaybackQuality {
    const val OFFICIAL=0
    const val HIGHEST=1
    const val SMOOTH=2
    @Volatile private var mode=OFFICIAL
    @Volatile private var bound=false
    private val main=Handler(Looper.getMainLooper())
    private var lastEngine=WeakReference<Any>(null)
    private var lastModel=WeakReference<Any>(null)
    private var lastCurrent:Any?=null
    private var lastGeneration=-1L
    private var lastVideoId:String?=null
    fun configure(master:Boolean,highest:Boolean,smooth:Boolean) {
        mode=if(!master)OFFICIAL else if(smooth)SMOOTH else if(highest)HIGHEST else OFFICIAL
    }
    fun installed()=bound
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
        if(bound)return true
        val c=resolve(loader,selector) ?: return false
        // Arm the pair atomically. A partially installed pair is read-only.
        val installed=java.util.concurrent.atomic.AtomicBoolean(false)
        fun hook(m:Method,preload:Boolean)=audit.attempt(if(preload)"quality-native-preload" else "quality-native-play",m.toGenericString()) {
            module.hook(m).setId(if(preload)"xh_quality_preload" else "xh_quality_play")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val original=chain.proceed()
                    val policy=mode
                    if(!installed.get() || policy==OFFICIAL || original==null)return@Hooker original
                    FeatureFaultGuard.prepare("native-quality-selector") {
                        val model=chain.getArg(0) ?: return@prepare null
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
                                if(preload || c.cache==null)return@prepare null
                                val sizes=candidates.map { r->r to ((c.cache.invoke(null,model,r) as? Number)?.toLong() ?: 0L) }
                                val cached=sizes.filter { it.second>0L }.maxWithOrNull(
                                    compareBy<Pair<Any,Long>> { it.second }.thenBy { ResolutionPolicy.rank((it.first as? Enum<*>)?.name) })
                                cached?.first
                            }
                            else->null
                        } ?: return@prepare null
                        if(chosen!==original) {
                            LogUtil.incr(if(preload)"qualityNativePreloadSelected" else "qualityNativePlaySelected")
                            LogUtil.info("画质V3: "+(if(preload)"preload" else "play")+" original=$original selected=$chosen policy=$policy")
                        }
                        chosen
                    } ?: original
                })
        }
        val a=hook(c.play,false);val b=hook(c.preload,true)
        installed.set(a&&b);bound=a&&b
        LogUtil.info("画质V3: native selectors owner="+selector.owner+" play=$a preload=$b cache="+(c.cache!=null))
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
                LogUtil.info("画质V3: actual=$current sourceHighest=$highest generation=$gen")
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
