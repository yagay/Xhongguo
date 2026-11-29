package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook

/**
 * Audio interruption wins over every module-owned keep-playing policy.
 * Observe real media focus requests, never replace native listeners.
 * A single supplementary focus request is made only while a confirmed
 * player is foreground and no native media focus request was observed.
 */
internal object AudioFocusCoordinator {
    private val main = Handler(Looper.getMainLooper())
    private val focusRetries=EpochTaskGroup(main)
    private val interruptionTasks=EpochTaskGroup(main)
    private val externalResumeTasks=EpochTaskGroup(main)
    private val pauseReleaseTasks=EpochTaskGroup(main)
    @Volatile private var enabled = false
    @Volatile private var pauseFocus = true
    @Volatile private var pauseCall = true
    @Volatile private var autoResume = false
    @Volatile private var resumeCalls = true
    @Volatile private var pauseDuck = false
    @Volatile private var externalEnabled = false
    @Volatile private var externalActive = false
        set(value) {
            field = value
            PlaybackCoordinator.gate.set(PlaybackGate.Blocker.EXTERNAL, value && enabled)
        }
    @Volatile private var resumeExternal = true
    private var externalResumeDelayMs = 1000L
    private var externalResumeTicket: ResumeTicket? = null
    private var recentFocusTicket: ResumeTicket? = null
    private var recentFocusAt = 0L
    private var externalQuietSince = 0L
    private var externalResumeGeneration = 0L
    private var externalResumePending = false
    private var externalResumeAttempts = 0
    private var externalReceiver: BroadcastReceiver? = null
    private var externalContext: Context? = null
    private var externalSignalAt = 0L
    private var externalRawActive = false
    private var externalSignalGeneration = 0L
    private var lastExternalDiagnosticAt = 0L
    private var lastConfiguration = ""
    private var lastIgnoredFocusAt = 0L
    private var retryGeneration = 0L
    private var interruptionGeneration = 0L
    private fun advanceRetry():Long { focusRetries.cancel();return ++retryGeneration }
    private fun advanceInterruption():Long { interruptionTasks.cancel();return ++interruptionGeneration }
    private var permanentlyInterrupted = false
    @Volatile private var focusOwnerObserved = false
    private var resumeAuthorized = false
    @Volatile private var focusLost = false
        set(value) {
            field = value
            PlaybackCoordinator.gate.set(PlaybackGate.Blocker.FOCUS, value && enabled)
        }
    @Volatile private var callActive = false
        set(value) {
            field = value
            PlaybackCoordinator.gate.set(PlaybackGate.Blocker.CALL, value && enabled)
        }
    @Volatile private var manualHold = false
        set(value) {
            field = value
            PlaybackCoordinator.gate.set(PlaybackGate.Blocker.HOLD, value && enabled)
        }
    @Volatile private var manager: AudioManager? = null
    private var modeRegistration: Any? = null
    @Volatile private var own: AudioFocusRequest? = null
    // Keep the granted request alive until abandon/replacement; weak references can
    // disappear while AudioService still owns this client.
    @Volatile private var nativeRequest: Any? = null
    @Volatile private var nativeListener: Any? = null
    private val focusLock = Any()
    private val grantedClients = LinkedHashMap<Any, Pair<Any?, Int>>()
    @Volatile private var nativeLegacyGain = AudioManager.AUDIOFOCUS_GAIN
    private val builderListeners = WeakHashMap<Any, WeakReference<Any>>()
    private val requestListeners = WeakHashMap<Any, WeakReference<Any>>()
    private val hooked = HashSet<Method>()
    private val internalRequest = ThreadLocal<Boolean>()
    private var lastRequestEngine = WeakReference<Any>(null)
    private var lastRequestVideo: String? = null
    private data class ResumeTicket(val engine: WeakReference<Any>, val video: String?, val epoch: Long,
        val userEpoch: Long = PlaybackCoordinator.gate.epoch())
    @Volatile private var ticket: ResumeTicket? = null

