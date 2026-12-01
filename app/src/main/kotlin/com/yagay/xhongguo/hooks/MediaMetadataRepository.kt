package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Read-only metadata aggregation. Preserve native source priority and
 * distinguish native engine ID from business series/episode identity. */
internal object MediaMetadataRepository {
    /** Shared series summary cache. Source readers own no copy of this state. */
    internal class SeriesCache {
        var cachedActivity=WeakReference<Activity>(null)
        var cachedSeriesKey:String?=null
        var cachedEngine=WeakReference<Any>(null)
        var cachedGeneration:Long?=null
        var cachedOwnership:NativePlaybackSession.Ownership?=null
        private data class FieldValue<T>(val value:T,val at:Long,val rank:Int)
        private var title:FieldValue<String>?=null
        private var total:FieldValue<Long>?=null
        private var cover:FieldValue<String>?=null
        private val ttl=30L*60L*1000L
        private fun now()=android.os.SystemClock.uptimeMillis()
        private fun <T> live(v:FieldValue<T>?,time:Long)=v?.takeIf { time-it.at in 0L..ttl }
        private fun <T> merge(old:FieldValue<T>?,value:T?,rank:Int,time:Long):FieldValue<T>? {
            val current=live(old,time)
            if(value==null || (current!=null && rank<current.rank))return current
            return FieldValue(value,time,rank)
        }
        val cachedSeriesTitle get()=live(title,now())?.value
        val cachedTotal get()=live(total,now())?.value
        val cachedCoverUrl get()=live(cover,now())?.value
        fun current(activity:Activity,identity:NativePlaybackSession.Identity)=
            cachedActivity.get()===activity && cachedEngine.get()===identity.engine &&
                cachedGeneration==identity.generation && cachedOwnership==identity.ownership

