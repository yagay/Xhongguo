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
    private val recoveryTasks=EpochTaskGroup(main)
    private val pauseReleaseTasks=EpochTaskGroup(main)
    @Volatile private var configuration=AudioRuntimeConfig()
    private val enabled get()=configuration.enabled
    private val pauseFocus get()=configuration.pauseFocus
    private val pauseCall get()=configuration.pauseCall
    private val autoResume get()=configuration.autoResume
    private val resumeCalls get()=configuration.resumeCalls
    private val pauseDuck get()=configuration.pauseDuck
    private val externalEnabled get()=configuration.externalEnabled
    private var externalActive:Boolean
        get()=PlaybackCoordinator.gate.isSet(PlaybackGate.Blocker.EXTERNAL)
        set(value) { PlaybackCoordinator.gate.set(PlaybackGate.Blocker.EXTERNAL,value && enabled) }
    private val resumeExternal get()=configuration.resumeExternal
    private val externalResumeDelayMs get()=configuration.externalResumeDelayMs
    private val recovery=AudioResumeAuthority<PlaybackTransport.Ticket>(PlaybackTransport::sameTicket)
    private class RecoveryRun(val grant:AudioResumeAuthority.Grant<PlaybackTransport.Ticket>,val reason:String) {
        var attempts=0
    }
    private var recoveryRun:RecoveryRun?=null
    private var externalReceiver: BroadcastReceiver? = null
    private var externalContext: Context? = null
    private var externalSignalAt = 0L
    private var externalRawActive = false
    private val externalSignalTasks = EpochTaskGroup(main)
    private var lastExternalDiagnosticAt = 0L
    private var lastConfiguration = ""
    private var lastIgnoredFocusAt = 0L
    private var retryGeneration = 0L
    private var interruptionGeneration = 0L
    private fun advanceRetry():Long { focusRetries.cancel();return ++retryGeneration }
    private fun cancelRecoveryRun() {
        recoveryRun=null;recoveryTasks.cancel();PlaybackTransport.cancelRecoveryConfirmation()
    }
    private fun advanceInterruption():Long { interruptionTasks.cancel();cancelRecoveryRun();return ++interruptionGeneration }
    private var focusLost:Boolean
        get()=PlaybackCoordinator.gate.isSet(PlaybackGate.Blocker.FOCUS)
        set(value) { PlaybackCoordinator.gate.set(PlaybackGate.Blocker.FOCUS,value && enabled) }
    private var callActive:Boolean
        get()=PlaybackCoordinator.gate.isSet(PlaybackGate.Blocker.CALL)
        set(value) { PlaybackCoordinator.gate.set(PlaybackGate.Blocker.CALL,value && enabled) }
    private var manualHold:Boolean
        get()=PlaybackCoordinator.gate.isSet(PlaybackGate.Blocker.HOLD)
        set(value) { PlaybackCoordinator.gate.set(PlaybackGate.Blocker.HOLD,value && enabled) }
    @Volatile private var manager: AudioManager? = null
    private var modeRegistration: Any? = null
    @Volatile private var own: AudioFocusRequest? = null
    // Keep the granted request alive until abandon/replacement; weak references can
    // disappear while AudioService still owns this client.
    private val nativeFocus=NativeFocusOwnershipCore()
    private val nativeRequest get()=nativeFocus.current()?.request
    private val builderListeners=WeakIdentityStore<Any,WeakReference<Any>>()
    private val requestListeners=WeakIdentityStore<Any,WeakReference<Any>>()
    private val hooked = HashSet<Method>()
    private val internalRequest = ThreadLocal<Boolean>()
    private var lastRequestEngine = WeakReference<Any>(null)
    private var lastRequestVideo: String? = null

    fun configure(ctx: Context, active: Boolean, focus: Boolean, calls: Boolean, resume: Boolean,
                  callResume: Boolean, duck: Boolean, external: Boolean,
                  externalResume: Boolean, externalDelayMs: Int) {
        val primary = runCatching { Application.getProcessName() == ctx.packageName }.getOrDefault(false)
        val task = Runnable {
            configuration=AudioRuntimeConfig.resolve(active,primary,focus,calls,resume,callResume,duck,
                external,externalResume,externalDelayMs)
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
                resetInterruptionState()
                return@Runnable
            }
            manager = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (!pauseFocus) { focusLost = false; releaseOwn() }
            if (!pauseCall) { callActive = false; unregisterMode() }
            else {
                registerMode()
                manager?.let { onMode(runCatching { it.mode }.getOrDefault(AudioManager.MODE_NORMAL)) }
            }
            if (!autoResume && !resumeCalls) recovery.clearResume()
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
        LogUtil.info("音频协调: 已阻止后台自动开始播放 blockers=${PlaybackCoordinator.gate.description()} " +
            "engineCurrent=${engine === active} ownerFocused=${owner?.hasWindowFocus()} " +
            "activityFocused=${activity?.hasWindowFocus()} generation=${NativePlaybackSession.generation()}")
        LogUtil.incr("audioBackgroundStartBlocked")
        return true
    }

    fun blocksEpisodeNavigation(): Boolean {
        val blocked = hardInterrupted()
        if (blocked) LogUtil.info("音频协调: 拦截切集 blockers=${PlaybackCoordinator.gate.description()} " +
            "generation=${NativePlaybackSession.generation()}")
        return blocked
    }

    private fun configureExternal(ctx: Context) {
        if (!externalEnabled) {
            externalReceiver?.let { receiver -> runCatching { externalContext?.unregisterReceiver(receiver) } }
            externalReceiver = null
            externalContext = null
            externalActive = false
            externalRawActive = false
            externalSignalAt = 0L
            externalSignalTasks.cancel()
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
                        recentExternalCandidate() != null || recovery.externalTicket() != null)
                    if (next == externalActive) {
                        if (!active && recovery.externalTicket() != null) scheduleExternalResume()
                        return
                    }
                    externalActive = next
                    if (next) {
                        recovery.active()
                        invalidateExternalSchedule()
                        rememberExternalInterruption()
                        interrupt("external-media", false)
                    } else {
                        recovery.quiet(SystemClock.elapsedRealtime())
                        if (recovery.externalTicket() != null) scheduleExternalResume()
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
            externalSignalTasks.cancel()
            externalSignalTasks.postDelayed({
                if (externalReceiver === receiver && externalEnabled &&
                    externalSignalAt == 0L) LogUtil.warn(
                    "音频协调: 未收到系统音频状态；检查 LSPosed 系统框架作用域和重启")
            },18_000L)
        } catch (e: Throwable) { LogUtil.warn("音频协调: 高级监听不可用 " + e.javaClass.simpleName) }
    }
    private fun validTicket(value: PlaybackTransport.Ticket): Boolean {
        return value.generation>=0 && !value.videoId.isNullOrBlank() && PlaybackTransport.valid(value)
    }

    private fun recentExternalCandidate(): PlaybackTransport.Ticket? =
        recovery.recent(SystemClock.elapsedRealtime(),::validTicket)

    private fun invalidateExternalSchedule() {
        if(recoveryRun?.grant?.source==AudioResumeAuthority.Source.EXTERNAL)cancelRecoveryRun()
    }

    private fun cancelExternalResume(reason: String) {
        if (recovery.externalTicket() != null)
            LogUtil.info("音频协调: 取消外部音频恢复 reason=$reason")
        invalidateExternalSchedule()
        recovery.clearExternal()
        recovery.clearRecent()
    }

    private fun rememberExternalInterruption() {
        if (!externalEnabled || !resumeExternal) return
        if (recovery.externalTicket()?.let(::validTicket) == true) return
        val engine = PlaybackTransport.current()
        val epoch = NativePlaybackSession.generation()
        // Focus loss often precedes the system playback event. Only a recent
        // verified session that WAS playing may be promoted to an external ticket.
        val candidate = if (engine != null && epoch >= 0 && isPlaying(engine))
            PlaybackTransport.ticket(engine)?.takeIf { it.generation>=0 }
        else recentExternalCandidate() ?: recovery.candidate()?.takeIf(::validTicket)
        recovery.rememberExternal(candidate)
        recovery.clearRecent()
        if (candidate != null) LogUtil.info("音频协调: 已记录外部音频恢复会话")
    }

    private fun externalSilenceConfirmed(): Boolean =
        externalEnabled && resumeExternal && !externalRawActive && !externalActive &&
            recovery.quietSince > 0L && externalSignalAt > 0L &&
            SystemClock.elapsedRealtime() - externalSignalAt in 0L..2000L

    // Reuse the native focus client, if still known. A permanent focus loss
    // will not necessarily send GAIN when another app stops. Only this
    // explicitly enabled external recovery may request focus after fresh silence.
    private fun regainAfterExternal(): Boolean {
        if (!externalSilenceConfirmed() || callActive ||
            manager?.let { runCatching { inCall(it.mode) }.getOrDefault(true) } != false) return false
        if (!pauseFocus) return true
        if (!focusLost && (nativeRequest != null || own != null)) return true
        val existing = nativeRequest ?: return acquire()
        return requestExistingFocus(existing)
    }

    /** The original client is reused by explicit play and authorized external recovery. */
    private fun requestExistingFocus(existing:Any):Boolean {
        val audio = manager ?: return false
        val client=nativeFocus.current()?.takeIf { it.request===existing } ?: return false
        val result = try {
            when (existing) {
                is AudioFocusRequest -> audio.requestAudioFocus(existing)
                is AudioManager.OnAudioFocusChangeListener -> {
                    @Suppress("DEPRECATION")
                    audio.requestAudioFocus(existing, AudioManager.STREAM_MUSIC, client.gain)
                }
                else -> AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
        } catch (_: Throwable) { AudioManager.AUDIOFOCUS_REQUEST_FAILED }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED || nativeFocus.current()?.request!==existing) return false
        focusLost = false
        return true
    }

    private fun scheduleExternalResume() = scheduleRecovery("external-media-ended")

    /** One delay/retry/confirmation loop for focus, call and external audio.
     * Sources supply permission and delay only; exactly one run owns play. */
    private fun scheduleRecovery(reason:String) {
        if(!enabled)return
        val grant=recovery.grant() ?: run { cancelRecoveryRun();return }
        val external=grant.source==AudioResumeAuthority.Source.EXTERNAL
        if(!validTicket(grant.ticket)) { recovery.finish(grant,false);cancelRecoveryRun();return }
        if(external) {
            if(!externalSilenceConfirmed() || callActive)return
            if(recovery.externalAttempts>=3 && recoveryRun==null) {
                recovery.finish(grant,false);return
            }
        } else if(hardInterrupted())return
        val existing=recoveryRun
        if(existing!=null && recovery.owns(existing.grant) && existing.grant.ticket===grant.ticket)return
        cancelRecoveryRun()
        val run=RecoveryRun(grant,reason)
        recoveryRun=run
        fun current()=recoveryRun===run && enabled && recovery.owns(grant) && validTicket(grant.ticket)
        fun finish(confirmed:Boolean) {
            if(!current())return
            recovery.finish(grant,confirmed)
            manualHold=!confirmed
            cancelRecoveryRun()
            if(confirmed) {
                LogUtil.info("音频协调: 同一播放会话恢复已确认 reason=$reason")
                if(external) {
                    LogUtil.incr("audioExternalResumeConfirmed")
                    com.yagay.xhongguo.RuntimeStatus.report(externalContext,"audio_resume")
                }
            } else LogUtil.warn("音频协调: 恢复未确认 reason=$reason")
        }
        fun defer() { if(recoveryRun===run)cancelRecoveryRun() }
        fun attempt() {
            if(!current()) { defer();return }
            if(external) {
                if(!externalSilenceConfirmed() || callActive) { defer();return }
                val remaining=externalResumeDelayMs-(SystemClock.elapsedRealtime()-recovery.quietSince)
                if(remaining>0L) { recoveryTasks.postDelayed({ attempt() },remaining);return }
                recovery.attemptExternal()
            } else if(hardInterrupted()) { defer();return }
            run.attempts++
            fun retry() {
                if(!current()) { defer();return }
                manualHold=true
                val count=if(external)recovery.externalAttempts else run.attempts
                if(count>=3)finish(false) else recoveryTasks.postDelayed({ attempt() },1500L)
            }
            if(external && (!regainAfterExternal() || !current() || !externalSilenceConfirmed() ||
                    callActive || focusLost || hardInterrupted())) { retry();return }
            if(!current() || hardInterrupted()) { defer();return }
            // Stop pause enforcement without cancelling this recovery run.
            interruptionTasks.cancel();++interruptionGeneration
            manualHold=false
            val command=attemptRecovery(grant.ticket)
            if(!current()) { command?.let { PlaybackTransport.finishRecovery(it.reservation) };defer();return }
            verifyRecovery(recoveryTasks,command,{ if(current())true else { defer();false } }) { confirmed ->
                if(confirmed && !interrupted())finish(true)
                else retry()
            }
        }
        val delay=if(external) (externalResumeDelayMs-(SystemClock.elapsedRealtime()-recovery.quietSince))
            .coerceAtLeast(if(recovery.externalAttempts>0)1500L else 0L) else 350L
        recoveryTasks.postDelayed({ attempt() },delay)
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
                if (own === request) onFocus(change, "supplemental") { own===request }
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

    private fun onFocus(change: Int, source: String,valid:()->Boolean) {
        if (!enabled || !pauseFocus || !valid()) return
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
                main.post { if(valid() && !focusLost)gained("focus-gain:$source") }
            }
        }
    }
    private fun interrupt(reason: String, temporary: Boolean, allowResume: Boolean = autoResume) {
        manualHold = true
        val engine = PlaybackTransport.current()
        val playing = isPlaying(engine)
        val epoch = NativePlaybackSession.generation()
        val captured=PlaybackTransport.ticket(engine)?.takeIf { it.generation>=0 && !it.videoId.isNullOrBlank() }
        val task = Runnable {
            if (!enabled) return@Runnable
            if (reason.startsWith("focus:") && externalEnabled && resumeExternal &&
                playing && engine != null && epoch >= 0 && recovery.externalTicket() == null) {
                recovery.rememberRecent(captured?.takeIf(::validTicket),SystemClock.elapsedRealtime())
            }
            if (reason.startsWith("call-mode:")) invalidateExternalSchedule()
            if(!temporary)recovery.permanent()
            else recovery.transient(captured?.takeIf { playing && engine!=null && validTicket(it) },allowResume)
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

    // Both delayed recovery sources enter one command boundary. A native
    // callback can reenter before send() returns; do not send a second play.
    private var recoveryDispatching=false
    private data class RecoveryAttempt(val reservation:RecoveryCommandReservation.Attempt<PlaybackTransport.Ticket>,val sent:Boolean)
    private fun attemptRecovery(ticket:PlaybackTransport.Ticket):RecoveryAttempt? {
        if(recoveryDispatching || !enabled || hardInterrupted() || !validTicket(ticket))return null
        val engine=ticket.engine.get() ?: return null
        val reservation=PlaybackTransport.reserveRecovery(ticket) ?: return null
        recoveryDispatching=true
        return try {
            val sent=if(isPlaying(engine))true else if(validTicket(ticket) && !hardInterrupted())transport(engine,true,ticket,reservation) else false
            RecoveryAttempt(reservation,sent)
        } catch(error:Throwable) {
            PlaybackTransport.finishRecovery(reservation)
            LogUtil.warn("音频恢复指令失败: "+error.javaClass.simpleName)
            null
        } finally { recoveryDispatching=false }
    }

    private fun verifyRecovery(tasks:EpochTaskGroup,attempt:RecoveryAttempt?,allowed:()->Boolean,
                               complete:(Boolean)->Unit) {
        tasks.postDelayed({
            if(attempt==null) {
                if(allowed())complete(false)
                return@postDelayed
            }
            val current=PlaybackTransport.ownsRecovery(attempt.reservation)
            if(!allowed()) { PlaybackTransport.finishRecovery(attempt.reservation);return@postDelayed }
            val ticket=attempt.reservation.ticket
            val engine=ticket.engine.get()
            val confirmed=current && engine!=null && validTicket(ticket) && !hardInterrupted() && isPlaying(engine)
            if(!current || !PlaybackTransport.finishRecovery(attempt.reservation))return@postDelayed
            complete(confirmed)
        },if(attempt?.sent==true)1200L else 350L)
    }
    private fun transport(engine:Any,play:Boolean,ticket:PlaybackTransport.Ticket?=null,
                          confirmation:RecoveryCommandReservation.Attempt<PlaybackTransport.Ticket>?=null):Boolean {
        if (PlaybackTransport.current() !== engine) return false
        val prior=internalTransport.get()
        internalTransport.set(true)
        return try { if(play) PlaybackTransport.recover(ticket,confirmation) else PlaybackTransport.send(engine,false,PlaybackTransport.Reason.INTERRUPTION) }
        finally { if(prior==null)internalTransport.remove() else internalTransport.set(prior) }
    }

    private fun gained(reason:String) {
        if(!enabled)return
        if(recovery.grant()==null) {
            LogUtil.info("音频协调: $reason 等待用户主动播放")
            return
        }
        scheduleRecovery(reason)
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
        recovery.clearResume()
        advanceInterruption()
        if (pauseFocus) {
            val existing = nativeRequest
            if (focusLost && existing != null) {
                // An explicit user action can re-request the original focus
                // client. Do not make a competing client steal its focus.
                if(!requestExistingFocus(existing))return false
            } else if (existing == null && (own == null || focusLost) && !acquire()) {
                return false
            }
        }
        manualHold = false
        recovery.reset()
        return true
    }
    fun userPaused() {
        PlaybackCoordinator.gate.userAction()
        if (!enabled) return
        cancelExternalResume("user-pause")
        recovery.permanent()
        manualHold = true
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
            recovery.active()
            invalidateExternalSchedule()
            rememberExternalInterruption()
            interrupt("external-media-on-play", false)
            return
        }
        if (interrupted()) {
            // A real foreground play after focus gain may be user initiated.
            // Never clear a hold solely because a background callback played.
            if (allowForegroundRestart && !hardInterrupted() &&
                activity?.hasWindowFocus() == true && recovery.candidate() == null &&
                recovery.externalTicket() == null) {
                manualHold = false
                recovery.reset()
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
        val playbackTicket=PlaybackTransport.ticket(engine)
        fun attempt() {
            if (generation != retryGeneration || interrupted() || !enabled || !pauseFocus ||
                !PlaybackTransport.valid(playbackTicket) ||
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

    private fun registerGranted(request:Any,listener:Any?,gain:Int,observable:Boolean) {
        nativeFocus.granted(request,listener,gain,observable)
        LogUtil.info("音频协调: 原生焦点客户端更新 observable=$observable")
        if(!observable)LogUtil.warn("音频协调: 原生焦点已获批但回调不可观察；依靠系统音频状态，不抢占原生焦点")
    }

    private fun unregisterGranted(request:Any?) {
        val retirement=nativeFocus.abandon(request) ?: return
        main.post {
            if(!nativeFocus.vacant(retirement))return@post
            lastRequestEngine.clear()
            advanceRetry()
            val engine=PlaybackTransport.current() ?: return@post
            if(isPlaying(engine))onPlaying(engine,NativePlaybackSession.owner(),false)
        }
    }
    fun onEngineEnded(engine: Any, action: String) {
        if (!enabled) return
        if(Looper.myLooper()!=Looper.getMainLooper()) {
            val ref=WeakReference(engine)
            main.post { ref.get()?.let { onEngineEnded(it,action) } };return
        }
        if (action == "stop" || action.startsWith("release")) {
            if (recovery.externalTicket()?.engine?.get() === engine ||
                recovery.recentCandidate()?.engine?.get() === engine) cancelExternalResume("engine-ended")
            if(recovery.candidate()?.engine?.get()===engine) {
                recovery.clearResume()
                if(recoveryRun?.grant?.ticket?.engine?.get()===engine)cancelRecoveryRun()
            }
            if(lastRequestEngine.get()===engine) { lastRequestEngine.clear();advanceRetry() }
            if (PlaybackTransport.current() === engine || PlaybackTransport.current() == null) {
                pauseReleaseTasks.cancel()
                releaseOwn()
            }
        } else if (action == "pause") {
            if(PlaybackTransport.current()!==engine)return
            // Retain focus briefly for the existing background handoff,
            // but abandon it for a real user/native pause with no recovery.
            pauseReleaseTasks.cancel()
            val ref=WeakReference(engine)
            val releaseTicket=PlaybackTransport.ticket(engine)
            pauseReleaseTasks.postDelayed({
                val target=ref.get() ?: return@postDelayed
                if(PlaybackTransport.valid(releaseTicket) && !interrupted() &&
                    !NativePlaybackSession.playing(target)) {
                    releaseOwn()
                    lastRequestEngine.clear()
                }
            }, 2500L)
        }
    }
    private fun resetInterruptionState() {
        pauseReleaseTasks.cancel()
        advanceRetry()
        advanceInterruption()
        releaseOwn()
        unregisterMode()
        focusLost=false
        callActive=false
        manualHold=false
        recovery.clearAll()
        lastRequestEngine.clear()
        lastRequestVideo=null
        PlaybackCoordinator.gate.reset()
    }
    fun stop() {
        cancelExternalResume("coordinator-stop")
        configuration=configuration.disabled()
        externalContext?.let { configureExternal(it) }
        resetInterruptionState()
    }

    private fun listenerFor(request:Any):Any?=requestListeners[request]?.get()
    private fun observeListener(module: MainHook, listener: Any?): Boolean {
        if (listener !is AudioManager.OnAudioFocusChangeListener) return false
        try {
            val method = listener.javaClass.getMethod("onAudioFocusChange", Integer.TYPE)
            if (!HookBindingAudit.instanceVoid(method, "int")) return false
            synchronized(hooked) {
                if (method in hooked) return true
                NativeHookRegistrar.install(module,method,"xhAudioFocusListener_" + method.declaringClass.name.hashCode(),Hooker { chain ->
                        val change = chain.getArg(0) as? Int
                        if (enabled && change != null) {
                            val client=nativeFocus.listener(chain.thisObject)
                            if(client!=null)onFocus(change,"native") { nativeFocus.valid(client) }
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
                NativeHookRegistrar.install(module,method,"xhAudioFocusBuilder_$i",Hooker { chain ->
                        val result = chain.proceed()
                        val owner = chain.thisObject
                        val listener = chain.getArg(0)
                        if(owner!=null) {
                            if(listener!=null)builderListeners[owner]=WeakReference(listener)
                            else builderListeners.remove(owner)
                        }
                        result
                    })
            }
            NativeHookRegistrar.install(module,builder.getDeclaredMethod("build"),"xhAudioFocusBuild",Hooker { chain ->
                    val result = chain.proceed()
                    val owner = chain.thisObject
                    if(owner!=null && result!=null) {
                        builderListeners[owner]?.let { requestListeners[result]=it }
                    }
                    result
                })
            val audio = AudioManager::class.java
            NativeHookRegistrar.install(module,audio.getDeclaredMethod("requestAudioFocus", AudioFocusRequest::class.java),"xhNativeAudioFocusRequest",Hooker { chain ->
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
            NativeHookRegistrar.install(module,audio.getDeclaredMethod("requestAudioFocus",
                AudioManager.OnAudioFocusChangeListener::class.java, Integer.TYPE, Integer.TYPE),
                "xhLegacyAudioFocusRequest",Hooker { chain ->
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
            NativeHookRegistrar.install(module,audio.getDeclaredMethod("abandonAudioFocusRequest", AudioFocusRequest::class.java),"xhNativeAudioFocusAbandon",Hooker { chain ->
                    val request = chain.getArg(0)
                    val result = chain.proceed()
                    if (internalRequest.get() != true && result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) unregisterGranted(request)
                    result
                })
            NativeHookRegistrar.install(module,audio.getDeclaredMethod("abandonAudioFocus", AudioManager.OnAudioFocusChangeListener::class.java),"xhLegacyAudioFocusAbandon",Hooker { chain ->
                    val listener = chain.getArg(0)
                    val result = chain.proceed()
                    if (internalRequest.get() != true && result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) unregisterGranted(listener)
                    result
                })
            LogUtil.info("音频协调: Android 原生焦点请求观察已安装")
        } catch (e: Throwable) { LogUtil.warn("音频协调: 部分焦点观察安装失败 " + e) }
    }
}
