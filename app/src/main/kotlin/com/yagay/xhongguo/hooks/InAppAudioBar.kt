package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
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
import java.lang.ref.WeakReference

/** Presentation only: no decoder, no Surface and no independent playback state.
 * The page or official audio manager owns the session. */
internal object InAppAudioBar {
    @Volatile var enabled=false
        private set
    var bottomBar:((Activity)->View?)?=null
    private val main=Handler(Looper.getMainLooper())
    private var front=WeakReference<Activity>(null)
    private data class Page(val owner:WeakReference<Activity>,val engine:WeakReference<Any>,
        val reason:String,val task:Int)
    private var page:Page?=null
    private var pending:Page?=null
    private val epoch=PresentationEpoch()
    private var shown:Bar?=null
    private var dismissed=WeakReference<Any>(null)
    private class Bar(val activity:Activity,val engine:Any,val manager:Boolean,val root:FrameLayout,
        val view:FrameLayout,val title:TextView,val detail:TextView,val cover:ImageView,
        val play:Glyph,val next:Glyph,val progress:ProgressBar) {
        var vid:String?=null
        var art:String?=null
        var metadataAt=0L
        var artRequest:MediaArtworkLoader.Subscription?=null
        var layoutListener:View.OnLayoutChangeListener?=null
    }
    fun configure(value:Boolean) {
        if(enabled==value) return
        enabled=value
        if(!value) {
            page=null; pending=null; epoch.invalidate(); dismissed.clear()
            hideWindow()
        } else refresh()
    }
    fun hasPage(a:Activity)=page?.owner?.get()===a || pending?.owner?.get()===a
    fun returnedToPlayer(a:Activity) { if(hasPage(a)) clearPage("player-visible") }
    fun clearPage(reason:String) {
        val old=page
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
        if(p.owner.get()===a && p.reason.startsWith("activity:")) clearPage("owner-resumed")
    }
    fun requestPage(owner:Activity,engine:Any,reason:String) {
        if(!enabled || !NativePlaybackSession.confirmedPlaying(engine)) return
        if(page?.engine?.get()===engine && page?.owner?.get()===owner) { refresh(); return }
        if(pending?.engine?.get()===engine && pending?.owner?.get()===owner) return
        val ticket=epoch.next()
        val p=Page(WeakReference(owner),WeakReference(engine),reason,owner.taskId)
        pending=p
        main.postDelayed({
            if(!epoch.valid(ticket)) return@postDelayed
            pending=null
            if(!enabled || NativePlaybackSession.currentFor(owner)!==engine ||
                PlaybackCoordinator.isAppBackground()) return@postDelayed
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
        if(action=="stop" || action.startsWith("release")) {
            if(page?.engine?.get()===engine || pending?.engine?.get()===engine) clearPage("engine-end")
            if(shown?.engine===engine) hideWindow()
        }
        if(enabled) refresh()
    }
    private fun dp(a:Activity,n:Int)=(a.resources.displayMetrics.density*n+0.5f).toInt()
    private fun alive(a:Activity)=!a.isDestroyed && !a.isFinishing
    private fun eligible(a:Activity):Pair<Any,Boolean>? {
        if(!enabled || PlaybackCoordinator.isAppBackground() || !alive(a) || !a.hasWindowFocus()) return null
        NativeSeriesMiniBridge.audioBarEngine(a)?.let {
            if(dismissed.get()!==it && NativePlaybackSession.engine()===it)
                return it to true
        }
        val p=page ?: return null
        val e=p.engine.get() ?: return null
        val owner=p.owner.get() ?: return null
        if(!alive(owner) || a.taskId!=p.task || a.packageName!=owner.packageName ||
            NativePlaybackSession.currentFor(owner)!==e || PlaybackTransport.current()!==e ||
            dismissed.get()===e || NativeSeriesMiniBridge.ownsEngine(e)) return null
        if(a===owner && p.reason.startsWith("activity:")) return null
        return e to false
    }
    private val tick=object:Runnable {
        override fun run() {
            if(!enabled) return
            update()
        }
    }
    fun refresh() {
        if(!enabled) return
        main.removeCallbacks(tick)
        main.postDelayed(tick,100L)
    }
    fun hideWindow() {
        main.removeCallbacks(tick)
        val old=shown ?: return
        shown=null
        old.artRequest?.cancel()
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
                main.postDelayed(tick,750L)
            return
        }
        val (engine,manager)=target
        var b=shown
        if(b==null || b.activity!==a || b.engine!==engine || b.manager!=manager || !b.view.isAttachedToWindow) {
            hideWindow()
            b=mount(a,engine,manager) ?: return
            shown=b
        }
        position(b)
        b.play.pause=NativePlaybackSession.playing(engine)
        b.play.contentDescription=if(b.play.pause) "暂停" else "播放"
        val id=NativePlaybackSession.videoId(engine)
        val now=android.os.SystemClock.uptimeMillis()
        if(id!=b.vid || now-b.metadataAt>=2500L) {
            val changed=id!=b.vid
            b.vid=id; b.metadataAt=now
            if(changed) { b.title.text="正在播放的短剧"; b.detail.text=""; b.artRequest?.cancel(); b.art=null; b.cover.setImageDrawable(null) }
            val meta=runCatching {
                if(manager) NativeSeriesMiniBridge.audioBarInfo(engine)
                else {
                    val owner=page?.owner?.get()
                    val data=MediaMetadataRepository.read(owner,engine,false,null,null,null)
                    FullSeriesMediaInfo.Info(data.title,data.episode,data.source,data.artwork,data.seriesId)
                }
            }.getOrNull()
            if(meta!=null) {
                b.title.text=meta.title ?: "正在播放的短剧"
                b.detail.text=listOfNotNull(meta.episode,if(b.play.pause) "持续播放中" else "已暂停").joinToString(" · ")
                val url=meta.artworkUrl
                if(url!=b.art) {
                    b.artRequest?.cancel()
                    b.art=url; b.cover.setImageDrawable(null)
                    val record=b
                    if(url!=null) b.artRequest=MediaArtworkLoader.load(a.applicationContext,url) { bitmap,_ ->
                        if(shown===record && record.vid==id && record.art==url && bitmap!=null)
                            record.cover.setImageBitmap(bitmap)
                    }
                }
            }
        } else {
            val label=b.detail.text.toString().substringBeforeLast(" · ", "")
            b.detail.text=listOfNotNull(label.takeIf { it.isNotBlank() },if(b.play.pause) "持续播放中" else "已暂停").joinToString(" · ")
        }
        val duration=(NativeMetadataAccess.call(engine,"getDuration") as? Number)?.toLong() ?: 0L
        val time=(NativeMetadataAccess.call(engine,"getCurrentPlaybackTimeAsync") as? Number)?.toLong()
            ?: (NativeMetadataAccess.call(engine,"getCurrentPlaybackTime") as? Number)?.toLong() ?: 0L
        b.progress.progress=if(duration in 1000..86_400_000L && time>=0)
            (time.coerceAtMost(duration)*1000/duration).toInt() else 0
        main.removeCallbacks(tick)
        main.postDelayed(tick,750L)
    }
    private fun valid(b:Bar)=shown===b && eligible(b.activity)?.first===b.engine
    private fun returnToPage(b:Bar) {
        if(!valid(b)) return
        if(b.manager) {
            hideWindow()
            NativeSeriesMiniBridge.expand(b.activity)
            return
        }
        val p=page ?: return
        val owner=p.owner.get() ?: return
        if(!alive(owner)) return
        clearPage("bar-expand")
        runCatching {
            if(owner===b.activity) {
                if(p.reason.contains("drawer") || NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.SERIES)
                    owner.onBackPressed()
                else InAppMiniPlayer.openHomeTab?.invoke(owner)
            } else if(owner.taskId==b.activity.taskId) {
                b.activity.startActivity(Intent(b.activity,owner.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }.onFailure { LogUtil.error("迷你播放条返回失败",it) }
    }
    private fun mount(a:Activity,engine:Any,manager:Boolean):Bar? {
        val root=a.findViewById<View>(android.R.id.content) as? FrameLayout ?: return null
        val dark=(a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
        val fg=if(dark) 0xfff5f5f5.toInt() else 0xff202124.toInt()
        val muted=if(dark) 0xffb9b9b9.toInt() else 0xff63666b.toInt()
        val base=if(dark) 0xff242424.toInt() else 0xfffafafa.toInt()
        val shape=GradientDrawable().apply { setColor(base); cornerRadius=dp(a,13).toFloat(); setStroke(dp(a,1),if(dark) 0xff414141.toInt() else 0xffe5e5e5.toInt()) }
        val bar=FrameLayout(a).apply {
            tag="XHONGGUO_AUDIO_BAR"; background=shape; clipToOutline=true
            elevation=dp(a,18).toFloat(); isClickable=true
        }
        val row=LinearLayout(a).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(a,8),0,dp(a,4),0)
        }
        bar.addView(row,FrameLayout.LayoutParams(-1,-1))
        val cover=ImageView(a).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            background=GradientDrawable().apply { setColor(if(dark) 0xff444444.toInt() else 0xffdadce0.toInt()); cornerRadius=dp(a,7).toFloat() }
            clipToOutline=true; contentDescription="返回正在播放的短剧"
        }
        row.addView(cover,LinearLayout.LayoutParams(dp(a,43),dp(a,43)))
        val labels=LinearLayout(a).apply {
            orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_VERTICAL; isClickable=true
            setPadding(dp(a,9),0,dp(a,4),0)
        }
        val title=TextView(a).apply { text="正在播放的短剧"; setTextColor(fg); textSize=14f; maxLines=1; ellipsize=TextUtils.TruncateAt.END }
        val detail=TextView(a).apply { setTextColor(muted); textSize=11f; maxLines=1; ellipsize=TextUtils.TruncateAt.END }
        labels.addView(title); labels.addView(detail)
        row.addView(labels,LinearLayout.LayoutParams(0,-1,1f))
        val play=Glyph(a,0,fg).apply { contentDescription="暂停" }
        val next=Glyph(a,1,fg).apply { contentDescription="下一集" }
        val close=Glyph(a,2,muted).apply { contentDescription="关闭并暂停" }
        row.addView(play,LinearLayout.LayoutParams(dp(a,42),dp(a,48)))
        row.addView(next,LinearLayout.LayoutParams(dp(a,40),dp(a,48)))
        row.addView(close,LinearLayout.LayoutParams(dp(a,34),dp(a,48)))
        next.visibility=if(manager || NativeBusinessResolver.knownPage(page?.owner?.get()?.javaClass)==NativeBusinessResolver.Page.SERIES) View.VISIBLE else View.GONE
        val progress=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=1000; progressTintList=ColorStateList.valueOf(0xffef5350.toInt()); progressBackgroundTintList=ColorStateList.valueOf(0x22666666)
        }
        bar.addView(progress,FrameLayout.LayoutParams(-1,dp(a,3),Gravity.BOTTOM))
        val b=Bar(a,engine,manager,root,bar,title,detail,cover,play,next,progress)
        cover.setOnClickListener { returnToPage(b) }
        labels.setOnClickListener { returnToPage(b) }
        play.setOnClickListener {
            if(valid(b)) { PlaybackTransport.user(engine,!NativePlaybackSession.playing(engine),PlaybackTransport.Reason.AUDIO_BAR); refresh() }
        }
        next.setOnClickListener {
            if(valid(b) && PlaybackCoordinator.permitsAutomaticPlayback() && !AudioFocusCoordinator.blocksEpisodeNavigation()) {
                if(manager) NativeSeriesMiniBridge.nextAudioEpisode()
                else EpisodeNavigator.navigate(1,page?.owner?.get(),engine)
                refresh()
            }
        }
        close.setOnClickListener {
            if(valid(b)) {
                if(manager) NativeSeriesMiniBridge.close("audio-bar-close")
                else {
                    PlaybackTransport.user(engine,false,PlaybackTransport.Reason.AUDIO_BAR)
                    dismissed=WeakReference(engine)
                    clearPage("audio-bar-close")
                }
                hideWindow()
            }
        }
        root.addView(bar,FrameLayout.LayoutParams(-1,dp(a,64),Gravity.BOTTOM).apply { leftMargin=dp(a,8); rightMargin=dp(a,8); bottomMargin=dp(a,6) })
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
                else -> { paint.style=Paint.Style.STROKE; c.drawLine(6f,6f,18f,18f,paint); c.drawLine(18f,6f,6f,18f,paint) }
            }
            c.restoreToCount(save)
        }
    }
}
