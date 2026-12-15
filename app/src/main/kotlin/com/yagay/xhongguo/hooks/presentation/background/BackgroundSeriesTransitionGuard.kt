package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/**
 * Guard the user's task focus during native feed -> full-series transitions.
 *
 * A native ShortSeriesActivity may be created after the user has left Hongguo.
 * The old SystemMediaBridge assumed every Activity.onResume meant the user had
 * returned. That is not true when the app itself starts another Activity.
 *
 * Only a confirmed *invisible own task* followed by a fresh ShortSeriesActivity
 * qualifies. Never block the original launch, finish the Activity, restart the
 * app, or call a media transport method. A normal user-initiated foreground
 * series launch is left entirely alone.
 */
internal object BackgroundSeriesTransitionGuard {
    private const val FEED =
        "com.dragon.read.pages.main.MainFragmentActivity"
    const val PREVIEW_MARK = "com.yagay.xhongguo.BACKGROUND_SERIES."
    const val SERIES =
        "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"

    private val main = Handler(Looper.getMainLooper())
    private var sourceActivity = WeakReference<Activity>(null)
    private var pendingSeriesActivity = WeakReference<Activity>(null)
    private var taskBackgrounded = false
    private var pendingSeriesAt = 0L
    private val relocationTasks=EpochTaskGroup(main)
    private var relocationOwner=WeakReference<Activity>(null)
    private var pendingRelocation = false
    private var automaticSeries = WeakReference<Activity>(null)
    private var automaticFeed = WeakReference<Activity>(null)
    private var automaticTaskId = -1
    private var launchTaskId = -1
    private var launchAt = 0L

    private fun active(): Boolean = SystemMediaBridge.enabled

    private fun taskVisible(activity:Activity)=LifecycleEvidence.taskVisible(activity)
    private fun processImportance()=LifecycleEvidence.importance()
    private val probeTasks=EpochTaskGroup(main)
    private fun cancelProbes()=probeTasks.cancel()
    private fun cancelRelocation() { relocationTasks.cancel(); relocationOwner.clear() }
    private fun scheduleProbe(activity:Activity,source:String,delay:Long) {
        val owner=WeakReference(activity)
        probeTasks.postDelayed({
            val a=owner.get()
            if(a!=null && !a.isDestroyed && !a.isFinishing && !taskBackgrounded)inspectBackground(a,source)
        },delay)
    }
    fun onProcessEvidence(activity:Activity,importance:Int)=
        onProcessEvidence(activity,LifecycleEvidence.snapshot(activity,importance=importance))
    fun onProcessEvidence(activity:Activity,evidence:LifecycleEvidence.Snapshot) {
        if(!active() || taskBackgrounded || activity.javaClass.name!=FEED)return
        inspectBackground(activity,"shared-process-probe",evidence.visible,evidence.importance,evidence.focused)
    }

    /**
     * Never assume onUserLeaveHint or onPause *alone* means the user left:
     * they are also emitted for normal in-app navigation. But an explicit
     * AppTask.isVisible == false at that instant IS evidence that the task
     * was not visible. Capture it immediately, before the official series
     * Activity's launch can make the task visible again.
     */
    private fun inspectBackground(activity:Activity,source:String,
        visibility:Boolean?=taskVisible(activity),importance:Int=processImportance(),focused:Boolean=activity.hasWindowFocus()) {
        if(!active())return
        val confirmedHidden=LifecycleEvidence.Snapshot(visibility,importance,focused).hidden
        if (confirmedHidden && activity.javaClass.name == FEED) {
            if (!taskBackgrounded) {
                cancelRelocation()
                sourceActivity = WeakReference(activity)
                taskBackgrounded = true
                cancelProbes()
                LogUtil.info("后台切集守护: 已确认刷剧任务在后台" +
                    " source=" + source + " taskVisible=" + visibility +
                    " importance=" + importance +
                    " raceFix=early-invisible-snapshot")
                LogUtil.incr("systemMediaSeriesTaskBackgroundVerified")
            }
        } else if (source == "pause+650ms" || source == "stop+350ms") {
            if (!taskBackgrounded) {
                LogUtil.info("后台切集守护: 未确认后台，不拦截 Activity" +
                    " source=" + source +
                    " taskVisible=" + visibility +
                    " importance=" + importance)
            }
        }
    }

