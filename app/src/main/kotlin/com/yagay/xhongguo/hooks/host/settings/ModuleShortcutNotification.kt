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

/** Android shortcut surface, never owns a second copy of module settings. */
internal object ModuleShortcutNotification {
    private var registered=false
    fun publish(ctx:Context,enabled:Boolean,master:Boolean,pkg:String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!enabled) {
                nm.cancel(9999)
                return
            }
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("lspilot_toggle", "Xhongguo 快捷菜单", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
            val flag = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE else PendingIntent.FLAG_UPDATE_CURRENT
            fun pi(code: Int, action: String) = PendingIntent.getBroadcast(ctx, code, Intent(action).apply { setPackage(pkg); addFlags(Intent.FLAG_RECEIVER_FOREGROUND) }, flag)
            val n = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, "lspilot_toggle") else @Suppress("DEPRECATION") android.app.Notification.Builder(ctx)
            n.setContentTitle("Xhongguo 模块"); n.setContentText(if (master) "已启用" else "已停用"); n.setSmallIcon(android.R.drawable.ic_menu_view); n.setOngoing(true)
            n.setContentIntent(pi(9999, "$pkg.LSPilot.TOGGLE"))
            n.addAction(android.R.drawable.ic_menu_view, if (master) "停用模块" else "启用模块", pi(10001, "$pkg.LSPilot.TOGGLE"))
            n.addAction(android.R.drawable.ic_menu_edit, "设置", pi(10002, "$pkg.LSPilot.OPEN_PANEL"))
            n.addAction(android.R.drawable.ic_menu_close_clear_cancel, "重启", pi(10003, "$pkg.LSPilot.RESTART"))
            nm.notify(9999, n.build())
        } catch (e: Exception) { LogUtil.error("通知", e) }
    }
    fun register(ctx:Context,pkg:String,toggle:()->Unit,panel:()->Unit,restart:()->Unit) {
        if (registered) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try { when (intent.action) { "$pkg.LSPilot.TOGGLE" -> toggle(); "$pkg.LSPilot.OPEN_PANEL" -> panel(); "$pkg.LSPilot.RESTART" -> restart() } } catch (e: Exception) { LogUtil.error("receiver", e) }
                }
            }
            val filter = IntentFilter("$pkg.LSPilot.TOGGLE").apply { addAction("$pkg.LSPilot.OPEN_PANEL"); addAction("$pkg.LSPilot.RESTART") }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(receiver, filter)
            registered = true
        } catch (e: Exception) { LogUtil.error("receiver", e) }
    }
}
