package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationManager
import android.graphics.Bitmap
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import com.yagay.xhongguo.LogUtil

/**
 * System media controls for the EXISTING Hongguo video player.
 *
 * The session and media notification run inside com.phoenix.read, so Android
 * sees the original app as the playback owner. No extra playback source,
 * screen overlay, media decoder, cross-app service or target manifest edits.
 *
 * The host app's real "listen mode" mediaPlayback FGS is used by its own
 * audio player. This adapter does not pretend to start that mode or that FGS:
 * for ordinary video the native player may still release its surface or engine
 * when the app is backgrounded. Logs distinguish these cases.
 */
internal object SystemMediaBridge {
    @Volatile var enabled: Boolean = false
        private set

    private const val BACKGROUND_PAUSE_GUARD_MS = 6500L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var notificationManager: NotificationManager? = null
    @Volatile private var session: MediaSession? = null
    // Single serial publisher. Only immutable media data crosses this boundary.
    // No Activity/View/engine reflection or native transport runs on it.
    private val publication=MediaPlatformPublisher(handler,{ enabled && session===it },{ presentationEpoch })
    private val dtoMetadataTasks=EpochTaskGroup(handler)
    private val lateMetadataTasks=EpochTaskGroup(handler)
    private val resumeMetadataTasks=EpochTaskGroup(handler)
    private val notificationRequested get()=publication.requested
    private val reportedCard get()=publication.reported
    private var lastEpisodeControls = EpisodeNavigator.Controls()
    private val mediaOwners=VideoShopMediaOwners.shared
    private val videoEngine = MediaEngineProjection()
    private var foregroundActivity = WeakReference<Activity>(null)
    private var lastDiscoveryAt = 0L
    private var lastNativeEngineAt = 0L
    private val background=BackgroundPlaybackLease(handler)
    private val requestedBackgroundPlayback get()=background.active

    /** Shared by the public SDK and the dynamically validated wrapper.
     * A provisional handoff never authorizes transport or task relocation. */
    fun shouldSuppressBackgroundPause(candidate:Any?,engine:Any?,
        layer:PlaybackCoordinator.PauseLayer,operation:PlaybackStopPolicy.Operation,
        stack:Array<StackTraceElement>,lifecycle:Boolean,verifiedPlaying:Boolean):Boolean {
        if(!enabled || engine==null || userCommandInProgress ||
            AudioFocusCoordinator.blocksPauseProtection(stack) ||
            !PlaybackCoordinator.permitsAutomaticPlayback())return false
        val now=SystemClock.uptimeMillis()
        val pending=pendingBackground
        val identity=NativePlaybackSession.identity(engine) ?: return false
        val early=pending?.let {
            (it.owner.get()===identity.owner ||
                (identity.owner==null && identity.ownership==NativePlaybackSession.Ownership.AUDIO_MANAGER &&
                    it.owner.get()===foregroundActivity.get())) && it.wasPlaying &&
                PlaybackTransport.valid(it.ticket) && background.earlyMatches(engine)
        }==true
        val confirmed=PlaybackCoordinator.isAppBackground() && knownPlaying &&
            videoEngine.get()===engine && (background.protects(engine) ||
                background.withinLifecycleWindow(engine,now,BACKGROUND_PAUSE_GUARD_MS))
        if(!early && !confirmed)return false
        if(layer==PlaybackCoordinator.PauseLayer.CONTROLLER || layer==PlaybackCoordinator.PauseLayer.VIDEO_CONTEXT) {
            val active=mediaOwners.read(VideoShopMediaOwners.Role.CONTROLLER,identity)
            val context=mediaOwners.read(VideoShopMediaOwners.Role.CONTEXT,identity)
            if(candidate!==active && candidate!==context)return false
            if(!NativePlaybackSession.matches(candidate,engine) || !PlaybackDisplaySnapshot.valid(identity))return false
        }
        val async=BackgroundPausePolicy.callback(stack)
        val gesture=PlaybackStopPolicy.userGesture(stack)
        // A genuine lifecycle call may reach a native decoder that already
        // changed state. Keep evidence for the single confirmed recovery only.
        if(lifecycle && !gesture && operation==PlaybackStopPolicy.Operation.PAUSE)background.noteLifecycle(engine)
        if(!BackgroundPausePolicy.permits(operation,true,verifiedPlaying,
                lifecycle,async,background.lifecycleSeen(engine,BACKGROUND_PAUSE_GUARD_MS),gesture))return false
        val count=background.suppressed()
        if(count<=4 || count%20==0)LogUtil.info("系统媒体: 后台生命周期暂停拦截 phase="+
            (if(early)"pending" else "confirmed")+" layer=$layer async="+(!lifecycle && async)+
            " generation="+identity.generation)
        LogUtil.incr("systemMediaFeedPauseSuppressed")
        LogUtil.incr("systemMediaBackgroundLifecycleIntercept")
        if(layer==PlaybackCoordinator.PauseLayer.CONTROLLER || layer==PlaybackCoordinator.PauseLayer.VIDEO_CONTEXT)
            LogUtil.incr("systemMediaLifecyclePauseGuard")
        com.yagay.xhongguo.FeatureTrace.featureBatched("system_media_playback",
            com.yagay.xhongguo.FeatureTrace.Stage.APPLIED,"verified lifecycle pause suppressed","systemMediaBackgroundHandoff")
        return true
    }
    fun isDeferredBackgroundPause(engine:Any?,stack:Array<StackTraceElement>):Boolean =
        enabled && BackgroundPausePolicy.callback(stack) && background.lifecycleSeen(engine,BACKGROUND_PAUSE_GUARD_MS)
    /** An actual native user/unknown pause must not become a recovery ticket. */
    fun retireUnclassifiedPause(engine:Any?) {
        if(!enabled || engine==null || NativePlaybackSession.engine()!==engine)return
        if(pendingBackground==null && !requestedBackgroundPlayback)return
        pendingBackground=null
        background.end()
        background.clearPause()
        background.clearLeave()
        if(Looper.myLooper()==Looper.getMainLooper())nativeAllowance.restore()
        else handler.post { if(!requestedBackgroundPlayback && pendingBackground==null)nativeAllowance.restore() }
        LogUtil.info("系统媒体: 非生命周期暂停，撤销后台恢复许可")
    }
    private var lastVisibleInfoAt = 0L
    private var lastVisibleInfoIdentity = ""
    private var lastVisibleInfoSource = ""
    private var lastNativeMetaProbeAt = 0L
    private val dtoRefreshLock = Any()
    private var nextDtoRefreshAt = 0L