    fun configure(ctx: Context, active: Boolean, focus: Boolean, calls: Boolean, resume: Boolean,
                  callResume: Boolean, duck: Boolean, external: Boolean,
                  externalResume: Boolean, externalDelayMs: Int) {
        val primary = runCatching { Application.getProcessName() == ctx.packageName }.getOrDefault(false)
        val task = Runnable {
            enabled = active && primary && (focus || calls || external)
            pauseFocus = focus
            pauseCall = calls
            autoResume = resume
            resumeCalls = callResume
            pauseDuck = duck
            externalEnabled = enabled && external
            resumeExternal = externalResume
            externalResumeDelayMs = externalDelayMs.coerceIn(1000, 10000).toLong()
            if (!externalEnabled || !resumeExternal) cancelExternalResume("settings-disabled")
            val configuration = "enabled=$enabled primary=$primary focus=$pauseFocus calls=$pauseCall" +
                " external=$externalEnabled autoResume=$autoResume callResume=$resumeCalls duck=$pauseDuck" +
                " externalResume=$resumeExternal externalDelayMs=$externalResumeDelayMs"
            if (configuration != lastConfiguration) {
                lastConfiguration = configuration
                LogUtil.info("音频协调: 实际配置 $configuration")
            }
            configureExternal(ctx.applicationContext)
            if (!enabled) {
                pauseReleaseTasks.cancel()
                releaseOwn()
                unregisterMode()
                focusLost = false
                callActive = false
                manualHold = false
                ticket = null
                permanentlyInterrupted = false
                resumeAuthorized = false
                advanceRetry()
                advanceInterruption()
                lastRequestEngine.clear()
                PlaybackCoordinator.gate.reset()
                return@Runnable
            }
            manager = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (!pauseFocus) { focusLost = false; releaseOwn() }
            if (!pauseCall) { callActive = false; unregisterMode() }
            else {
                registerMode()
                manager?.let { onMode(runCatching { it.mode }.getOrDefault(AudioManager.MODE_NORMAL)) }
            }
            if (!autoResume && !resumeCalls) { ticket = null; resumeAuthorized = false }
            NativePlaybackSession.engine()?.let { engine ->
                if (isPlaying(engine)) onPlaying(engine, NativePlaybackSession.owner(), false)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else main.post(task)
    }

    fun interrupted(): Boolean = enabled && !PlaybackCoordinator.permitsAutomaticPlayback()
    private fun hardInterrupted() = enabled && PlaybackCoordinator.gate.hardBlocked()

    private fun isPlaying(engine: Any?): Boolean =
        NativePlaybackSession.playing(engine) ||
            (NativePlaybackSession.state(engine) == null &&
                NativeMetadataAccess.call(engine, "isPlaying") == true)

    // Only suppress an automatic start from the confirmed player or its
    // background owner. Do not intercept unrelated/preload decoders.
    fun blocksNativeBackgroundStart(engine: Any?, activity: Activity?): Boolean {
        if (!interrupted() || !NativePlaybackSession.isEngine(engine)) return false
        val owner = NativePlaybackSession.owner()
        val active = PlaybackTransport.current() ?: return false
        if (activity?.hasWindowFocus() == true || owner?.hasWindowFocus() == true) return false
        if (engine !== active && (owner == null || activity !== owner)) return false
        LogUtil.info("音频协调: 已阻止后台自动开始播放")
        LogUtil.incr("audioBackgroundStartBlocked")
        return true
    }

    fun blocksEpisodeNavigation(): Boolean = hardInterrupted()

    private fun configureExternal(ctx: Context) {
        if (!externalEnabled) {
            externalReceiver?.let { receiver -> runCatching { externalContext?.unregisterReceiver(receiver) } }
            externalReceiver = null
            externalContext = null
            externalActive = false
            externalRawActive = false
            externalSignalAt = 0L
            ++externalSignalGeneration
            return
        }
        if (externalReceiver != null) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!externalEnabled || intent.action != SystemAudioActivity.ACTION) return
                    // Both endpoints use elapsedRealtime; reject old queued
                    // snapshots without clearing an existing interruption.
                    val sent = intent.getLongExtra("snapshot_elapsed", -1L)
                    val now = SystemClock.elapsedRealtime()
                    if (sent < 0 || now - sent !in 0L..15_000L ||
                        sent < externalSignalAt) return
                    val active = intent.getBooleanExtra("external", false)
                    val ownActive = intent.getBooleanExtra("own", false)
                    val first = externalSignalAt == 0L
                    val changed = active != externalRawActive
                    externalSignalAt = sent
                    externalRawActive = active
                    com.yagay.xhongguo.RuntimeStatus.report(context, "audio_snapshot")
                    if (first || changed || now - lastExternalDiagnosticAt >= 60_000L) {
                        lastExternalDiagnosticAt = now
                        LogUtil.info("音频协调: 系统音频状态同步 external=$active own=$ownActive first=$first")
                    }
                    val next = active && (ownActive || externalActive ||
                        isPlaying(PlaybackTransport.current()) ||
                        recentExternalCandidate() != null || externalResumeTicket != null)
                    if (next == externalActive) {
                        if (!active && externalResumeTicket != null) scheduleExternalResume()
                        return
                    }
                    externalActive = next
                    if (next) {
                        externalQuietSince = 0L
                        invalidateExternalSchedule()
                        rememberExternalInterruption()
                        interrupt("external-media", false)
                    } else {
                        externalQuietSince = SystemClock.elapsedRealtime()
                        externalResumeAttempts = 0
                        if (externalResumeTicket != null) scheduleExternalResume()
                        else gained("external-media-ended")
                    }
                }
            }
            val filter = IntentFilter(SystemAudioActivity.ACTION)
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, SystemAudioActivity.SENDER_PERMISSION, main, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, filter, SystemAudioActivity.SENDER_PERMISSION, main)
            }
            externalReceiver = receiver
            externalContext = ctx
            LogUtil.info("音频协调: 高级音频活动接收器已启用，等待系统框架信号")
            val generation = ++externalSignalGeneration
            main.postDelayed({
                if (generation == externalSignalGeneration && externalEnabled &&
                    externalSignalAt == 0L) LogUtil.warn(
                    "音频协调: 未收到系统音频状态；检查 LSPosed 系统框架作用域和重启")
            }, 18_000L)
        } catch (e: Throwable) { LogUtil.warn("音频协调: 高级监听不可用 " + e.javaClass.simpleName) }
    }
    private fun validTicket(value: ResumeTicket): Boolean {
        val target = value.engine.get() ?: return false
        return !value.video.isNullOrBlank() && value.userEpoch == PlaybackCoordinator.gate.epoch() &&
            PlaybackCoordinator.sameSession(PlaybackTransport.current(), target,
                value.video, value.epoch)
    }

    private fun recentExternalCandidate(): ResumeTicket? =
        recentFocusTicket?.takeIf {
            SystemClock.elapsedRealtime() - recentFocusAt in 0L..5500L && validTicket(it)
        }

    private fun invalidateExternalSchedule() {
        ++externalResumeGeneration
        externalResumeTasks.cancel()
        externalResumePending = false
    }

    private fun cancelExternalResume(reason: String) {
        if (externalResumeTicket != null)
            LogUtil.info("音频协调: 取消外部音频恢复 reason=$reason")
        invalidateExternalSchedule()
        externalResumeTicket = null
        recentFocusTicket = null
        recentFocusAt = 0L
        externalQuietSince = 0L
        externalResumeAttempts = 0
    }

    private fun rememberExternalInterruption() {
        if (!externalEnabled || !resumeExternal) return
        if (externalResumeTicket?.let(::validTicket) == true) return
        val engine = PlaybackTransport.current()
        val epoch = NativePlaybackSession.generation()
        // Focus loss often precedes the system playback event. Only a recent
        // verified session that WAS playing may be promoted to an external ticket.
        val candidate = if (engine != null && epoch >= 0 && isPlaying(engine))
            ResumeTicket(WeakReference(engine), NativePlaybackSession.videoId(engine), epoch)
        else recentExternalCandidate() ?: ticket?.takeIf(::validTicket)
        externalResumeTicket = candidate
        recentFocusTicket = null
        if (candidate != null) LogUtil.info("音频协调: 已记录外部音频恢复会话")
    }

    private fun externalSilenceConfirmed(): Boolean =
        externalEnabled && resumeExternal && !externalRawActive && !externalActive &&
            externalQuietSince > 0L && externalSignalAt > 0L &&
            SystemClock.elapsedRealtime() - externalSignalAt in 0L..2000L

    // Reuse the native focus client, if still known. A permanent focus loss
    // will not necessarily send GAIN when another app stops. Only this
    // explicitly enabled external recovery may request focus after fresh silence.
    private fun regainAfterExternal(): Boolean {
        if (!externalSilenceConfirmed() || callActive ||
            manager?.let { runCatching { inCall(it.mode) }.getOrDefault(true) } != false) return false
        if (!pauseFocus) return true
        if (!focusLost && (nativeRequest != null || own != null)) return true
        val audio = manager ?: return false
        val existing = nativeRequest
        if (existing == null) return acquire()
        val result = try {
            when (existing) {
                is AudioFocusRequest -> audio.requestAudioFocus(existing)
                is AudioManager.OnAudioFocusChangeListener -> {
                    @Suppress("DEPRECATION")
                    audio.requestAudioFocus(existing, AudioManager.STREAM_MUSIC, nativeLegacyGain)
                }
                else -> AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
        } catch (_: Throwable) { AudioManager.AUDIOFOCUS_REQUEST_FAILED }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusLost = false
        return true
    }

    private fun scheduleExternalResume() {
        val resume = externalResumeTicket ?: return
        if (!enabled || !externalSilenceConfirmed() || callActive ||
            externalResumePending || externalResumeAttempts >= 3) return
        if (!validTicket(resume)) { cancelExternalResume("session-changed"); return }
        val wait = (externalResumeDelayMs -
            (SystemClock.elapsedRealtime() - externalQuietSince)).coerceAtLeast(
                if (externalResumeAttempts > 0) 1500L else 0L)
        val generation = ++externalResumeGeneration
        externalResumePending = true
        LogUtil.info("音频协调: 外部音频停止，等待恢复 delayMs=$wait")
        externalResumeTasks.postDelayed({
            if (generation != externalResumeGeneration) return@postDelayed
            externalResumePending = false
            if (!enabled || externalResumeTicket !== resume ||
                !validTicket(resume)) {
                cancelExternalResume("session-changed")
                return@postDelayed
            }
            if (!externalSilenceConfirmed() || callActive) return@postDelayed
            val remaining = externalResumeDelayMs -
                (SystemClock.elapsedRealtime() - externalQuietSince)
            if (remaining > 0L) { scheduleExternalResume(); return@postDelayed }
            val target = resume.engine.get() ?: return@postDelayed
            ++externalResumeAttempts
            if (!regainAfterExternal() || !externalSilenceConfirmed() || callActive ||
                focusLost || hardInterrupted() || !validTicket(resume)) {
                LogUtil.warn("音频协调: 外部音频恢复焦点未获批准 attempt=$externalResumeAttempts")
                if (externalResumeAttempts < 3) scheduleExternalResume()
                else cancelExternalResume("focus-unavailable")
                return@postDelayed
            }
            ticket = null
            resumeAuthorized = false
            permanentlyInterrupted = false
            manualHold = false
            advanceInterruption()
            externalResumePending = true
            val sent = isPlaying(target) || transport(target, true)
            LogUtil.info("音频协调: 外部音频恢复指令 sent=$sent attempt=$externalResumeAttempts")
            externalResumeTasks.postDelayed({
                if (generation != externalResumeGeneration || externalResumeTicket !== resume)
                    return@postDelayed
                externalResumePending = false
                if (!validTicket(resume)) { cancelExternalResume("session-changed"); return@postDelayed }
                if (isPlaying(target) && !interrupted()) {
                    cancelExternalResume("confirmed")
                    LogUtil.info("音频协调: 外部音频恢复播放已确认")
                    LogUtil.incr("audioExternalResumeConfirmed")
                    com.yagay.xhongguo.RuntimeStatus.report(externalContext, "audio_resume")
                } else {
                    manualHold = true
                    if (externalResumeAttempts < 3) scheduleExternalResume()
                    else { permanentlyInterrupted = true; cancelExternalResume("play-not-confirmed") }
                }
            }, if (sent) 1200L else 350L)
        }, wait)
    }

    fun blocksPauseProtection(stack:Array<StackTraceElement>?=null): Boolean {
        if (interrupted()) return true
        // Reuse the arbitration stack where already captured.
        return (stack ?: Thread.currentThread().stackTrace).any {
            it.methodName.equals("onAudioFocusChange", true) ||
                it.methodName.contains("audioFocusLoss", true)
        }
    }
    private fun inCall(mode: Int) = mode == AudioManager.MODE_RINGTONE ||
        mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    private fun onMode(mode: Int) {
        val next = enabled && pauseCall && inCall(mode)
        if (next == callActive) return
        callActive = next
        if (next) interrupt("call-mode:$mode", true, resumeCalls)
        else gained("call-mode-ended")
    }
    private fun registerMode() {
        if (Build.VERSION.SDK_INT < 31 || modeRegistration != null) return
        val audio = manager ?: return
        try {
            val listener = AudioManager.OnModeChangedListener { mode -> onMode(mode) }
            audio.addOnModeChangedListener({ command -> main.post(command) }, listener)
            modeRegistration = listener
            LogUtil.info("音频协调: 系统通话模式监听已注册")
        } catch (e: Throwable) { LogUtil.warn("音频协调: 通话模式监听不可用 " + e) }
    }
    private fun unregisterMode() {
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = modeRegistration as? AudioManager.OnModeChangedListener
            if (listener != null) runCatching { manager?.removeOnModeChangedListener(listener) }
        }
        modeRegistration = null
    }
    private fun releaseOwn() {
        val previous = own ?: return
        own = null
        internalRequest.set(true)
        try { manager?.abandonAudioFocusRequest(previous) }
        catch (e: Throwable) { LogUtil.warn("音频协调: 释放补充焦点失败 " + e) }
        finally { internalRequest.remove() }
    }
    private fun acquire(): Boolean {
        if (!enabled || !pauseFocus || callActive || externalActive || Build.VERSION.SDK_INT < 26) return false
        val audio = manager ?: return false
        if (own != null && !focusLost) return true
        releaseOwn()
        return try {
            lateinit var request: AudioFocusRequest
            val listener = AudioManager.OnAudioFocusChangeListener { change ->
                if (own === request) onFocus(change, "supplemental")
            }
            request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setWillPauseWhenDucked(pauseDuck)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(listener, main)
                .build()
            own = request
            internalRequest.set(true)
            val result = try { audio.requestAudioFocus(request) } finally { internalRequest.remove() }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                own = null
                LogUtil.warn("音频协调: 补充焦点未获批准 result=$result")
                false
            } else {
                focusLost = false
                LogUtil.info("音频协调: 补充媒体焦点已取得")
                true
            }
        } catch (e: Throwable) {
            own = null
            LogUtil.warn("音频协调: 补充焦点不可用 " + e)
            false
        }
    }

    private fun onFocus(change: Int, source: String) {
        if (!enabled || !pauseFocus) return
        LogUtil.info("音频协调: 焦点回调 source=$source change=$change")
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && !pauseDuck) return
                // Set immediately, before the native focus listener calls pause.
                focusLost = true
                interrupt("focus:$source:$change", change != AudioManager.AUDIOFOCUS_LOSS)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusLost = false
                main.post { gained("focus-gain:$source") }
            }
        }
    }
    private fun interrupt(reason: String, temporary: Boolean, allowResume: Boolean = autoResume) {
        manualHold = true
        val engine = PlaybackTransport.current()
        val playing = isPlaying(engine)
        val epoch = NativePlaybackSession.generation()
        val id = NativePlaybackSession.videoId(engine)
        val task = Runnable {
            if (!enabled) return@Runnable
            if (reason.startsWith("focus:") && externalEnabled && resumeExternal &&
                playing && engine != null && epoch >= 0 && externalResumeTicket == null) {
                recentFocusTicket = ResumeTicket(WeakReference(engine), id, epoch)
                recentFocusAt = SystemClock.elapsedRealtime()
            }
            if (reason.startsWith("call-mode:")) invalidateExternalSchedule()
            if (!temporary) {
                permanentlyInterrupted = true
                ticket = null
                resumeAuthorized = false
            } else if (!permanentlyInterrupted) {
                // A transient focus callback can precede the call-mode event.
                // Capture once, then let either enabled policy authorize resume.
                if (playing && engine != null && ticket == null)
                    ticket = ResumeTicket(WeakReference(engine), id, epoch)
                if (allowResume && ticket != null) resumeAuthorized = true
            }
            advanceRetry()
            LogUtil.info("音频协调: 中断 $reason playing=$playing resume=$allowResume blockers=" +
                PlaybackCoordinator.gate.description())
            LogUtil.incr("audioFocusInterruption")
            PlaybackCoordinator.onAudioInterruption()
            SystemMediaBridge.onAudioInterruption(reason)
            enforcePause(reason)
            if (!temporary) releaseOwn()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else main.post(task)
    }

    // Recheck the confirmed engine, not a stale decoder. Bounded retries only;
    // the native play observer separately catches new episodes during a hold.
    private fun enforcePause(reason: String) {
        val serial = advanceInterruption()
        var confirmed = false
        fun check() {
            if (serial != interruptionGeneration || !interrupted()) return
            val current = PlaybackTransport.current() ?: return
            val state = NativePlaybackSession.state(current)
            val playing = isPlaying(current)
            if (!playing) {
                if (!confirmed && (state == 0 || state == 2 ||
                        NativeMetadataAccess.call(current, "isPlaying") == false)) {
                    confirmed = true
                    LogUtil.info("音频协调: 暂停状态已确认 reason=$reason")
                    LogUtil.incr("audioPauseConfirmed")
                }
                return
            }
            confirmed = false
            val sent = transport(current, false)
            LogUtil.info("音频协调: 暂停确认 reason=$reason sent=$sent")
        }
        check()
        for(delay in longArrayOf(160L,450L,1100L,2200L))interruptionTasks.postDelayed({ check() },delay)
    }

    private val internalTransport = ThreadLocal<Boolean>()

    private fun transport(engine: Any, play: Boolean): Boolean {
        if (PlaybackTransport.current() !== engine) return false
        internalTransport.set(true)
        return try { PlaybackTransport.send(engine,play,PlaybackTransport.Reason.INTERRUPTION) }
        finally { internalTransport.remove() }
    }

    private fun gained(reason: String) {
        if (!enabled) return
        if (externalResumeTicket != null) {
            scheduleExternalResume()
            return
        }
        if (hardInterrupted()) return
        val resume = ticket
        val authorized = resumeAuthorized
        ticket = null
        resumeAuthorized = false
        if (permanentlyInterrupted || !authorized || resume == null) {
            LogUtil.info("音频协调: $reason 等待用户主动播放")
            return
        }
        val target = resume.engine.get()
        if (!validTicket(resume) || target == null || PlaybackTransport.current() !== target ||
            resume.epoch != NativePlaybackSession.generation() ||
            resume.video != NativePlaybackSession.videoId(target)) return
        val generation=interruptionGeneration
        interruptionTasks.postDelayed({
            if (generation != interruptionGeneration || resume.userEpoch != PlaybackCoordinator.gate.epoch() ||
                hardInterrupted() || permanentlyInterrupted ||
                PlaybackTransport.current() !== target ||
                resume.epoch != NativePlaybackSession.generation() ||
                resume.video != NativePlaybackSession.videoId(target)) return@postDelayed
            manualHold = false
            advanceInterruption()
            if (!NativePlaybackSession.playing(target)) transport(target, true)
            LogUtil.info("音频协调: 恢复同一播放会话 reason=$reason")
        }, 350L)
    }
    /** Called only for explicit media buttons; no automatic reacquisition. */
    fun userPlayAllowed(): Boolean {
        if (!enabled) { PlaybackCoordinator.gate.userAction();return true }
        if (pauseCall && manager?.let { runCatching { inCall(it.mode) }.getOrDefault(false) } == true)
            return false
        if (callActive || externalActive ||
            (externalEnabled && externalRawActive &&
                SystemClock.elapsedRealtime() - externalSignalAt in 0L..15_000L)) return false
        PlaybackCoordinator.gate.userAction()
        cancelExternalResume("user-play")
        ticket = null
        resumeAuthorized = false
        advanceInterruption()
        if (pauseFocus) {
            val existing = nativeRequest
            if (focusLost && existing != null) {
                // An explicit user action can re-request the original focus
                // client. Do not make a competing client steal its focus.
                val audio = manager ?: return false
                val result = try {
                    when (existing) {
                        is AudioFocusRequest -> audio.requestAudioFocus(existing)
                        is AudioManager.OnAudioFocusChangeListener -> {
                            @Suppress("DEPRECATION")
                            audio.requestAudioFocus(existing, AudioManager.STREAM_MUSIC, nativeLegacyGain)
                        }
                        else -> AudioManager.AUDIOFOCUS_REQUEST_FAILED
                    }
                } catch (_: Throwable) { AudioManager.AUDIOFOCUS_REQUEST_FAILED }
                if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
                focusLost = false
            } else if (existing == null && (own == null || focusLost) && !acquire()) {
                return false
            }
        }
        manualHold = false
        permanentlyInterrupted = false
        return true
    }
    fun userPaused() {
        PlaybackCoordinator.gate.userAction()
        if (!enabled) return
        cancelExternalResume("user-pause")
        ticket = null
        resumeAuthorized = false
        manualHold = true
        permanentlyInterrupted = true
        advanceRetry()
        advanceInterruption()
        lastRequestEngine.clear()
        lastRequestVideo = null
        releaseOwn()
    }
    // Only explicit foreground click/touch transport is classified as user pause.
    // A lifecycle, focus callback or coordinator pause must not discard a resume ticket.
    fun observeNativePauseIntent(engine: Any?, activity: Activity?) {
        if (!enabled || activity?.hasWindowFocus() != true ||
            PlaybackTransport.current() !== engine || internalTransport.get() == true ||
            PlaybackTransport.inProgress()) return
        val stack = Thread.currentThread().stackTrace
        if (stack.any { it.methodName in setOf("onAudioFocusChange", "onPause", "onStop",
            "onCompletion", "onError", "onHiddenChanged") }) return
        if (stack.any { it.methodName in setOf("onClick", "performClick", "onSingleTapUp", "onSingleTapConfirmed") }) {
            LogUtil.info("音频协调: 已识别原生用户暂停")
            userPaused()
        }
    }

    fun onPlaying(engine: Any, activity: Activity?, allowForegroundRestart: Boolean = true) {
        if (!enabled) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { if (PlaybackTransport.current() === engine) onPlaying(engine, activity, allowForegroundRestart) }
            return
        }
        pauseReleaseTasks.cancel()
        if (pauseCall) manager?.let { audio ->
            onMode(runCatching { audio.mode }.getOrDefault(AudioManager.MODE_NORMAL))
        }
        if (externalEnabled && externalRawActive &&
            SystemClock.elapsedRealtime() - externalSignalAt in 0L..15_000L &&
            !externalActive) {
            externalActive = true
            externalQuietSince = 0L
            invalidateExternalSchedule()
            rememberExternalInterruption()
            interrupt("external-media-on-play", false)
            return
        }
        if (interrupted()) {
            // A real foreground play after focus gain may be user initiated.
            // Never clear a hold solely because a background callback played.
            if (allowForegroundRestart && !hardInterrupted() &&
                activity?.hasWindowFocus() == true && ticket == null &&
                externalResumeTicket == null) {
                manualHold = false
                permanentlyInterrupted = false
                advanceInterruption()
            } else {
                SystemMediaBridge.onAudioInterruption("native-play-during-interruption")
                enforcePause("native-play-during-interruption")
                return
            }
        }
        if (!pauseFocus || own != null || nativeRequest != null) return
        val id = NativePlaybackSession.videoId(engine)
        if (lastRequestEngine.get() === engine && lastRequestVideo == id) return
        lastRequestEngine = WeakReference(engine)
        lastRequestVideo = id
        val generation = advanceRetry()
        fun attempt() {
            if (generation != retryGeneration || interrupted() || !enabled || !pauseFocus ||
                PlaybackTransport.current() !== engine ||
                !NativePlaybackSession.playing(engine) || own != null || nativeRequest != null) return
            // Do not steal focus with a new background request.
            if (activity?.hasWindowFocus() != true) return
            if (acquire()) advanceRetry()
        }
        attempt()
        if(generation!=retryGeneration)return
        for(delay in longArrayOf(250L,800L,1800L,3500L))focusRetries.postDelayed({ attempt() },delay)
        focusRetries.postDelayed({
            if (generation == retryGeneration && own == null && nativeRequest == null) {
                lastRequestEngine.clear()
                LogUtil.warn("音频协调: 补充焦点重试结束，等待新的真实播放事件；后台不抢焦点")
            }
        }, 4000L)
    }

    private fun registerGranted(request: Any, listener: Any?, gain: Int, observable: Boolean) {
        synchronized(focusLock) {
            grantedClients.remove(request)
            grantedClients[request] = listener to gain
            // Limit stale client bookkeeping; Android owns actual focus arbitration.
            while (grantedClients.size > 12) grantedClients.remove(grantedClients.keys.first())
            nativeRequest = request
            nativeListener = listener
            nativeLegacyGain = gain
            focusOwnerObserved = observable
            LogUtil.info("音频协调: 原生焦点客户端更新 observable=$observable tracked=" + grantedClients.size)
            if (!observable) LogUtil.warn("音频协调: 原生焦点已获批但回调不可观察；依靠系统音频状态，不抢占原生焦点")
        }
    }

    private fun unregisterGranted(request: Any?) {
        if (request == null) return
        val changed = synchronized(focusLock) {
            grantedClients.remove(request)
            if (nativeRequest !== request) false
            else {
                // Do not assume an older client still holds system focus.
                nativeRequest = null
                nativeListener = null
                focusOwnerObserved = false
                true
            }
        }
        if (changed) main.post {
            lastRequestEngine.clear()
            advanceRetry()
            val engine = PlaybackTransport.current() ?: return@post
            if (isPlaying(engine)) onPlaying(engine, NativePlaybackSession.owner(), false)
        }
    }
    fun onEngineEnded(engine: Any, action: String) {
        if (!enabled) return
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val ref=WeakReference(engine)
            main.post { ref.get()?.let { onEngineEnded(it,action) } };return
        }
        if (action == "stop" || action.startsWith("release")) {
            if (externalResumeTicket?.engine?.get() === engine ||
                recentFocusTicket?.engine?.get() === engine) cancelExternalResume("engine-ended")
            if (ticket?.engine?.get() === engine) { ticket = null; resumeAuthorized = false }
            if(lastRequestEngine.get()===engine) { lastRequestEngine.clear();advanceRetry() }
            pauseReleaseTasks.cancel()
            if (PlaybackTransport.current() === engine || PlaybackTransport.current() == null) releaseOwn()
        } else if (action == "pause") {
            // Retain focus briefly for the existing background handoff,
            // but abandon it for a real user/native pause with no recovery.
            pauseReleaseTasks.cancel()
            val ref=WeakReference(engine)
            val generation=NativePlaybackSession.generation()
            pauseReleaseTasks.postDelayed({
                val target=ref.get() ?: return@postDelayed
                if(generation==NativePlaybackSession.generation() && !interrupted() && PlaybackTransport.current()===target &&
                    !NativePlaybackSession.playing(target)) {
                    releaseOwn()
                    lastRequestEngine.clear()
                }
            }, 2500L)
        }
    }
    fun stop() {
        cancelExternalResume("coordinator-stop")
        pauseReleaseTasks.cancel()
        enabled = false
        externalEnabled = false
        externalContext?.let { configureExternal(it) }
        unregisterMode()
        focusLost = false
        callActive = false
        manualHold = false
        permanentlyInterrupted = false
        PlaybackCoordinator.gate.reset()
        advanceInterruption()
        releaseOwn()
        ticket = null
        resumeAuthorized = false
        lastRequestEngine.clear()
        advanceRetry()
    }

    private fun listenerFor(request: Any): Any? = synchronized(requestListeners) {
        requestListeners[request]?.get()
    }
    private fun observeListener(module: MainHook, listener: Any?): Boolean {
        if (listener !is AudioManager.OnAudioFocusChangeListener) return false
        try {
            val method = listener.javaClass.getMethod("onAudioFocusChange", Integer.TYPE)
            if (!HookBindingAudit.instanceVoid(method, "int")) return false
            synchronized(hooked) {
                if (method in hooked) return true
                module.hook(method).setId("xhAudioFocusListener_" + method.declaringClass.name.hashCode())
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val change = chain.getArg(0) as? Int
                        if (enabled && change != null) {
                            val isCurrent = synchronized(focusLock) {
                                focusOwnerObserved && nativeListener === chain.thisObject &&
                                    grantedClients.values.any { it.first === chain.thisObject }
                            }
                            if (isCurrent) onFocus(change, "native")
                            else if (SystemClock.elapsedRealtime() - lastIgnoredFocusAt >= 3000L) {
                                lastIgnoredFocusAt = SystemClock.elapsedRealtime()
                                LogUtil.info("音频协调: 忽略非当前焦点客户端回调 change=$change")
                            }
                        }
                        chain.proceed()
                    })
                hooked.add(method)
            }
            return true
        } catch (e: Throwable) { LogUtil.warn("音频协调: 原生焦点监听无法绑定 " + e); return false }
    }
    /** Public Android request/builder hooks; do not reflect hidden Android APIs. */
    fun install(module: MainHook) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val builder = AudioFocusRequest.Builder::class.java
            for ((i, method) in builder.declaredMethods.filter {
                it.name == "setOnAudioFocusChangeListener" && it.parameterTypes.firstOrNull() ==
                    AudioManager.OnAudioFocusChangeListener::class.java
            }.withIndex()) {
                module.hook(method).setId("xhAudioFocusBuilder_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val result = chain.proceed()
                        val owner = chain.thisObject
                        val listener = chain.getArg(0)
                        if (owner != null && listener != null) synchronized(requestListeners) {
                            builderListeners[owner] = WeakReference(listener)
                        }
                        result
                    })
            }
            module.hook(builder.getDeclaredMethod("build")).setId("xhAudioFocusBuild")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val result = chain.proceed()
                    val owner = chain.thisObject
                    if (owner != null && result != null) synchronized(requestListeners) {
                        builderListeners[owner]?.let { requestListeners[result] = it }
                    }
                    result
                })
            val audio = AudioManager::class.java
            module.hook(audio.getDeclaredMethod("requestAudioFocus", AudioFocusRequest::class.java))
                .setId("xhNativeAudioFocusRequest")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val request = chain.getArg(0) as? AudioFocusRequest
                    if (internalRequest.get() == true || request == null ||
                        request.audioAttributes.usage != AudioAttributes.USAGE_MEDIA) return@Hooker chain.proceed()
                    val listener = listenerFor(request) ?: runCatching {
                        request.javaClass.getMethod("getOnAudioFocusChangeListener").invoke(request)
                    }.getOrNull()
                    val observable = observeListener(module, listener)
                    val result = chain.proceed()
                    if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        if (own != null) releaseOwn()
                        registerGranted(request, listener, AudioManager.AUDIOFOCUS_GAIN, observable)
                        // A new granted request is evidence of real focus gain.
                        // Keep manualHold; a background request alone does not
                        // authorize automatic playback after an interruption.
                        focusLost = false // grant is real; manualHold still blocks background recovery
                        LogUtil.info("音频协调: 原生媒体焦点已确认 observable=$observable")
                    } else if (enabled) LogUtil.warn("音频协调: 原生焦点申请未获批准 result=$result")
                    result
                })
            module.hook(audio.getDeclaredMethod("requestAudioFocus",
                AudioManager.OnAudioFocusChangeListener::class.java, Integer.TYPE, Integer.TYPE))
                .setId("xhLegacyAudioFocusRequest")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val listener = chain.getArg(0)
                    if (internalRequest.get() == true || chain.getArg(1) != AudioManager.STREAM_MUSIC)
                        return@Hooker chain.proceed()
                    val observable = observeListener(module, listener)
                    val result = chain.proceed()
                    if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED && listener != null) {
                        if (own != null) releaseOwn()
                        registerGranted(listener, listener, chain.getArg(2) as? Int ?: AudioManager.AUDIOFOCUS_GAIN, observable)
                        focusLost = false // grant is real; manualHold still blocks background recovery
                        LogUtil.info("音频协调: 原生旧式媒体焦点已确认 observable=$observable")
                    } else if (enabled) LogUtil.warn("音频协调: 旧式焦点未观察到有效批准 result=$result")
                    result
                })
            module.hook(audio.getDeclaredMethod("abandonAudioFocusRequest", AudioFocusRequest::class.java))
                .setId("xhNativeAudioFocusAbandon")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val request = chain.getArg(0)
                    val result = chain.proceed()
                    if (internalRequest.get() != true && result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) unregisterGranted(request)
                    result
                })
            module.hook(audio.getDeclaredMethod("abandonAudioFocus", AudioManager.OnAudioFocusChangeListener::class.java))
                .setId("xhLegacyAudioFocusAbandon")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val listener = chain.getArg(0)
                    val result = chain.proceed()
                    if (internalRequest.get() != true && result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) unregisterGranted(listener)
                    result
                })
            LogUtil.info("音频协调: Android 原生焦点请求观察已安装")
        } catch (e: Throwable) { LogUtil.warn("音频协调: 部分焦点观察安装失败 " + e) }
    }
}
