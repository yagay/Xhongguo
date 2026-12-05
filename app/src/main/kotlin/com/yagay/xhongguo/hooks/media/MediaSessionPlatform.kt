package com.yagay.xhongguo.hooks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleIdentity

/** Android platform endpoint. The bridge owns publication epochs; this
 * adapter owns only registration, action routing and platform construction. */
internal class MediaSessionPlatform(private val main:Handler) {
    data class Created(val media:MediaSession,val manager:NotificationManager)
    companion object {
        val CHANNEL get()=if(ModuleIdentity.original) "xhongguo_system_media" else "xhongguo_system_media_lsposed"
        val NOTIFICATION_ID get()=if(ModuleIdentity.original) 790112 else 790212
        const val TOGGLE_ACTION=ModuleIdentity.PACKAGE+".SYSTEM_MEDIA_TOGGLE"
        const val PREVIOUS_ACTION=ModuleIdentity.PACKAGE+".SYSTEM_MEDIA_PREVIOUS"
        const val NEXT_ACTION=ModuleIdentity.PACKAGE+".SYSTEM_MEDIA_NEXT"
        fun requestCode(original:Int)=if(ModuleIdentity.original)original else original+100
        fun launchIntent(ctx:Context):Intent?=runCatching {
            ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("xhongguo_return_to_video",true)
            }
        }.getOrNull()
    }
    private var receiver:BroadcastReceiver?=null
    private var receiverContext:Context?=null
    private var epoch=0L
    fun create(ctx:Context,transport:(Boolean,String)->Unit,toggle:()->Unit,seek:(Long)->Unit,
               episode:(Int,String)->Unit):Created? {
        val token=++epoch
        var candidate:MediaSession?=null
        return try {
            val manager=ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return null
            LogUtil.info("系统媒体: 红果通知权限="+manager.areNotificationsEnabled()+" SDK="+Build.VERSION.SDK_INT)
            if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(
                NotificationChannel(CHANNEL,"红果后台媒体播放",NotificationManager.IMPORTANCE_LOW).apply {
                    description="系统媒体播放控制";setShowBadge(false);enableVibration(false);setSound(null,null)
                })
            val media=MediaSession(ctx,if(ModuleIdentity.original)"XhongguoVideo" else "XhongguoVideoLSPosed")
            candidate=media
            media.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            fun dispatch(action:()->Unit) { main.post { if(epoch==token)action() } }
            media.setCallback(object:MediaSession.Callback() {
                override fun onPlay()=dispatch { transport(true,"system-control") }
                override fun onPause()=dispatch { transport(false,"system-control") }
                override fun onStop()=dispatch { transport(false,"system-stop") }
                override fun onSeekTo(pos:Long)=dispatch { seek(pos) }
                override fun onSkipToPrevious()=dispatch { episode(-1,"media-session") }
                override fun onSkipToNext()=dispatch { episode(1,"media-session") }
            },main)
            launchIntent(ctx)?.let { media.setSessionActivity(PendingIntent.getActivity(ctx,requestCode(790113),it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)) }
            media.isActive=true
            register(ctx,token,toggle,episode)
            Created(media,manager)
        } catch(e:Throwable) {
            runCatching { candidate?.release() }
            detachReceiver()
            LogUtil.warn("系统媒体: 创建 MediaSession 失败 "+e.javaClass.simpleName+": "+e.message)
            null
        }
    }
    private fun register(ctx:Context,token:Long,toggle:()->Unit,episode:(Int,String)->Unit) {
        if(receiver!=null)return
        val r=object:BroadcastReceiver() {
            override fun onReceive(context:Context?,intent:Intent?) {
                if(epoch!=token)return
                when(intent?.action) {
                    TOGGLE_ACTION->toggle()
                    PREVIOUS_ACTION->episode(-1,"notification-action")
                    NEXT_ACTION->episode(1,"notification-action")
                }
            }
        }
        val filter=IntentFilter(TOGGLE_ACTION).apply { addAction(PREVIOUS_ACTION);addAction(NEXT_ACTION) }
        runCatching {
            if(Build.VERSION.SDK_INT>=33)ctx.registerReceiver(r,filter,Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(r,filter)
            receiver=r;receiverContext=ctx
        }.onFailure { LogUtil.warn("系统媒体: 注册通知按键失败 "+it.message) }
    }
    fun detachReceiver() {
        ++epoch
        receiver?.let { r->runCatching { receiverContext?.unregisterReceiver(r) } }
        receiver=null;receiverContext=null
    }
}
