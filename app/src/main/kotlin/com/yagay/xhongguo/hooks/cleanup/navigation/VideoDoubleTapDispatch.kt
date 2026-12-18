package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.VideoGesturePolicy
import java.lang.reflect.Method

/** Both native callbacks can fire for one gesture. Toggle once, block all phases. */
internal object VideoDoubleTapDispatch {
    private val gates=WeakIdentityStore<android.app.Activity,OrientationDoubleTapGate>()
    private val logged=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val listenerLayouts=WeakIdentityStore<Any,java.lang.ref.WeakReference<android.view.View>>()
    private const val LAND_ACTIVITY="com.dragon.read.component.shortvideo.impl.fullscreen.ShortSeriesLandActivity"
    private const val LAND_HOLDER="com.dragon.read.component.shortvideo.impl.fullscreen."
    private const val HOLDER="androidx.recyclerview.widget.RecyclerView\$ViewHolder"
    data class Surface(val activity:android.app.Activity,val landscape:Boolean,val source:String)
    fun rememberLayout(listener:Any?,layout:android.view.View?) {
        if(listener!=null && layout!=null)listenerLayouts[listener]=java.lang.ref.WeakReference(layout)
    }
    private fun holderView(value:Any?):android.view.View? {
        if(value==null || !NativeMetadataAccess.extendsType(value.javaClass,HOLDER))return null
        return runCatching { value.javaClass.getField("itemView").get(value) as? android.view.View }.getOrNull()
    }
    private fun boundView(receiver:Any):android.view.View? {
        listenerLayouts[receiver]?.get()?.let { return it }
        if(receiver is android.view.View)return receiver
        // A verified callback owner holds one native gesture layout or a
        // RecyclerView holder. Read existing fields; never inflate a view.
        val fields=receiver.javaClass.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
            (NativeMetadataAccess.extendsType(it.type,NativeDoubleTapContract.GESTURE_LAYOUT) ||
                NativeMetadataAccess.extendsType(it.type,HOLDER)) }
        return fields.mapNotNull { field->
            runCatching { field.isAccessible=true;val value=field.get(receiver);(value as? android.view.View) ?: holderView(value) }.getOrNull()
        }.distinct().singleOrNull()
    }
    fun resolve(receiver:Any?,foreground:android.app.Activity?):Surface? {
        if(receiver==null || Looper.myLooper()!=Looper.getMainLooper())return null
        val view=boundView(receiver)
        val owner=if(view!=null) {
            if(!view.isAttachedToWindow)return null
            val a=MessagePageBoundary.activity(view.context) ?:return null
            if(view.rootView!==a.window.peekDecorView()?.rootView)return null
            a
        } else foreground ?:return null
        if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus() || owner.isInPictureInPictureMode ||
            MessagePageBoundary.protected(owner))return null
        val nativeLand=NativeMetadataAccess.extendsType(owner.javaClass,LAND_ACTIVITY)
        val callbackLand=receiver.javaClass.name.startsWith(LAND_HOLDER)
        // A dedicated fullscreen callback is valid only on its own native
        // player window; never apply it to a stale portrait activity.
        if(callbackLand && !nativeLand)return null
        val landscape=nativeLand || owner.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return Surface(owner,landscape,if(view!=null)"native-bound-view" else "focused-activity")
    }
    fun consume(method:Method,event:MotionEvent?,mode:Int,owner:android.app.Activity?,landscape:Boolean) {
        LogUtil.incr("videoDoubleTapConsumed")
        val key=VideoGesturePolicy.key(landscape)
        val route=method.declaringClass.name+"."+method.name
        val phase=event?.actionMasked ?: -1
        if(logged.add(route+":"+phase+":"+mode+":"+landscape))LogUtil.info("视频双击: consumed route=$route phase=$phase mode="+VideoGesturePolicy.labels[VideoGesturePolicy.normalize(mode)]+" landscape=$landscape")
        if(mode==VideoGesturePolicy.DISABLED) {
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"native double tap suppressed")
            return
        }
        if(event==null || owner==null || owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus() ||
            Looper.myLooper()!=Looper.getMainLooper())return
        // Native callbacks can report the first tap and the second ACTION_DOWN.
        // Consume both phases but dispatch at most one module action.
        if(method.name=="onDoubleTapEvent" && phase!=MotionEvent.ACTION_DOWN)return
        dispatchDoubleTap(owner,event.eventTime,mode,landscape,"native-listener")
    }
    fun fromLandscapeWindow(owner:android.app.Activity,event:MotionEvent,mode:Int) {
        if(!LandscapePlaybackControls.isLandscape(owner) || !owner.hasWindowFocus() ||
            owner.isFinishing || owner.isDestroyed || mode==VideoGesturePolicy.OFFICIAL)return
        if(mode==VideoGesturePolicy.DISABLED) {
            FeatureTrace.featureBatched(VideoGesturePolicy.LANDSCAPE,FeatureTrace.Stage.APPLIED,"verified landscape window double tap suppressed")
            return
        }
        dispatchDoubleTap(owner,event.eventTime,mode,true,"landscape-window")
    }
    private fun dispatchDoubleTap(owner:android.app.Activity,eventTime:Long,mode:Int,landscape:Boolean,source:String) {
        val gate=gates.getOrPut(owner) { OrientationDoubleTapGate() }
        if(!gate.accept(landscape,eventTime,android.view.ViewConfiguration.getDoubleTapTimeout().toLong()))return
        val key=VideoGesturePolicy.key(landscape)
        FeatureTrace.featureBatched(key,FeatureTrace.Stage.TRIGGERED,"double tap source=$source mode=$mode")
        FeatureFaultGuard.run("video-double-tap-action") {
            when(mode) {
                VideoGesturePolicy.TOGGLE -> {
                    val before=ControlRevealController.revision()
                    ControlRevealController.requestToggle()
                    if(ControlRevealController.revision()!=before)
                        FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"control reveal toggled")
                    else FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"active playback controls unavailable")
                }
                VideoGesturePolicy.COMMENT -> openComment(owner,key)
                VideoGesturePolicy.PLAY_PAUSE -> togglePlayback(owner,key)
            }
        }
    }
    private fun togglePlayback(owner:android.app.Activity,key:String) {
        val landscape=key==VideoGesturePolicy.LANDSCAPE
        if(landscape && LandscapePlaybackControls.isLandscape(owner)) {
            val target=LandscapePlaybackTarget.read(owner,true)
            if(target!=null) {
                val play=target.state==2
                if(!PlaybackTransport.landscapeUser(owner,target)) {
                    FeatureTrace.featureBatched(key,FeatureTrace.Stage.BLOCKED,"landscape native command declined")
                    return
                }
                // Never replay a command on timeout or after another swipe.
                val ref=java.lang.ref.WeakReference(owner)
                val handler=android.os.Handler(Looper.getMainLooper())
                var finished=false
                for(delay in listOf(0L,150L,450L,1000L))handler.postDelayed({
                    if(finished)return@postDelayed
                    val activity=ref.get() ?:return@postDelayed
                    val live=LandscapePlaybackTarget.read(activity)
                    if(live!=null && target.same(live) && live.state!=target.state) {
                        finished=true
                        LogUtil.info("横屏双击 原生状态已确认 play=$play")
                        FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"landscape wrapper state confirmed")
                    } else if(delay==1000L)LogUtil.info("横屏双击 原生状态未确认或已切集")
                },delay)
                return
            }
            Hooks.reconcileLandscapeTap(owner,"double-tap")
            val current=NativePlaybackSession.currentFor(owner) ?:return
            val root=owner.window.peekDecorView() ?:return
            if(NativeCommentSelection.current(owner)!=null ||
                NativeHostContractResolver.uniqueVisibleEngine(owner,root)!==current ||
                !NativePlaybackSession.permitsLandscapeGesture(current))return
        }
        val engine=NativePlaybackSession.currentFor(owner)
        val state=NativePlaybackSession.state(engine)
        if(landscape && (engine==null || state !in setOf(1,2)))
            LogUtil.info("横屏双击 未执行 ownerMatched=${engine!=null} state=$state ownership=${NativePlaybackSession.ownership()}")
        if(engine==null || state !in setOf(1,2)) {
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"confirmed foreground playing/paused session unavailable")
            return
        }
        val play=state==2
        val before=NativePlaybackSession.identity(engine) ?: run {
            if(landscape)LogUtil.info("横屏双击 视频身份已变化")
            return
        }
        if(!PlaybackTransport.user(engine,play,PlaybackTransport.Reason.GESTURE)) {
            if(landscape)LogUtil.info("横屏双击 播放器拒绝操作 play=$play")
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.BLOCKED,"native playback command declined")
            return
        }
        // Observe actual state, not just acceptance of the native invocation.
        val expected=if(play)1 else 2
        val ref=java.lang.ref.WeakReference(owner)
        val decoder=java.lang.ref.WeakReference(engine)
        val handler=android.os.Handler(Looper.getMainLooper())
        var confirmed=false
        for(delay in listOf(0L,150L,450L,1000L))handler.postDelayed({
            val current=ref.get()
            val target=decoder.get()
            if(!confirmed && current!=null && current.hasWindowFocus() && target!=null &&
                NativePlaybackSession.currentFor(current)===target &&
                NativePlaybackSession.matches(target,target,before.videoId,before.generation)) {
                if(NativePlaybackSession.state(target)==expected) {
                    confirmed=true
                    if(landscape)LogUtil.info("横屏双击 状态已确认 play=$play")
                    FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"native play/pause confirmed")
                } else if(delay==1000L)FeatureTrace.featureBatched(key,FeatureTrace.Stage.OBSERVED,"play/pause requested; confirmation pending")
            }
        },delay)
    }
    private class CommentRequest(owner:android.app.Activity,window:android.os.IBinder,val videoId:String,
        val orientation:Int,val key:String,val sentAt:Long) {
        val owner=java.lang.ref.WeakReference(owner)
        val window=java.lang.ref.WeakReference(window)
    }
    private class CommentBinding(val activity:java.lang.reflect.Field,val dialog:java.lang.reflect.Field,
        val dialogVideo:java.lang.reflect.Field,val nativeSecond:Method?) {
        fun confirmedVideoId(helper:Any):String? {
            val value=dialogVideo.get(helper) ?:return null
            return if(nativeSecond!=null)nativeSecond.invoke(value) as? String
                else (value as? android.util.Pair<*,*>)?.second as? String
        }
    }
    private var pending:CommentRequest?=null
    private val commentHandler=android.os.Handler(Looper.getMainLooper())
    fun commentSelectionChanged(owner:android.app.Activity,videoId:String?) {
        LandscapeGestureFallback.selectionChanged(owner,videoId)
        val request=pending ?:return
        if(request.owner.get()===owner && !CommentConfirmationPolicy.sameVideo(request.videoId,videoId)) {
            pending=null
            FeatureTrace.featureBatched(request.key,FeatureTrace.Stage.BLOCKED,"comment request belongs to an older selection")
        }
    }
    fun retireComment(owner:android.app.Activity) {
        if(pending?.owner?.get()===owner)pending=null
    }
    private fun openComment(owner:android.app.Activity,key:String) {
        if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus())return
        val window=owner.window.peekDecorView()?.windowToken ?:return
        val landscape=LandscapePlaybackControls.isLandscape(owner)
        var sent:CommentRequest?=null
        val prepare:(String)->Unit={ vid->
            val request=CommentRequest(owner,window,vid,owner.resources.configuration.orientation,
                key,android.os.SystemClock.elapsedRealtime())
            pending=request;sent=request
            FeatureTrace.feature(key,FeatureTrace.Stage.OBSERVED,
                if(landscape)"dispatching native landscape comment click" else "dispatching native comment event")
        }
        val action=if(landscape)NativeLandscapeCommentAction.open(owner,prepare) else NativeCommentAction.open(owner,prepare)
        when(action) {
            NativeCommentAction.Result.SENT -> sent?.let { request->
                if(pending===request)commentHandler.postDelayed({
                    if(pending===request) {
                        pending=null
                        FeatureTrace.feature(key,FeatureTrace.Stage.MISSING,"native event sent but matching visible dialog was not confirmed")
                    }
                },3100L)
            }
            NativeCommentAction.Result.MISSING -> {
                retireComment(owner)
                FeatureTrace.feature(key,FeatureTrace.Stage.MISSING,if(landscape)"no verified selected landscape comment control" else "no unique native comment receiver for selected holder/window")
            }
            NativeCommentAction.Result.FAILED -> {
                retireComment(owner)
                FeatureTrace.feature(key,FeatureTrace.Stage.ERROR,"native comment event failed")
            }
        }
    }
    private fun confirmComment(request:CommentRequest,binding:CommentBinding,receiver:Any) {
        if(pending!==request)return
        val owner=request.owner.get() ?:return
        val window=request.window.get() ?:return
        if(owner.isFinishing || owner.isDestroyed || binding.activity.get(receiver)!==owner ||
            owner.window.peekDecorView()?.windowToken!==window ||
            !CommentConfirmationPolicy.inWindow(request.orientation,owner.resources.configuration.orientation,
                android.os.SystemClock.elapsedRealtime()-request.sentAt) ||
            !CommentConfirmationPolicy.sameVideo(request.videoId,binding.confirmedVideoId(receiver)))return
        if((binding.dialog.get(receiver) as? android.app.Dialog)?.isShowing!=true)return
        pending=null
        FeatureTrace.feature(request.key,FeatureTrace.Stage.APPLIED,"official comment dialog visible for requested video")
    }
    fun installCommentEvidence(loader:ClassLoader,registrar:NativeHookRegistrar) {
        NativeCommentAction.install(loader,registrar)
        NativeLandscapeCommentAction.installSelectionObserver(loader,registrar)
        runCatching {
            val helper=Class.forName("com.dragon.read.component.shortvideo.impl.rightview.comment.CommentDialogHelper",false,loader)
            fun field(name:String,type:Class<*>)=helper.getDeclaredField(name).apply {
                require(this.type==type && !java.lang.reflect.Modifier.isStatic(modifiers));isAccessible=true
            }
            val video=helper.getDeclaredField("curCommentSeriesIdVid").apply {
                require(!java.lang.reflect.Modifier.isStatic(modifiers))
                isAccessible=true
            }
            // The injected module and the host can load different Kotlin runtimes.
            val nativeSecond=if(video.type==android.util.Pair::class.java)null else {
                val nativePair=video.type
                // The host may rename its own Kotlin runtime. Bind the
                // actual field type, not a guessed class-loader alias.
                nativePair.getMethod("getSecond").apply {
                    require(!java.lang.reflect.Modifier.isStatic(modifiers) && returnType==Any::class.java)
                }
            }
            val binding=CommentBinding(field("activity",android.app.Activity::class.java),
                field("commentDialog",android.app.Dialog::class.java),video,nativeSecond)
            val callback=helper.getDeclaredMethod("onDialogShow",String::class.java).apply {
                require(returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
            }
            registrar.exact(callback,"double-tap-comment-dialog","xh_double_tap_comment_dialog") { chain ->
                val result=chain.proceed()
                FeatureFaultGuard.run("double-tap-comment-dialog") {
                    val request=pending ?:return@run
                    val receiver=chain.thisObject ?:return@run
                    confirmComment(request,binding,receiver)
                    if(pending===request && binding.activity.get(receiver)===request.owner.get()) {
                        val ref=java.lang.ref.WeakReference(receiver)
                        commentHandler.post {
                            FeatureFaultGuard.run("double-tap-comment-dialog") {
                                ref.get()?.let { confirmComment(request,binding,it) }
                            }
                        }
                    }
                }
                result
            }
        }.onFailure { LogUtil.warn("双击评论: 原生弹窗确认合同未匹配 "+it.javaClass.simpleName+" "+it.message) }
    }

}
/** Deduplicate overlapping callbacks within one orientation only. */
internal class OrientationDoubleTapGate {
    private val portrait=DoubleTapOnce()
    private val landscape=DoubleTapOnce()
    fun accept(isLandscape:Boolean,eventTime:Long,window:Long)=
        (if(isLandscape)landscape else portrait).accept(eventTime,window)
}
internal class DoubleTapOnce {
    private var last=Long.MIN_VALUE
    fun accept(eventTime:Long,window:Long):Boolean {
        if(last!=Long.MIN_VALUE && kotlin.math.abs(eventTime-last)<=window)return false
        last=eventTime
        return true
    }
}