    fun onActivityPaused(activity: Activity?) {
        if (!active() || activity?.javaClass?.name != FEED) return
        // The 20:31:32 diagnostic showed official series playback began
        // ~150 ms after onUserLeaveHint, ahead of both delayed probes.
        // A synchronous "false" is safe; true/unknown is not.
        cancelProbes()
        val visible=taskVisible(activity)
        if(visible==false)inspectBackground(activity,"pause-immediate",visible)
        if(!taskBackgrounded) {
            scheduleProbe(activity,"pause+250ms",250L)
            scheduleProbe(activity,"pause+650ms",650L)
        }
    }

    fun onActivityStopped(activity: Activity?) {
        if (!active() || activity?.javaClass?.name != FEED) return
        if(!taskBackgrounded)scheduleProbe(activity,"stop+350ms",350L)
    }

    fun onUserLeaveHint(activity: Activity?) {
        if (!active() || activity?.javaClass?.name != FEED) return
        val visible = taskVisible(activity)
        val importance = processImportance()
        LogUtil.info("后台切集守护: 刷剧 onUserLeaveHint" +
            " taskVisible=" + visible +
            " importance=" + importance +
            " previouslyBackground=" + taskBackgrounded)
        if (visible == false) {
            // TaskInfo reports invisibility before process importance drops:
            // the UI thread must not wait for the 250/650 ms callbacks.
            inspectBackground(activity,"user-leave-immediate",visible,importance)
        }
    }

    fun hiddenFeed(a:Activity):Boolean = active() && a.javaClass.name==FEED &&
        !a.isFinishing && !a.isDestroyed && !a.hasWindowFocus() && taskVisible(a)==false &&
        LifecycleEvidence.Snapshot(false,processImportance(),false).hidden

