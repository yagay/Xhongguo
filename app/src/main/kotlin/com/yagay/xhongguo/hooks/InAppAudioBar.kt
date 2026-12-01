package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.res.Configuration
import android.util.TypedValue
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.ui.UiTheme
import java.lang.ref.WeakReference

/** Presentation only: no decoder, no Surface and no independent playback state.
 * The page or official audio manager owns the session. */
internal object InAppAudioBar {
    @Volatile private var configured=false
    @Volatile private var allowFallback=true
    private val fallbackSession get()=VideoPresentationCoordinator.fallbackRecord()
    val enabled:Boolean get()=configured || isFallback(NativePlaybackSession.engine())
    fun isFallback(engine:Any?)=VideoPresentationCoordinator.isFallback(engine)
    fun fallback(owner:Activity?,engine:Any,reason:String,force:Boolean=false) {
        if(!InAppMiniPlayer.displayEnabled || (!allowFallback && !force) ||
            NativePlaybackSession.engine()!==engine || NativeMetadataAccess.call(engine,"isReleased")==true)return
        val identity=NativePlaybackSession.identity(engine) ?: return
        if(owner!=null && identity.owner!==owner)return
        if(!PlaybackDisplaySnapshot.valid(identity))return
        if(!VideoPresentationCoordinator.chooseAudioFallback(identity,owner,force))return
        dismissed.clear()
        if(owner!=null)requestPage(owner,engine,reason) else refresh()
        LogUtil.info("统一显示: 视频小窗降级到迷你播放条 reason=$reason")
    }
    fun clearFallback(engine:Any?=null) {
        val old=VideoPresentationCoordinator.clearFallback(engine) ?: return
        val had=old.engine.get()!=null
        if(had && !configured) {
            page=null;pending=null;epoch.invalidate();hideWindow()
        }
    }
    fun videoMounted(engine:Any) {
        if(InAppMiniPlayer.hasLease(engine) && NativePlaybackSession.identity(engine)!=null)clearFallback(engine)
    }
    var bottomBar:((Activity)->View?)?=null
    private val main=Handler(Looper.getMainLooper())
    private var front=WeakReference<Activity>(null)
    private data class Page(val owner:WeakReference<Activity>,val engine:WeakReference<Any>,
        val reason:String,val task:Int,val generation:Long,val videoId:String?,val ownership:NativePlaybackSession.Ownership)
    private var page:Page?=null
    private var pending:Page?=null
    private val epoch=PresentationTaskScope()
    private var shown:Bar?=null
    fun visible()=shown?.view?.isAttachedToWindow==true
    private var dismissed=WeakReference<Any>(null)
    private var dismissedGeneration=-1L
    private fun isDismissed(engine:Any)=dismissed.get()===engine && dismissedGeneration==NativePlaybackSession.generation()
    private fun currentPage(p:Page,engine:Any):Boolean {
        val identity=NativePlaybackSession.identity(engine) ?: return false
        return p.engine.get()===engine && identity.owner===p.owner.get() && identity.generation==p.generation &&
            identity.videoId==p.videoId && identity.ownership==p.ownership
    }
    private data class BarPalette(val dark:Boolean,val accent:Int,val surface:Int,val outline:Int,val muted:Int,
        val text:Int,val secondary:Int,val radius:Int,val controlRadius:Int)
    private class Bar(val activity:Activity,val engine:Any,val manager:Boolean,val root:FrameLayout,
        val view:FrameLayout,val title:TextView,val detail:TextView,val cover:ImageView,
        val play:Glyph,val previous:Glyph,val next:Glyph,val close:Glyph,val progress:ProgressBar,
        val elapsed:TextView,val duration:TextView) {
        var palette:BarPalette?=null
        var themeSource:String?=null
        var vid:String?=null
        var generation:Long=-1L
        var mediaRevision:Long=-1L
        var businessId:String?=null
        var episode:String?=null
        var controlsAt=0L
        var metadataAt=0L
        val artwork=MediaArtworkBinding({activity.applicationContext},
            { shown===this && view.isAttachedToWindow },{engine},
            {bitmap->cover.setImageBitmap(bitmap)},confirmed=true,label="迷你播放条")
        var layoutListener:View.OnLayoutChangeListener?=null
    }
    fun configure(value:Boolean,fallback:Boolean=true) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { configure(value,fallback) };return }
        allowFallback=fallback
        if(!InAppMiniPlayer.displayEnabled || (!fallback && fallbackSession?.forced==false))clearFallback()
        if(configured==value) return
        configured=value
        if(!value && !enabled) {
            page=null; pending=null; epoch.invalidate(); dismissed.clear()
            hideWindow()
        } else refresh()
    }
    fun hasPage(a:Activity)=page?.owner?.get()===a || pending?.owner?.get()===a
    fun returnedToPlayer(a:Activity) { if(hasPage(a)) clearPage("player-visible") }
    fun clearPage(reason:String) {
        val old=page
        if(fallbackSession?.owner?.get()!=null)clearFallback()
        pending=null; page=null; epoch.invalidate()
        if(old!=null && shown?.manager==false) hideWindow()
    }
    fun onPageDestroyed(a:Activity) {
        if(hasPage(a)) clearPage("owner-destroyed")
        if(front.get()===a) front.clear()
        if(shown?.activity===a) hideWindow()
    }
    fun onPageResumed(a:Activity) {
        val p=page ?: pending ?: return
        val engine=p.engine.get()
        if(p.owner.get()===a && engine!=null &&
            PlayerVisibilityController.resolve(a,a,engine)==PlayerVisibilityPolicy.State.NORMAL)
            clearPage("owner-resumed")
    }
    fun requestPage(owner:Activity,engine:Any,reason:String) {
        if(!enabled || (NativePlaybackSession.engine()!==engine) ||
            (!NativePlaybackSession.confirmedPlaying(engine) && !isFallback(engine))) return
        val identity=NativePlaybackSession.identity(engine) ?: return
        if(identity.owner!==owner)return
        if(page?.let { currentPage(it,engine) }==true) { refresh(); return }
        if(pending?.let { currentPage(it,engine) }==true) return
        val ticket=epoch.next()
        val p=Page(WeakReference(owner),WeakReference(engine),reason,owner.taskId,identity.generation,identity.videoId,identity.ownership)
        pending=p
        epoch.postDelayed(ticket,{
            if(pending!==p)return@postDelayed
            pending=null
            val a=p.owner.get() ?: return@postDelayed
            val e=p.engine.get() ?: return@postDelayed
            if(!enabled || NativePlaybackSession.currentFor(a)!==e ||
                !currentPage(p,e) || PlaybackCoordinator.isAppBackground())return@postDelayed
            page=p
            dismissed.clear()
            refresh()
        },260L)
    }
    fun onResumed(a:Activity) {
        front=WeakReference(a)
        refresh()
    }
    fun onStopped(a:Activity?) {
        if(a!=null && front.get()===a) { front.clear(); hideWindow() }
    }
    fun onEngine(engine:Any,action:String) {
        if((action=="play" && fallbackSession?.engine?.get()!=null && !isFallback(engine)) ||
            ((action=="stop" || action.startsWith("release")) && fallbackSession?.engine?.get()===engine))clearFallback()
        if(action=="stop" || action.startsWith("release")) {
            if(page?.engine?.get()===engine || pending?.engine?.get()===engine) clearPage("engine-end")
            if(shown?.engine===engine) hideWindow()
        }
        if(enabled) refresh()
    }
    private fun dp(a:Activity,n:Int)=(a.resources.displayMetrics.density*n+0.5f).toInt()
    private fun alive(a:Activity)=!a.isDestroyed && !a.isFinishing
    private fun eligible(a:Activity):Pair<Any,Boolean>? {
        if(!enabled || PlaybackCoordinator.isAppBackground() || !alive(a) || !a.hasWindowFocus() ||
            !VideoPresentationCoordinator.audioSlotAvailable())return null
        NativeSeriesMiniBridge.audioBarEngine(a)?.let {
            if(!isDismissed(it) && NativePlaybackSession.identity(it)!=null)
                return it to true
        }
        val p=page ?: return null
        val e=p.engine.get() ?: return null
        val owner=p.owner.get() ?: return null
        if(!alive(owner) || a.taskId!=p.task || a.packageName!=owner.packageName ||
            NativePlaybackSession.currentFor(owner)!==e || PlaybackTransport.current()!==e ||
            !currentPage(p,e) || isDismissed(e) || NativeSeriesMiniBridge.ownsEngine(e)) return null
        if(PlayerVisibilityController.resolve(owner,a,e)!=PlayerVisibilityPolicy.State.HIDDEN)return null
        return e to false
    }
    private val tick=object:Runnable {
        override fun run() {
            if(!enabled) return
            update()
        }
    }
    fun refresh() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { refresh() };return }
        if(!enabled) return
        RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,100L,tick)
    }
    fun hideWindow() {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { hideWindow() };return }
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY)
        val old=shown ?: return
        shown=null
        old.artwork.clear()
        old.layoutListener?.let { old.root.removeOnLayoutChangeListener(it) }
        (old.view.parent as? ViewGroup)?.removeView(old.view)
    }
    private fun update() {
        val a=front.get()
        val target=a?.let { eligible(it) }
        if(a==null || target==null) {
            hideWindow()
            // Only retry briefly while an in-app owner exists but window focus
            // is transitioning. Never poll once app has no retained session.
            if(enabled && a!=null && alive(a) && !PlaybackCoordinator.isAppBackground() &&
                (page!=null || NativeSeriesMiniBridge.audioBarEngine(a)!=null))
                RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,750L,tick)
            return
        }
        val (engine,manager)=target
        var b=shown
        if(b==null || b.activity!==a || b.engine!==engine || b.manager!=manager || !b.view.isAttachedToWindow) {
            hideWindow()
            val identity=NativePlaybackSession.identity(engine) ?: return
            if(!VideoPresentationCoordinator.audioSlotAvailable(identity))return
            b=mount(a,engine,manager) ?: return
            // addView may invoke native UI callbacks synchronously. A video
            // reservation or an engine replacement during mount wins.
            if(!VideoPresentationCoordinator.audioSlotAvailable(identity) || eligible(a)?.first!==engine) {
                b.artwork.clear()
                b.layoutListener?.let { b.root.removeOnLayoutChangeListener(it) }
                (b.view.parent as? ViewGroup)?.removeView(b.view)
                return
            }
            shown=b
        }
        updateTheme(b)
        position(b)
        b.play.pause=NativePlaybackSession.playing(engine)
        b.play.contentDescription=if(b.play.pause) "暂停" else "播放"
        val identity=NativePlaybackSession.identity(engine)
        if(identity==null) {
            RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,750L,tick)
            return
        }
        val id=identity.videoId
        val now=android.os.SystemClock.uptimeMillis()
        val generation=identity.generation
        val businessId=MediaMetadataRepository.businessIdentity(engine)
        if(shown!==b || !PlaybackDisplaySnapshot.valid(identity)) {
            RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,750L,tick)
            return
        }
        val changed=id!=b.vid || generation!=b.generation || businessId!=b.businessId
        if(changed || b.mediaRevision!=MediaMetadataRepository.revision() || now-b.metadataAt>=2500L) {
            b.vid=id; b.generation=generation; b.businessId=businessId; b.metadataAt=now
            if(changed) { b.title.text="正在播放的短剧"; b.episode=null; b.artwork.clear(); b.cover.setImageDrawable(null) }
            val meta=runCatching { PlaybackDisplaySnapshot.metadata(identity) }.getOrNull()
            b.mediaRevision=if(meta!=null)MediaMetadataRepository.revision() else -1L
            if(meta!=null) {
                b.title.text=meta.title ?: "正在播放的短剧"
                b.episode=meta.episode
                if(meta.artwork==null)b.artwork.clear()
                else b.artwork.update(meta.artwork,"audio-bar")
                if(b.artwork.bitmap==null)b.cover.setImageDrawable(null)
            }
        }
        val detail=b.episode ?: if(b.play.pause)"持续播放中" else "已暂停"
        if(b.detail.text.toString()!=detail)b.detail.text=detail
        if(changed || now-b.controlsAt>=1500L) {
            val controls=PlaybackDisplaySnapshot.controls(identity)
            b.controlsAt=if(controls!=null)now else 0L
            val previous=controls?.previous==true
            val next=controls?.next==true
            b.previous.isEnabled=previous; b.previous.alpha=if(previous)1f else .32f
            b.next.isEnabled=next; b.next.alpha=if(next)1f else .32f
        }
        val sample=PlaybackDisplaySnapshot.timeline(engine)?.takeIf {
            it.generation==generation && it.videoId==id && PlaybackDisplaySnapshot.valid(identity)
        }
        if(shown!==b || !PlaybackDisplaySnapshot.valid(identity)) {
            RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,750L,tick)
            return
        }
        val progress=sample?.let { (it.position*1000/it.duration).toInt() } ?: 0
        val elapsed=sample?.let { PlaybackTimelineProvider.format(it.position) } ?: "--:--"
        val duration=sample?.let { PlaybackTimelineProvider.format(it.duration) } ?: "--:--"
        if(b.progress.progress!=progress)b.progress.progress=progress
        if(b.elapsed.text.toString()!=elapsed)b.elapsed.text=elapsed
        if(b.duration.text.toString()!=duration)b.duration.text=duration
        RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY)
        RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.AUDIO_BAR_DISPLAY,750L,tick)
    }
    private fun valid(b:Bar)=shown===b && eligible(b.activity)?.first===b.engine
    private fun command(b:Bar,work:()->Unit) {
        if(!valid(b))return
        val identity=NativePlaybackSession.identity(b.engine) ?: return
        VideoPresentationCoordinator.command(b,identity) { if(valid(b))work() }
    }
    private fun returnToPage(b:Bar) {
        if(!valid(b)) return
        if(b.manager) {
            hideWindow()
            NativeSeriesMiniBridge.expand(b.activity)
            return
        }
        val p=page ?: return
        val owner=p.owner.get() ?: return
        val engine=p.engine.get() ?: return
        if(!alive(owner)) return
        clearPage("bar-expand")
        runCatching {
            InAppMiniPlayer.returnToPlayer(owner,b.activity,engine,drawer=p.reason.contains("drawer"))
        }.onFailure { LogUtil.error("迷你播放条返回失败",it) }
    }
    private data class ThemeDecision(val dark:Boolean,val source:String)
    private data class AudioTheme(val theme:UiTheme,val source:String)

    // Prefer the actual native navigation surface over a potentially static
    // Activity theme. Never sample video pixels or our own playback bar.
    private fun neutralTone(color:Int):Boolean? {
        if(Color.alpha(color)<230)return null
        val r=Color.red(color);val g=Color.green(color);val b=Color.blue(color)
        if(maxOf(r,g,b)-minOf(r,g,b)>36)return null
        val l=Color.luminance(color)
        return when { l<=.15f -> true;l>=.65f -> false;else -> null }
    }
    private fun surfaceTone(v:View):Boolean? {
        val drawable=v.background ?: return null
        val color=v.backgroundTintList?.let { it.getColorForState(v.drawableState,it.defaultColor) }
            ?: when(drawable) {
                is android.graphics.drawable.ColorDrawable -> drawable.color
                is GradientDrawable -> drawable.color?.let { it.getColorForState(v.drawableState,it.defaultColor) }
                else -> null
            }
        if(drawable.alpha<230 || v.alpha<.9f)return null
        return color?.let(::neutralTone)
    }
    private fun autoDark(a:Activity):ThemeDecision {
        val nav=runCatching { bottomBar?.invoke(a) }.getOrNull()
            ?.takeIf { it.isAttachedToWindow && it.isShown && it.width>0 && it.height>0 }
        if(nav!=null) {
            // A tab bar can be transparent while its native frame owns the
            // background. Do not inspect full-screen ancestors or video views.
            var node:View?=nav
            repeat(3) {
                val v=node ?: return@repeat
                if(v.height>nav.height*2 || v.width<nav.width*.9f)node=null
                else {
                    surfaceTone(v)?.let { return ThemeDecision(it,"native-navigation-surface") }
                    node=v.parent as? View
                }
            }
            if(nav is ViewGroup) {
                val tones=NativeNavigationIndex.visibleLabels(nav).mapNotNull { (view,label)->
                    val text=view as? TextView ?: return@mapNotNull null
                    if(text.alpha<.9f)return@mapNotNull null
                    neutralTone(text.currentTextColor)?.let { label to !it }
                }.distinctBy { it.first }.map { it.second }
                if(tones.size>=2 && tones.all { it==tones.first() })
                    return ThemeDecision(tones.first(),"native-navigation-labels")
            }
        }
        val mask=Configuration.UI_MODE_NIGHT_MASK
        val local=a.resources.configuration.uiMode and mask
        val app=a.applicationContext.resources.configuration.uiMode and mask
        val system=android.content.res.Resources.getSystem().configuration.uiMode and mask
        fun defined(mode:Int)=mode==Configuration.UI_MODE_NIGHT_YES || mode==Configuration.UI_MODE_NIGHT_NO
        if(defined(local) && local!=app)
            return ThemeDecision(local==Configuration.UI_MODE_NIGHT_YES,"activity-override")
        // When the native navigation is absent, only use the content root's
        // own solid neutral background, never arbitrary descendants.
        a.findViewById<View>(android.R.id.content)?.let { root->
            surfaceTone(root)?.let { return ThemeDecision(it,"native-content-surface") }
        }
        if(defined(local))return ThemeDecision(local==Configuration.UI_MODE_NIGHT_YES,"activity-configuration")
        if(defined(app))return ThemeDecision(app==Configuration.UI_MODE_NIGHT_YES,"application-configuration")
        if(defined(system))return ThemeDecision(system==Configuration.UI_MODE_NIGHT_YES,"system-configuration")
        val flag=TypedValue()
        val light=runCatching {
            if(a.theme.resolveAttribute(android.R.attr.isLightTheme,flag,true) &&
                flag.type==TypedValue.TYPE_INT_BOOLEAN)flag.data!=0 else null
        }.getOrNull()
        return ThemeDecision(light==false,"theme-attribute-fallback")
    }
    private fun audioTheme(a:Activity):AudioTheme {
        val prefs=ModuleSettingsStore.prefs(a)
        val mode=prefs.getInt("mini_audio_bar_theme",0).coerceIn(0,2)
        val decision=if(mode==0)autoDark(a) else ThemeDecision(mode==2,"manual")
        return AudioTheme(UiTheme(a,prefs,if(decision.dark)2 else 1),decision.source)
    }
    private fun updateTheme(b:Bar,choice:AudioTheme=audioTheme(b.activity)) {
        val theme=choice.theme
        val palette=BarPalette(theme.dark,theme.accent,theme.surface,theme.outline,theme.muted,
            theme.text,theme.secondary,theme.cardRadius,theme.controlRadius)
        if(b.themeSource!=choice.source || b.palette?.dark!=palette.dark) {
            b.themeSource=choice.source
            LogUtil.info("迷你播放条主题 dark="+theme.dark+" source="+choice.source)
        }
        if(b.palette==palette)return
        b.palette=palette
        b.view.background=theme.card(theme.cardRadius)
        b.cover.background=theme.shape(theme.muted,theme.controlRadius)
        b.title.setTextColor(theme.text)
        b.detail.setTextColor(theme.secondary)
        b.elapsed.setTextColor(theme.secondary)
        b.duration.setTextColor(theme.secondary)
        b.previous.recolor(theme.text,theme.dark)
        b.next.recolor(theme.text,theme.dark)
        b.play.recolor(theme.accent,theme.dark)
        b.close.recolor(theme.secondary,theme.dark)
        b.progress.progressTintList=ColorStateList.valueOf(theme.accent)
        b.progress.progressBackgroundTintList=ColorStateList.valueOf(theme.muted)
    }
    private fun mount(a:Activity,engine:Any,manager:Boolean):Bar? {
        val root=a.findViewById<View>(android.R.id.content) as? FrameLayout ?: return null
        val choice=audioTheme(a)
        val theme=choice.theme
        val fg=theme.text
        val muted=theme.secondary
        val shape=theme.card(theme.cardRadius)
        val bar=FrameLayout(a).apply {
            tag="XHONGGUO_AUDIO_BAR"; background=shape; clipToOutline=true
            elevation=dp(a,8).toFloat(); isClickable=true
        }
        val row=LinearLayout(a).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(a,8),0,dp(a,4),0)
        }
        bar.addView(row,FrameLayout.LayoutParams(-1,dp(a,53),Gravity.TOP))
        val cover=ImageView(a).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            background=theme.shape(theme.muted,theme.controlRadius)
            clipToOutline=true; contentDescription="返回正在播放的短剧"
        }
        row.addView(cover,LinearLayout.LayoutParams(dp(a,43),dp(a,43)))
        val labels=LinearLayout(a).apply {
            orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL; isClickable=true
            setPadding(dp(a,9),0,dp(a,4),0)
        }
        val title=theme.label("正在播放的短剧",14,fg,true).apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END }
        val detail=theme.label("",12,muted).apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END }
        labels.addView(title); labels.addView(detail)
        row.addView(labels,LinearLayout.LayoutParams(0,-1,1f))
        val previous=Glyph(a,3,fg).apply { contentDescription="上一集"; isEnabled=false;alpha=.32f }
        val play=Glyph(a,0,theme.accent).apply { contentDescription="暂停" }
        val next=Glyph(a,1,fg).apply { contentDescription="下一集" }
        val close=Glyph(a,2,muted).apply { contentDescription="关闭并暂停" }
        next.isEnabled=false;next.alpha=.32f
        row.addView(previous,LinearLayout.LayoutParams(dp(a,34),dp(a,48)))
        row.addView(play,LinearLayout.LayoutParams(dp(a,38),dp(a,48)))
        row.addView(next,LinearLayout.LayoutParams(dp(a,34),dp(a,48)))
        row.addView(close,LinearLayout.LayoutParams(dp(a,30),dp(a,48)))
        val progress=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=1000; progressTintList=ColorStateList.valueOf(theme.accent); progressBackgroundTintList=ColorStateList.valueOf(theme.muted)
        }
        val timeRow=LinearLayout(a).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(a,9),0,dp(a,9),dp(a,3))
        }
        fun timeLabel()=theme.label("--:--",10,muted).apply {
            maxLines=1; typeface=android.graphics.Typeface.MONOSPACE
        }
        val elapsed=timeLabel()
        val duration=timeLabel()
        timeRow.addView(elapsed,LinearLayout.LayoutParams(-2,-2))
        timeRow.addView(progress,LinearLayout.LayoutParams(0,dp(a,3),1f).apply {
            leftMargin=dp(a,7);rightMargin=dp(a,7)
        })
        timeRow.addView(duration,LinearLayout.LayoutParams(-2,-2))
        bar.addView(timeRow,FrameLayout.LayoutParams(-1,dp(a,23),Gravity.BOTTOM))
        val b=Bar(a,engine,manager,root,bar,title,detail,cover,play,previous,next,close,progress,elapsed,duration)
        updateTheme(b,choice)
        cover.setOnClickListener { command(b) { returnToPage(b) } }
        labels.setOnClickListener { command(b) { returnToPage(b) } }
        play.setOnClickListener {
            command(b) { PlaybackTransport.user(engine,!NativePlaybackSession.playing(engine),PlaybackTransport.Reason.AUDIO_BAR); refresh() }
        }
        fun navigate(direction:Int) {
            command(b) {
                EpisodeNavigator.navigate(direction,page?.owner?.get(),engine)
                b.controlsAt=0L
                refresh()
            }
        }
        previous.setOnClickListener { navigate(-1) }
        next.setOnClickListener { navigate(1) }
        close.setOnClickListener {
            command(b) {
                if(manager) NativeSeriesMiniBridge.close("audio-bar-close")
                else {
                    PlaybackTransport.user(engine,false,PlaybackTransport.Reason.AUDIO_BAR)
                    dismissed=WeakReference(engine)
                    dismissedGeneration=NativePlaybackSession.generation()
                    clearPage("audio-bar-close")
                }
                hideWindow()
            }
        }
        root.addView(bar,FrameLayout.LayoutParams(-1,dp(a,78),Gravity.BOTTOM).apply { leftMargin=dp(a,8); rightMargin=dp(a,8); bottomMargin=dp(a,6) })
        val listener=View.OnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> if(shown===b) position(b) }
        b.layoutListener=listener
        root.addOnLayoutChangeListener(listener)
        LogUtil.info("应用内迷你播放条显示 owner="+(if(manager) "manager" else "page")+" engine="+System.identityHashCode(engine))
        return b
    }
    private fun position(b:Bar) {
        val a=b.activity
        val root=b.root
        val inset=root.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
        val xy=IntArray(2); root.getLocationOnScreen(xy)
        val nav=runCatching { bottomBar?.invoke(a) }.getOrNull()?.takeIf { it.isShown && it.height>0 && it.isAttachedToWindow }
        val rect=android.graphics.Rect()
        val margin=if(nav!=null && nav.getGlobalVisibleRect(rect))
            (xy[1]+root.height-rect.top).coerceIn(0,root.height.coerceAtLeast(0))+dp(a,4)
            else (inset?.bottom ?: 0)+dp(a,6)
        val lp=b.view.layoutParams as? FrameLayout.LayoutParams ?: return
        if(lp.bottomMargin!=margin) { lp.bottomMargin=margin; b.view.layoutParams=lp }
    }
    private class Glyph(a:Activity,val type:Int,color:Int):View(a) {
        var pause=true
            set(v) { if(field!=v) { field=v; invalidate() } }
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color; strokeWidth=2f; strokeCap=Paint.Cap.ROUND }
        private val path=Path()
        private val size=dp(a,20).toFloat()
        init { isClickable=true; isFocusable=true; background=RippleDrawable(ColorStateList.valueOf(0x22666666),null,GradientDrawable().apply { setColor(Color.WHITE); shape=GradientDrawable.OVAL }) }
        fun recolor(color:Int,dark:Boolean) {
            if(paint.color!=color) { paint.color=color;invalidate() }
            (background as? RippleDrawable)?.setColor(ColorStateList.valueOf(if(dark)0x24ffffff else 0x18000000))
        }
        override fun getAccessibilityClassName():CharSequence="android.widget.Button"
        override fun onDraw(c:Canvas) {
            super.onDraw(c)
            val save=c.save()
            c.translate((width-size)/2,(height-size)/2); c.scale(size/24f,size/24f)
            paint.style=Paint.Style.FILL
            path.reset()
            when(type) {
                0 -> if(pause) { c.drawRoundRect(5f,4f,10f,20f,1f,1f,paint); c.drawRoundRect(14f,4f,19f,20f,1f,1f,paint) }
                    else { path.moveTo(6f,3f); path.lineTo(21f,12f); path.lineTo(6f,21f); path.close(); c.drawPath(path,paint) }
                1 -> { path.moveTo(4f,4f); path.lineTo(16f,12f); path.lineTo(4f,20f); path.close(); c.drawPath(path,paint); c.drawRect(18f,4f,21f,20f,paint) }
                3 -> { path.moveTo(20f,4f); path.lineTo(8f,12f); path.lineTo(20f,20f); path.close(); c.drawPath(path,paint); c.drawRect(3f,4f,6f,20f,paint) }
                else -> { paint.style=Paint.Style.STROKE; c.drawLine(6f,6f,18f,18f,paint); c.drawLine(18f,6f,6f,18f,paint) }
            }
            c.restoreToCount(save)
        }
    }
}
