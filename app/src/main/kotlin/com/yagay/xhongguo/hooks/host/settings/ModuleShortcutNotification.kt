package com.yagay.xhongguo.hooks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleIdentity

/** Android shortcut surface, never owns a second copy of module settings. */
internal object ModuleShortcutNotification {
    private var registered=false
    fun publish(ctx:Context,enabled:Boolean,master:Boolean,pkg:String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!enabled) {
                nm.cancel(ModuleIdentity.notificationId)
                return
            }
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(ModuleIdentity.notificationChannel, "Xhongguo 快捷菜单", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
            val flag = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_UPDATE_CURRENT
            fun pi(code: Int, action: String) = PendingIntent.getBroadcast(ctx, code, Intent(action).apply { setPackage(pkg); addFlags(Intent.FLAG_RECEIVER_FOREGROUND) }, flag)
            val n = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, ModuleIdentity.notificationChannel) else @Suppress("DEPRECATION") android.app.Notification.Builder(ctx)
            n.setContentTitle("Xhongguo 模块"); n.setContentText(if (master) "已启用" else "已停用"); n.setSmallIcon(android.R.drawable.ic_menu_view); n.setOngoing(true)
            n.setContentIntent(pi(ModuleIdentity.notificationId, "$pkg.${ModuleIdentity.shortcutPrefix}.TOGGLE"))
            n.addAction(android.R.drawable.ic_menu_view, if (master) "停用模块" else "启用模块", pi(10001, "$pkg.${ModuleIdentity.shortcutPrefix}.TOGGLE"))
            n.addAction(android.R.drawable.ic_menu_edit, "设置", pi(10002, "$pkg.${ModuleIdentity.shortcutPrefix}.OPEN_PANEL"))
            n.addAction(android.R.drawable.ic_menu_close_clear_cancel, "重启", pi(10003, "$pkg.${ModuleIdentity.shortcutPrefix}.RESTART"))
            nm.notify(ModuleIdentity.notificationId, n.build())
        } catch (e: Exception) { LogUtil.error("通知", e) }
    }
    fun register(ctx:Context,pkg:String,toggle:()->Unit,panel:()->Unit,restart:()->Unit) {
        if (registered) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try { when (intent.action) { "$pkg.${ModuleIdentity.shortcutPrefix}.TOGGLE" -> toggle(); "$pkg.${ModuleIdentity.shortcutPrefix}.OPEN_PANEL" -> panel(); "$pkg.${ModuleIdentity.shortcutPrefix}.RESTART" -> restart() } } catch (e: Exception) { LogUtil.error("receiver", e) }
                }
            }
            val filter = IntentFilter("$pkg.${ModuleIdentity.shortcutPrefix}.TOGGLE").apply { addAction("$pkg.${ModuleIdentity.shortcutPrefix}.OPEN_PANEL"); addAction("$pkg.${ModuleIdentity.shortcutPrefix}.RESTART") }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(receiver, filter)
            registered = true
        } catch (e: Exception) { LogUtil.error("receiver", e) }
    }
}
