package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

/** V4: native preload and both playback preparation paths share one
 * validated resolution policy. Observe the actual prepared VideoInfo;
 * keep native stream selection; strict highest mode has a bounded SDK
 * reconciliation path for a confirmed online playing session. */
internal object NativePlaybackQuality {
    const val OFFICIAL=0
    const val HIGHEST=1
    const val SMOOTH=2
    const val HIGHEST_BALANCED=3
    private val policyState=QualityPolicyCore(OFFICIAL)
    internal fun policyRevision()=policyState.current()
    internal fun policyValid(revision:QualityPolicyCore.Revision)=policyState.valid(revision)
    private val mode get()=policyState.current().mode
    private val policyEpoch get()=policyState.current().epoch
    private fun highestPolicy(p:Int)=p==HIGHEST || p==HIGHEST_BALANCED
    private fun readDecision(model:Any,epoch:Long=policyEpoch)=VideoStreamRepository.read(model,epoch)
    private fun recordDecision(model:Any,epoch:Long,stage:Int,resolution:Any,info:Any):Boolean =
        VideoStreamRepository.record(model,epoch,stage,resolution,info)
    fun geometry(model:Any)=readDecision(model)?.geometry
    private data class PreparedContract(val method:Method,val list:Method,val resolution:Method)
    private fun preparedContract(loader:ClassLoader,ownerName:String):PreparedContract?=runCatching {
        require(ownerName.startsWith("com.dragon.read.component.shortvideo.impl."))
        val owner=Class.forName(ownerName,false,loader)
        val model=Class.forName("com.ss.ttvideoengine.model.VideoModel",false,loader)
        val info=Class.forName("com.ss.ttvideoengine.model.VideoInfo",false,loader)
        val resolution=Class.forName(NativeHookContract.RESOLUTION,false,loader)
        val method=owner.getDeclaredMethod("selectVideoInfoToPlay",model).apply {
            require(returnType==info && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers) &&
                !isSynthetic && !isBridge);isAccessible=true
        }
        val list=model.getMethod("getVideoInfoList").apply { require(List::class.java.isAssignableFrom(returnType)) }
        val res=info.getMethod("getResolution").apply { require(returnType==resolution) }
        PreparedContract(method,list,res)
    }.getOrNull()
    fun validatePrepared(loader:ClassLoader,owner:String)=preparedContract(loader,owner)!=null
    private val preparedInstalled=HashSet<String>()
    @Volatile private var preparedCount=0
    @Synchronized fun installPrepared(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,owners:List<String>) {
        for(owner in owners.distinct()) {
            if(owner in preparedInstalled)continue
            val c=preparedContract(loader,owner) ?: continue
            if(audit.attempt("quality-prepared-video-info",c.method.toGenericString()) {
                NativeHookRegistrar.install(module,c.method,"xh_quality_prepared_"+preparedInstalled.size,Hooker { chain->
                        val revision=policyState.current()
                        val epoch=revision.epoch
                        val policy=revision.mode
                        val model=chain.getArg(0)
                        val original=chain.proceed()
                        if(policy!=OFFICIAL && policyState.valid(revision) && model!=null && original!=null) {
                            FeatureFaultGuard.run("quality-prepared-video-info") {
                                val list=c.list.invoke(model) as? List<*> ?: return@run
                                if(list.none { it===original })return@run
                                val resolution=c.resolution.invoke(original) ?: return@run
                                if(ResolutionPolicy.rank((resolution as? Enum<*>)?.name)<=0)return@run
                                val requested=readDecision(model,epoch)?.preload
                                if(recordDecision(model,epoch,1,resolution,original))
                                    LogUtil.info("画质V4: selected-info requested=$requested actual=$resolution matched="+(requested===resolution))
                            }
                        }
                        original
                    })
            })preparedInstalled.add(owner)
        }
        preparedCount=preparedInstalled.size
        LogUtil.info("画质V4: prepared VideoInfo observers=$preparedCount")
    }
    private val selectorGate=QualityHookGate<DexSignatureIndex.QualitySelector>()
    private val controllerGate=QualityHookGate<DexSignatureIndex.QualityController>()
    private val controllerArmed get()=controllerGate.current()!=null
    @Volatile private var modelHooks=0
    private data class NativeScope(val owner:Any,val engine:Any,val model:Any,val field:java.lang.reflect.Field,
        val revision:QualityPolicyCore.Revision,var selecting:Boolean=false)
    private val nativeScope=ThreadLocal<NativeScope>()
    private data class Controller(val engine:java.lang.reflect.Field,val model:Method,val prepares:List<Method>)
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
        val prepares=entry.paths.map { path->
            owner.declaredMethods.single {
                it.name==path.method && valid(it) && it.parameterTypes.firstOrNull()==model &&
                    it.parameterTypes.map(::descriptor)==path.parameters
            }.apply { isAccessible=true }
        }
        require(prepares.isNotEmpty() && prepares.distinct().size==prepares.size && config !in prepares)
        Controller(field,config,prepares)
    }.getOrNull()
    fun validateController(loader:ClassLoader,entry:DexSignatureIndex.QualityController,
                           selector:DexSignatureIndex.QualitySelector)=resolveController(loader,entry,selector)!=null
    @Synchronized fun installController(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                                        entry:DexSignatureIndex.QualityController,
                                        selector:DexSignatureIndex.QualitySelector):Boolean {
        if(controllerArmed)return controllerGate.ready(entry)
        // The same exact selector must already be registered, not just a
        // reflection-compatible but unrelated fast-path selector.
        if(!selectorGate.ready(selector))return false
        val c=resolveController(loader,entry,selector) ?: return false
        if(!controllerGate.claim(entry))return false
        val prepares=c.prepares.mapIndexed { index,method->
            audit.attempt("quality-controller-prepare",method.toGenericString()) {
            NativeHookRegistrar.install(module,method,"xh_quality_controller_prepare_"+index,Hooker { chain->
                    val owner=chain.thisObject
                    val model=chain.getArg(0)
                    val revision=policyState.current()
                    if(!controllerGate.ready(entry) || !highestPolicy(revision.mode) || owner==null || model==null)
                        return@Hooker chain.proceed()
                    val engine=runCatching { c.engine.get(owner) }.getOrNull() ?: return@Hooker chain.proceed()
                    if(NativePlaybackSession.engine()===engine && NativePlaybackSession.playing(engine))return@Hooker chain.proceed()
                    val prior=nativeScope.get()
                    val scope=NativeScope(owner,engine,model,c.engine,revision)
                    nativeScope.set(scope)
                    try { chain.proceed() }
                    finally { if(prior==null)nativeScope.remove() else nativeScope.set(prior) }
                })
            }
        }
        val configure=audit.attempt("quality-controller-model",c.model.toGenericString()) {
            NativeHookRegistrar.install(module,c.model,"xh_quality_controller_model",Hooker { chain->
                    val scope=nativeScope.get()
                    if(!controllerGate.ready(entry) || scope==null || !policyState.valid(scope.revision) || scope.owner!==chain.thisObject ||
                        scope.model!==chain.getArg(0))return@Hooker chain.proceed()
                    val before=scope.selecting
                    scope.selecting=true
                    try { chain.proceed() } finally { scope.selecting=before }
                })
        }
        controllerGate.publish(entry,prepares.isNotEmpty() && prepares.all { it } && configure)
        LogUtil.info("画质V4: controller="+entry.owner+" paths="+entry.paths.map { it.method }+" bound="+prepares.count { it }+"/"+prepares.size+" model=$configure armed=$controllerArmed")
        return controllerArmed
    }
    private val bindingDepth=ThreadLocal.withInitial { java.util.IdentityHashMap<Any,Int>() }
    private val main=Handler(Looper.getMainLooper())
    private var lastEngine=WeakReference<Any>(null)
    private var lastModel=WeakReference<Any>(null)
    private var lastCurrent:Any?=null
    private var lastGeneration=-1L
    private var lastVideoId:String?=null
    fun configure(master:Boolean,highest:Boolean,smooth:Boolean,balanced:Boolean=false) {
        val next=com.yagay.xhongguo.QualityModePolicy.read(master,highest,smooth,balanced)
        if(policyState.update(next,VideoStreamRepository::reset)) cancelCorrection()
    }
    fun installed()=modelHooks>0
    fun modelBindingCount()=modelHooks
    private data class Offline(val service:Method,val resolution:Method)
    @Volatile private var sdkOffline:Offline?=null
    private val fallbackReasons=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun skip(reason:String) {
        if(fallbackReasons.add(reason))LogUtil.info("画质SDK备用: skip=$reason")
    }
    private fun online(offline:Offline?,model:Any):Boolean=runCatching {
        if(offline==null || !offline.resolution.parameterTypes[0].isInstance(model))return@runCatching false
        val service=offline.service.invoke(null) ?: return@runCatching false
        offline.resolution.invoke(service,model)==null
    }.getOrDefault(false)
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
        sdkOffline=offline
        val methods=engine.declaredMethods.filter {
            it.name=="setVideoModel" && it.returnType==Void.TYPE && it.parameterCount==1 &&
                it.parameterTypes[0].name in setOf("com.ss.ttvideoengine.model.IVideoModel","com.ss.ttvideoengine.model.VideoModel") &&
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic
        }
        for((index,method) in methods.withIndex()) {
            if(audit.attempt("quality-sdk-model-binding",method.toGenericString()) {
                NativeHookRegistrar.install(module,method,"xh_quality_main_model_"+index,Hooker { chain ->
                        val candidate=chain.thisObject
                        val revision=policyState.current()
                        if(revision.mode!=HIGHEST || candidate==null)return@Hooker chain.proceed()
                        val native=nativeScope.get()
                        // Never apply a second quality operation after a verified
                        // prepare transaction, or alter an already prepared stream.
                        if(native!=null && native.revision===revision && native.engine===candidate && native.model===chain.getArg(0)) {
                            skip("native-prepare-owns-transaction")
                            return@Hooker chain.proceed()
                        }
                        // Registration is not execution evidence. Outside a
                        // verified native transaction, skip fallback only if
                        // this exact model already has a selected prepared stream.
                        val suppliedBefore=chain.getArg(0)
                        // Prepared is only sufficient when it is already the source maximum.
                        val prepared=suppliedBefore?.let { readDecision(it,revision.epoch)?.prepared }
                        if(prepared!=null && runCatching { PlaybackSdkContract.highestResolution(suppliedBefore!!,contract)===prepared }.getOrDefault(false)) {
                            skip("already-prepared-highest")
                            return@Hooker chain.proceed()
                        }
                        val depth=bindingDepth.get()
                        val prior=depth[candidate] ?: 0
                        depth[candidate]=prior+1
                        try {
                            val result=chain.proceed()
                            if(prior==0 && policyState.valid(revision)) {
                                FeatureFaultGuard.run("quality-sdk-model-binding") {
                                    val supplied=chain.getArg(0) ?: run { skip("missing-supplied-model");return@run }
                                    val model=contract.model.invoke(candidate) ?: run { skip("missing-bound-model");return@run }
                                    if(model!==supplied){skip("model-identity-mismatch");return@run}
                                    // Do not reconfigure an already running active decoder.
                                    if(NativePlaybackSession.engine()===candidate && NativePlaybackSession.playing(candidate)){skip("active-engine-await-verification");return@run}
                                    // If a native offline contract is present but
                                    // cannot confirm online playback, fail open.
                                    if(!online(offline,model)){skip("offline-or-unverified");return@run}
                                    val highest=PlaybackSdkContract.highestResolution(model,contract) ?: run { skip("no-supported-resolution");return@run }
                                    if(!contract.config.parameterTypes[0].isInstance(highest))return@run
                                    val current=contract.current.invoke(candidate)
                                    if(current===highest){skip("already-highest");return@run}
                                    // No cached resolution from another video/engine, and
                                    // no later forced configResolution when playback starts.
                                    if(!policyState.valid(revision) || contract.model.invoke(candidate)!==model)return@run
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
        cancelCorrection()
    }
    private data class Contract(val play:Method,val preload:Method,val allowed:Method,
        val offline:Method,val service:Method,val cache:Method?,val modelSupported:Method,
        val videoInfo:Method,val infoResolution:Method)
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
        val info=load("com.ss.ttvideoengine.model.VideoInfo")
        val videoInfo=iface.getMethod("getVideoInfo",resolution).apply { require(returnType==info) }
        val infoResolution=info.getMethod("getResolution").apply { require(returnType==resolution) }
        Contract(play,preload,allowed,offline,service,cache,modelSupported,videoInfo,infoResolution)
    }.getOrNull()
    fun validate(loader:ClassLoader,selector:DexSignatureIndex.QualitySelector)=resolve(loader,selector)!=null
    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,selector:DexSignatureIndex.QualitySelector):Boolean {
        selectorGate.current()?.let { return it==selector }
        val c=resolve(loader,selector) ?: return false
        if(!selectorGate.claim(selector))return false
        fun hook(m:Method,preload:Boolean)=audit.attempt(if(preload)"quality-native-preload" else "quality-native-play",m.toGenericString()) {
            NativeHookRegistrar.install(module,m,if(preload)"xh_quality_preload" else "xh_quality_play",Hooker { chain->
                    val revision=policyState.current()
                    val policy=revision.mode
                    val epoch=revision.epoch
                    val original=chain.proceed()
                    if(!selectorGate.ready(selector) || policy==OFFICIAL || original==null || !policyState.valid(revision))
                        return@Hooker original
                    val scope=if(!preload && highestPolicy(policy))nativeScope.get() else null
                    if(highestPolicy(policy)) {
                        if(!controllerArmed || preparedCount==0)return@Hooker original
                        if(!preload && (scope==null || scope.revision!==revision || !scope.selecting || scope.model!==chain.getArg(0)))
                            return@Hooker original
                    }
                    if(preload && policy==SMOOTH)return@Hooker original
                    FeatureFaultGuard.prepare("native-quality-selector") {
                        val model=chain.getArg(0) ?: return@prepare null
                        if(scope!=null && (scope.field.get(scope.owner)!==scope.engine ||
                            NativePlaybackSession.engine()===scope.engine && NativePlaybackSession.playing(scope.engine)))
                            return@prepare null
                        val supplied=chain.getArg(1) as? Array<*> ?: return@prepare null
                        val actual=c.modelSupported.invoke(model) as? Array<*> ?: return@prepare null
                        val allowed=c.allowed.invoke(null) as? List<*> ?: return@prepare null
                        if(allowed.isEmpty() || supplied.isEmpty() || actual.isEmpty())return@prepare null
                        val candidates=ResolutionPolicy.candidates(supplied,actual,allowed)
                        if(candidates.isEmpty() || candidates.none { it===original })return@prepare null
                        val service=c.service.invoke(null) ?: return@prepare null
                        if(c.offline.invoke(service,model)!=null)return@prepare null
                        val highest=ResolutionPolicy.highest(candidates) ?: return@prepare null
                        val prior=readDecision(model,epoch)
                        val infoCache=java.util.IdentityHashMap<Any,Any?>()
                        fun infoFor(r:Any):Any? {
                            if(infoCache.containsKey(r))return infoCache[r]
                            return c.videoInfo.invoke(model,r).also { infoCache[r]=it }
                        }
                        val chosen=when(policy) {
                            HIGHEST->highest
                            // Preserve the native preload budget: do not make
                            // extra high-resolution network requests. Reuse a
                            // verified prepared stream or a matching preload choice.
                            HIGHEST_BALANCED->{
                                // Same-model prepared stream first; for distinct
                                // instances require the exact SDK file hash,
                                // dimensions, resolution and existing cache bytes.
                                val reused=if(!preload && prior?.prepared==null && prior?.preload==null &&
                                    c.cache!=null && VideoStreamRepository.hasPrepared(epoch))
                                    candidates.sortedByDescending { ResolutionPolicy.rank((it as? Enum<*>)?.name) }
                                        .firstOrNull { r->
                                            val info=infoFor(r) ?: return@firstOrNull false
                                            c.infoResolution.invoke(info)===r &&
                                                VideoStreamRepository.wasPrepared(info,r,epoch) &&
                                                ((c.cache.invoke(null,model,r) as? Number)?.toLong() ?: 0L)>0L
                                        } else null
                                ResolutionPolicy.balanced(candidates,original,preload,prior?.prepared ?: reused,prior?.preload)
                            }
                            SMOOTH->{
                                if(c.cache==null)return@prepare null
                                var best:Any?=null
                                var bytes=0L
                                var rank=0
                                for(r in candidates) {
                                    val size=(c.cache.invoke(null,model,r) as? Number)?.toLong() ?: 0L
                                    val candidateRank=ResolutionPolicy.rank((r as? Enum<*>)?.name)
                                    if(size>0L && (size>bytes || size==bytes && candidateRank>rank)) {
                                        best=r;bytes=size;rank=candidateRank
                                    }
                                }
                                best
                            }
                            else->null
                        } ?: return@prepare null
                        // Confirm a real VideoInfo with exactly the proposed
                        // resolution; never rely on an enum or cached VID alone.
                        val info=infoFor(chosen) ?: return@prepare null
                        if(c.infoResolution.invoke(info)!==chosen)return@prepare null
                        if(!policyState.valid(revision))return@prepare null
                        if(recordDecision(model,epoch,if(preload)0 else 2,chosen,info)) {
                            LogUtil.info("画质V4: "+(if(preload)"preload" else "play")+" policy=$policy original=$original selected=$chosen highest=$highest prepared="+prior?.prepared)
                            if(chosen!==original)LogUtil.incr(if(preload)"qualityNativePreloadSelected" else "qualityNativePlaySelected")
                        }
                        // Do not substitute a choice that was calculated under an obsolete setting.
                        chosen.takeIf { policyState.valid(revision) }
                    } ?: original
                })
        }
        val a=hook(c.play,false);val b=hook(c.preload,true)
        val bound=selectorGate.publish(selector,a&&b)
        LogUtil.info("画质选择合同: native selectors owner="+selector.owner+" play=$a preload=$b cache="+(c.cache!=null))
        return bound
    }
    /** Read actual SDK state; strict highest schedules reconciliation on the main thread. */
    @Synchronized fun observe(engine:Any?):Boolean {
        if(mode==OFFICIAL || engine==null || NativePlaybackSession.engine()!==engine)return false
        val revision=policyRevision()
        val identity=NativePlaybackSession.identity(engine) ?: return false
        return runCatching {
            val c=PlaybackSdkContract.quality(engine.javaClass) ?: return false
            val model=c.model.invoke(engine) ?: return false
            val current=c.current.invoke(engine) ?: return false
            val highest=PlaybackSdkContract.highestResolution(model,c) ?: return false
            if(!policyValid(revision) || !PlaybackDisplaySnapshot.valid(identity))return false
            val gen=identity.generation
            val vid=identity.videoId
            if(lastEngine.get()!==engine || lastModel.get()!==model || lastCurrent!==current || lastGeneration!=gen || lastVideoId!=vid) {
                lastEngine=WeakReference(engine);lastModel=WeakReference(model);lastCurrent=current;lastGeneration=gen;lastVideoId=vid
                val planned=readDecision(model)
                LogUtil.info("画质V4: actual=$current sourceHighest=$highest policy=$mode generation=$gen preload="+planned?.preload+" prepared="+planned?.prepared+" streamSize="+planned?.geometry)
                if(current===highest)LogUtil.incr("maxQualityVerified")
            }
            val reached=current===highest
            if(revision.mode==HIGHEST && !reached &&
                ResolutionPolicy.rank((current as? Enum<*>)?.name)>0 &&
                ResolutionPolicy.rank((current as? Enum<*>)?.name)<ResolutionPolicy.rank((highest as? Enum<*>)?.name))
                scheduleCorrection(engine,model,identity,revision)
            reached
        }.getOrDefault(false)
    }

    // A single outstanding verification ticket. Identity and policy changes
    // invalidate every delayed action. No play/pause/seek or stream replacement.
    private class Correction(engine:Any,model:Any,val generation:Long,val videoId:String?,
        val revision:QualityPolicyCore.Revision,val budget:QualityCorrectionBudget) {
        val engine=WeakReference(engine)
        val model=WeakReference(model)
        var pending=false
        var closed=false
    }
    private val correctionLock=Any()
    private var correction:Correction?=null
    private fun cancelCorrection(engine:Any?=null) {
        synchronized(correctionLock) {
            if(engine==null || correction?.engine?.get()===engine) {
                correction?.closed=true;correction=null
            }
        }
    }
    private fun scheduleCorrection(engine:Any,model:Any,identity:NativePlaybackSession.Identity,revision:QualityPolicyCore.Revision) {
        if(identity.videoId.isNullOrBlank() || !policyValid(revision) || revision.mode!=HIGHEST)return
        synchronized(correctionLock) {
            val old=correction
            val sameSession=old!=null && old.engine.get()===engine && old.generation==identity.generation &&
                old.videoId==identity.videoId && old.revision===revision
            val ticket=if(sameSession && old!!.model.get()===model) old!! else {
                val budget=if(sameSession)old!!.budget else QualityCorrectionBudget()
                old?.closed=true
                Correction(engine,model,identity.generation,identity.videoId,revision,budget).also { correction=it }
            }
            enqueueCorrection(ticket,250L)
        }
    }
    // Caller holds correctionLock. One queued task per identity.
    private fun enqueueCorrection(ticket:Correction,delay:Long) {
        if(ticket.pending || ticket.closed || ticket.budget.exhausted())return
        ticket.pending=true
        main.postDelayed({ reconcile(ticket) },delay)
    }
    private fun live(ticket:Correction,engine:Any,model:Any,contract:PlaybackSdkContract.Quality):Boolean {
        if(!synchronized(correctionLock) { correction===ticket && !ticket.closed })return false
        return policyValid(ticket.revision) && ticket.revision.mode==HIGHEST &&
            NativePlaybackSession.matches(engine,engine,ticket.videoId,ticket.generation) &&
            NativePlaybackSession.confirmedPlaying(engine) && contract.model.invoke(engine)===model
    }
    private fun reconcile(ticket:Correction) {
        synchronized(correctionLock) {
            if(correction!==ticket || ticket.closed)return
            ticket.pending=false
        }
        val engine=ticket.engine.get() ?: return
        val model=ticket.model.get() ?: return
        FeatureFaultGuard.run("quality-strict-reconcile") {
            val contract=PlaybackSdkContract.quality(engine.javaClass) ?: return@run
            if(!live(ticket,engine,model,contract))return@run
            val current=contract.current.invoke(engine)
            val highest=PlaybackSdkContract.highestResolution(model,contract)
            val currentRank=ResolutionPolicy.rank((current as? Enum<*>)?.name)
            val highestRank=ResolutionPolicy.rank((highest as? Enum<*>)?.name)
            if(currentRank<=0 || highestRank<=0 || highest==null)return@run
            if(current===highest || currentRank>=highestRank) {
                LogUtil.info("画质闭环: SDK确认 current=$current target=$highest generation="+ticket.generation)
                observe(engine)
                return@run
            }
            if(!online(sdkOffline,model)) {
                synchronized(correctionLock) { ticket.closed=true }
                LogUtil.info("画质闭环: skip=offline-or-unverified generation="+ticket.generation)
                return@run
            }
            if(!contract.config.parameterTypes[0].isInstance(highest) || !live(ticket,engine,model,contract))return@run
            val now=SystemClock.elapsedRealtime()
            val decision=synchronized(correctionLock) {
                if(correction!==ticket || ticket.closed)return@run
                ticket.budget.next(now)
            }
            when(decision) {
                QualityCorrectionBudget.Decision.EXHAUSTED -> {
                    LogUtil.info("画质闭环: reached retry limit current=$current target=$highest generation="+ticket.generation)
                    return@run
                }
                QualityCorrectionBudget.Decision.WAIT -> {
                    synchronized(correctionLock) { if(correction===ticket)enqueueCorrection(ticket,ticket.budget.waitMs(now)) }
                    return@run
                }
                QualityCorrectionBudget.Decision.REQUEST -> {
                    if(!live(ticket,engine,model,contract))return@run
                    val result=runCatching { contract.config.invoke(engine,highest) }
                    LogUtil.info("画质闭环: request current=$current target=$highest generation="+ticket.generation+
                        " attempt="+ticket.budget.attempts+" ok="+result.isSuccess+
                        (result.exceptionOrNull()?.let { " error="+it.javaClass.simpleName } ?: ""))
                    LogUtil.incr("maxQualityRequested")
                    // Verification always runs even after the final request.
                    synchronized(correctionLock) {
                        if(correction===ticket && !ticket.closed && !ticket.pending) {
                            ticket.pending=true
                            main.postDelayed({ reconcile(ticket) },500L)
                        }
                    }
                }
            }
        }
    }
    fun onPlaying(engine:Any) {
        val expected=NativePlaybackSession.identity(engine) ?: return
        val revision=policyRevision()
        if(revision.mode!=HIGHEST)return
        // First PLAY can precede the SDK reporting a concrete resolution.
        // Bounded readiness probes, all fenced by the original identity.
        for(delay in longArrayOf(0L,350L,1100L))main.postDelayed({
            if(policyValid(revision) && PlaybackDisplaySnapshot.valid(expected) &&
                NativePlaybackSession.confirmedPlaying(engine))observe(engine)
        },delay)
    }
    fun onReleased(engine:Any) {
        cancelCorrection(engine)
        VideoStreamRepository.released(engine)
    }
    fun onRender(engine:Any) {
        val revision=policyRevision()
        val identity=NativePlaybackSession.identity(engine) ?: return
        fun rendered() {
            if(!policyValid(revision) || !PlaybackDisplaySnapshot.valid(identity) || mode==OFFICIAL)return
            FeatureFaultGuard.run("quality-render-evidence") {
                val c=PlaybackSdkContract.quality(engine.javaClass) ?: return@run
                val model=c.model.invoke(engine) ?: return@run
                val resolution=c.current.invoke(engine) ?: return@run
                if(policyValid(revision) && PlaybackDisplaySnapshot.valid(identity))
                    VideoStreamRepository.rendered(engine,model,revision.epoch,resolution,identity.generation)
            }
            observe(engine)
        }
        if(Looper.myLooper()==Looper.getMainLooper())rendered()
        else main.post { rendered() }
    }
    fun apply()=observe(NativePlaybackSession.engine())
}
