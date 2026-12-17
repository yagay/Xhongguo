package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Handler
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.UpdateChecker
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Activity lifecycle/launch routes; one native invocation per callback.
 * Host-specific UI reconciliation is supplied separately from the event hub. */
internal object HostActivityHooks {
    private class Runtime(handler:Handler) {
        val resumeTasks=EpochTaskGroup(handler)
        val pauseTasks=EpochTaskGroup(handler)
        val lifecycle=ActivityLifecycleCore<Activity>()
    }
    private val runtimes=WeakIdentityStore<MainHook,Runtime>()
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,
                mainHandler:Handler,settingsEntry:HostSettingsEntryController,
                current:()->Activity?,foreground:(Activity?)->Unit,
                entering:(Activity,Boolean)->Unit,entered:(Activity,Boolean)->Unit,
                pollUpdate:(Activity)->Unit,startPeriodicScan:()->Unit,stopPeriodicScan:()->Unit,
                refreshPause:(String)->Unit,refreshUi:(Activity)->Unit,
                blockPromotion:(Intent?)->Boolean,blockLaunch:(Intent?)->Boolean):Boolean {
        var resumeInstalled=false
        val runtime=runtimes.getOrPut(module) { Runtime(mainHandler) }
        val resumeTasks=runtime.resumeTasks
        val pauseTasks=runtime.pauseTasks
        val lifecycle=runtime.lifecycle
        try {
            MessageWebDiagnostics.install(registrar,current)
            val c = Class.forName("android.app.Activity", false, classLoader)
            NativeHookRegistrar.install(module,c.getDeclaredMethod("onCreate", android.os.Bundle::class.java),"oc",Hooker { chain ->
                LogUtil.incr("onCreate")
                val a = chain.thisObject as? Activity

                try {
                    if (a != null) {

                        MessageHookAudit.page(a,"create")
                        MessagePageBoundary.entered(a,"create")
                        entering(a,true)
                    }
                } catch (_: Exception) {}
                val result = chain.proceed()
                try { BackgroundSeriesTransitionGuard.onActivityCreated(a) }
                catch (e: Throwable) {
                    LogUtil.warn("后台切集守护: onCreate 诊断失败 " + e.message)
                }
                try {
                    if (a != null) {
                        entered(a,true)
                    }
                } catch (_: Exception) {}
                result
            })
            LogUtil.info("  ✓ onCreate")
            NativeHookRegistrar.install(module,c.getDeclaredMethod("onResume"),"or",Hooker { chain ->
                LogUtil.incr("onResume")
                val a = chain.thisObject as? Activity
                val revision=a?.let(lifecycle::resume)
                foreground(a)
                if(a!=null) {
                    MessageHookAudit.page(a,"resume")
                    MessagePageBoundary.entered(a,"resume")
                }
                resumeTasks.cancel()
                pauseTasks.cancel()
                if(a!=null)UiWorkBudget.navigation("activity-resume")


                try {
                    if (a != null) {
                        UpdateChecker.showUpdateDialogIfNeeded(a)
                        pollUpdate(a)
                    }
                } catch (_: Exception) {}
                try {
                    if (a != null) {
                        entering(a,false)
                    }
                } catch (_: Exception) {}
                val result = chain.proceed()
                if(a!=null)SeriesExitContext.resumed(a)
                if(a==null || revision==null || !lifecycle.valid(revision,current()) || a.isDestroyed || a.isFinishing)
                    return@Hooker result
                try {
                    if (a != null) {
                        val preserveBackground =
                            BackgroundSeriesTransitionGuard.onActivityResumed(a)
                        PlaybackEventHub.resumed(a,preserveBackground) { lifecycle.valid(revision,current()) }
                        if(lifecycle.valid(revision,current())) {
                            entered(a,false)
                            FeatureFaultGuard.run("video-fill-resume") { VideoFillController.resumed(a) }
                        }
                    }
                } catch (_: Exception) {}
                if(!lifecycle.valid(revision,current()))return@Hooker result
                // Diagnostics must not alter lifecycle dispatch or scheduled work.
                if(MessagePageBoundary.observed(a))MessageWebDiagnostics.inspect(a)
                val owner=java.lang.ref.WeakReference(a)
                resumeTasks.postDelayed({
                    val activity=owner.get() ?: return@postDelayed
                    if(!lifecycle.valid(revision,current()) || current()!==activity || activity.isDestroyed || activity.isFinishing ||
                        !activity.hasWindowFocus())return@postDelayed
                    refreshUi(activity)
                },400L)
                startPeriodicScan()
                resumeTasks.postDelayed({ if(lifecycle.valid(revision,current()))LogUtil.diagDump(false) },1200L)
                result
            })
            resumeInstalled=true
            LogUtil.info("  ✓ onResume")
            NativeHookRegistrar.install(module,c.getDeclaredMethod("onPause"),"op",Hooker { chain ->
                val a = chain.thisObject as? Activity
                val revision=a?.let { lifecycle.pause(it,current()) }
                if(a!=null) {
                    LandscapeGestureFallback.clear(a)
                    VideoDoubleTapDispatch.retireComment(a)
                    FeatureFaultGuard.run("video-fill-pause") { VideoFillController.left(a) }
                }
                PlaybackEventHub.pausing(a) { revision!=null && lifecycle.valid(revision,current()) }
                if(revision!=null && lifecycle.valid(revision,current())) {
                    resumeTasks.cancel();pauseTasks.cancel();stopPeriodicScan()
                }
                val result=chain.proceed()
                if(revision!=null && lifecycle.valid(revision,current())) {
                    val owner=java.lang.ref.WeakReference(a)
                    pauseTasks.postDelayed({
                        val activity=owner.get() ?: return@postDelayed
                        if(lifecycle.valid(revision,current()) && activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed)
                            FeatureFaultGuard.run("activity-pause-refresh") { refreshPause("activity-onPause") }
                    },120L)
                }
                result
            })
            LogUtil.info("  ✓ onPause")
            try {
                NativeHookRegistrar.install(module,c.getDeclaredMethod("onStop"),"xhSystemMediaActivityStop",Hooker { chain ->
                        val a=chain.thisObject as? Activity
                        val revision=a?.let { lifecycle.capture(it,current()) }
                        val valid={ revision!=null && lifecycle.valid(revision,current()) }
                        PlaybackEventHub.stopping(a,valid)
                        val result=chain.proceed()
                        PlaybackEventHub.stopped(a,valid)
                        result
                    })
                LogUtil.info("  ✓ system media Activity.onStop observer")
            } catch (e: Throwable) {
                LogUtil.warn("  system media Activity.onStop Hook failed: " + e.message)
            }
            try {
                NativeHookRegistrar.install(module,c.getDeclaredMethod("onUserLeaveHint"),"systemMediaUserLeave",Hooker { chain ->
                        try {
                            val activity = chain.thisObject as? Activity
                            val revision=activity?.let { lifecycle.capture(it,current()) }
                            PlaybackEventHub.userLeave(activity) { revision!=null && lifecycle.valid(revision,current()) }
                        } catch (e: Throwable) {
                            LogUtil.warn("系统媒体后台离开检测异常: " + e.message)
                        }
                        chain.proceed()
                    })
                LogUtil.info("  ✓ system MediaSession background lifecycle")
            } catch (e: Throwable) {
                LogUtil.warn("  system media leave Hook missing: " + e.message)
            }
            try {
                NativeHookRegistrar.install(module,c.getDeclaredMethod("onDestroy"),"inAppMiniActivityDestroy",Hooker { chain ->
                        (chain.thisObject as? Activity)?.let { activity ->
                            lifecycle.destroy(activity)
                            MessageHookAudit.page(activity,"destroy")
                            MessagePageBoundary.left(activity)
                            LandscapeGestureFallback.clear(activity)
                            VideoDoubleTapDispatch.retireComment(activity)
                            NativeCommentSelection.retire(activity)
                            FeatureFaultGuard.run("activity-navigation-destroy") { NativeNavigationIndex.clear(activity) }
                            FeatureFaultGuard.run("activity-cleanup-destroy") { PlayerControlCleaner.retireWindow(activity) }
                            FeatureFaultGuard.run("activity-settings-destroy") { settingsEntry.onDestroyed(activity) }
                            FeatureFaultGuard.run("video-fill-destroy") { VideoFillController.left(activity) }
                            PlaybackEventHub.destroyed(activity)
                            if(current()===activity) {
                                resumeTasks.cancel();pauseTasks.cancel()
                                foreground(null)
                            }
                        }
                        chain.proceed()
                    })
            } catch (e: Throwable) {
                LogUtil.warn("应用内小窗生命周期清理 Hook 未命中: " + e.message)
            }
            // Scope the explicit Back route to the native series Activity.
            // Keep ordinary Back handling for all other screens.
            try {
                val series=Class.forName(NativeHookContract.SERIES,false,classLoader)
                val back=generateSequence<Class<*>>(series) { it.superclass }
                    .mapNotNull { type->runCatching { type.getDeclaredMethod("onBackPressed") }.getOrNull() }
                    .firstOrNull { it.returnType==Void.TYPE }
                if(back!=null)registrar.exact(back,"background-series-return","xh_background_series_back") { chain->
                    val owner=chain.thisObject as? Activity
                    if(owner==null || !SeriesExitPolicy.isSeries(owner.javaClass) || owner.isDestroyed ||
                        owner.isFinishing || current()!==owner)chain.proceed()
                    else {
                        val engine=NativePlaybackSession.currentFor(owner)
                        val previous=SeriesExitContext.enter(owner,engine,NativePlaybackSession.generation())
                        try {
                            LogUtil.info("全集返回: native Back owner="+owner.javaClass.simpleName+" engine="+(engine!=null))
                            if(BackgroundSeriesTransitionGuard.onExplicitBack(owner))null else chain.proceed()
                        } finally {
                            SeriesExitContext.leave(previous)
                            LogUtil.info("全集返回: native Back completed finishing="+owner.isFinishing)
                        }
                    }
                }
            } catch(e:Throwable) {
                LogUtil.warn("后台切集返回 Hook 未匹配 "+e.javaClass.simpleName)
            }
            // Native finish is authoritative, including predictive Back paths
            // that do not dispatch onBackPressed. Never force ordinary finish.
            try {
                val series=Class.forName(NativeHookContract.SERIES,false,classLoader)
                val finishMethods=listOfNotNull(
                    runCatching { series.getDeclaredMethod("finish") }.getOrNull(),
                    runCatching { c.getDeclaredMethod("finish") }.getOrNull(),
                    runCatching { c.getDeclaredMethod("finishAfterTransition") }.getOrNull()
                ).distinct()
                for((index,method) in finishMethods.withIndex())registrar.exact(method,
                    "series-navigation-finish","xh_series_navigation_finish_"+index) { chain->
                    val owner=chain.thisObject as? Activity
                    if(owner==null || !SeriesExitPolicy.isSeries(owner.javaClass))chain.proceed()
                    else {
                        val engine=NativePlaybackSession.engine()?.takeIf { NativePlaybackSession.ownsForRetirement(owner,it) }
                        val generation=NativePlaybackSession.generation()
                        val nested=SeriesExitContext.finishing(owner)
                        val previous=SeriesExitContext.enterFinish(owner,engine,generation)
                        try {
                            if(!nested)FeatureFaultGuard.run("series-explicit-exit") {
                                InAppPlaybackContinuity.beforeExplicitSeriesExit(owner,engine)
                                SystemMediaBridge.onSeriesExit(owner,engine)
                            }
                            chain.proceed()
                        } finally {
                            if(owner.isFinishing)SeriesExitContext.commitFinish(owner,engine,generation)
                            SeriesExitContext.leave(previous)
                            if(!nested)LogUtil.info("全集导航: finish completed="+owner.isFinishing+" generation="+generation)
                        }
                    }
                }
            } catch(e:Throwable) {
                LogUtil.warn("全集导航 finish 观察未匹配 "+e.javaClass.simpleName)
            }
            // Preserve both platform overload families, share the decision and event path.
            for((name,id) in listOf("startActivity" to "shoppingStartActivity",
                    "startActivityForResult" to "shoppingStartForResult"))registrar.methods(c,name,id) { chain->
                val intent=chain.getArg(0) as? Intent
                val source=chain.thisObject as? Activity
                if((name=="startActivity" || (chain.getArg(1) as? Int ?: 0)<0) && blockPromotion(intent))
                    return@methods null
                MessageHookAudit.launch(source,intent)
                if(blockLaunch(intent)) {
                    LogUtil.incr("shoppingActivityIntentBlocked")
                    null
                } else {
                    FeatureFaultGuard.run("message-launch-observation") { MessagePageBoundary.beforeLaunch(source,intent) }
                    var marker: String? = null
                    FeatureFaultGuard.run("activity-launch-observation") {
                        InAppPlaybackContinuity.beforeLaunch(source,intent)
                        marker = BackgroundSeriesTransitionGuard.onLaunchRequested(source,intent)
                    }
                    val tag = marker
                    if (tag == null || intent == null) chain.proceed() else {
                        intent.addCategory(tag)
                        try { chain.proceed() } finally { intent.removeCategory(tag) }
                    }
                }
            }
            LogUtil.info("  ✓ targeted shopping activity launch intercept")
        } catch (e: Exception) { LogUtil.error("lifecycle", e) }

        return resumeInstalled
    }
}
