package com.yagay.xhongguo

import android.app.Application
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.Executors

/**
 * API 34+ request/reply fallback for package-visibility-restricted providers.
 * Only running target processes respond, only while the dashboard is open.
 * No polling, service, implicit broadcast, or unverified sender is used.
 */
internal object DiagnosticEvidenceBridge {
    private val requestAction get()=ModuleIdentity.PACKAGE+".REQUEST_HOOK_EVIDENCE"
    private val replyAction get()=ModuleIdentity.PACKAGE+".REPLY_HOOK_EVIDENCE"
    private val worker by lazy { Executors.newSingleThreadExecutor { r->Thread(r,"xh-evidence-transfer").apply { isDaemon=true } } }
    private var hostReceiver:BroadcastReceiver?=null
    private var dashboardReceiver:BroadcastReceiver?=null
    private var nonce:String?=null
    private var requestedAt=0L
    private fun send(ctx:Context,intent:Intent) {
        if(Build.VERSION.SDK_INT>=34)ctx.sendBroadcast(intent,null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }
    fun bindHost(ctx:Context) {
        if(Build.VERSION.SDK_INT<34 || hostReceiver!=null ||
            ctx.packageName !in FeatureAvailabilityRegistry.packages || Application.getProcessName()!=ctx.packageName)return
        val app=ctx.applicationContext ?: ctx
        val receiver=object:BroadcastReceiver() {
            override fun onReceive(context:Context,intent:Intent) {
                if(Build.VERSION.SDK_INT<34 || intent.action!=requestAction ||
                    sentFromPackage!=ModuleIdentity.PACKAGE || sentFromUid<0)return
                val token=intent.getStringExtra("nonce")?.takeIf { it.length==36 } ?: return
                val pending=goAsync()
                worker.execute {
                    try {
                        val reply=Intent(replyAction).setPackage(ModuleIdentity.PACKAGE).putExtra("nonce",token)
                        FeatureAvailabilityRegistry.transferBundle(app)?.let { reply.putExtra("availability",it) }
                        reply.putParcelableArrayListExtra("runtime",RuntimeStatus.transferBundles(app))
                        send(app,reply)
                    } catch(e:Exception) { LogUtil.warn("诊断证据回传失败: "+e.javaClass.name) }
                    finally { pending.finish() }
                }
            }
        }
        runCatching {
            app.registerReceiver(receiver,IntentFilter(requestAction),Context.RECEIVER_EXPORTED)
            hostReceiver=receiver
        }.onFailure { LogUtil.warn("诊断请求广播注册失败: "+it.javaClass.name) }
    }
    fun open(ctx:Context) {
        if(Build.VERSION.SDK_INT<34 || ctx.packageName!=ModuleIdentity.PACKAGE || dashboardReceiver!=null)return
        val app=ctx.applicationContext ?: ctx
        val receiver=object:BroadcastReceiver() {
            override fun onReceive(context:Context,intent:Intent) {
                if(Build.VERSION.SDK_INT<34 || intent.action!=replyAction)return
                val token=nonce ?: return
                val pkg=sentFromPackage ?: return
                val uid=sentFromUid
                if(pkg !in FeatureAvailabilityRegistry.packages || uid<0 ||
                    intent.getStringExtra("nonce")!=token ||
                    SystemClock.elapsedRealtime()-requestedAt !in 0L..30_000L)return
                val availability=intent.getBundleExtra("availability")
                val runtime=intent.getParcelableArrayListExtra("runtime",android.os.Bundle::class.java).orEmpty()
                val pending=goAsync()
                worker.execute {
                    try {
                        if(availability?.getString("package")==pkg)FeatureAvailabilityRegistry.accept(app,availability,uid)
                        for(data in runtime.take(RuntimeStatus.keys.size))if(data.getString("package")==pkg)
                            RuntimeStatus.accept(app,data,uid)
                    } catch(e:Exception) { LogUtil.warn("诊断证据接收失败: "+e.javaClass.name) }
                    finally { pending.finish() }
                }
            }
        }
        runCatching {
            ctx.registerReceiver(receiver,IntentFilter(replyAction),Context.RECEIVER_EXPORTED)
            dashboardReceiver=receiver
            val token=UUID.randomUUID().toString()
            nonce=token;requestedAt=SystemClock.elapsedRealtime()
            for(pkg in FeatureAvailabilityRegistry.packages)
                send(app,Intent(requestAction).setPackage(pkg).putExtra("nonce",token))
        }.onFailure { LogUtil.warn("诊断请求广播失败: "+it.javaClass.name) }
    }
    fun close(ctx:Context) {
        nonce=null
        dashboardReceiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        dashboardReceiver=null
    }
}