    /** Native detail/video DTOs can finish loading AFTER the engine begins
     * playback. Refresh the SINGLE media resolver on completed model changes;
     * never depend on the UI becoming visible or another episode starting. */
    fun onNativeSeriesMetadataAvailable() {
        if (!enabled) return
        val now = SystemClock.uptimeMillis()
        val schedule = synchronized(dtoRefreshLock) {
            if (now < nextDtoRefreshAt) false
            else {
                nextDtoRefreshAt = now + 1500L
                true
            }
        }
        if (!schedule) return
        val candidate=videoEngine.get() ?: return
        val generation=NativePlaybackSession.generation()
        val life=publication.life()
        dtoMetadataTasks.cancel()
        dtoMetadataTasks.postDelayed({
            if (!enabled || publication.life()!=life || videoEngine.get()!==candidate ||
                NativePlaybackSession.generation()!=generation) return@postDelayed
            captureNativePlayEntity("dto-observed")
            updateSessionMetadata()
        }, 260L)
    }
    // The native VideoShop API (confirmed in 7.3.5.32) exposes
    // VideoContext.play/pause/isPlaying and LayerHostMediaLayout.setCanPlayBackground.
    private val nativeAllowance=NativeBackgroundAllowance()
    fun rememberOriginalBackgroundSetting(candidate:Any?,value:Boolean?)=nativeAllowance.observe(candidate,value)

    private val knownPlaying get()=videoEngine.playing()
    @Volatile private var userCommandInProgress=false