    fun onLaunchRequested(activity: Activity?, intent: Intent?): String? {
        if (!active() || activity == null || intent == null) return null
        var marker: String? = null
        val destination = intent.component?.className
        if (destination != SERIES) return null
        // A launch token belongs to one native start request. Invalidate any
        // previous request before evaluating this one: a later explicit series
        // launch must never inherit an earlier background relocation token.
        launchTaskId = -1
        launchAt = 0L
        val visibility = taskVisible(activity)
        if (!taskBackgrounded && activity.javaClass.name == FEED &&
            visibility == false) {
            inspectBackground(activity,"native-series-launch-immediate",visibility)
        }
        // Never register an automatic relocation from an unverified hidden
        // state: the task may still be visible while the process importance
        // is stale. Keep the entire launch token scoped to the same source.
        val verifiedAutoLaunch = taskBackgrounded && visibility == false &&
            !activity.hasWindowFocus() && sourceActivity.get() === activity &&
            intent.action != Intent.ACTION_VIEW &&
            !intent.hasCategory(Intent.CATEGORY_BROWSABLE) &&
            intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0 &&
            runCatching { !intent.getBooleanExtra("xhongguo_return_to_video",false) }.getOrDefault(false)
        if (verifiedAutoLaunch) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            if (intent.categories?.none { it.startsWith(PREVIEW_MARK) } != false) {
                marker = PREVIEW_MARK + SystemClock.uptimeMillis()
            }
            LogUtil.incr("backgroundSeriesNoAnimation")
            launchTaskId = activity.taskId
            launchAt = SystemClock.uptimeMillis()
        }
        LogUtil.info("后台切集守护: 捕获红果原生全集 Activity 启动" +
            " caller=" + activity.javaClass.simpleName +
            " taskVisible=" + visibility +
            " importance=" + processImportance() +
            " previouslyBackground=" + taskBackgrounded + " flags=0x" + intent.flags.toString(16) + " taskId=" + activity.taskId)
        LogUtil.incr("systemMediaSeriesBackgroundLaunchObserved")
        return marker
    }

    fun beforeResume(a: Activity?) {
        if (!active() || !pendingRelocation || pendingSeriesActivity.get() !== a ||
            SystemClock.uptimeMillis() - pendingSeriesAt !in 0L..10_000L) restoreWindow(a, "resume")
    }

    private class Mask(activity: Activity) {
        val owner = WeakReference(activity)
        val alpha = activity.window.attributes.alpha
        val animations = activity.window.attributes.windowAnimations
        val touchable = activity.window.attributes.flags and
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0
    }
    private var mask: Mask? = null

    private fun traceWindow(a: Activity, stage: String) {
        runCatching {
            val power = a.getSystemService(android.os.PowerManager::class.java)
            val keyguard = a.getSystemService(android.app.KeyguardManager::class.java)
            val decor = a.window.peekDecorView()
            LogUtil.info("后台全集窗口 stage=$stage interactive=${power?.isInteractive}" +
                " keyguard=${keyguard?.isKeyguardLocked} taskVisible=${taskVisible(a)}" +
                " focused=${a.hasWindowFocus()} windowVisibility=${decor?.windowVisibility}" +
                " attached=${decor?.isAttachedToWindow} alpha=${a.window.attributes.alpha}")
        }
    }

    fun restoreWindow(a: Activity?, reason: String) {
        val saved = mask ?: return
        if (a == null || saved.owner.get() !== a) return
        runCatching {
            val window = a.window
            val attrs = window.attributes
            if (attrs.alpha == 0f) attrs.alpha = saved.alpha
            if (attrs.windowAnimations == 0) attrs.windowAnimations = saved.animations
            if (saved.touchable) attrs.flags = attrs.flags and
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            window.attributes = attrs
            mask = null
            traceWindow(a, reason)
        }.onFailure { LogUtil.warn("后台全集窗口恢复失败 " + it.message) }
    }

    @Suppress("DEPRECATION")
    private fun maskBeforeAttach(a: Activity) {
        mask?.owner?.get()?.let { restoreWindow(it, "replace") }
        if (mask != null || a.hasWindowFocus()) return
        val saved = Mask(a)
        mask = saved
        // Independent of relocation probes, including when the feature is disabled.
        main.postDelayed({
            if (mask === saved) restoreWindow(saved.owner.get(), "timeout")
        }, 1500L)
        runCatching {
            val window = a.window
            val attrs = window.attributes
            attrs.alpha = 0f
            attrs.windowAnimations = 0
            attrs.flags = attrs.flags or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            window.attributes = attrs
            traceWindow(a, "masked")
            a.overridePendingTransition(0, 0)
        }.onFailure { LogUtil.warn("后台全集窗口设置失败 " + it.message) }
    }

    private var earlyMove = WeakReference<Activity>(null)

    fun onActivityCreated(activity: Activity?) {
        if (activity?.javaClass?.name == SERIES) {
            val launch = activity.intent
            launch?.categories?.firstOrNull { it.startsWith(PREVIEW_MARK) }?.let { launch.removeCategory(it) }
        }
        if (!active() || activity?.javaClass?.name != SERIES ||
            activity.isFinishing || !taskBackgrounded) return
        val source = sourceActivity.get() ?: return
        if (source.taskId != activity.taskId) {
            // Never move another task. The background latch lasts until an
            // explicit resume, not until an arbitrary video-length timeout.
            return
        }
        val intent = activity.intent
        if (intent?.action == Intent.ACTION_VIEW ||
            intent?.hasCategory(Intent.CATEGORY_BROWSABLE) == true ||
            intent?.getBooleanExtra("xhongguo_return_to_video", false) == true) {
            LogUtil.info("后台切集守护: 外部用户打开全集，允许前台")
            taskBackgrounded = false
            cancelProbes()
            cancelRelocation()
            pendingRelocation=false
            pendingSeriesActivity.clear()
            launchTaskId=-1
            launchAt=0L
            return
        }
        // Require the observed native launch route, not just any new series page.
        if (launchTaskId != activity.taskId ||
            SystemClock.uptimeMillis() - launchAt !in 0L..10_000L) {
            LogUtil.info("后台切集守护: 未匹配后台启动凭证，保留原生导航")
            return
        }
        launchTaskId = -1
        launchAt = 0L
        automaticSeries=WeakReference(activity)
        automaticFeed=WeakReference(source)
        automaticTaskId=activity.taskId
        LogUtil.info("后台切集返回: 已记录刷剧来源 taskId="+automaticTaskId)
        pendingSeriesActivity = WeakReference(activity)
        pendingSeriesAt = SystemClock.uptimeMillis()
        pendingRelocation = true
        if (intent != null && intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0 &&
            intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0) {
            maskBeforeAttach(activity)
            // Once creation has begun, the client already owns the launch transaction.
            if (mask?.owner?.get() === activity && taskVisible(activity) == true && !activity.hasWindowFocus()) {
                val moved = runCatching { activity.moveTaskToBack(true) }.getOrDefault(false)
                if (moved) earlyMove = WeakReference(activity)
                traceWindow(activity, "create-move-$moved")
            }
        }
        LogUtil.info("后台切集守护: 后台创建原生全集 Activity" +
            " taskVisible=" + taskVisible(activity) +
            " importance=" + processImportance())
        LogUtil.incr("systemMediaSeriesBackgroundCreated")
    }

    /**
     * Returns true only for the first resume of the just-created background
     * series activity. The caller uses this to preserve the media bridge's
     * background state instead of treating it as an explicit user return.
     */
    fun onActivityResumed(activity: Activity?): Boolean {
        if (!active() || activity == null) { cancelRelocation(); return false }
        cancelRelocation()
        val sameAutoSeries = pendingRelocation &&
            pendingSeriesActivity.get() === activity &&
            SystemClock.uptimeMillis() - pendingSeriesAt in 0L..10_000L

        if (!sameAutoSeries) {
            if(automaticFeed.get()===activity) {
                LogUtil.info("后台切集返回: 原刷剧 Activity 已恢复 taskId="+activity.taskId)
                LogUtil.incr("systemMediaSeriesReturnConfirmed")
                automaticSeries.clear();automaticFeed.clear();automaticTaskId=-1
            }
            cancelProbes()
            if (taskBackgrounded) {
                taskBackgrounded = false
                pendingRelocation = false
                launchTaskId = -1
                launchAt = 0L
                pendingSeriesActivity.clear()
                LogUtil.info("后台切集守护: 用户正常返回前台" +
                    " activity=" + activity.javaClass.simpleName +
                    " taskVisible=" + taskVisible(activity))
            }
            return false
        }
        pendingRelocation = false
        LogUtil.info("后台全集首次恢复 focused="+activity.hasWindowFocus()+" elapsedMs="+(SystemClock.uptimeMillis()-pendingSeriesAt))
        val visibility = taskVisible(activity)
        var moved = false
        // Even if TaskInfo still reports invisible before the first frame,
        // move it behind the user's current task. Otherwise the native
        // ShortSeriesActivity can surface a moment later without another
        // onResume callback.
        try {
            // test2: a hidden, unfocused task is already in the desired state.
            // Repeated moveTaskToBack() on that task can perturb the native
            // Activity/Surface lifecycle while the shared player is adopting.
            // Only relocate when visibility or focus proves the task surfaced.
            val alreadyHidden = visibility == false && !activity.hasWindowFocus()
            moved = if (alreadyHidden) true else activity.moveTaskToBack(true)
            earlyMove.clear()
            LogUtil.info("test2-background-handoff: alreadyHidden=$alreadyHidden" +
                " relocationAttempted=${!alreadyHidden} visible=$visibility" +
                " focused=${activity.hasWindowFocus()}")
        } catch (e: Throwable) {
            LogUtil.warn("后台切集守护: 恢复任务后台失败 " +
                e.javaClass.simpleName + ": " + e.message)
        }
        traceWindow(activity, "move-$moved")
        if (!moved) restoreWindow(activity, "move-failed")
        relocationOwner=WeakReference(activity)
        LogUtil.info("后台切集守护: 自动全集切换不允许抢前台" +
            " originalVisible=" + visibility +
            " moveTaskToBack=" + moved +
            " importance=" + processImportance())
        LogUtil.incr("systemMediaSeriesForegroundGuardApplied")
        // A window can become focused slightly after onResume. One bounded
        // check covers that race, but must not keep forcing the task back.
        val owner = WeakReference(activity)
        for (delayMs in longArrayOf(60L, 180L, 900L)) {
            relocationTasks.postDelayed({
                val target = owner.get() ?: return@postDelayed
                if (!active() || target.isDestroyed || target.isFinishing ||
                    !taskBackgrounded ||
                    relocationOwner.get()!==target) return@postDelayed
                // A visible task may steal the screen before window focus is
                // reported. In test2, react to confirmed visibility rather
                // than waiting for both signals; never act on unknown state.
                val visibleNow = taskVisible(target)
                val focusedNow = target.hasWindowFocus()
                if (visibleNow == true) {
                    val retry = try { target.moveTaskToBack(true) }
                        catch (_: Throwable) { false }
                    LogUtil.info("后台切集守护: 原生窗口延迟获得焦点，限次退回后台" +
                        " delayMs=" + delayMs + " focused=" + focusedNow + " moved=" + retry)
                    LogUtil.incr("systemMediaSeriesFocusRetry")
                }
            }, delayMs)
        }
        pendingSeriesActivity.clear()
        return true
    }

    /** Only an explicit foreground Back on a proven automatic series launch
     * may close that page. Keep the original task and feed instance intact. */
    fun onExplicitBack(activity:Activity?):Boolean {
        if(activity==null || Looper.myLooper()!=Looper.getMainLooper() ||
            automaticSeries.get()!==activity || activity.taskId!=automaticTaskId ||
            activity.isDestroyed || activity.isFinishing || !activity.hasWindowFocus())return false
        val feed=automaticFeed.get()
        if(feed==null || feed.isDestroyed || feed.isFinishing || feed.taskId!=activity.taskId) {
            LogUtil.info("后台切集返回: 来源刷剧不可用，交给官方返回")
            return false
        }
        cancelRelocation()
        cancelProbes()
        taskBackgrounded=false
        pendingRelocation=false
        LogUtil.info("后台切集返回: 用户主动返回原刷剧任务 taskId="+activity.taskId)
        return try {
            activity.finish()
            if(activity.isFinishing) {
                LogUtil.incr("systemMediaSeriesReturnRequested")
                true
            } else false
        } catch(e:Throwable) {
            LogUtil.warn("后台切集返回: 原生 finish 失败 "+e.javaClass.simpleName)
            false
        }
    }
    fun onDestroyed(activity:Activity) {
        if (mask?.owner?.get() === activity) mask = null
        if(automaticSeries.get()===activity) {
            automaticSeries.clear();automaticFeed.clear();automaticTaskId=-1
        } else if(automaticFeed.get()===activity)automaticFeed.clear()

        if(relocationOwner.get()===activity)cancelRelocation()
        if(pendingSeriesActivity.get()===activity) {
            pendingSeriesActivity.clear()
            pendingRelocation=false
        }
        if(sourceActivity.get()===activity)sourceActivity.clear()
    }
}
