package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Read-only metadata aggregation. Preserve native source priority and
 * distinguish native engine ID from business series/episode identity. */
internal object MediaMetadataRepository {
    data class Snapshot(val series:Boolean,val engineVideoId:String?,
        val title:String?,val episode:String?,val artwork:String?,val seriesId:String?,val source:String,
        val full:FullSeriesMediaInfo.Info,val home:FullSeriesMediaInfo.Info,
        val observed:FullSeriesMediaInfo.Info)
    private val main=Handler(Looper.getMainLooper())
    private data class Binding(val engine:WeakReference<Any>,val wrapper:WeakReference<Any>,
        val model:WeakReference<Any>,val engineId:String?,val businessId:String,
        val engineField:Field,val modelField:Field,val info:FullSeriesMediaInfo.Info)
    private data class Retained(val engine:WeakReference<Any>,val generation:Long,
        val sdkId:String?,val businessId:String?,val snapshot:Snapshot)
    private val bindings=ArrayList<Binding>()
    private var retained:Retained?=null
    private var awaitingRender=WeakReference<Any>(null)
    private var revision=0L
    private data class Shared(val engine:WeakReference<Any>,val owner:WeakReference<Activity>,
        val generation:Long,val revision:Long,val id:String,val at:Long,val snapshot:Snapshot)
    private var shared:Shared?=null
    /** Only reuse native-bound data for an exact live engine/model identity.
     * UI/heuristic and ownerless manager fallback remain separate. */
    fun sharedNative(activity:Activity?,engine:Any):Snapshot? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val owner=NativePlaybackSession.owner() ?: return null
        if(owner!==activity || NativePlaybackSession.currentFor(owner)!==engine ||
            awaitingRender.get()===engine)return null
        val cached=shared ?: return null
        if(cached.engine.get()!==engine || cached.owner.get()!==owner ||
            cached.generation!=NativePlaybackSession.generation() || cached.revision!=revision ||
            android.os.SystemClock.uptimeMillis()-cached.at !in 0L..250L ||
            cached.id!=NativePlaybackSession.videoId(engine))return null
        val b=bindings.firstOrNull { it.engine.get()===engine && it.engineId==cached.id } ?: return null
        val w=b.wrapper.get() ?: return null
        val model=b.model.get() ?: return null
        if(!runCatching { b.engineField.get(w)===engine && b.modelField.get(w)===model &&
            identity(model)==b.businessId }.getOrDefault(false))return null
        return cached.snapshot
    }
    fun revision()=revision
    fun businessIdentity(engine:Any):String? = bindings.firstOrNull { it.engine.get()===engine }?.businessId
    fun boundSeriesId(engine:Any):String? =
        bindings.firstOrNull { it.engine.get()===engine && it.engineId==NativePlaybackSession.videoId(engine) }?.info?.seriesId
    private val identityFields=object:LinkedHashMap<Class<*>,Field?>(32,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Field?>)=size>96
    }
    @Synchronized private fun identityField(owner:Class<*>):Field? {
        if(identityFields.containsKey(owner))return identityFields[owner]
        var cls:Class<*>?=owner
        var result:Field?=null
        while(cls!=null) {
            val type=cls
            val f=runCatching { type.getDeclaredField("vid") }.getOrNull()
            if(f!=null) {
                if(f.type==String::class.java && !Modifier.isStatic(f.modifiers))
                    result=runCatching { f.apply { isAccessible=true } }.getOrNull()
                break
            }
            cls=type.superclass
        }
        identityFields[owner]=result
        return result
    }
    private fun identity(model:Any?):String? {
        if(model==null)return null
        return runCatching {
            (identityField(model.javaClass)?.get(model) as? String)?.trim()?.takeIf { it.isNotEmpty() && it!="0" && it!="null" }
        }.getOrNull()
    }
    private fun forget(engine:Any) {
        if(shared?.engine?.get()===engine)shared=null
        bindings.removeAll { it.engine.get()==null || it.engine.get()===engine }
        if(retained?.engine?.get()===engine)retained=null
        if(NativePlaybackSession.engine()===engine)revision++
    }
    /** Observe the native decoder's actual rendering callback, not preloads or
     * a pager guess. Only unique typed fields and an exact engine match qualify. */
    fun install(module:MainHook,loader:ClassLoader,version:String?,audit:HookBindingAudit) {
        try {
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            val model=Class.forName(NativeMetadataAccess.VIDEO,false,loader)
            val wrapper=NativeHostContractResolver.resolve(loader)?.wrapper
                ?: if(NativeRuntimeProfile.reference(loader))ReferenceHostContract.resolve(loader).wrapper else return
            val ef=ContractResolver.typedField(wrapper,engine) ?: return
            val mf=ContractResolver.typedField(wrapper,model) ?: return
            val render=wrapper.getDeclaredMethod("onRenderStart",engine).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
                isAccessible=true
            }
            val installed=audit.attempt("media-native-render-model",render.toGenericString()) {
                module.hook(render).setId("xh_media_native_render_model")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val w=chain.thisObject
                        val e=chain.getArg(0)
                        val m=runCatching { if(w!=null && ef.get(w)===e)mf.get(w) else null }.getOrNull()
                        val id=identity(m)
                        val sdk=NativePlaybackSession.videoId(e)
                        val result=chain.proceed()
                        if(w!=null && e!=null && !NativeRuntimeProfile.reference(loader))
                            NativeHostContractResolver.observeRender(w,e)
                        if(w!=null && e!=null && m!=null && id!=null) {
                            val work=Runnable {
                                FeatureFaultGuard.run("media-native-render-model") {
                                    if(ef.get(w)!==e || mf.get(w)!==m ||
                                        identity(m)!=id || NativePlaybackSession.videoId(e)!=sdk)return@run
                                    UiWorkBudget.episodeFrame(e)
                                    NativePlaybackQuality.onRender(e)
                                    val old=bindings.firstOrNull { it.engine.get()===e }
                                    if(old?.businessId!=id || old?.engineId!=sdk) {
                                        forget(e)
                                    }
                                    if(awaitingRender.get()===e)awaitingRender.clear()
                                    val info=FullSeriesMediaInfo.infoForVideoData(m).copy(source="native-render-bound-model")
                                    bindings.removeAll { it.engine.get()==null || it.engine.get()===e }
                                    bindings.add(Binding(WeakReference(e),WeakReference(w),WeakReference(m),sdk,id,ef,mf,info))
                                    while(bindings.size>12)bindings.removeAt(0)
                                    if(NativePlaybackSession.engine()===e)revision++
                                    LogUtil.info("媒体会话: 原生首帧模型绑定 title="+(info.title!=null)+
                                        " episode="+(info.episode!=null)+" cover="+(info.artworkUrl!=null)+
                                        " sdkIdMatchesBusiness="+(sdk==id))
                                    LogUtil.incr("mediaNativeRenderModelBound")
                                    InAppAudioBar.refresh()
                                }
                            }
                            if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                        }
                        result
                    })
            }
            // 74767 J(SaasVideoData) is the DEX-verified bindVideoData setter.
            // Invalidate stale media before a reused decoder renders another VID.
            if(NativeRuntimeProfile.modern(loader) && wrapper.name=="sc5.y") {
                val bind=wrapper.getDeclaredMethod("J",model).apply {
                    require(returnType==Void.TYPE && !Modifier.isStatic(modifiers));isAccessible=true
                }
                installModelChange(module,audit,ef,mf,bind)
            }
            LogUtil.info("媒体会话: 原生首帧合同 wrapper="+wrapper.name+" bound=$installed")
        }catch(e:Throwable){LogUtil.error("媒体会话: 首帧合同验证失败",e)}
    }
    fun installDiscoveredModelChange(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        if(audit.count("media-native-render-model")==0)return
        val binding=NativeModelBinding.current(loader) ?: return
        installModelChange(module,audit,binding.engine,binding.model,binding.method)
    }
    private fun installModelChange(module:MainHook,audit:HookBindingAudit,ef:java.lang.reflect.Field,
                                   mf:java.lang.reflect.Field,bind:java.lang.reflect.Method) {
        if(audit.hasEquivalent(bind.toGenericString(),setOf("media-native-model-change")))return
        audit.attempt("media-native-model-change",bind.toGenericString()) {
            module.hook(bind).setId("xh_media_native_model_change")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val w=chain.thisObject
                    val before=runCatching { if(w!=null)ef.get(w) else null }.getOrNull()
                    val old=runCatching { if(w!=null)identity(mf.get(w)) else null }.getOrNull()
                    val result=chain.proceed()
                    val next=runCatching { if(w!=null)identity(mf.get(w)) else null }.getOrNull()
                    if(before!=null && old!=next) {
                        val work=Runnable {
                            val record=bindings.firstOrNull { it.engine.get()===before }
                            if(record==null || record.businessId!=next) {
                                forget(before)
                                if(old!=null && NativePlaybackSession.engine()===before)awaitingRender=WeakReference(before)
                            }
                        }
                        if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                    }
                    result
                })
        }
    }
    private fun nativeInfo(engine:Any):Pair<String,FullSeriesMediaInfo.Info>? {
        val b=bindings.firstOrNull { it.engine.get()===engine } ?: return null
        val w=b.wrapper.get()
        val m=b.model.get()
        if(b.engineId!=NativePlaybackSession.videoId(engine) ||
            (w!=null && !runCatching { b.engineField.get(w)===engine && identity(b.modelField.get(w))==b.businessId }.getOrDefault(false))) {
            forget(engine)
            if(NativePlaybackSession.engine()===engine)awaitingRender=WeakReference(engine)
            return null
        }
        if(m==null || w==null)return b.businessId to b.info
        val currentModel=runCatching { b.modelField.get(w) }.getOrNull() ?: m
        val updated=FullSeriesMediaInfo.infoForVideoData(currentModel)
        return b.businessId to updated.copy(title=updated.title ?: b.info.title,
            episode=updated.episode ?: b.info.episode,artworkUrl=updated.artworkUrl ?: b.info.artworkUrl,
            seriesId=updated.seriesId ?: b.info.seriesId,source="native-render-bound-model")
    }
    private fun retain(engine:Any,businessId:String?,candidate:Snapshot):Snapshot {
        if(NativePlaybackSession.engine()!==engine)return candidate
        val gen=NativePlaybackSession.generation()
        val sdk=NativePlaybackSession.videoId(engine)
        val previous=retained?.takeIf { it.engine.get()===engine && it.generation==gen &&
            it.sdkId==sdk && (businessId==null || it.businessId==null || businessId==it.businessId) &&
            (candidate.seriesId==null || it.snapshot.seriesId==null || candidate.seriesId==it.snapshot.seriesId) }
        val p=previous?.snapshot
        val output=if(p==null)candidate else candidate.copy(
            title=if(candidate.seriesId==null && p.seriesId!=null) p.title ?: candidate.title else candidate.title ?: p.title,
            episode=candidate.episode ?: p.episode,
            artwork=candidate.artwork ?: p.artwork,
            seriesId=candidate.seriesId ?: p.seriesId,
            source=if(candidate.source=="none")"session-retained:"+p.source.removePrefix("session-retained:") else candidate.source)
        if(p==null || p.title!=output.title || p.episode!=output.episode || p.artwork!=output.artwork ||
            p.seriesId!=output.seriesId || previous?.businessId!=businessId && businessId!=null)revision++
        retained=Retained(WeakReference(engine),gen,sdk,businessId ?: previous?.businessId,output)
        return output
    }
    private var pendingCaptureEngine=WeakReference<Any>(null)
    private var pendingCaptureOwner=WeakReference<Activity>(null)
    private var pendingCaptureGeneration=-1L
    private val pendingCapture=Runnable { captureLatest() }
    private fun captureLatest() {
        val engine=pendingCaptureEngine.get() ?: return
        if(NativePlaybackSession.engine()!==engine || NativePlaybackSession.generation()!=pendingCaptureGeneration)return
        val delay=UiWorkBudget.optionalDelay()
        if(delay>0L) { RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.METADATA_CAPTURE,delay,pendingCapture);return }
        val started=android.os.SystemClock.uptimeMillis()
        try {
            FeatureFaultGuard.run("media-session-capture") {
                read(NativePlaybackSession.owner() ?: pendingCaptureOwner.get(),engine,false,null,null,null)
            }
        } finally {
            UiWorkBudget.finishOptional()
            UiWorkBudget.record("metadata-capture-settled",started)
        }
    }
    fun onPlaybackEvent(engine:Any,action:String,activity:Activity?) {
        if(action=="stop" || action.startsWith("release")) {
            if(pendingCaptureEngine.get()===engine) {
                RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.METADATA_CAPTURE)
                pendingCaptureEngine.clear();pendingCaptureOwner.clear()
            }
            forget(engine)
            if(awaitingRender.get()===engine)awaitingRender.clear()
            return
        }
        if(action!="play" || NativePlaybackSession.engine()!==engine)return
        val owner=NativePlaybackSession.owner() ?: activity
        pendingCaptureEngine=WeakReference(engine)
        pendingCaptureOwner=WeakReference(owner)
        pendingCaptureGeneration=NativePlaybackSession.generation()
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.METADATA_CAPTURE,60L,pendingCapture)
    }
    fun beforeNavigation(activity:Activity?,engine:Any) {
        if(NativePlaybackSession.engine()===engine)read(activity,engine,false,null,null,null)
    }
    fun selectEpisodeLabel(fullSeries: String?, other: String?): String? {
        if (fullSeries == null) return other
        val hasCurrent = fullSeries.trim().startsWith("第") ||
            fullSeries.trim().startsWith("EP", ignoreCase = true)
        if (hasCurrent) return fullSeries
        // A verified total ("全80集") must not obscure an exact episode
        // found on the same active player via its UI or PlayEntity.
        val alternative = other?.trim()
        if (alternative != null && (alternative.startsWith("第") ||
                alternative.startsWith("EP", ignoreCase = true))) {
            return if (fullSeries.startsWith("全") &&
                !alternative.contains("全")) alternative + " · " + fullSeries
                else alternative
        }
        return fullSeries
    }

    fun seriesId(activity:Activity?,engine:Any):String? {
        val direct=nativeInfo(engine)?.second?.seriesId
        if(direct!=null)return direct
        val cached = FullSeriesMediaInfo.observedForEngine(engine).seriesId
        if (!cached.isNullOrBlank()) return cached
        return when (NativeBusinessResolver.page(activity,engine)) {
            NativeBusinessResolver.Page.FEED -> HomeFeedMediaInfo.read(activity,engine).seriesId
            NativeBusinessResolver.Page.SERIES -> FullSeriesMediaInfo.read(activity,engine).seriesId
            else -> null
        }
    }
    fun read(activity:Activity?,engine:Any,includeUi:Boolean,context:Any?,controller:Any?,layer:Any?):Snapshot {
        sharedNative(activity,engine)?.let { return it }
        val result=resolve(activity,engine,includeUi,context,controller,layer)
        if(Looper.myLooper()==Looper.getMainLooper() && result.source=="native-render-bound-model" &&
            activity!=null && NativePlaybackSession.currentFor(activity)===engine && result.engineVideoId!=null)
            shared=Shared(WeakReference(engine),WeakReference(activity),NativePlaybackSession.generation(),
                revision,result.engineVideoId,android.os.SystemClock.uptimeMillis(),result)
        return result
    }
    private fun resolve(activity:Activity?,engine:Any,includeUi:Boolean,context:Any?,controller:Any?,layer:Any?):Snapshot {
        // Ownerless native audio sessions use their own verified current
        // model, never metadata from the visible (possibly unrelated) page.
        if(NativeSeriesMiniBridge.audioOwned(engine)) {
            val info=NativeSeriesMiniBridge.audioBarInfo(engine)
            return retain(engine,nativeInfo(engine)?.first,Snapshot(true,NativePlaybackSession.videoId(engine),info.title,info.episode,
                info.artworkUrl,info.seriesId,info.source,info,FullSeriesMediaInfo.Info(),FullSeriesMediaInfo.Info()))
        }
        val owner=NativePlaybackSession.owner()?.takeIf { NativePlaybackSession.currentFor(it)===engine } ?: activity
        val native=nativeInfo(engine)
        if(native==null && awaitingRender.get()===engine) {
            val empty=FullSeriesMediaInfo.Info()
            return Snapshot(NativeBusinessResolver.page(owner,engine)==NativeBusinessResolver.Page.SERIES,
                NativePlaybackSession.videoId(engine),null,null,null,null,"native-model-transition",empty,empty,empty)
        }
        val isFullSeries = NativeBusinessResolver.page(owner,engine) == NativeBusinessResolver.Page.SERIES
        if(native!=null) {
            val info=native.second
            // Do not merge unverified pager information from a different video.
            return retain(engine,native.first,Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),
                info.title,info.episode,info.artworkUrl,info.seriesId,info.source,
                if(isFullSeries)info else FullSeriesMediaInfo.Info(),
                if(!isFullSeries)info else FullSeriesMediaInfo.Info(),info))
        }
        val full = if(isFullSeries) FullSeriesMediaInfo.read(owner,engine) else FullSeriesMediaInfo.Info()
        val home = if(!isFullSeries) HomeFeedMediaInfo.read(owner,engine) else FullSeriesMediaInfo.Info()
        val observed = FullSeriesMediaInfo.observedForEngine(engine)
        val play = NativePlayEntityInfo.readForEngine(engine,context,controller,layer)
        val ui = if(includeUi && owner===activity && owner?.hasWindowFocus()==true) NativeMediaInfo.read(owner) else NativeMediaInfo.Info()
        val title = if(isFullSeries) full.title ?: observed.title ?: ui.title ?: play.title
            else home.title ?: observed.title ?: play.title ?: ui.title
        val episode = selectEpisodeLabel(full.episode ?: home.episode ?: observed.episode,play.episode ?: ui.episode)
        val artwork = full.artworkUrl ?: home.artworkUrl ?: observed.artworkUrl ?: play.artworkUrl
        val seriesId = full.seriesId ?: home.seriesId ?: observed.seriesId
        val source = when {
            full.title != null || full.episode != null ||
                full.artworkUrl != null -> full.source
            home.title != null || home.artworkUrl != null -> home.source
            observed.title != null || observed.artworkUrl != null ->
                observed.source
            play.title != null || play.episode != null ||
                play.artworkUrl != null -> play.source
            else -> ui.source
        }
        return retain(engine,null,Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),title,episode,artwork,seriesId,source,full,home,observed))
    }
}