    // Native TTVideoEngine values are milliseconds. Unknown duration must NOT
    // be invented: the Android system only shows a usable seek bar when
    // MediaMetadata.DURATION + PlaybackState position are actually supplied.
    private val timelineProjection=MediaTimelineProjection()
    private val durationMs get()=timelineProjection.duration
    private val positionMs get()=timelineProjection.position
    private val bufferedMs get()=timelineProjection.buffered
    private val actualPlaybackSpeed get()=timelineProjection.speed
    private var seriesTitle: String? = null
    private var episodeTitle: String? = null
    // One logical metadata identity for both feed and full-series playback.
    // Keep artwork/title across episodes only if the native series ID matches.
    private var currentSeriesIdentity: String? = null
    private var currentMetadataPage: String? = null
    private val artwork=MediaArtworkBinding({ appContext },{ enabled },{ videoEngine.get() },
        { _ -> if(reportedCard || notificationRequested)updateMediaNotification(knownPlaying)
          else updateSessionMetadata() })
    private val coverArt:Bitmap? get()=artwork.bitmap
    private var collectingPresentation=false
    private var publishingPresentation=false
    private var nativeEventDepth=0
    private val presentation=MediaPresentationCore()
    private val presentationEpoch get()=presentation.epoch
    @Volatile private var pendingPresentation:Runnable?=null
    private val presentationQueued get()=pendingPresentation!=null
    private fun canDeferForeground():Boolean =
        android.os.Looper.myLooper()==android.os.Looper.getMainLooper() &&
        enabled && !requestedBackgroundPlayback && !PlaybackCoordinator.isAppBackground() &&
        !userCommandInProgress && !PlaybackTransport.inProgress() && !AudioFocusCoordinator.interrupted() &&
        foregroundActivity.get()?.isDestroyed==false
    private fun queuePresentation(delay:Long=32L) {
        if(presentationQueued)return
        val life=publication.life()
        val task=object:Runnable {
            override fun run() {
                if(pendingPresentation!==this)return
                pendingPresentation=null
                if(publication.life()==life)flushPresentation()
            }
        }
        pendingPresentation=task
        if(canDeferForeground())
            RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.MEDIA_PRESENTATION,delay,task)
        else handler.postDelayed(task,delay)
    }
    private fun deferPresentation():Boolean {
        if(collectingPresentation)return true
        if(publishingPresentation || !canDeferForeground())return false
        // Foreground native callbacks never perform optional media publication,
        // even if a device's pager observer is absent.
        if(nativeEventDepth==0 && !UiWorkBudget.busy() && !presentation.inProgress() &&
            !presentationQueued)return false
        queuePresentation()
        return true
    }
    private fun flushPresentation() {
        if(!enabled)return
        if(canDeferForeground() && UiWorkBudget.optionalDelay()>0L) {
            queuePresentation();return
        }
        val ticket=presentation.begin()
        val started=SystemClock.uptimeMillis()
        val phase=ticket.phase
        publishingPresentation=true
        try {
            when(phase) {
                0 -> {
                    collectingPresentation=true
                    try {
                        if(videoEngine.get()!=null) {
                            captureNativePlayEntity("settled")
                            readCurrentTimeline()
                        }
                    } finally { collectingPresentation=false }
                    presentation.complete(ticket)
                }
                1 -> {
                    updateSessionMetadata()
                    presentation.complete(ticket)
                }
                else -> {
                    if(knownPlaying || reportedCard || notificationRequested)updateMediaNotification(knownPlaying)
                    else updateSessionState(knownPlaying)
                    if(knownPlaying)scheduleTimelinePoll(900L)
                    if(presentation.complete(ticket))LogUtil.incr("systemMediaSettledBatch")
                }
            }
        } finally {
            publishingPresentation=false
            if(!RuntimeWorkScheduler.ownsOptionalCompletion())UiWorkBudget.finishOptional()
            UiWorkBudget.record("media-settled-phase-"+phase,started)
        }
        if(presentation.inProgress() || presentation.epoch!=ticket.epoch)queuePresentation()
    }
    private val delayedMetadataSync = Runnable {
        if (!enabled || session == null || deferPresentation()) return@Runnable
        if (seriesTitle == null && episodeTitle == null && coverArt == null)
            return@Runnable
        // The ShortSeriesActivity's model often arrives AFTER the initial
        // engine.play / notification. Publish the settled metadata once more,
        // keeping the same MediaSession and notification ID.
        if (reportedCard || notificationRequested) updateMediaNotification(knownPlaying)
        else { updateSessionMetadata();updateSessionState(knownPlaying) }
        // The serial publisher records successful platform publication.
        // Avoid synchronous MediaController readback on the UI thread.
    }
    private var progressPolling = false
    private var lastProgressDiagnosticAt = 0L
    private var lastSharedMediaRevision=-1L
    private var lastSharedBusinessId:String?=null

    private val timelineTicker = object : Runnable {
        override fun run() {
            progressPolling = false
            if (!enabled || session == null) return
            if(deferPresentation()) {
                if(knownPlaying)scheduleTimelinePoll(600L)
                return
            }
            captureNativePlayEntity("periodic")
            readCurrentTimeline(fresh=false)
            val available = PlaybackDisplaySnapshot.controls(foregroundActivity.get(),PlaybackTransport.current())
            if (available != lastEpisodeControls && reportedCard) {
                lastEpisodeControls = available
                updateMediaNotification(knownPlaying,available)
            } else { updateSessionMetadata();updateSessionState(knownPlaying,available) }
            val activeActivity = foregroundActivity.get()
            val now = SystemClock.uptimeMillis()
            if (knownPlaying && activeActivity?.hasWindowFocus() == true &&
                now - lastVisibleInfoAt >= (if(seriesTitle!=null && episodeTitle!=null &&
                    lastSharedMediaRevision==MediaMetadataRepository.revision())30_000L else 3200L)) {
                lastVisibleInfoAt = now
                captureVisibleMediaInfo(activeActivity)
            }
            if (knownPlaying) scheduleTimelinePoll(1400L)
        }
    }

    private fun scheduleTimelinePoll(delay: Long) {
        if (progressPolling || !enabled) return
        progressPolling=true
        if(canDeferForeground())RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.MEDIA_TICK,delay,timelineTicker)
        else handler.postDelayed(timelineTicker,delay)
    }

    private fun resetTimeline(resetSpeed:Boolean=false) {
        timelineProjection.reset(resetSpeed)
    }
    /** Always use the most recently *playing* engine, not preloaded decoders. */
    private fun readCurrentTimeline(fresh:Boolean=true) {
        val engine = videoEngine.get() ?: return
        if (engine.javaClass.name != "com.ss.ttvideoengine.TTVideoEngine") return
        try {
            val sample=PlaybackTimelineProvider.readProjection(engine,fresh) ?: return
            if(videoEngine.get()!==engine || !PlaybackTimelineProvider.projectionCurrent(engine,sample))return
            timelineProjection.accept(sample.duration,sample.position,sample.loadedPercent,sample.speed)

            val now = SystemClock.uptimeMillis()
            if (now - lastProgressDiagnosticAt > 15000L) {
                LogUtil.info("系统媒体: 播放进度采样 durationMs=$durationMs" +
                    " positionMs=$positionMs bufferedMs=$bufferedMs")
                LogUtil.incr("systemMediaTimelineSample")
                lastProgressDiagnosticAt = now
            }
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: 读取 TTVideoEngine 进度失败: " +
                e.javaClass.simpleName + ": " + e.message)
            LogUtil.incr("systemMediaTimelineReadFailed")
        }
    }

    private fun updateSessionMetadata(force: Boolean = false) {
        if(deferPresentation())return
        val media=session ?: return
        val snapshot=MediaCardSnapshot(seriesTitle ?: "红果短剧",episodeTitle ?: "正在播放的视频",durationMs,coverArt)
        publication.metadata(media,appContext,snapshot,force) {
            handler.removeCallbacks(delayedMetadataSync)
            handler.postDelayed(delayedMetadataSync,850L)
        }
    }

    /**
     * Capture the live VideoShop PlayEntity, matched to the TTVideoEngine by
     * getVideoID() or exact engine identity. Unlike UI text heuristics, this
     * cannot accidentally read a recommendation for another video.
     */

    /**
     * A single metadata resolution pipeline serves home feed and full-series.
     * The two screens only contribute different sources; MediaSession,
     * notification, artwork and timeline are ALWAYS published identically.
     * Read UI labels only from the focused currently playing Activity.
     */
    private fun resolveCurrentMedia(
        activity: Activity?, engine: Any, reason: String, includeUi: Boolean,
        expected:NativePlaybackSession.Identity?=NativePlaybackSession.identity(engine)
    ) {
        val identity=expected ?: return
        val resolved=PlaybackDisplaySnapshot.metadata(identity,activity,includeUi) ?: return
        if(videoEngine.get()!==engine)return
        val isFullSeries = resolved.series
        val home = resolved.home
        val observed = resolved.observed
        val title = resolved.title
        val episode = resolved.episode
        val artworkUrl = resolved.artwork
        val resolvedSeriesId = resolved.seriesId
        val businessId=MediaMetadataRepository.businessIdentity(engine)
        val businessChanged=lastSharedBusinessId!=null && businessId!=lastSharedBusinessId
        val transition=resolved.source=="native-model-transition"
        lastSharedBusinessId=businessId
        lastSharedMediaRevision=MediaMetadataRepository.revision()
        val identityChanged = (resolvedSeriesId != null && currentSeriesIdentity != null &&
            resolvedSeriesId != currentSeriesIdentity) ||
            ((businessChanged || transition) && (resolvedSeriesId==null || resolvedSeriesId!=currentSeriesIdentity))
        if(businessChanged || transition)episodeTitle=null
        if (identityChanged) {
            // One Activity may navigate to another drama. A confirmed ID
            // change must invalidate the old title, poster and late callback.
            seriesTitle = null
            episodeTitle = null
            currentSeriesIdentity=null
            artwork.transition(false)
            publication.invalidateMetadata()
        }
        if (resolvedSeriesId != null) currentSeriesIdentity = resolvedSeriesId
        if (activity != null) currentMetadataPage =
            if (isFullSeries) "series" else "feed"
        artwork.update(artworkUrl,"unified:$reason")
        var changed = identityChanged || businessChanged || transition
        if (title != null && title != seriesTitle) {
            seriesTitle = title
            changed = true
        }
        if (episode != null && episode != episodeTitle) {
            episodeTitle = episode
            changed = true
        }
        val source = resolved.source
        val visibleInfoIdentity = (activity?.javaClass?.simpleName ?: "?") + "|" +
            (title ?: "") + "|" + (episode ?: "")
        if (includeUi && (visibleInfoIdentity != lastVisibleInfoIdentity ||
            source != lastVisibleInfoSource)) {
            lastVisibleInfoIdentity = visibleInfoIdentity
            lastVisibleInfoSource = source
            LogUtil.info("系统媒体: 统一媒体信息采集" +
                " page=" + (currentMetadataPage ?: "?") +
                " source=$source title=" + (title != null) +
                " episode=" + (episode != null) +
                " seriesId=" + (resolvedSeriesId != null) +
                " observedTitle=" + (observed.title != null) +
                " homeCurrentItem=" + (home.seriesId != null) +
                " homePosterUrl=" + (home.artworkUrl != null) +
                " officialPoster=" + (coverArt != null) +
                " nativePosterUrl=" + (artworkUrl != null))
            LogUtil.incr("systemMediaUnifiedSnapshot")
        }
        if (changed) {
            LogUtil.info("系统媒体: 统一媒体元数据已绑定 reason=$reason" +
                " source=$source title=" + (title != null) +
                " episode=" + (episode != null))
            if(!collectingPresentation) {
                if(reportedCard || notificationRequested)updateMediaNotification(knownPlaying)
                else updateSessionMetadata()
            }
        }
    }

    /** Reset the publication projection before any new-video metadata/state is queued.
     * Both replaced and reused decoders use the same transition policy. */
    private fun reconcilePublicationIdentity(engine:Any,expected:NativePlaybackSession.Identity?,activity:Activity?):Boolean {
        val identity=expected ?: return false
        if(!PlaybackDisplaySnapshot.valid(identity))return false
        val videoId=identity.videoId
        val generation=identity.generation
        val replaced=videoEngine.get()!==engine
        val changed=videoEngine.changed(engine,videoId,generation)
        if(changed) {
            val incomingSeries=if(canDeferForeground())MediaMetadataRepository.boundSeriesId(engine)
                else MediaMetadataRepository.seriesId(identity.owner ?: activity,engine)
            if(!PlaybackDisplaySnapshot.valid(identity))return false
            val sameSeries=incomingSeries!=null && incomingSeries==currentSeriesIdentity
            resetTimeline(resetSpeed=replaced)
            episodeTitle=null
            if(!sameSeries) {
                seriesTitle=null
                currentSeriesIdentity=null
            }
            artwork.transition(sameSeries)
            handler.removeCallbacks(delayedMetadataSync)
            publication.invalidateMetadata()
            lastProgressDiagnosticAt=0L
            lastVisibleInfoAt=0L;lastVisibleInfoIdentity="";lastVisibleInfoSource=""
            lastNativeMetaProbeAt=0L;lastSharedMediaRevision=-1L;lastSharedBusinessId=null
            presentation.invalidate()
            LogUtil.info("系统媒体: 播放身份切换 replaced=$replaced sameSeries=$sameSeries posterRetained="+(coverArt!=null))
        }
        if(!PlaybackDisplaySnapshot.valid(identity))return false
        videoEngine.commit(engine,videoId,generation)
        return true
    }

    private fun captureNativePlayEntity(reason: String) {
        if (!enabled || (!collectingPresentation && deferPresentation())) return
        val engine = videoEngine.get() ?: return
        val activity=foregroundActivity.get()
        val expected=NativePlaybackSession.identity(engine)
        if(!reconcilePublicationIdentity(engine,expected,activity))return
        val now=SystemClock.uptimeMillis()
        if(reason=="periodic" && lastSharedMediaRevision==MediaMetadataRepository.revision()) {
            // Complete stable metadata is event-driven, with a bounded
            // watchdog for late official data when callbacks are missed.
            val interval=if(seriesTitle!=null && episodeTitle!=null)30_000L else 4_000L
            if(now-lastNativeMetaProbeAt<interval)return
        }
        lastNativeMetaProbeAt=now
        resolveCurrentMedia(activity,engine,"native:$reason",includeUi=reason!="periodic",expected=expected)
    }

    private fun captureVisibleMediaInfo(activity: Activity?) {
        if (!enabled || activity == null || deferPresentation()) return
        val engine = videoEngine.get() ?: return
        val isFullSeries = NativeBusinessResolver.page(activity, engine) ==
            NativeBusinessResolver.Page.SERIES
        if (!isFullSeries && !activity.hasWindowFocus()) return
        val expected=NativePlaybackSession.identity(engine)
        if(!reconcilePublicationIdentity(engine,expected,activity))return
        resolveCurrentMedia(activity, engine, "visible", includeUi = true,expected=expected)
    }

    private val seekVerification=EpochTaskGroup(handler)
    private fun requestSeek(position:Long,reason:String) {
        if(!enabled)return
        val engine=PlaybackTransport.current() ?: return
        if(!PlaybackTransport.seek(engine,position,durationMs))return
        seekVerification.cancel()
        val ticket=PlaybackTransport.ticket(engine)
        seekVerification.postDelayed({
            if(PlaybackTransport.valid(ticket)) {
                readCurrentTimeline()
                updateSessionState(knownPlaying)
            }
        },350L)
        LogUtil.incr("systemMediaSeek")
    }

    fun configure(ctx: Context, requested: Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val app=ctx.applicationContext
            handler.post { configure(app,requested) };return
        }
        val validTarget = ctx.packageName == TargetNames.CN_PACKAGE
        val mainProcess = try { Application.getProcessName() == ctx.packageName }
            catch (_: Throwable) { true }
        val next = requested && validTarget && mainProcess
        if(!next) {
            if(enabled || session!=null || nativeAllowance.applied) {
                enabled=false
                stop()
            }
            return
        }
        val firstActivation = !enabled
        enabled = true
        appContext = ctx.applicationContext
        if(firstActivation) {
            LogUtil.info("系统媒体切集: 统一会话已启用")
            val engine=NativePlaybackSession.engine()
            if(engine!=null && NativePlaybackSession.confirmedPlaying(engine))
                onNativeEngineCommand(engine,"play")
        }
        // Do not advertise an active MediaSession before real playback is observed.
        // Home/splash startup is not evidence of a playing video.
        LogUtil.info("系统媒体: 启用原播放器探测; process=" +
            (try { Application.getProcessName() } catch (_: Throwable) { "unknown" }))
    }

    /** Capture before native dispatch; publish only after the original returns. */
    private fun needsMediaOwners()=enabled || PlaybackRuntimeConfig.current().continuity || SeriesEpisodeLabel.active()
    fun captureVideoShopOwner(candidate:Any?):VideoShopMediaOwners.Ticket? =
        if(needsMediaOwners())mediaOwners.capture(candidate) else null

    fun publishVideoShopOwner(ticket:VideoShopMediaOwners.Ticket?) {
        if(ticket==null || !needsMediaOwners())return
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            handler.post { publishVideoShopOwner(ticket) };return
        }
        if(!mediaOwners.publish(ticket))return
        // A newly observed context can supply its exact existing layer even
        // when no independent LayerHostMediaLayout callback was delivered.
        if(ticket.role==VideoShopMediaOwners.Role.CONTEXT) {
            val engine=NativePlaybackSession.engine() ?: return
            val context=ticket.receiverFor() ?: return
            val layer=VideoShopEngineRead.layer(context,engine) ?: return
            mediaOwners.captureRelated(ticket,layer)?.let(mediaOwners::publish)
        }
    }

    fun observeVideoShopOwner(candidate:Any?)=publishVideoShopOwner(captureVideoShopOwner(candidate))

    /** Lower-level engine event hub is the sole playback-state authority. */
    fun onNativeEngineCommand(candidate: Any?, action: String) {
        if (!enabled || candidate == null || !NativePlaybackSession.isEngine(candidate))return
        if(action=="play" && NativePlaybackSession.engine()!==candidate)return
        if(action!="play" && videoEngine.get()!==candidate)return
        if(action=="play" || action=="stop" || action.startsWith("release")) {
            lateMetadataTasks.cancel()
        }
        presentation.invalidate()
        nativeEventDepth++
        try { handleNativeEngineCommand(candidate,action) }
        finally { nativeEventDepth-- }
    }
    private fun handleNativeEngineCommand(candidate:Any,action:String) {
        if (action == "play") {
            val expected=NativePlaybackSession.identity(candidate)
            if(!reconcilePublicationIdentity(candidate,expected,foregroundActivity.get()))return
            background.onConfirmedPlay(candidate,PlaybackCoordinator.isAppBackground())
            lastNativeEngineAt = SystemClock.uptimeMillis()
        } else if (videoEngine.get() !== candidate) {
            // Preloading / old video engines may be torn down in parallel.
            // Do not pause the active media session for a different instance.
            LogUtil.info("系统媒体: 忽略非当前 TTVideoEngine." + action)
            return
        }
        val playbackState = NativePlaybackSession.state(candidate)
        LogUtil.info("系统媒体: TTVideoEngine.$action invoked; state=" +
            (playbackState?.toString() ?: "?"))
        LogUtil.incr("systemMediaNativeEngineCommand")
        // Track the actual active engine's pause on BOTH player pages.
        // Recovery is allowed only after ActivityManager confirms background.
        if (action == "pause" && PlaybackCoordinator.permitsAutomaticPlayback() &&
            background.lifecycleSeen(candidate,BACKGROUND_PAUSE_GUARD_MS)) {
            background.notePause(candidate,knownPlaying)
            LogUtil.info("系统媒体: 原生播放器生命周期暂停" +
                " page=" + (currentMetadataPage ?: "?") +
                " wasPlaying=" + knownPlaying)
        }
        if (action == "play") {
            background.clearPause()
            handleNativePlayback(true,"TTVideoEngine#play",candidate)
            if(!deferPresentation()) {
                captureNativePlayEntity("engine-play")
                readCurrentTimeline()
                updateSessionMetadata()
                updateSessionState(true)
            }
            scheduleTimelinePoll(600L)
            // One identity-checked late metadata pass; no three stale jobs
            // for every video while the user is rapidly swiping.
            val act = foregroundActivity.get()
            val generation=NativePlaybackSession.generation()
            val vid=NativePlaybackSession.videoId(candidate)
            lateMetadataTasks.postDelayed({
                if (enabled && videoEngine.get()===candidate &&
                    NativePlaybackSession.generation()==generation &&
                    NativePlaybackSession.videoId(candidate)==vid &&
                    foregroundActivity.get() === act && act != null &&
                    !act.isFinishing && act.hasWindowFocus())
                    captureVisibleMediaInfo(act)
            }, 850L)
        } else if (action == "pause" || action == "stop") {
            handleNativePlayback(false,"TTVideoEngine#$action",candidate)
        } else if (action.startsWith("release") && videoEngine.get() === candidate) {
            val wasPlaying=videoEngine.clear()
            handleNativePlayback(false,"TTVideoEngine#$action",null,wasPlaying)
        }
    }

    /** Read only the already-resumed context. getVideoContext(Context) may
     * allocate a new context; it is not used as a discovery fallback. */
    fun discoverPlayingVideo(activity:Activity?,reason:String) {
        if(!enabled || activity==null || activity.packageName!=appContext?.packageName)return
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val engine=NativePlaybackSession.engine() ?: return
        val expected=NativePlaybackSession.identity(engine) ?: return
        if(expected.owner!==activity)return
        val now=SystemClock.uptimeMillis()
        if(reason=="periodic" && now-lastDiscoveryAt<900L)return
        lastDiscoveryAt=now
        val candidate=runCatching {
            val type=Class.forName(NativeHookContract.CONTEXT,false,activity.classLoader)
            val getter=NativeHookContract.methods(type,listOf(NativeHookContract.sig(
                "getResumedVideoContext",NativeHookContract.CONTEXT,static=true))).singleOrNull()
            getter?.invoke(null)
        }.getOrNull() ?: return
        if(!PlaybackDisplaySnapshot.valid(expected))return
        val ticket=mediaOwners.capture(candidate) ?: return
        if(ticket.receiverFor(expected)!==candidate)return
        publishVideoShopOwner(ticket)
        if(PlaybackDisplaySnapshot.valid(expected))captureNativePlayEntity("context-discovery")
    }

    private data class BackgroundEvidence(val owner:WeakReference<Activity>,val playerPage:Boolean,
                                          val wasPlaying:Boolean,val ticket:PlaybackTransport.Ticket?)
    @Volatile private var pendingBackground:BackgroundEvidence?=null
    private fun armBackground(activity:Activity,source:String) {
        if(!enabled || SeriesExitContext.finishing(activity) || activity.isDestroyed ||
            activity.packageName!=appContext?.packageName || !PlaybackCoordinator.permitsAutomaticPlayback())return
        val engine=NativePlaybackSession.currentFor(activity) ?: PlaybackTransport.current()?.takeIf {
            NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER &&
                foregroundActivity.get()===activity
        } ?: return
        if(!NativePlaybackSession.confirmedPlaying(engine))return
        val ticket=PlaybackTransport.ticket(engine) ?: return
        if(!background.arm(engine))return
        pendingBackground=BackgroundEvidence(WeakReference(activity),true,true,ticket)
        LogUtil.info("系统媒体: 后台前置保护 source=$source generation="+ticket.generation+
            " engine="+System.identityHashCode(engine))
        LogUtil.incr("systemMediaBackgroundHandoffArmed")
    }
    fun onSeriesExit(activity:Activity,engine:Any?) {
        if(pendingBackground?.owner?.get()===activity) { pendingBackground=null;background.clearEarly() }
        if(engine!=null && videoEngine.get()===engine) {
            background.end()
            background.clearPause()
            background.clearLeave()
        }
    }
    fun onActivityPaused(activity: Activity?) {
        if (!enabled || activity == null || SeriesExitContext.finishing(activity)) return
        if (activity.packageName != appContext?.packageName) return
        // Before the host's Fragment.onPause/onInvisible can call its player.
        armBackground(activity,"onPause")
        val isPlayerActivity = NativeBusinessResolver.page(activity, videoEngine.get()) !=
            NativeBusinessResolver.Page.UNKNOWN || NativePlaybackSession.currentFor(activity)!=null
        discoverPlayingVideo(activity, "beforeActivityPause")
        captureVisibleMediaInfo(activity)
        val name = activity.javaClass.simpleName
        val isPlayerPage = isPlayerActivity
        val recentUserLeave=isPlayerPage && background.recentLeave(videoEngine.get(),3000L)
        val wasPlayingBeforePause = knownPlaying || recentUserLeave
        LogUtil.info("系统媒体: Activity.onPause $name knownPlaying=$knownPlaying" +
            " recentUserLeave=$recentUserLeave")
        // Keep the live identity captured before discovery. No paused or
        // unrelated engine can create a fresh recovery authorization here.
        if(pendingBackground?.owner?.get()!==activity && wasPlayingBeforePause)
            armBackground(activity,"pause-discovery")
    }

    /** Consume the coordinator's single, epoch-checked process observation. */
    fun onConfirmedBackground(activity:Activity,importance:Int) {
        // Background card publication must not wait for a foreground gesture budget.
        if(RuntimeWorkScheduler.pending(RuntimeWorkScheduler.Route.MEDIA_TICK)) {
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MEDIA_TICK)
            handler.removeCallbacks(timelineTicker)
            progressPolling=false
            if(knownPlaying)scheduleTimelinePoll(100L)
        }
        val evidence=pendingBackground ?: return
        if(evidence.owner.get()!==activity)return
        val recentHandoff=background.earlyMatches(evidence.ticket?.engine?.get())
        pendingBackground=null
        background.sealEarly()
        if(!recentHandoff || !enabled || SeriesExitContext.finishing(activity) || activity.isDestroyed ||
            foregroundActivity.get()!==activity || AudioFocusCoordinator.interrupted() ||
            !PlaybackTransport.valid(evidence.ticket))return
        val isPlayerPage=evidence.playerPage
        val wasPlayingBeforePause=evidence.wasPlaying
        val name=activity.javaClass.simpleName
        val isBackground=true
        LogUtil.info("系统媒体: 统一后台确认 importance=$importance activity=$name")
        run {
                val recentPause=background.recentPause(videoEngine.get(),1900L)
                val shouldRecoverCurrent=PlaybackTransport.valid(evidence.ticket) && isPlayerPage && wasPlayingBeforePause &&
                    !knownPlaying && recentPause && !userCommandInProgress
                if (shouldRecoverCurrent) {
                    LogUtil.warn("系统媒体: 后台检测晚于原生 pause，恢复当前播放器" +
                        " page=$name elapsedMs=" +
                        background.pauseAge())
                    LogUtil.incr("systemMediaNativeBackgroundRecovery")
                    // Genuine process background confirmed; this is not an
                    // in-app navigation to fullscreen/series Activities.
                    val recovery=evidence.ticket ?: return
                    if(!background.begin(recovery.engine.get(),recovery=true))return
                    setNativeBackgroundAllowance(true)
                    LogUtil.info("系统媒体: 当前播放器只恢复一次，后续生命周期 pause" +
                        " 将针对同一引擎阻止；用户暂停仍允许")
                    requestTransport(true,"native-background-recovery",recovery)
                    background.clearPause()
                } else {
                    onBackgroundTransition(activity, "Activity.onPause")
                    LogUtil.info("系统媒体: 后台恢复判定 background=$isBackground" +
                        " playerPage=$isPlayerPage wasPlaying=$wasPlayingBeforePause" +
                        " knownPlaying=$knownPlaying recentPause=$recentPause")
                }
        }
    }

    fun onActivityStopped(activity: Activity?) {
        if (!enabled || activity == null) return
        if (activity.packageName != appContext?.packageName) return
        LogUtil.info("系统媒体: Activity.onStop " + activity.javaClass.simpleName)
        discoverPlayingVideo(activity, "beforeActivityStop")
    }

    private fun onBackgroundTransition(activity: Activity, reason: String) {
        if (!enabled || AudioFocusCoordinator.interrupted()) return
        val native = nativeIsPlaying(activeNativePlayer())
        if (!knownPlaying && native != true) {
            LogUtil.info("系统媒体: $reason 未检测到真实视频播放，不发布虚假媒体卡片")
            return
        }
        if(!background.begin(videoEngine.get(),recovery=false))return
        captureVisibleMediaInfo(activity)
        readCurrentTimeline()
        setNativeBackgroundAllowance(true)
        updateMediaNotification(true)
        LogUtil.info("系统媒体: $reason 后台媒体已激活，native=" +
            (native?.toString() ?: "?"))
        LogUtil.incr("systemMediaEnterBackground")
    }

    private fun nativeIsPlaying(candidate:Any?):Boolean? {
        if(!NativePlaybackSession.isEngine(candidate))return null
        return when(NativePlaybackSession.state(candidate)) {
            1->true
            0,2,3->false
            else->null
        }
    }

    private fun activeNativePlayer():Any?=NativePlaybackSession.engine()

    private fun setNativeBackgroundAllowance(allow:Boolean) {
        if(!allow) { nativeAllowance.restore();return }
        val engine=videoEngine.get() ?: return
        val identity=NativePlaybackSession.identity(engine) ?: return
        val host=mediaOwners.read(VideoShopMediaOwners.Role.LAYER,identity)
            ?: mediaOwners.read(VideoShopMediaOwners.Role.CONTEXT,identity)?.let {
                VideoShopEngineRead.layer(it,engine)
            } ?: return
        if(NativePlaybackSession.boundEngine(host)!==engine || !PlaybackDisplaySnapshot.valid(identity))return
        nativeAllowance.apply(host)
    }

    private fun handleNativePlayback(playing:Boolean,source:String,candidate:Any?,wasPlaying:Boolean=knownPlaying) {
        val confirmed = NativePlaybackSession.engine()
        if (confirmed != null && candidate != null &&
            !NativePlaybackSession.matches(candidate, confirmed)) return
        // Full-series versions sometimes signal pause through VideoShop
        // instead of TTVideoEngine.pause. Record the same verified candidate
        // only around a real Activity leave/pause, never for user media actions.
        if (!playing && knownPlaying && !userCommandInProgress &&
            PlaybackCoordinator.permitsAutomaticPlayback() &&
            videoEngine.get() != null &&
            background.lifecycleSeen(videoEngine.get(),BACKGROUND_PAUSE_GUARD_MS)) {
            background.notePause(videoEngine.get(),true)
            LogUtil.info("系统媒体: 已记录原生播放器暂停事件 source=$source" +
                " page=" + (currentMetadataPage ?: "?"))
        }
        val stateChanged = wasPlaying != playing
        if(stateChanged)presentation.invalidate()
        videoEngine.setPlaying(playing)
        if (playing) {
            scheduleTimelinePoll(900L)
            // Do not expire background mode after 30 seconds of successful
            // playback. The callback is the live player, not a new session.
            if (stateChanged || !reportedCard) updateMediaNotification(true)
        } else {
            val deferred=deferPresentation()
            if(!deferred) {
                readCurrentTimeline()
                if(!stateChanged && !reportedCard) {
                    updateSessionMetadata()
                    updateSessionState(false)
                }
            }
            if(!AudioFocusCoordinator.interrupted() && !userCommandInProgress &&
                background.scheduleRecovery(videoEngine.get()) { recovery->
                    if(enabled && !knownPlaying && !AudioFocusCoordinator.interrupted())
                        requestTransport(true,"background-auto-resume",recovery)
                }) {
                LogUtil.warn("系统媒体: 后台暂停，单次恢复尝试")
            } else if(requestedBackgroundPlayback && !userCommandInProgress && background.hasProtection()) {
                LogUtil.warn("系统媒体: 当前后台播放器仍被暂停；不进行重复 play 循环")
                LogUtil.incr("systemMediaFeedPlaybackStopped")
            }
            if (stateChanged || reportedCard) updateMediaNotification(false)
        }
        if (stateChanged) LogUtil.info("系统媒体播放状态=" +
            (if (playing) "playing" else "paused") + " source=" + source +
            " background=" + requestedBackgroundPlayback)
    }

    fun onUserLeave(activity: Activity?) {
        if (!enabled || activity == null) return
        if (!activity.javaClass.name.startsWith("com.dragon.read.")) return
        armBackground(activity,"onUserLeaveHint")
        discoverPlayingVideo(activity, "onUserLeaveHint")
        val nativePlaying = nativeIsPlaying(activeNativePlayer())
        LogUtil.info("系统媒体: onUserLeaveHint activity=" +
            activity.javaClass.simpleName + " knownPlaying=$knownPlaying" +
            " nativePlaying=" + (nativePlaying?.toString() ?: "?"))
        if (!knownPlaying && nativePlaying != true) return
        // Identical for home and full-series: user-leave hints can also fire
        // for in-app navigation. Defer until the process actually backgrounds.
        background.noteLeave(videoEngine.get())
        LogUtil.info("系统媒体: 页面离开事件已记录，等待真实后台确认" +
            " page=" + activity.javaClass.simpleName)
    }

    fun onActivityResumed(activity: Activity?, preserveBackground: Boolean = false) {
        if (!enabled || activity == null ||
            !activity.javaClass.name.startsWith("com.dragon.read.")) return
        foregroundActivity = WeakReference(activity)
        if (!preserveBackground) {
            pendingBackground=null
            background.clearEarly()
        }
        if (!preserveBackground) {
            background.clearLeave()
            if(background.hasProtection())LogUtil.info("系统媒体: 红果恢复前台，解除当前播放器暂停保护")
        } else {
            LogUtil.info("系统媒体: 后台原生全集 Activity.onResume" +
                " 并非用户返回前台，保留后台媒体状态和暂停保护")
            LogUtil.incr("systemMediaSeriesBackgroundResumePreserved")
        }
        resumeMetadataTasks.cancel()
        for (delay in longArrayOf(650L, 2100L)) {
            resumeMetadataTasks.postDelayed({
                if (enabled && foregroundActivity.get() === activity && !activity.isFinishing)
                    captureVisibleMediaInfo(activity)
            }, delay)
        }
        // A running TTVideoEngine/VideoContext can start before the Activity
        // reaches onResume; inspect again after its UI and video surface attach.
        for (delay in longArrayOf(500L, 1700L, 3800L)) {
            resumeMetadataTasks.postDelayed({
                if (enabled && foregroundActivity.get() === activity &&
                    !activity.isFinishing) discoverPlayingVideo(activity, "periodic")
            }, delay)
        }
        if (!preserveBackground) {
            if(requestedBackgroundPlayback || nativeAllowance.applied)
                LogUtil.info("系统媒体: 返回红果，结束后台暂停保护")
            background.end()
            nativeAllowance.restore()
        }
    }

    fun onActivityDestroyed(activity: Activity?) {
        if (activity == null || !enabled) return
        if(pendingBackground?.owner?.get()===activity) { pendingBackground=null;background.clearEarly() }
        val ownsPlayback=NativePlaybackSession.ownsForRetirement(activity,videoEngine.get())
        if(foregroundActivity.get()===activity)foregroundActivity.clear()
        // A retired Activity may be destroyed after its decoder has already
        // moved to the native manager or to another page. Do not end that session.
        if (ownsPlayback && activity.isFinishing && requestedBackgroundPlayback &&
            activity.javaClass.name.contains("ShortSeries")) {
            background.end()
            nativeAllowance.restore()
            LogUtil.warn("系统媒体: 全集 Activity 已销毁，原播放器可能已释放")
        }
    }

    private val platform=MediaSessionPlatform(handler)
    private fun ensureSession() {
        if(!enabled || session!=null)return
        val ctx=appContext ?: return
        val created=platform.create(ctx,
            transport={ play,reason->requestTransport(play,reason) },
            toggle={requestToggle()},
            seek={requestSeek(it,"system-seek")},
            episode={direction,reason->requestEpisode(direction,reason)}) ?: return
        notificationManager=created.manager
        session=created.media
        updateSessionMetadata(true)
        updateSessionState(knownPlaying)
        LogUtil.info("系统媒体: Android MediaSession 已初始化")
        LogUtil.incr("systemMediaSessionCreated")
    }

    /**
     * Called after a verified native episode transition, or after a safe
     * one-shot timeout. Re-enable available transport actions and refresh
     * metadata without sending another native play command.
     */
    fun onEpisodeNavigationSettled() {
        if (!enabled) return
        captureNativePlayEntity("episode-navigation-settled")
        readCurrentTimeline()
        updateSessionMetadata(force = true)
        updateSessionState(knownPlaying)
        if (reportedCard) updateMediaNotification(knownPlaying)
    }

    private fun requestEpisode(direction: Int, reason: String) {
        if (!enabled) return
        val accepted = EpisodeNavigator.navigate(direction,foregroundActivity.get(),PlaybackTransport.current())
        LogUtil.info("系统媒体切集: request source=$reason" +
            " direction=$direction accepted=$accepted")
        updateSessionState(knownPlaying)
    }

    /** Share the already observed engine with the in-app mini window only
     * for the current player Activity. The caller verifies native state and
     * a visible renderer before reparenting. */
    internal fun currentMiniEngine(activity: Activity): Any? {
        if (!enabled || foregroundActivity.get() !== activity ||
            activity.isFinishing || activity.isDestroyed) return null
        return NativePlaybackSession.currentFor(activity)
    }

    internal fun userTransportActive(): Boolean = userCommandInProgress

    internal fun audioFocusEngine(): Any? = PlaybackTransport.current()
    internal fun onAudioInterruption(reason: String) {
        if (!enabled) return
        pendingBackground=null
        background.end()
        nativeAllowance.restore()
        background.clearPause()
        background.clearLeave()
        EpisodeNavigator.reset()
        // The independent coordinator owns native pause and confirmation.
        LogUtil.info("系统媒体: 音频中断已取消后台保活和自动恢复 reason=$reason")
    }

    internal fun resumeAfterAudioFocus(target: Any) {
        val recovery=PlaybackTransport.ticket(target) ?: return
        if (enabled && !AudioFocusCoordinator.interrupted() && !NativePlaybackSession.playing(target))
            requestTransport(true,"audio-focus-restored",recovery)
    }

    private fun requestToggle() {
        if(!enabled)return
        val target=PlaybackTransport.current() ?: return
        val identity=NativePlaybackSession.identity(target) ?: return
        val playing=PlaybackDisplaySnapshot.playing(identity) ?: return
        requestTransport(!playing,"notification-action",expected=identity)
    }

    private fun requestTransport(play:Boolean,reason:String,recovery:PlaybackTransport.Ticket?=null,
                                 expected:NativePlaybackSession.Identity?=null) {
        if (!enabled) return
        val explicit = reason.startsWith("system") || reason == "notification-action"
        val target=if(explicit)PlaybackTransport.current() else recovery?.engine?.get()?.takeIf {
            PlaybackTransport.valid(recovery)
        }
        if(target==null)return
        val identity=expected ?: NativePlaybackSession.identity(target) ?: return
        if(identity.engine!==target || !PlaybackDisplaySnapshot.valid(identity))return
        if(!play && explicit) {
            pendingBackground=null
            background.end()
            nativeAllowance.restore()
        }
        if(!PlaybackDisplaySnapshot.valid(identity))return
        userCommandInProgress = true
        try {
            val sent = if (explicit) PlaybackTransport.user(target,play,PlaybackTransport.Reason.MEDIA)
                else play && PlaybackTransport.recover(recovery)
            if (!sent) { LogUtil.incr("systemMediaControlUnavailable"); return }
            if(!play)background.end()
            LogUtil.incr("systemMediaControl")
        } finally { userCommandInProgress = false }
    }

    private fun updateSessionState(playing: Boolean,controls:EpisodeNavigator.Controls?=null) {
        if(deferPresentation())return
        val media = session ?: return
        try {
            val canSeek = durationMs > 0L && positionMs >= 0L &&
                videoEngine.get() != null
            val episode = controls ?: PlaybackDisplaySnapshot.controls(foregroundActivity.get(),PlaybackTransport.current())
            val state=MediaPlaybackStateFactory.build(playing,canSeek,positionMs,bufferedMs,actualPlaybackSpeed,episode,
                SystemClock.elapsedRealtime())
            publication.state(media,state)
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: PlaybackState 更新失败: " + e.message)
        }
    }

    private fun updateMediaNotification(playing: Boolean,controls:EpisodeNavigator.Controls?=null) {
        if (!enabled || deferPresentation()) return
        ensureSession()
        val ctx = appContext ?: return
        val media = session ?: return
        val episode = controls ?: PlaybackDisplaySnapshot.controls(foregroundActivity.get(),PlaybackTransport.current())
        lastEpisodeControls=episode
        // Capture metadata before state and notification so a new episode's
        // notification cannot be intentionally queued ahead of its metadata.
        updateSessionMetadata()
        updateSessionState(playing,episode)
        val manager=notificationManager ?: return
        val card=MediaCardSnapshot(seriesTitle ?: "红果短剧",
            episodeTitle ?: if(playing)"正在播放 · 点击返回红果" else "已暂停 · 点击返回红果",
            durationMs,coverArt)
        publication.notification(media,manager,ctx,card,playing,episode)
    }

    fun stop() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { handler.post { stop() };return }
        pendingBackground=null
        dtoMetadataTasks.cancel()
        seekVerification.cancel()
        resumeMetadataTasks.cancel()
        lateMetadataTasks.cancel()
        pendingPresentation?.let(handler::removeCallbacks)
        pendingPresentation=null
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MEDIA_PRESENTATION)
        presentation.reset()
        nativeAllowance.restore()
        background.end()
        videoEngine.setPlaying(false)
        lastEpisodeControls = EpisodeNavigator.Controls()
        val retired=session
        val manager=notificationManager
        session=null
        notificationManager=null
        publication.retire(retired,manager)
        platform.detachReceiver()
        handler.removeCallbacks(timelineTicker)
        if(Looper.myLooper()==Looper.getMainLooper())RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MEDIA_TICK)
        handler.removeCallbacks(delayedMetadataSync)
        progressPolling = false
        lastSharedMediaRevision=-1L
        lastSharedBusinessId=null
        resetTimeline(resetSpeed=true)
        seriesTitle = null
        episodeTitle = null
        currentSeriesIdentity = null
        currentMetadataPage = null
        artwork.clear()
        background.clearPause()
        background.clearLeave()
        lastVisibleInfoAt = 0L
        lastVisibleInfoIdentity = ""
        lastVisibleInfoSource = ""
        lastNativeMetaProbeAt = 0L
        if(!needsMediaOwners())mediaOwners.clear()
        videoEngine.clear()
        foregroundActivity.clear()
        HomeFeedMediaInfo.clearSnapshot()
        nativeAllowance.clearEvidence()
    }
}
