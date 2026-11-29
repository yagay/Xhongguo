package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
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

    private const val CHANNEL = "xhongguo_system_media"
    private const val NOTIFICATION_ID = 790112
    private const val TOGGLE_ACTION = "com.yagay.xhongguo.SYSTEM_MEDIA_TOGGLE"
    private const val PREVIOUS_ACTION = "com.yagay.xhongguo.SYSTEM_MEDIA_PREVIOUS"
    private const val NEXT_ACTION = "com.yagay.xhongguo.SYSTEM_MEDIA_NEXT"
    private const val BACKGROUND_PAUSE_GUARD_MS = 6500L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var notificationManager: NotificationManager? = null
    @Volatile private var session: MediaSession? = null
    // Single serial publisher. Only immutable media data crosses this boundary.
    // No Activity/View/engine reflection or native transport runs on it.
    private val publicationLife=java.util.concurrent.atomic.AtomicLong()
    private val publisher by lazy {
        val thread=android.os.HandlerThread("xh-media-publisher",android.os.Process.THREAD_PRIORITY_BACKGROUND)
        thread.start()
        Handler(thread.looper)
    }
    private val publication=LatestMediaPublication()
    private val lateMetadataTasks=EpochTaskGroup(handler)
    private val legacyStartTasks=EpochTaskGroup(handler)
    private var legacyStartCandidate=WeakReference<Any>(null)
    private data class CardContent(val life:Long,val epoch:Long,val title:String,val subtitle:String,
        val artwork:Bitmap?,val playing:Boolean,val previous:Boolean,val next:Boolean)
    // Publisher-thread confined; successful posts only, never suppress a failed post.
    private val recentCards=RecentPublication<CardContent>(1200L)
    private var notificationRequested=false
    private var metadataRequest=0L
    private var lastMetadataQueuedEpoch=-1L
    private fun validPublication(media:MediaSession,life:Long)=
        enabled && session===media && publicationLife.get()==life
    private var receiver: BroadcastReceiver? = null
    private var lastEpisodeControls = EpisodeNavigator.Controls()
    private var controller = WeakReference<Any>(null)
    private var layer = WeakReference<Any>(null)
    private var videoContext = WeakReference<Any>(null)
    private var videoEngine = WeakReference<Any>(null)
    private var foregroundActivity = WeakReference<Activity>(null)
    private var lastDiscoveryAt = 0L
    private var lastNativeEngineAt = 0L
    private var lastLifecyclePauseAt = 0L
    private var lastPlayerActivityPauseAt = 0L
    private var lastLifecyclePauseEngine = WeakReference<Any>(null)
    private var lastLifecyclePauseWasPlaying = false
    private var lastUserLeaveAt = 0L
    private var lastUserLeaveWasPlaying = false
    private var lastUserLeaveEngine = WeakReference<Any>(null)
    // Prevent the 2026-11-11 07:32:50 home playback feedback loop:
    // every automatic play used to reset resumeAttempts to zero.
    private var backgroundResumeBudget = 0
    private var backgroundPauseGuardEngine = WeakReference<Any>(null)
    private var backgroundPauseGuardUntil = 0L
    private var backgroundPauseSuppressed = 0

    /** Both home and full-series: protect ONLY the active native engine after
     * process importance confirms a genuine background transition. Never
     * suppress user-requested pause, foreground pause or a preload engine.
     */
    fun shouldSuppressBackgroundEnginePause(candidate: Any?,stack:Array<StackTraceElement>?=null): Boolean {
        if (!enabled || candidate == null || userCommandInProgress ||
            AudioFocusCoordinator.blocksPauseProtection(stack) ||
            !requestedBackgroundPlayback || !knownPlaying ||
            backgroundPauseGuardEngine.get() !== candidate ||
            videoEngine.get() !== candidate ||
            SystemClock.uptimeMillis() > backgroundPauseGuardUntil) return false
        backgroundPauseSuppressed++
        if (backgroundPauseSuppressed <= 4 || backgroundPauseSuppressed % 20 == 0) {
            LogUtil.info("系统媒体: 已保护当前后台播放器 pause #" +
                backgroundPauseSuppressed)
        }
        LogUtil.incr("systemMediaFeedPauseSuppressed")
        return true
    }
    private var lastVisibleInfoAt = 0L
    private var lastVisibleInfoIdentity = ""
    private var lastVisibleInfoSource = ""
    private var currentEngineVideoIdentity: String? = null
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
        handler.postDelayed({
            if (!enabled || videoEngine.get() == null) return@postDelayed
            captureNativePlayEntity("dto-observed")
            updateSessionMetadata()
        }, 260L)
    }
    // The native VideoShop API (confirmed in 7.3.5.32) exposes
    // VideoContext.play/pause/isPlaying and LayerHostMediaLayout.setCanPlayBackground.
    private var lastNativeEventAt = 0L
    private var backgroundFlagApplied = false
    private var originalBackgroundFlag: Boolean? = null
    private var originalBackgroundHost = WeakReference<Any>(null)
    @Volatile private var settingBackgroundInternally = false

    fun rememberOriginalBackgroundSetting(candidate: Any?, value: Boolean?) {
        if (candidate == null || value == null || settingBackgroundInternally) return
        if (originalBackgroundHost.get() !== candidate) {
            originalBackgroundHost = WeakReference(candidate)
        }
        originalBackgroundFlag = value
    }

    @Volatile private var knownPlaying = false
    @Volatile private var requestedBackgroundPlayback = false
    @Volatile private var leaveAt = 0L
    @Volatile private var userCommandInProgress = false
    private var resumeAttempts = 0
    private var reportedCard = false
    private var lastPauseAt = 0L

    // Native TTVideoEngine values are milliseconds. Unknown duration must NOT
    // be invented: the Android system only shows a usable seek bar when
    // MediaMetadata.DURATION + PlaybackState position are actually supplied.
    private var durationMs = -1L
    private var positionMs = -1L
    private var bufferedMs = -1L
    private var actualPlaybackSpeed = 1f
    private var seriesTitle: String? = null
    private var episodeTitle: String? = null
    // One logical metadata identity for both feed and full-series playback.
    // Keep artwork/title across episodes only if the native series ID matches.
    private var currentSeriesIdentity: String? = null
    private var currentMetadataPage: String? = null
    private var coverArt: Bitmap? = null
    private var artworkRequestUrl: String? = null
    private var artworkRequestedAt = 0L
    private var artworkFailedUrl: String? = null
    private var artworkFailedAt = 0L
    private var currentArtworkUrl: String? = null
    private var artworkGeneration = 0L
    private var artworkSubscription: MediaArtworkLoader.Subscription? = null
    private fun invalidateArtworkRequest() {
        artworkSubscription?.cancel()
        artworkSubscription = null
        artworkGeneration++
    }
    private var lastArtworkDiagnosticAt = 0L
    private var lastMetadataSignature: String? = null
    private var lastMetadataArt: Bitmap? = null
    private var metadataSyncGeneration = 0L
    private var collectingPresentation=false
    private var publishingPresentation=false
    private var nativeEventDepth=0
    @Volatile private var presentationEpoch=0L
    private var capturedEpoch=-1L
    private var presentationPhase=0
    @Volatile private var presentationQueued=false
    @Volatile private var pendingPresentation:Runnable?=null
    private fun canDeferForeground():Boolean =
        android.os.Looper.myLooper()==android.os.Looper.getMainLooper() &&
        enabled && !requestedBackgroundPlayback && !PlaybackCoordinator.isAppBackground() &&
        !userCommandInProgress && !PlaybackTransport.inProgress() && !AudioFocusCoordinator.interrupted() &&
        foregroundActivity.get()?.isDestroyed==false
    private fun queuePresentation(delay:Long=32L) {
        if(presentationQueued)return
        presentationQueued=true
        val life=publicationLife.get()
        val task=object:Runnable {
            override fun run() {
                if(pendingPresentation!==this)return
                pendingPresentation=null
                presentationQueued=false
                if(publicationLife.get()==life)flushPresentation()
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
        if(nativeEventDepth==0 && !UiWorkBudget.busy() && presentationPhase==0 &&
            !presentationQueued)return false
        queuePresentation()
        return true
    }
    private fun flushPresentation() {
        if(!enabled)return
        if(canDeferForeground() && UiWorkBudget.optionalDelay()>0L) {
            queuePresentation();return
        }
        if(capturedEpoch!=presentationEpoch) {
            presentationPhase=0
            capturedEpoch=presentationEpoch
        }
        val started=SystemClock.uptimeMillis()
        val phase=presentationPhase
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
                    presentationPhase=1
                }
                1 -> {
                    updateSessionMetadata()
                    presentationPhase=2
                }
                else -> {
                    if(knownPlaying || reportedCard || notificationRequested)updateMediaNotification(knownPlaying)
                    else updateSessionState(knownPlaying)
                    if(knownPlaying)scheduleTimelinePoll(900L)
                    presentationPhase=0
                    LogUtil.incr("systemMediaSettledBatch")
                }
            }
        } finally {
            publishingPresentation=false
            UiWorkBudget.finishOptional()
            UiWorkBudget.record("media-settled-phase-"+phase,started)
        }
        if(presentationPhase!=0)queuePresentation()
    }
    private val delayedMetadataSync = Runnable {
        if (!enabled || session == null || deferPresentation()) return@Runnable
        if (seriesTitle == null && episodeTitle == null && coverArt == null)
            return@Runnable
        // The ShortSeriesActivity's model often arrives AFTER the initial
        // engine.play / notification. Publish the settled metadata once more,
        // keeping the same MediaSession and notification ID.
        updateSessionMetadata()
        if (reportedCard || notificationRequested) updateMediaNotification(knownPlaying)
        else updateSessionState(knownPlaying)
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
            readCurrentTimeline(fresh=false)
            captureNativePlayEntity("periodic")
            updateSessionMetadata()
            val available = PlaybackDisplaySnapshot.controls(foregroundActivity.get(),PlaybackTransport.current())
            if (available != lastEpisodeControls && reportedCard) {
                lastEpisodeControls = available
                updateMediaNotification(knownPlaying,available)
            } else updateSessionState(knownPlaying,available)
            val activeActivity = foregroundActivity.get()
            val now = SystemClock.uptimeMillis()
            if (knownPlaying && activeActivity?.hasWindowFocus() == true &&
                now - lastVisibleInfoAt >= 3200L) {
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

    private fun reflectNumber(target:Any,name:String):Number?=ContractResolver.legacyValue(target,name) as? Number

    /** Always use the most recently *playing* engine, not preloaded decoders. */
    private fun readCurrentTimeline(fresh:Boolean=true) {
        val engine = videoEngine.get() ?: return
        if (engine.javaClass.name != "com.ss.ttvideoengine.TTVideoEngine") return
        try {
            val released=ContractResolver.legacyValue(engine,"isReleased") as? Boolean
            if (released == true) return

            val mediaSample=PlaybackTimelineProvider.readMedia(engine,fresh)
            val confirmed=mediaSample?.timeline
            // Legacy fallback is allowed only when no other confirmed engine
            // exists. Never mix its buffer/speed with another engine's timeline.
            val legacy=NativePlaybackSession.engine()==null
            if(confirmed==null && !legacy)return
            val nativeDuration=confirmed?.duration ?: if(legacy)reflectNumber(engine,"getDuration")?.toLong() else null
            val nativePosition=confirmed?.position ?: if(legacy)
                (reflectNumber(engine,"getCurrentPlaybackTimeAsync") ?: reflectNumber(engine,"getCurrentPlaybackTime"))?.toLong() else null
            val loaded=mediaSample?.loadedPercent ?: if(legacy)PlaybackSdkContract.loadedPercent(engine) else null
            val speed=mediaSample?.speed ?: if(legacy)PlaybackSdkContract.speed(engine) else null

            if (nativeDuration != null && nativeDuration in 1000L..86_400_000L)
                durationMs = nativeDuration
            if (nativePosition != null && nativePosition >= 0 &&
                nativePosition <= 86_405_000L &&
                (durationMs <= 0 || nativePosition <= durationMs + 5000L)) {
                positionMs = if (durationMs > 0)
                    nativePosition.coerceAtMost(durationMs) else nativePosition
            }
            if (durationMs > 0 && loaded != null && loaded in 0..100)
                bufferedMs = durationMs * loaded / 100L
            if (speed != null && speed.isFinite() && speed in 0.25f..4f)
                actualPlaybackSpeed = speed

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

    /**
     * Artwork MUST come from official *series-level* Saas fields
     * (episodesCover/smallEpisodesCover), never from a playing video frame,
     * episodeCover, generic cover or UI ImageViews.
     * Guard each asynchronous bitmap with both engine identity and generation:
     * a previous drama must never overwrite the active media notification.
     */
    private fun requestNativeArtwork(raw: String?, reason: String) {
        if (!enabled || raw.isNullOrBlank()) return
        val ctx = appContext ?: return
        val url = MediaArtworkLoader.normalize(raw)
        if (url == null) {
            val now = SystemClock.uptimeMillis()
            if (now - lastArtworkDiagnosticAt > 15000L) {
                lastArtworkDiagnosticAt = now
                LogUtil.info("系统媒体: 原生封面字段存在，但并非可识别的 HTTPS 图片地址" +
                    " reason=$reason")
                LogUtil.incr("systemMediaArtworkUrlUnsupported")
            }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (url == artworkFailedUrl && now - artworkFailedAt in 0L..15_000L) return
        if (url == artworkRequestUrl && (coverArt != null ||
            now - artworkRequestedAt < 90_000L)) return
        artworkRequestUrl = url
        artworkRequestedAt = now
        val generation = artworkGeneration
        val ownerEngine = videoEngine.get()
        LogUtil.info("系统媒体: 已发现原生系列海报，准备异步读取 reason=$reason")
        LogUtil.incr("systemMediaArtworkRequested")
        artworkSubscription?.cancel()
        artworkSubscription = MediaArtworkLoader.load(ctx, url) { bitmap, source ->
            if (!enabled || generation != artworkGeneration ||
                ownerEngine !== videoEngine.get() ||
                artworkRequestUrl != url) return@load
            if (bitmap == null || bitmap.isRecycled) {
                artworkFailedUrl = url
                artworkFailedAt = SystemClock.uptimeMillis()
                artworkRequestUrl = null
                LogUtil.warn("系统媒体: 封面加载失败 source=$source retryAfterMs=15000")
                LogUtil.incr("systemMediaArtworkUnavailable")
            } else {
                artworkFailedUrl = null
                artworkFailedAt = 0L
                coverArt = bitmap
                updateSessionMetadata()
                updateMediaNotification(knownPlaying)
                LogUtil.info("系统媒体: 媒体封面已写入 MediaSession source=$source" +
                    " size=" + bitmap.width + "x" + bitmap.height)
                LogUtil.incr("systemMediaArtworkApplied")
            }
        }
    }

    private fun updateSessionMetadata(force: Boolean = false) {
        if(deferPresentation())return
        val media=session ?: return
        val artwork=coverArt
        val snapshot=MediaCardSnapshot(seriesTitle ?: "红果短剧",episodeTitle ?: "正在播放的视频",durationMs,artwork)
        val signature=snapshot.signature
        val epoch=presentationEpoch
        if(!force && signature==lastMetadataSignature && artwork===lastMetadataArt &&
            lastMetadataQueuedEpoch==epoch)return
        lastMetadataSignature=signature;lastMetadataArt=artwork;lastMetadataQueuedEpoch=epoch
        val ticket=++metadataRequest
        val life=publicationLife.get()
        val context=appContext
        publication.offer(publisher,LatestMediaPublication.Slot.METADATA) {
            var success=false
            val started=SystemClock.uptimeMillis()
            try {
                if(validPublication(media,life) && presentationEpoch==epoch) {
                    media.setMetadata(snapshot.toPlatformMetadata())
                    success=true
                    LogUtil.info("系统媒体: 媒体信息已更新 worker=true durationMs="+snapshot.durationMs)
                    LogUtil.incr("systemMediaMetadataUpdate")
                    com.yagay.xhongguo.RuntimeStatus.report(context,"media_metadata")
                }
            }catch(e:Throwable) { LogUtil.warn("系统媒体: 更新媒体信息失败: "+e.message) }
            finally {
                UiWorkBudget.record("media-worker-metadata",started)
                handler.post {
                    if(session===media && metadataRequest==ticket) {
                        if(!success) { lastMetadataSignature=null;lastMetadataArt=null }
                        else if(validPublication(media,life)) {
                            if(!force) {
                                handler.removeCallbacks(delayedMetadataSync)
                                handler.postDelayed(delayedMetadataSync,850L)
                            }
                        }
                    }
                }
            }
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
        activity: Activity?, engine: Any, reason: String, includeUi: Boolean
    ): FullSeriesMediaInfo.Info {
        val resolved = MediaMetadataRepository.read(activity,engine,includeUi,
            videoContext.get(),controller.get(),layer.get())
        val isFullSeries = resolved.series
        val full = resolved.full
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
            coverArt = null
            currentArtworkUrl = null
            invalidateArtworkRequest()
            artworkRequestUrl = null
            artworkRequestedAt = 0L
            lastMetadataArt = null
            lastMetadataSignature = null
        }
        if (resolvedSeriesId != null) currentSeriesIdentity = resolvedSeriesId
        if (activity != null) currentMetadataPage =
            if (isFullSeries) "series" else "feed"
        if (artworkUrl != null) currentArtworkUrl = artworkUrl
        requestNativeArtwork(currentArtworkUrl, "unified:$reason")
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
        val identity = (activity?.javaClass?.simpleName ?: "?") + "|" +
            (title ?: "") + "|" + (episode ?: "")
        if (includeUi && (identity != lastVisibleInfoIdentity ||
            source != lastVisibleInfoSource)) {
            lastVisibleInfoIdentity = identity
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
                updateSessionMetadata()
                if (reportedCard) updateMediaNotification(knownPlaying)
            }
        }
        return full
    }

    private fun captureNativePlayEntity(reason: String) {
        if (!enabled || (!collectingPresentation && deferPresentation())) return
        val engine = videoEngine.get() ?: return
        val now = SystemClock.uptimeMillis()
        if (reason == "periodic" && now - lastNativeMetaProbeAt < 4000L &&
            lastSharedMediaRevision==MediaMetadataRepository.revision()) return
        lastNativeMetaProbeAt = now
        val activity = foregroundActivity.get()
        val videoId = try {
            engine.javaClass.getMethod("getVideoID").invoke(engine)?.toString()
                ?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) { null }
        if (videoId != null && currentEngineVideoIdentity != null &&
            videoId != currentEngineVideoIdentity) {
            val incomingSeries=MediaMetadataRepository.seriesId(NativePlaybackSession.owner() ?: activity,engine)
            val sameSeries=incomingSeries!=null && incomingSeries==currentSeriesIdentity
            episodeTitle = null
            if (!sameSeries) {
                seriesTitle = null
                coverArt = null
                currentArtworkUrl = null
                currentSeriesIdentity = null
            }
            invalidateArtworkRequest()
            artworkRequestUrl = null
            artworkRequestedAt = 0L
            durationMs = -1L
            positionMs = -1L
            bufferedMs = -1L
            lastMetadataArt = null
            lastMetadataSignature = null
            updateSessionMetadata(true)
            if (reportedCard) updateMediaNotification(knownPlaying)
            LogUtil.info("系统媒体: 同引擎切换视频 ID" +
                " sameSeries=$sameSeries posterRetained=" + (coverArt != null))
        }
        if (videoId != null) currentEngineVideoIdentity = videoId
        resolveCurrentMedia(activity, engine, "native:$reason",
            includeUi = reason != "periodic")
    }

    private fun captureVisibleMediaInfo(activity: Activity?) {
        if (!enabled || activity == null || deferPresentation()) return
        val engine = videoEngine.get() ?: return
        val isFullSeries = NativeBusinessResolver.page(activity, engine) ==
            NativeBusinessResolver.Page.SERIES
        if (!isFullSeries && !activity.hasWindowFocus()) return
        resolveCurrentMedia(activity, engine, "visible", includeUi = true)
    }

    private fun requestSeek(position: Long, reason: String) {
        PlaybackTimelineProvider.invalidate()
        if (!enabled || durationMs <= 0L) {
            LogUtil.warn("系统媒体: 进度跳转未启用（总时长未知）")
            return
        }
        val engine = videoEngine.get() ?: return
        val target = position.coerceIn(0L, durationMs).toInt()
        try {
            val method = engine.javaClass.methods.firstOrNull {
                it.name == "seekTo" && it.parameterCount == 2 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[1].isInterface
            } ?: engine.javaClass.methods.firstOrNull {
                it.name == "seekTo" && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            } ?: run {
                LogUtil.warn("系统媒体: TTVideoEngine 未找到可用的 seekTo")
                return
            }
            val arguments: Array<Any?> = if (method.parameterCount == 2) {
                val listenerType = method.parameterTypes[1]
                val listener = Proxy.newProxyInstance(
                    listenerType.classLoader, arrayOf(listenerType)
                ) { _, callback, args ->
                    if (callback.name == "onCompletion") {
                        LogUtil.info("系统媒体: 跳转完成 success=" +
                            args?.firstOrNull()?.toString())
                    }
                    null
                }
                arrayOf(target, listener)
            } else arrayOf(target)
            method.invoke(engine, *arguments)
            positionMs = target.toLong()
            updateSessionState(knownPlaying)
            handler.postDelayed({
                readCurrentTimeline()
                updateSessionState(knownPlaying)
            }, 350L)
            LogUtil.info("系统媒体: 系统进度跳转 reason=$reason posMs=$target")
            LogUtil.incr("systemMediaSeek")
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: 原生 seekTo 调用失败: " +
                e.javaClass.simpleName + ": " + e.message)
            LogUtil.incr("systemMediaSeekFailed")
        }
    }

    fun configure(ctx: Context, requested: Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val app=ctx.applicationContext
            handler.post { configure(app,requested) };return
        }
        val validTarget = ctx.packageName == TargetNames.CN_PACKAGE ||
            ctx.packageName == TargetNames.OVERSEA_PACKAGE
        val mainProcess = try { Application.getProcessName() == ctx.packageName }
            catch (_: Throwable) { true }
        val next = requested && validTarget && mainProcess
        if(!next) {
            if(enabled || session!=null || backgroundFlagApplied) {
                enabled=false
                stop()
            }
            return
        }
        val firstActivation = !enabled
        enabled = true
        appContext = ctx.applicationContext
        if (firstActivation) {
            LogUtil.info("系统媒体切集: EpisodeNavigator v4 已加载（diagnostic capability probe）")
        }
        // Do not advertise an active MediaSession before real playback is observed.
        // Home/splash startup is not evidence of a playing video.
        LogUtil.info("系统媒体: 启用原播放器探测; process=" +
            (try { Application.getProcessName() } catch (_: Throwable) { "unknown" }))
    }

    fun rememberController(candidate: Any?) {
        if (candidate?.javaClass?.name ==
            "com.ss.android.videoshop.controller.VideoController") {
            controller = WeakReference(candidate)
        }
    }

    fun rememberLayer(candidate: Any?) {
        if (candidate?.javaClass?.name ==
            "com.ss.android.videoshop.mediaview.LayerHostMediaLayout") {
            layer = WeakReference(candidate)
        }
    }

    fun rememberVideoContext(candidate: Any?) {
        if (candidate?.javaClass?.name ==
            "com.ss.android.videoshop.context.VideoContext") {
            videoContext = WeakReference(candidate)
        }
    }

    /**
     * 7.3.5.32 can use TTVideoEngine without triggering VideoContext's
     * onVideoPlay. Capture the real lower-level play/pause invocation, but
     * never confuse a hook *installation* with a runtime playback event.
     */
    fun onNativeEngineCommand(candidate: Any?, action: String) {
        if (!enabled || candidate == null || !NativePlaybackSession.isEngine(candidate))return
        if(action!="play" && videoEngine.get()!==candidate)return
        if(action=="play" || action=="stop" || action.startsWith("release")) {
            lateMetadataTasks.cancel();legacyStartTasks.cancel();legacyStartCandidate.clear()
        }
        presentationEpoch++
        nativeEventDepth++
        try { handleNativeEngineCommand(candidate,action) }
        finally { nativeEventDepth-- }
    }
    private fun handleNativeEngineCommand(candidate:Any,action:String) {
        if (action == "play") {
            if (videoEngine.get() !== candidate) {
                // Switching episodes can replace TTVideoEngine even within
                // the SAME drama. Preserve its official poster and title
                // until a native series ID actually changes.
                val activity = foregroundActivity.get()
                val incomingSeries=if(canDeferForeground())MediaMetadataRepository.boundSeriesId(candidate)
                    else MediaMetadataRepository.seriesId(NativePlaybackSession.owner() ?: activity,candidate)
                val sameSeries = incomingSeries != null &&
                    incomingSeries == currentSeriesIdentity
                durationMs = -1L
                positionMs = -1L
                bufferedMs = -1L
                actualPlaybackSpeed = 1f
                if (!sameSeries) {
                    seriesTitle = null
                    coverArt = null
                    currentArtworkUrl = null
                    currentSeriesIdentity = null
                }
                episodeTitle = null
                invalidateArtworkRequest()
                artworkRequestUrl = null
                artworkRequestedAt = 0L
                handler.removeCallbacks(delayedMetadataSync)
                metadataSyncGeneration++
                lastMetadataSignature = null
                lastMetadataArt = null
                lastProgressDiagnosticAt = 0L
                lastVisibleInfoAt = 0L
                lastVisibleInfoIdentity = ""
                lastVisibleInfoSource = ""
                currentEngineVideoIdentity = null
                lastNativeMetaProbeAt = 0L
                if (backgroundPauseGuardEngine.get() !== candidate) {
                    backgroundPauseGuardEngine.clear()
                    backgroundPauseGuardUntil = 0L
                    backgroundPauseSuppressed = 0
                }
                LogUtil.info("系统媒体: 原生播放器实例切换" +
                    " sameSeries=$sameSeries posterRetained=" + (coverArt != null))
            }
            videoEngine = WeakReference(candidate)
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
            NativeBusinessResolver.page(foregroundActivity.get(), candidate) != NativeBusinessResolver.Page.UNKNOWN) {
            lastLifecyclePauseAt = SystemClock.uptimeMillis()
            lastLifecyclePauseEngine = WeakReference(candidate)
            lastLifecyclePauseWasPlaying = knownPlaying
            LogUtil.info("系统媒体: 原生播放器生命周期暂停" +
                " page=" + (currentMetadataPage ?: "?") +
                " wasPlaying=" + lastLifecyclePauseWasPlaying)
        }
        if (action == "play") {
            lastLifecyclePauseWasPlaying = false
            onNativePlayback(true, "TTVideoEngine#play", candidate)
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
            lateMetadataTasks.postDelayed({
                if (enabled && videoEngine.get()===candidate &&
                    NativePlaybackSession.generation()==generation &&
                    foregroundActivity.get() === act && act != null &&
                    !act.isFinishing && act.hasWindowFocus())
                    captureVisibleMediaInfo(act)
            }, 850L)
        } else if (action == "pause" || action == "stop") {
            onNativePlayback(false, "TTVideoEngine#$action", candidate)
        } else if (action.startsWith("release") && videoEngine.get() === candidate) {
            videoEngine.clear()
            onNativePlayback(false, "TTVideoEngine#$action", null)
        }
    }

    /**
     * A VideoContext's lifecycle hooks fire in this app but its onVideoPlay
     * callbacks do not. Query the *existing* context from the active Activity,
     * without creating an independent decoder or invoking play().
     */
    fun discoverPlayingVideo(activity: Activity?, reason: String) {
        if (!enabled || activity == null) return
        if (activity.packageName != appContext?.packageName) return
        val now = SystemClock.uptimeMillis()
        if (reason == "periodic" && now - lastDiscoveryAt < 900L) return
        lastDiscoveryAt = now
        val candidate = try {
            val c = Class.forName("com.ss.android.videoshop.context.VideoContext",
                false, activity.classLoader)
            val resumed = try {
                c.getMethod("getResumedVideoContext").invoke(null)
            } catch (_: Throwable) { null }
            resumed ?: c.getMethod("getVideoContext", Context::class.java)
                .invoke(null, activity)
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: 取得原生 VideoContext 失败: " +
                e.javaClass.simpleName + ": " + e.message)
            null
        }
        if (candidate != null) {
            rememberVideoContext(candidate)
            val playEntity = try {
                ContractResolver.legacyValue(candidate,"getPlayEntity")
            } catch (_: Throwable) { null }
            NativePlayEntityInfo.remember(playEntity)
            val playing = nativeIsPlaying(candidate)
            val boundLayer = try {
                ContractResolver.legacyValue(candidate,"getLayerHostMediaLayout")
            } catch (_: Throwable) { null }
            if (boundLayer != null) {
                rememberLayer(boundLayer)
                val boundEntity = try {
                    ContractResolver.legacyValue(boundLayer,"getBindPlayEntity")
                } catch (_: Throwable) { null }
                NativePlayEntityInfo.remember(boundEntity)
            }
            captureNativePlayEntity("context-discovery")
            LogUtil.info("系统媒体: 播放器快照 $reason context=" +
                candidate.javaClass.simpleName + " isPlaying=" +
                (playing?.toString() ?: "unknown") + " layer=" +
                (boundLayer?.javaClass?.simpleName ?: "null") +
                " nativeEngineRecent=" + (now - lastNativeEngineAt < 30_000L))
            LogUtil.incr("systemMediaContextProbe")
            if (playing == true) onNativePlayback(true, "VideoContext#probe:$reason",
                candidate)
        } else {
            LogUtil.info("系统媒体: 播放器快照 $reason VideoContext=null" +
                " engine=" + (videoEngine.get()?.javaClass?.simpleName ?: "null"))
            LogUtil.incr("systemMediaContextMissing")
        }
    }

    private data class BackgroundEvidence(val owner:WeakReference<Activity>,val playerPage:Boolean,val wasPlaying:Boolean)
    private var pendingBackground:BackgroundEvidence?=null
    fun onActivityPaused(activity: Activity?) {
        if (!enabled || activity == null) return
        if (activity.packageName != appContext?.packageName) return
        val isPlayerActivity = NativeBusinessResolver.page(activity, videoEngine.get()) !=
            NativeBusinessResolver.Page.UNKNOWN
        if (isPlayerActivity) lastPlayerActivityPauseAt = SystemClock.uptimeMillis()
        discoverPlayingVideo(activity, "beforeActivityPause")
        captureVisibleMediaInfo(activity)
        val name = activity.javaClass.simpleName
        val isPlayerPage = isPlayerActivity
        val recentUserLeave = isPlayerPage &&
            SystemClock.uptimeMillis() - lastUserLeaveAt in 0L..3000L &&
            lastUserLeaveWasPlaying &&
            lastUserLeaveEngine.get() === videoEngine.get()
        val wasPlayingBeforePause = knownPlaying || recentUserLeave
        LogUtil.info("系统媒体: Activity.onPause $name knownPlaying=$knownPlaying" +
            " recentUserLeave=$recentUserLeave")
        pendingBackground=BackgroundEvidence(WeakReference(activity),isPlayerPage,wasPlayingBeforePause)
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
        pendingBackground=null
        if(!enabled || foregroundActivity.get()!==activity || AudioFocusCoordinator.interrupted())return
        val isPlayerPage=evidence.playerPage
        val wasPlayingBeforePause=evidence.wasPlaying
        val name=activity.javaClass.simpleName
        val isBackground=true
        LogUtil.info("系统媒体: 统一后台确认 importance=$importance activity=$name")
        run {
                val recentPause = SystemClock.uptimeMillis() - lastLifecyclePauseAt in 0L..1900L
                val sameEngine = lastLifecyclePauseEngine.get() === videoEngine.get() &&
                    videoEngine.get() != null
                val shouldRecoverCurrent = isPlayerPage && wasPlayingBeforePause &&
                    !knownPlaying && lastLifecyclePauseWasPlaying &&
                    recentPause && sameEngine && !userCommandInProgress
                if (shouldRecoverCurrent) {
                    LogUtil.warn("系统媒体: 后台检测晚于原生 pause，恢复当前播放器" +
                        " page=$name elapsedMs=" +
                        (SystemClock.uptimeMillis() - lastLifecyclePauseAt))
                    LogUtil.incr("systemMediaNativeBackgroundRecovery")
                    // Genuine process background confirmed; this is not an
                    // in-app navigation to fullscreen/series Activities.
                    requestedBackgroundPlayback = true
                    leaveAt = SystemClock.uptimeMillis()
                    resumeAttempts = 0
                    backgroundResumeBudget = 0 // one explicit recovery, no retry
                    backgroundPauseGuardEngine = WeakReference(videoEngine.get())
                    backgroundPauseGuardUntil = leaveAt + 10L * 60_000L
                    backgroundPauseSuppressed = 0
                    setNativeBackgroundAllowance(true)
                    LogUtil.info("系统媒体: 当前播放器只恢复一次，后续生命周期 pause" +
                        " 将针对同一引擎阻止；用户暂停仍允许")
                    requestTransport(true, "native-background-recovery")
                    lastLifecyclePauseWasPlaying = false
                } else {
                    onBackgroundTransition(activity, "Activity.onPause")
                    LogUtil.info("系统媒体: 后台恢复判定 background=$isBackground" +
                        " playerPage=$isPlayerPage wasPlaying=$wasPlayingBeforePause" +
                        " knownPlaying=$knownPlaying recentPause=$recentPause" +
                        " sameEngine=$sameEngine")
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
        requestedBackgroundPlayback = true
        leaveAt = SystemClock.uptimeMillis()
        resumeAttempts = 0
        backgroundResumeBudget = 1
        captureVisibleMediaInfo(activity)
        readCurrentTimeline()
        setNativeBackgroundAllowance(true)
        updateMediaNotification(true)
        LogUtil.info("系统媒体: $reason 后台媒体已激活，native=" +
            (native?.toString() ?: "?"))
        LogUtil.incr("systemMediaEnterBackground")
    }

    /** Called by the exact public VideoShop callbacks, not by obfuscated holder IDs. */
    fun onNativeVideoEvent(candidate: Any?, event: String, expectedPlaying: Boolean?) {
        if (!enabled || candidate == null) return
        val active = NativePlaybackSession.engine()
        if (active != null && !NativePlaybackSession.matches(candidate, active)) return
        rememberVideoContext(candidate)
        rememberLayer(candidate)
        rememberController(candidate)
        val playing = nativeIsPlaying(candidate)
        val effective = playing ?: expectedPlaying
        LogUtil.info("系统媒体: VideoShop事件 $event class=" +
            candidate.javaClass.simpleName + " isPlaying=" + (playing?.toString() ?: "?"))
        LogUtil.incr("systemMediaNativeEvent")
        if (effective != null) onNativePlayback(effective, event, candidate)
    }

    fun onNativeVideoStart(candidate: Any?, reason: String) {
        if (!enabled || candidate == null) return
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val weak=WeakReference(candidate)
            handler.post { weak.get()?.let { onNativeVideoStart(it,reason) } }
            return
        }
        rememberVideoContext(candidate)
        rememberController(candidate)
        rememberLayer(candidate)
        val active=NativePlaybackSession.engine()
        if(active!=null && NativePlaybackSession.matches(candidate,active) &&
            NativePlaybackSession.confirmedPlaying(active) && videoEngine.get()===active && knownPlaying)return
        if(legacyStartCandidate.get()===candidate)return
        legacyStartTasks.cancel()
        legacyStartCandidate=WeakReference(candidate)
        // Keep the legacy verification path for an unconfirmed engine.
        for(delay in longArrayOf(160L,650L)) {
            legacyStartTasks.postDelayed({
                if(delay==650L)legacyStartCandidate.clear()
                if (!enabled) return@postDelayed
                val active = NativePlaybackSession.engine()
                if (active != null && !NativePlaybackSession.matches(candidate, active)) return@postDelayed
                val actual = nativeIsPlaying(candidate)
                LogUtil.info("系统媒体: 原生播放探测 $reason delay=$delay" +
                    " isPlaying=" + (actual?.toString() ?: "unknown"))
                if (actual == true) onNativePlayback(true, reason, candidate)
            }, delay)
        }
    }

    private fun nativeIsPlaying(candidate: Any?): Boolean? {
        if (candidate == null) return null
        if (NativePlaybackSession.isEngine(candidate))
            return when (NativePlaybackSession.state(candidate)) {
                1 -> true
                0, 2, 3 -> false
                else -> null
            }
        val obj = if (candidate.javaClass.name ==
            "com.ss.android.videoshop.mediaview.LayerHostMediaLayout") {
            try {
                val ctx = appContext ?: return null
                candidate.javaClass.getMethod("getVideoContext", Context::class.java)
                    .invoke(candidate, ctx) ?: candidate
            } catch (_: Throwable) { candidate }
        } else candidate
        return ContractResolver.legacyValue(obj,"isPlaying") as? Boolean
    }

    private fun activeNativePlayer(): Any? {
        NativePlaybackSession.engine()?.let { return it }
        for (c in listOf(videoContext.get(), controller.get(), layer.get())) {
            if (nativeIsPlaying(c) == true) return c
        }
        return videoContext.get() ?: controller.get() ?: layer.get() ?: videoEngine.get()
    }

    private fun setNativeBackgroundAllowance(allow: Boolean) {
        val host = layer.get() ?: try {
            videoContext.get()?.javaClass?.getMethod("getLayerHostMediaLayout")
                ?.invoke(videoContext.get())
        } catch (_: Throwable) { null } ?: return
        try {
            val method = host.javaClass.getMethod("setCanPlayBackground",
                Boolean::class.javaPrimitiveType)
            settingBackgroundInternally = true
            try {
                method.invoke(host, allow)
            } finally { settingBackgroundInternally = false }
            backgroundFlagApplied = allow
            LogUtil.info("系统媒体: 原生 setCanPlayBackground($allow) 已调用" +
                " original=" + (originalBackgroundFlag?.toString() ?: "not observed"))
            LogUtil.incr("systemMediaNativeBackgroundFlag")
        } catch (e: Throwable) {
            settingBackgroundInternally = false
            LogUtil.warn("系统媒体: 原生后台播放开关不可用: " +
                e.javaClass.simpleName + ": " + e.message)
        }
    }

    fun onNativePlayback(playing: Boolean, source: String, candidate: Any? = null) {
        if(!enabled)return
        nativeEventDepth++
        try { handleNativePlayback(playing,source,candidate) }
        finally { nativeEventDepth-- }
    }
    private fun handleNativePlayback(playing:Boolean,source:String,candidate:Any?) {
        val confirmed = NativePlaybackSession.engine()
        if (confirmed != null && candidate != null &&
            !NativePlaybackSession.matches(candidate, confirmed)) return
        if (candidate != null) {
            rememberVideoContext(candidate)
            rememberController(candidate)
            rememberLayer(candidate)
        }
        // Full-series versions sometimes signal pause through VideoShop
        // instead of TTVideoEngine.pause. Record the same verified candidate
        // only around a real Activity leave/pause, never for user media actions.
        if (!playing && knownPlaying && !userCommandInProgress &&
            PlaybackCoordinator.permitsAutomaticPlayback() &&
            videoEngine.get() != null &&
            (SystemClock.uptimeMillis() - lastPlayerActivityPauseAt in 0L..1500L ||
             SystemClock.uptimeMillis() - lastUserLeaveAt in 0L..1500L)) {
            lastLifecyclePauseAt = SystemClock.uptimeMillis()
            lastLifecyclePauseEngine = WeakReference(videoEngine.get())
            lastLifecyclePauseWasPlaying = true
            LogUtil.info("系统媒体: 已记录原生播放器暂停事件 source=$source" +
                " page=" + (currentMetadataPage ?: "?"))
        }
        val stateChanged = knownPlaying != playing
        if(stateChanged)presentationEpoch++
        knownPlaying = playing
        if (playing) EpisodeNavigator.onNativePlayback(
            foregroundActivity.get(), videoEngine.get(), true)
        if (playing) {
            scheduleTimelinePoll(900L)
            if (!requestedBackgroundPlayback) resumeAttempts = 0
            // Do not expire background mode after 30 seconds of successful
            // playback. The callback is the live player, not a new session.
            if (stateChanged || !reportedCard) updateMediaNotification(true)
        } else {
            if(!deferPresentation()) {
                readCurrentTimeline()
                updateSessionMetadata()
                updateSessionState(false)
            }
            lastPauseAt = SystemClock.uptimeMillis()
            if (requestedBackgroundPlayback && backgroundResumeBudget > 0 &&
                !AudioFocusCoordinator.interrupted() &&
                lastPauseAt - leaveAt in 0L..4000L &&
                !userCommandInProgress && backgroundPauseGuardEngine.get() == null) {
                backgroundResumeBudget--
                resumeAttempts++
                LogUtil.warn("系统媒体: 后台暂停，单次恢复尝试 #" + resumeAttempts)
                handler.postDelayed({
                    if (enabled && requestedBackgroundPlayback && !knownPlaying &&
                        !AudioFocusCoordinator.interrupted() &&
                        backgroundPauseGuardEngine.get() == null) {
                        requestTransport(true, "background-auto-resume")
                    }
                }, 350L)
            } else if (requestedBackgroundPlayback && !userCommandInProgress &&
                backgroundPauseGuardEngine.get() != null) {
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
        discoverPlayingVideo(activity, "onUserLeaveHint")
        val nativePlaying = nativeIsPlaying(activeNativePlayer())
        LogUtil.info("系统媒体: onUserLeaveHint activity=" +
            activity.javaClass.simpleName + " knownPlaying=$knownPlaying" +
            " nativePlaying=" + (nativePlaying?.toString() ?: "?"))
        if (!knownPlaying && nativePlaying != true) return
        // Identical for home and full-series: user-leave hints can also fire
        // for in-app navigation. Defer until the process actually backgrounds.
        lastUserLeaveAt = SystemClock.uptimeMillis()
        lastUserLeaveWasPlaying = true
        lastUserLeaveEngine = WeakReference(videoEngine.get())
        LogUtil.info("系统媒体: 页面离开事件已记录，等待真实后台确认" +
            " page=" + activity.javaClass.simpleName)
    }

    fun onActivityResumed(activity: Activity?, preserveBackground: Boolean = false) {
        if (!enabled || activity == null ||
            !activity.javaClass.name.startsWith("com.dragon.read.")) return
        foregroundActivity = WeakReference(activity)
        pendingBackground=null
        lastPlayerActivityPauseAt = 0L
        if (!preserveBackground) {
            lastUserLeaveAt = 0L
            lastUserLeaveWasPlaying = false
            lastUserLeaveEngine.clear()
            if (backgroundPauseGuardEngine.get() != null) {
                backgroundPauseGuardEngine.clear()
                backgroundPauseGuardUntil = 0L
                backgroundPauseSuppressed = 0
                backgroundResumeBudget = 0
                LogUtil.info("系统媒体: 红果恢复前台，解除当前播放器暂停保护")
            }
        } else {
            LogUtil.info("系统媒体: 后台原生全集 Activity.onResume" +
                " 并非用户返回前台，保留后台媒体状态和暂停保护")
            LogUtil.incr("systemMediaSeriesBackgroundResumePreserved")
        }
        for (delay in longArrayOf(650L, 2100L)) {
            handler.postDelayed({
                if (enabled && foregroundActivity.get() === activity && !activity.isFinishing)
                    captureVisibleMediaInfo(activity)
            }, delay)
        }
        // A running TTVideoEngine/VideoContext can start before the Activity
        // reaches onResume; inspect again after its UI and video surface attach.
        for (delay in longArrayOf(500L, 1700L, 3800L)) {
            handler.postDelayed({
                if (enabled && foregroundActivity.get() === activity &&
                    !activity.isFinishing) discoverPlayingVideo(activity, "periodic")
            }, delay)
        }
        if (requestedBackgroundPlayback && !preserveBackground) {
            LogUtil.info("系统媒体: 返回红果，结束后台暂停保护")
            requestedBackgroundPlayback = false
            leaveAt = 0L
            resumeAttempts = 0
            if (backgroundFlagApplied && originalBackgroundFlag != null)
                setNativeBackgroundAllowance(originalBackgroundFlag == true)
            backgroundFlagApplied = false
        }
    }

    /**
     * Intercept only a *no-argument native pause* on the known video controller
     * during the few seconds after the user pressed Home. Explicit media-card
     * pause is never blocked, nor is regular foreground/user pause.
     */
    fun shouldSuppressLifecyclePause(candidate: Any?,stack:Array<StackTraceElement>?=null): Boolean {
        if (!enabled || candidate == null || userCommandInProgress ||
            AudioFocusCoordinator.blocksPauseProtection(stack) ||
            !requestedBackgroundPlayback || !knownPlaying) return false
        val now = SystemClock.uptimeMillis()
        if (now - leaveAt !in 0L..BACKGROUND_PAUSE_GUARD_MS) return false
        val active = controller.get()
        val context = videoContext.get()
        if (candidate !== active && candidate !== context) return false
        LogUtil.info("系统媒体: 忽略后台切换引发的 " +
            candidate.javaClass.simpleName + ".pause")
        LogUtil.incr("systemMediaLifecyclePauseGuard")
        return true
    }

    fun onActivityDestroyed(activity: Activity?) {
        if (activity == null || !enabled) return
        if (activity.isFinishing && requestedBackgroundPlayback &&
            activity.javaClass.name.contains("ShortSeries")) {
            requestedBackgroundPlayback = false
            LogUtil.warn("系统媒体: 全集 Activity 已销毁，原播放器可能已释放")
        }
    }

    private fun ensureSession() {
        if (!enabled || session != null) return
        val ctx = appContext ?: return
        try {
            val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE)
                as? NotificationManager ?: return
            notificationManager = manager
            LogUtil.info("系统媒体: 红果通知权限=" +
                (if (manager.areNotificationsEnabled()) "已允许" else "未允许") +
                " SDK=" + Build.VERSION.SDK_INT)
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "红果后台媒体播放",
                        NotificationManager.IMPORTANCE_LOW).apply {
                        description = "系统媒体播放控制"
                        setShowBadge(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                )
            }
            val media = MediaSession(ctx, "XhongguoVideo")
            media.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            media.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    handler.post { requestTransport(true, "system-control") }
                }
                override fun onPause() {
                    handler.post { requestTransport(false, "system-control") }
                }
                override fun onStop() {
                    handler.post { requestTransport(false, "system-stop") }
                }
                override fun onSeekTo(pos: Long) {
                    handler.post { requestSeek(pos, "system-seek") }
                }
                override fun onSkipToPrevious() {
                    handler.post { requestEpisode(-1, "media-session") }
                }
                override fun onSkipToNext() {
                    handler.post { requestEpisode(1, "media-session") }
                }
            }, handler)
            launchIntent(ctx)?.let { intent ->
                media.setSessionActivity(
                    PendingIntent.getActivity(ctx, 790113, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
            }
            media.setActive(true)
            session = media
            installActionReceiver(ctx)
            updateSessionMetadata(true)
            updateSessionState(knownPlaying)
            LogUtil.info("系统媒体: Android MediaSession 已初始化")
            LogUtil.incr("systemMediaSessionCreated")
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: 创建 MediaSession 失败: " +
                e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun launchIntent(ctx: Context): Intent? =
        try {
            ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.apply {
                // Return to the existing playback task; CLEAR_TOP could
                // destroy the active full-series Activity and stop the video.
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("xhongguo_return_to_video", true)
            }
        } catch (_: Throwable) { null }

    private fun installActionReceiver(ctx: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    TOGGLE_ACTION -> requestTransport(!knownPlaying, "notification-action")
                    PREVIOUS_ACTION -> requestEpisode(-1, "notification-action")
                    NEXT_ACTION -> requestEpisode(1, "notification-action")
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(r, IntentFilter(TOGGLE_ACTION).apply {
                    addAction(PREVIOUS_ACTION)
                    addAction(NEXT_ACTION)
                }, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(r, IntentFilter(TOGGLE_ACTION).apply {
                    addAction(PREVIOUS_ACTION)
                    addAction(NEXT_ACTION)
                })
            }
            receiver = r
        } catch (e: Throwable) {
            LogUtil.warn("系统媒体: 注册通知按键失败 " + e.message)
        }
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
        val confirmed = NativePlaybackSession.engine()
        if (confirmed != null) return NativePlaybackSession.currentFor(activity)
        return videoEngine.get()
    }

    internal fun userTransportActive(): Boolean = userCommandInProgress

    internal fun audioFocusEngine(): Any? = PlaybackTransport.current()
    // Compatibility discovery fallback, only consulted if neither the
    // verified manager nor confirmed session supplies an engine.
    internal fun legacyTransportCandidate(): Any? =
        videoEngine.get()

    internal fun onAudioInterruption(reason: String) {
        if (!enabled) return
        backgroundPauseGuardEngine.clear()
        backgroundPauseGuardUntil = 0L
        backgroundResumeBudget = 0
        requestedBackgroundPlayback = false
        lastLifecyclePauseWasPlaying = false
        lastLifecyclePauseEngine.clear()
        lastUserLeaveWasPlaying = false
        lastUserLeaveEngine.clear()
        EpisodeNavigator.reset()
        val target = audioFocusEngine()
        // The independent coordinator owns native pause and confirmation.
        if (target != null && !NativePlaybackSession.playing(target) && knownPlaying)
            onNativePlayback(false, "audio-interruption:$reason", target)
        LogUtil.info("系统媒体: 音频中断已取消后台保活和自动恢复 reason=$reason")
    }

    internal fun resumeAfterAudioFocus(target: Any) {
        if (enabled && audioFocusEngine() === target && !AudioFocusCoordinator.interrupted() &&
            !NativePlaybackSession.playing(target))
            requestTransport(true, "audio-focus-restored")
    }

    private fun requestTransport(play: Boolean, reason: String) {
        if (!enabled) return
        val explicit = reason.startsWith("system") || reason == "notification-action"
        val target = PlaybackTransport.current() ?: return
        if (!play && explicit) {
            backgroundPauseGuardEngine.clear()
            backgroundPauseGuardUntil = 0L
            backgroundResumeBudget = 0
            requestedBackgroundPlayback = false
        }
        userCommandInProgress = true
        try {
            val sent = if (explicit) PlaybackTransport.user(target,play,PlaybackTransport.Reason.MEDIA)
                else PlaybackTransport.send(target,play,PlaybackTransport.Reason.RECOVERY)
            if (!sent) { LogUtil.incr("systemMediaControlUnavailable"); return }
            if (!play) requestedBackgroundPlayback = false
            nativeIsPlaying(target)?.let { knownPlaying = it; updateMediaNotification(it) }
            handler.postDelayed({
                if (PlaybackTransport.current() === target)
                    nativeIsPlaying(target)?.let { onNativePlayback(it,"transport-confirm:$reason",target) }
            },280L)
            LogUtil.incr("systemMediaControl")
        } finally { userCommandInProgress = false }
    }

    private fun updateSessionState(playing: Boolean,controls:EpisodeNavigator.Controls?=null) {
        if(deferPresentation())return
        val media = session ?: return
        try {
            val canSeek = durationMs > 0L && positionMs >= 0L &&
                videoEngine.get() != null
            var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
            if (canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO
            val episode = controls ?: PlaybackDisplaySnapshot.controls(foregroundActivity.get(),PlaybackTransport.current())
            if (episode.previous)
                actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            if (episode.next)
                actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
            val builder = PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    if (positionMs >= 0L) positionMs
                        else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (playing) actualPlaybackSpeed else 0f,
                    SystemClock.elapsedRealtime()
                )
            if (bufferedMs >= 0L) builder.setBufferedPosition(bufferedMs)
            val state=builder.build()
            val life=publicationLife.get()
            val epoch=presentationEpoch
            publication.offer(publisher,LatestMediaPublication.Slot.STATE) {
                if(!validPublication(media,life) || presentationEpoch!=epoch)return@offer
                val started=SystemClock.uptimeMillis()
                try { media.setPlaybackState(state) }
                catch(e:Throwable) { LogUtil.warn("系统媒体: PlaybackState 更新失败: "+e.message) }
                finally { UiWorkBudget.record("media-worker-state",started) }
            }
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
        val title=seriesTitle ?: "红果短剧"
        val subtitle=episodeTitle ?: if(playing)"正在播放 · 点击返回红果" else "已暂停 · 点击返回红果"
        val artwork=coverArt
        val token=media.sessionToken
        val life=publicationLife.get()
        val epoch=presentationEpoch
        notificationRequested=true
        val content=CardContent(life,epoch,title,subtitle,artwork,playing,episode.previous,episode.next)
        publication.offer(publisher,LatestMediaPublication.Slot.NOTIFICATION) {
            if(!validPublication(media,life) || presentationEpoch!=epoch)return@offer
            val started=SystemClock.uptimeMillis()
            if(recentCards.matches(content,started))return@offer
            try {
            val action = Intent(TOGGLE_ACTION).setPackage(ctx.packageName)
            val toggleIntent = PendingIntent.getBroadcast(ctx, 790114, action,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val icon = if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            val notification = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setOnlyAlertOnce(true)
                .setOngoing(playing)
                .setShowWhen(false)
                .setContentIntent(
                    PendingIntent.getActivity(ctx, 790115,
                        launchIntent(ctx) ?: Intent(Intent.ACTION_MAIN)
                            .setPackage(ctx.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
                .apply {
                    val actionIndices = ArrayList<Int>()
                    var actionNumber = 0
                    if (episode.previous) {
                        val prev = PendingIntent.getBroadcast(ctx, 790116,
                            Intent(PREVIOUS_ACTION).setPackage(ctx.packageName),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        addAction(Notification.Action.Builder(
                            android.R.drawable.ic_media_previous, "上一集", prev).build())
                        actionIndices.add(actionNumber++)
                    }
                    addAction(Notification.Action.Builder(
                        icon, if (playing) "暂停" else "播放", toggleIntent).build())
                    actionIndices.add(actionNumber++)
                    if (episode.next) {
                        val next = PendingIntent.getBroadcast(ctx, 790117,
                            Intent(NEXT_ACTION).setPackage(ctx.packageName),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        addAction(Notification.Action.Builder(
                            android.R.drawable.ic_media_next, "下一集", next).build())
                        actionIndices.add(actionNumber++)
                    }
                    setStyle(Notification.MediaStyle()
                        .setMediaSession(token)
                        .setShowActionsInCompactView(*actionIndices.toIntArray()))
                }
                .apply {
                    // Fallback for older/expanded notifications; Android 13+
                    // media cards use ART/DISPLAY_ICON in MediaMetadata.
                    artwork?.let { art ->
                        if (!art.isRecycled) setLargeIcon(art)
                    }
                }
                .build()
            if(!validPublication(media,life) || presentationEpoch!=epoch)return@offer
            manager.notify(NOTIFICATION_ID, notification)
            recentCards.published(content,SystemClock.uptimeMillis())
            handler.post {
                if(validPublication(media,life) && presentationEpoch==epoch && !reportedCard) {
                    reportedCard=true
                    LogUtil.info("系统媒体: MediaStyle 通知已发布 | pkg="+ctx.packageName+" worker=true")
                    LogUtil.incr("systemMediaNotificationPosted")
                }
            }
            } catch (e: Throwable) {
                LogUtil.warn("系统媒体: 通知发布失败（检查红果通知权限）: " +
                    e.javaClass.simpleName + ": " + e.message)
                LogUtil.incr("systemMediaNotificationFailed")
            } finally { UiWorkBudget.record("media-worker-notification",started) }
        }
    }

    fun stop() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { handler.post { stop() };return }
        pendingBackground=null
        lateMetadataTasks.cancel();legacyStartTasks.cancel();legacyStartCandidate.clear()
        pendingPresentation?.let(handler::removeCallbacks)
        pendingPresentation=null
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MEDIA_PRESENTATION)
        presentationQueued=false
        presentationEpoch++;presentationPhase=0;capturedEpoch=-1L
        if (backgroundFlagApplied && originalBackgroundFlag != null) {
            setNativeBackgroundAllowance(originalBackgroundFlag == true)
        }
        backgroundFlagApplied = false
        requestedBackgroundPlayback = false
        leaveAt = 0L
        resumeAttempts = 0
        knownPlaying = false
        reportedCard = false
        notificationRequested=false
        metadataRequest++
        lastEpisodeControls = EpisodeNavigator.Controls()
        EpisodeNavigator.reset()
        val retired=session
        val manager=notificationManager
        publicationLife.incrementAndGet()
        session=null
        notificationManager=null
        lastMetadataQueuedEpoch=-1L
        if(retired!=null || manager!=null) {
            publication.clear(publisher)
            // Retirement follows any in-flight publish on the same worker.
            // New-session jobs are enqueued after this retirement.
            publisher.post {
                recentCards.clear()
                runCatching { manager?.cancel(NOTIFICATION_ID) }
                runCatching { retired?.isActive=false;retired?.release() }
            }
        }
        receiver?.let {
            try { appContext?.unregisterReceiver(it) } catch (_: Throwable) {}
        }
        receiver = null
        handler.removeCallbacks(timelineTicker)
        if(Looper.myLooper()==Looper.getMainLooper())RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MEDIA_TICK)
        handler.removeCallbacks(delayedMetadataSync)
        progressPolling = false
        lastSharedMediaRevision=-1L
        lastSharedBusinessId=null
        durationMs = -1L
        positionMs = -1L
        bufferedMs = -1L
        actualPlaybackSpeed = 1f
        seriesTitle = null
        episodeTitle = null
        currentSeriesIdentity = null
        currentMetadataPage = null
        coverArt = null
        currentArtworkUrl = null
        invalidateArtworkRequest()
        artworkRequestUrl = null
        artworkRequestedAt = 0L
        lastMetadataSignature = null
        lastMetadataArt = null
        lastLifecyclePauseAt = 0L
        lastPlayerActivityPauseAt = 0L
        lastLifecyclePauseWasPlaying = false
        lastUserLeaveAt = 0L
        lastUserLeaveWasPlaying = false
        lastUserLeaveEngine.clear()
        backgroundResumeBudget = 0
        backgroundPauseGuardEngine.clear()
        backgroundPauseGuardUntil = 0L
        backgroundPauseSuppressed = 0
        lastLifecyclePauseEngine.clear()
        lastVisibleInfoAt = 0L
        lastVisibleInfoIdentity = ""
        lastVisibleInfoSource = ""
        currentEngineVideoIdentity = null
        lastNativeMetaProbeAt = 0L
        controller.clear()
        layer.clear()
        videoContext.clear()
        videoEngine.clear()
        foregroundActivity.clear()
        HomeFeedMediaInfo.clearSnapshot()
        artworkFailedUrl = null
        artworkFailedAt = 0L
        originalBackgroundFlag = null
        originalBackgroundHost.clear()
    }
}