        fun preserve(
            activity: Activity, identity:NativePlaybackSession.Identity, seriesKey: String?, newTitle: String?,
            newTotal: Long?, newCover: String?, verifiedPoster: Boolean, titleRank:Int=1,totalRank:Int=1
        ): Pair<String?, Long?> {
            if(!PlaybackDisplaySnapshot.valid(identity))return null to null
            if (!current(activity,identity) && !(cachedActivity.get()===activity &&
                    seriesKey!=null && seriesKey==cachedSeriesKey && cachedEngine.get()===identity.engine &&
                    cachedOwnership==identity.ownership) ||
                seriesKey != null && cachedSeriesKey != seriesKey ||
                // If IDs are known, they alone identify the series. A
                // late title correction must never erase its cached poster.
                (seriesKey == null && newTitle != null &&
                    cachedSeriesTitle != null &&
                    newTitle != cachedSeriesTitle)) {
                cachedActivity = WeakReference(activity)
                title=null;total=null;cover=null
                cachedSeriesKey = seriesKey
            }
            cachedEngine=WeakReference(identity.engine);cachedGeneration=identity.generation;cachedOwnership=identity.ownership
            if (seriesKey != null) cachedSeriesKey = seriesKey
            val time=now()
            title=merge(title,newTitle,titleRank,time)
            total=merge(total,newTotal?.takeIf { it in 1..5000L },totalRank,time)
            val prior=cachedCoverUrl
            cover=merge(cover,newCover?.takeIf { it.isNotBlank() },if(verifiedPoster)2 else 1,time)
            if(cachedCoverUrl!=null && cachedCoverUrl!=prior)
                LogUtil.info("系统媒体: 已确定当前短剧封面 verified=$verifiedPoster")
            return cachedSeriesTitle to cachedTotal
        }
        fun retire(engine:Any) {
            if(cachedEngine.get()!==engine)return
            cachedActivity.clear();cachedEngine.clear();cachedSeriesKey=null
            cachedGeneration=null;cachedOwnership=null;title=null;total=null;cover=null
        }
    }
    val seriesCache=SeriesCache()
    val observedModels=ObservedMetadataCache()
    data class Snapshot(val series:Boolean,val engineVideoId:String?,
        val title:String?,val episode:String?,val artwork:String?,val seriesId:String?,val source:String,
        val full:FullSeriesMediaInfo.Info,val home:FullSeriesMediaInfo.Info,
        val observed:FullSeriesMediaInfo.Info)
    private val main=Handler(Looper.getMainLooper())
    private data class Binding(val engine:WeakReference<Any>,val wrapper:WeakReference<Any>,
        val model:WeakReference<Any>,val engineId:String?,val businessId:String,
        val engineField:Field,val modelField:Field,val info:FullSeriesMediaInfo.Info,
        val modelRevision:NativeHostBindRevision.Ticket?)
    private data class Retained(val engine:WeakReference<Any>,val generation:Long,
        val sdkId:String?,val businessId:String?,val owner:WeakReference<Activity>,val ownership:NativePlaybackSession.Ownership,val snapshot:Snapshot)
    @Volatile private var bindings:List<Binding> = emptyList()
    private val modelRevisions=NativeHostBindRevision()
    private val renderRevisions=NativeHostBindRevision()
    private var retained:Retained?=null
    private var awaitingRender=WeakReference<Any>(null)
    private var revision=0L
    private data class Shared(val engine:WeakReference<Any>,val owner:WeakReference<Activity>,
        val generation:Long,val revision:Long,val id:String,val ownership:NativePlaybackSession.Ownership,val at:Long,val snapshot:Snapshot)
    private var shared:Shared?=null
    /** Only reuse native-bound data for an exact live engine/model identity.
     * UI/heuristic and ownerless manager fallback remain separate. */
    fun sharedNative(activity:Activity?,engine:Any):Snapshot? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val owner=NativePlaybackSession.owner() ?: return null
        if(owner!==activity || NativePlaybackSession.currentFor(owner)!==engine ||
            awaitingRender.get()===engine)return null
        val identity=NativePlaybackSession.identity(engine) ?: return null
        val cached=shared ?: return null
        if(cached.ownership!=identity.ownership || cached.engine.get()!==engine || cached.owner.get()!==owner ||
            cached.generation!=NativePlaybackSession.generation() || cached.revision!=revision ||
            android.os.SystemClock.uptimeMillis()-cached.at !in 0L..250L ||
            cached.id!=NativePlaybackSession.videoId(engine))return null
        val b=verifiedBinding(engine) ?: return null
        if(b.engineId!=cached.id || !PlaybackDisplaySnapshot.valid(identity))return null
        return cached.snapshot
    }
    /** Repository-owned feed evidence, validated against the same session as series data. */
    private data class FeedEvidence(val owner:WeakReference<Activity>,val engine:WeakReference<Any>,
        val videoId:String,val generation:Long,val ownership:NativePlaybackSession.Ownership,
        val info:FullSeriesMediaInfo.Info)
    private var feedEvidence:FeedEvidence?=null
    fun clearFeedEvidence() { feedEvidence=null }
    fun feedSnapshot(identity:NativePlaybackSession.Identity,videoId:String):FullSeriesMediaInfo.Info? {
        val evidence=feedEvidence ?: return null
        return evidence.info.takeIf { evidence.owner.get()===identity.owner &&
            evidence.engine.get()===identity.engine && evidence.videoId==videoId &&
            evidence.generation==identity.generation && evidence.ownership==identity.ownership &&
            PlaybackDisplaySnapshot.valid(identity) }
    }
    fun retainFeedSnapshot(identity:NativePlaybackSession.Identity,videoId:String,info:FullSeriesMediaInfo.Info) {
        val owner=identity.owner ?: return
        if(info.seriesId==null || !PlaybackDisplaySnapshot.valid(identity))return
        feedEvidence=FeedEvidence(WeakReference(owner),WeakReference(identity.engine),videoId,
            identity.generation,identity.ownership,info)
    }
    private val metadataChangePosted=java.util.concurrent.atomic.AtomicBoolean(false)
    fun observedMetadataChanged() {
        // Preloaded models can arrive in bursts. Publish one invalidation per main-loop turn.
        if(!metadataChangePosted.compareAndSet(false,true))return
        main.post {
            metadataChangePosted.set(false)
            shared=null
            revision++
            PlaybackEventHub.metadataChanged()
        }
    }
    fun revision()=revision
    /** All consumers verify the live model, not just the decoder address. */
    private fun verifiedBinding(engine:Any):Binding? {
        val b=bindings.firstOrNull { it.engine.get()===engine } ?: return null
        if(b.engineId!=NativePlaybackSession.videoId(engine))return null
        val w=b.wrapper.get() ?: return null
        val model=b.model.get() ?: return null
        return b.takeIf { runCatching {
            modelRevisions.settled(w,b.modelRevision) &&
                b.engineField.get(w)===engine && b.modelField.get(w)===model && identity(model)==b.businessId
        }.getOrDefault(false) }
    }
    fun businessIdentity(engine:Any):String?=verifiedBinding(engine)?.businessId
    fun boundSeriesId(engine:Any):String?=verifiedBinding(engine)?.info?.seriesId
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
        bindings=bindings.filter { it.engine.get()!=null && it.engine.get()!==engine }
        if(retained?.engine?.get()===engine)retained=null
        if(NativePlaybackSession.engine()===engine)revision++
    }
    /** Observe the native decoder's actual rendering callback, not preloads or
     * a pager guess. Only unique typed fields and an exact engine match qualify. */
    fun install(module:MainHook,loader:ClassLoader,version:String?,audit:HookBindingAudit) {
        if(audit.count("media-native-render-model")>0) {
            installDiscoveredModelChange(module,loader,audit)
            return
        }
        try {
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            val model=Class.forName(NativeMetadataAccess.VIDEO,false,loader)
            val wrapper=NativeHostContractResolver.resolve(loader)?.wrapper
                ?: return
            val ef=ContractResolver.typedField(wrapper,engine) ?: return
            val mf=ContractResolver.typedField(wrapper,model) ?: return
            val render=wrapper.getDeclaredMethod("onRenderStart",engine).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
                isAccessible=true
            }
            val installed=audit.observers.observe(module,render,"media-native-render-model") { chain ->
                        val w=chain.thisObject
                        val e=chain.getArg(0)
                        val m=runCatching { if(w!=null && ef.get(w)===e)mf.get(w) else null }.getOrNull()
                        val id=identity(m)
                        val sdk=NativePlaybackSession.videoId(e)
                        if(w==null || e==null || m==null || id==null)null else {
                            val modelRevision=modelRevisions.stamp(w)
                            val renderRevision=renderRevisions.begin(e)
                            val confirmed=NativePlaybackSession.identity(e)
                            ({
                            if(w!=null && e!=null && m!=null && id!=null) {
                            val work=Runnable {
                                FeatureFaultGuard.run("media-native-render-model") {
                                    if(!renderRevisions.current(e,renderRevision) ||
                                        !modelRevisions.settled(w,modelRevision) ||
                                        (confirmed!=null && !PlaybackDisplaySnapshot.valid(confirmed)) ||
                                        ef.get(w)!==e || mf.get(w)!==m ||
                                        identity(m)!=id || NativePlaybackSession.videoId(e)!=sdk)return@run
                                    UiWorkBudget.episodeFrame(e)
                                    NativePlaybackQuality.onRender(e)
                                    val info=FullSeriesMediaInfo.infoForVideoData(m).copy(source="native-render-bound-model")
                                    if(!renderRevisions.current(e,renderRevision) || !modelRevisions.settled(w,modelRevision) ||
                                        ef.get(w)!==e || mf.get(w)!==m || identity(m)!=id ||
                                        NativePlaybackSession.videoId(e)!=sdk ||
                                        (confirmed!=null && !PlaybackDisplaySnapshot.valid(confirmed)))return@run
                                    val old=bindings.firstOrNull { it.engine.get()===e }
                                    if(old?.businessId!=id || old?.engineId!=sdk || old?.model?.get()!==m ||
                                        old?.modelRevision!==modelRevision)forget(e)
                                    if(awaitingRender.get()===e)awaitingRender.clear()
                                    bindings=(bindings.filter { it.engine.get()!=null && it.engine.get()!==e } +
                                        Binding(WeakReference(e),WeakReference(w),WeakReference(m),sdk,id,ef,mf,info,modelRevision)).takeLast(12)
                                    if(NativePlaybackSession.engine()===e)revision++
                                    LogUtil.info("媒体会话: 原生首帧模型绑定 title="+(info.title!=null)+
                                        " episode="+(info.episode!=null)+" cover="+(info.artworkUrl!=null)+
                                        " sdkIdMatchesBusiness="+(sdk==id))
                                    LogUtil.incr("mediaNativeRenderModelBound")
                                    InAppAudioBar.refresh()
                                }
                            }
                            if(Looper.myLooper()==Looper.getMainLooper() && modelRevisions.settled(w,modelRevision))
                                work.run() else main.post(work)
                        }
                        })
                        }
            }
            installDiscoveredModelChange(module,loader,audit)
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
        audit.observers.observe(module,bind,"media-native-model-change") { chain ->
            val w=chain.thisObject ?: return@observe null
            val before=runCatching { ef.get(w) }.getOrNull()
            val old=runCatching { mf.get(w) }.getOrNull()
            val oldId=identity(old)
            val ticket=modelRevisions.begin(w)
            ({
                if(modelRevisions.commit(w,ticket)) {
                    val next=runCatching { mf.get(w) }.getOrNull()
                    val nextEngine=runCatching { ef.get(w) }.getOrNull()
                    val nextId=identity(next)
                    val work=Runnable {
                        // An earlier completion may not retire a newer render or bind.
                        if(!modelRevisions.settled(w,ticket) ||
                            runCatching { mf.get(w)===next && ef.get(w)===nextEngine }.getOrDefault(false)!=true)
                            return@Runnable
                        val engines=if(before===nextEngine)listOfNotNull(before) else listOfNotNull(before,nextEngine)
                        for(engine in engines) {
                            val record=bindings.firstOrNull { it.engine.get()===engine }
                            if(record!=null && record.wrapper.get()===w && record.modelRevision!==ticket) {
                                if(engine===nextEngine && old===next && oldId==nextId &&
                                    record.model.get()===next && record.businessId==nextId &&
                                    record.engineId==NativePlaybackSession.videoId(engine)) {
                                    // An idempotent native bind does not require a new frame.
                                    bindings=bindings.map { if(it===record)it.copy(modelRevision=ticket) else it }
                                    if(shared?.engine?.get()===engine)shared=null
                                } else forget(engine)
                            }
                        }
                        if((old!==next || oldId!=nextId || before!==nextEngine) && nextEngine!=null &&
                            NativePlaybackSession.engine()===nextEngine && verifiedBinding(nextEngine)==null)
                            awaitingRender=WeakReference(nextEngine)
                    }
                    if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
                }
                Unit
            })
        }
    }
    private fun nativeInfo(engine:Any):Pair<String,FullSeriesMediaInfo.Info>? {
        if(bindings.none { it.engine.get()===engine })return null
        val b=verifiedBinding(engine)
        val model=b?.model?.get()
        if(b==null || model==null) {
            val prior=bindings.firstOrNull { it.engine.get()===engine }
            val wrapper=prior?.wrapper?.get()
            // A reentrant consumer can run inside the original native bind;
            // keep its previous record until the exact bind settles.
            if(wrapper!=null && !modelRevisions.settled(wrapper,modelRevisions.stamp(wrapper)))return null
            if(Looper.myLooper()==Looper.getMainLooper()) {
                forget(engine)
                if(NativePlaybackSession.engine()===engine)awaitingRender=WeakReference(engine)
            }
            com.yagay.xhongguo.FeatureTrace.route("media-native-render-model",
                com.yagay.xhongguo.FeatureTrace.Stage.BLOCKED,"native metadata binding no longer verified")
            return null
        }
        val updated=FullSeriesMediaInfo.infoForVideoData(model)
        if(verifiedBinding(engine)!==b)return null
        return b.businessId to updated.copy(title=updated.title ?: b.info.title,
            episode=updated.episode ?: b.info.episode,artworkUrl=updated.artworkUrl ?: b.info.artworkUrl,
            seriesId=updated.seriesId ?: b.info.seriesId,source="native-render-bound-model")
    }
    private fun retain(identity:NativePlaybackSession.Identity,businessId:String?,candidate:Snapshot):Snapshot {
        if(Looper.myLooper()!=Looper.getMainLooper() || !PlaybackDisplaySnapshot.valid(identity))return candidate
        val engine=identity.engine
        val gen=identity.generation
        val sdk=identity.videoId
        val previous=retained?.takeIf { it.engine.get()===engine && it.generation==gen &&
            it.sdkId==sdk && it.businessId==businessId && it.owner.get()===identity.owner && it.ownership==identity.ownership &&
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
        retained=Retained(WeakReference(engine),gen,sdk,businessId,WeakReference(identity.owner),identity.ownership,output)
        return output
    }
    private data class Capture(val engine:WeakReference<Any>,val owner:WeakReference<Activity>,val generation:Long)
    private var capture:Capture?=null
    private val pendingCapture=Runnable { captureLatest() }
    private fun captureLatest() {
        val request=capture ?: return
        val engine=request.engine.get()
        if(engine==null || NativePlaybackSession.engine()!==engine || NativePlaybackSession.generation()!=request.generation) {
            capture=null;return
        }
        val delay=UiWorkBudget.optionalDelay()
        if(delay>0L) { RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.METADATA_CAPTURE,delay,pendingCapture);return }
        capture=null
        val started=android.os.SystemClock.uptimeMillis()
        try {
            FeatureFaultGuard.run("media-session-capture") {
                read(NativePlaybackSession.owner() ?: request.owner.get(),engine,false)
            }
        } finally {
            UiWorkBudget.record("metadata-capture-settled",started)
        }
    }
    fun onPlaybackEvent(event:PlaybackEvent) {
        val engine=event.engine
        if(event.kind.terminal) {
            seriesCache.retire(engine)
            if(feedEvidence?.engine?.get()===engine)clearFeedEvidence()
            if(capture?.engine?.get()===engine) {
                RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.METADATA_CAPTURE)
                capture=null
            }
            renderRevisions.begin(engine) // invalidate queued render work for the retired session
            forget(engine)
            if(awaitingRender.get()===engine)awaitingRender.clear()
            return
        }
        if(event.kind!=PlaybackEventKind.PLAY || NativePlaybackSession.engine()!==engine)return
        val owner=NativePlaybackSession.owner() ?: event.owner
        capture=Capture(WeakReference(engine),WeakReference(owner),event.generation)
        RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.METADATA_CAPTURE,60L,pendingCapture)
    }
    fun beforeNavigation(activity:Activity?,engine:Any) {
        if(NativePlaybackSession.engine()===engine)read(activity,engine,false)
    }
    fun selectEpisodeLabel(fullSeries: String?, other: String?): String? {
        return MetadataSelectionCore.episode(fullSeries,other)
    }

    fun seriesId(activity:Activity?,engine:Any):String? {
        sharedNative(activity,engine)?.seriesId?.let { return it }
        // A lightweight series lookup must follow the same model-transition
        // and manager-ownership rules as the actual display resolver.
        return read(activity,engine,false).seriesId
    }
    fun read(activity:Activity?,engine:Any,includeUi:Boolean):Snapshot {
        sharedNative(activity,engine)?.let { return it }
        val identity=NativePlaybackSession.identity(engine)
        val beforeBusiness=businessIdentity(engine)
        val raw=resolve(activity,engine,includeUi)
        val business=businessIdentity(engine)
        if(identity==null || !PlaybackDisplaySnapshot.valid(identity) || beforeBusiness!=business ||
            raw.engineVideoId!=identity.videoId || raw.source=="native-model-transition") {
            if(Looper.myLooper()==Looper.getMainLooper() && raw.source=="native-model-transition" &&
                identity!=null && PlaybackDisplaySnapshot.valid(identity)) {
                if(retained?.engine?.get()===engine)retained=null
                if(shared?.engine?.get()===engine)shared=null
            }
            val empty=FullSeriesMediaInfo.Info()
            return Snapshot(raw.series,identity?.videoId,null,null,null,null,"native-model-transition",empty,empty,empty)
        }
        val result=retain(identity,business,raw)
        if(Looper.myLooper()==Looper.getMainLooper() && result.source=="native-render-bound-model" &&
            activity!=null && NativePlaybackSession.currentFor(activity)===engine && result.engineVideoId!=null)
            shared=Shared(WeakReference(engine),WeakReference(activity),NativePlaybackSession.generation(),
                revision,result.engineVideoId,identity.ownership,android.os.SystemClock.uptimeMillis(),result)
        return result
    }
    private fun resolve(activity:Activity?,engine:Any,includeUi:Boolean):Snapshot {
        // Ownerless native audio sessions use their own verified current
        // model, never metadata from the visible (possibly unrelated) page.
        if(NativeSeriesMiniBridge.audioOwned(engine)) {
            val info=NativeSeriesMiniBridge.audioBarInfo(engine)
            return Snapshot(true,NativePlaybackSession.videoId(engine),info.title,info.episode,
                info.artworkUrl,info.seriesId,info.source,info,FullSeriesMediaInfo.Info(),FullSeriesMediaInfo.Info())
        }
        val owner=NativePlaybackSession.owner()?.takeIf { NativePlaybackSession.currentFor(it)===engine }
            ?: activity?.takeIf { !PlaybackTransport.authoritative() || NativePlaybackSession.currentFor(it)===engine }
        val native=nativeInfo(engine)
        val modelInFlight=bindings.firstOrNull { it.engine.get()===engine }?.wrapper?.get()?.let {
            !modelRevisions.settled(it,modelRevisions.stamp(it))
        }==true
        val album=NativeEpisodeQueue.read(owner,engine)?.takeIf { it.item.group.kind==NativeEpisodeQueue.Kind.ALBUM }?.info
        if(native==null && album==null && (awaitingRender.get()===engine || modelInFlight)) {
            val empty=FullSeriesMediaInfo.Info()
            return Snapshot(NativeBusinessResolver.page(owner,engine)==NativeBusinessResolver.Page.SERIES,
                NativePlaybackSession.videoId(engine),null,null,null,null,"native-model-transition",empty,empty,empty)
        }
        val isFullSeries = NativeBusinessResolver.page(owner,engine) == NativeBusinessResolver.Page.SERIES
        if(album!=null) {
            val original=native?.second
            val info=album.copy(title=album.title ?: original?.title,episode=album.episode ?: original?.episode,
                artworkUrl=album.artworkUrl ?: original?.artworkUrl)
            return Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),info.title,info.episode,info.artworkUrl,
                info.seriesId,info.source,if(isFullSeries)info else FullSeriesMediaInfo.Info(),
                if(!isFullSeries)info else FullSeriesMediaInfo.Info(),info)
        }
        if(native!=null) {
            val info=native.second
            // Do not merge unverified pager information from a different video.
            return Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),
                info.title,info.episode,info.artworkUrl,info.seriesId,info.source,
                if(isFullSeries)info else FullSeriesMediaInfo.Info(),
                if(!isFullSeries)info else FullSeriesMediaInfo.Info(),info)
        }
        val full = if(isFullSeries) FullSeriesMediaInfo.read(owner,engine) else FullSeriesMediaInfo.Info()
        val home = if(!isFullSeries) HomeFeedMediaInfo.read(owner,engine) else FullSeriesMediaInfo.Info()
        val observed = FullSeriesMediaInfo.observedForEngine(engine)
        val mediaIdentity=NativePlaybackSession.identity(engine)
        val owners=VideoShopMediaOwners.shared
        val play=if(mediaIdentity!=null)NativePlayEntityInfo.readForEngine(engine,
            owners.read(VideoShopMediaOwners.Role.CONTEXT,mediaIdentity),
            owners.read(VideoShopMediaOwners.Role.CONTROLLER,mediaIdentity),
            owners.read(VideoShopMediaOwners.Role.LAYER,mediaIdentity)) else NativePlayEntityInfo.Info()
        val ui = if(includeUi && owner===activity && owner?.hasWindowFocus()==true) NativeMediaInfo.read(owner) else NativeMediaInfo.Info()
        fun candidate(info:FullSeriesMediaInfo.Info)=MetadataSelectionCore.Candidate(
            info.title,info.episode,info.artworkUrl,info.seriesId,info.source)
        val selected=MetadataSelectionCore.select(isFullSeries,candidate(full),candidate(home),candidate(observed),
            MetadataSelectionCore.Candidate(play.title,play.episode,play.artworkUrl,null,play.source),
            MetadataSelectionCore.Candidate(ui.title,ui.episode,null,null,ui.source))
        return Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),selected.title,
            selected.episode,selected.artwork,selected.seriesId,selected.source,full,home,observed)
    }
}
