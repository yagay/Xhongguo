package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

/** Bounded differential tracing. Same observation path with master on/off.
 * Observe the module interceptor, not merely whether a method is hooked.
 * Never call the native chain twice, inspect message content or stringify arguments.
 * The result comparison describes this interceptor's contribution, not downstream hooks.
 */
internal object MessageHookAudit {
    private const val PRELUDE_MS=60000L
    private const val DETAIL_MS=30000L
    private const val MAX_ROUTES=320
    private const val MAX_CALLS=100000
    private const val PRELUDE_CALLS=12000
    private const val HOT_ROUTE_CALLS=512
    private data class Window(val id:Long,val until:Long,val detail:Boolean)
    private data class Stats(var calls:Int=0,var pass:Int=0,var args:Int=0,var receiver:Int=0,
        var skip:Int=0,var result:Int=0,var error:Int=0,var multi:Int=0,var events:Int=0,var maxUs:Long=0)
    private val monitor=Any()
    @Volatile private var window:Window?=null
    @Volatile private var config="unknown"
    @Volatile private var master=false
    private val stats=linkedMapOf<String,Stats>()
    private var next=0L
    @Volatile private var calls=0
    private val routeSamples=java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger>()
    private var pageName=""
    private var overflow=0
    private var logged=0
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private fun isMessage(name:String)=MessagePageBoundary.observedName(name) ||
        name.substringAfterLast('.') in setOf("BulletActivity","AIBotActivity","SessionListActivity")
    fun settings(values:Map<String,*>) {
        // Only feature booleans and native settings keys; no values of other types.
        val enabled=values.entries.filter { it.value==true && (it.key.matches(Regex("[a-zA-Z0-9_]+"))) }
            .map { it.key }.sorted()
        val nextConfig="master="+(values["master_on"]==true)+" enabled="+enabled.joinToString(",").take(1800)
        if(config==nextConfig)return
        master=values["master_on"]==true
        config=nextConfig
        event("config",nextConfig)
    }
    fun page(a:Activity,stage:String) {
        runCatching {
            val name=a.javaClass.name
            if(stage=="resume" && name==NativeBusinessResolver.MAIN) {
                finish("return-main")
                begin(false,"main-resume")
            } else if(stage!="destroy" && (MessagePageBoundary.protected(a) || isMessage(name))) {
                if(stage=="create" && pageName!=name && window?.detail==true) {
                    finish("next-page")
                }
                pageName=name
                promote("activity:"+name)
                event("page:"+stage,"class="+name)
            } else if(window?.detail==true)event("page:"+stage,"class="+name)
        }
    }
    fun launch(source:Activity?,intent:Intent?) {
        runCatching {
            if(source==null || intent==null)return
            val target=intent.component ?: intent.resolveActivity(source.packageManager) ?:return
            if(target.packageName!=source.packageName)return
            if(isMessage(target.className) || MessagePageBoundary.protected(source) || window?.detail==true) {
                promote("launch:"+target.className)
                event("launch","from="+source.javaClass.name+" to="+target.className)
            }
        }
    }
    private fun begin(detail:Boolean,reason:String) {
        synchronized(monitor) {
            val id=++next
            stats.clear();routeSamples.clear();calls=0;overflow=0;logged=0
            window=Window(id,SystemClock.uptimeMillis()+if(detail)DETAIL_MS else PRELUDE_MS,detail)
            if(detail)LogUtil.info("消息差分: BEGIN id=$id reason=$reason "+config)
        }
    }
    private fun promote(reason:String) {
        synchronized(monitor) {
            val old=window
            if(old?.detail==true && old.until>=SystemClock.uptimeMillis())return
            if(old==null || old.until<SystemClock.uptimeMillis())begin(true,reason)
            else {
                report("prelude-complete")
                begin(true,reason)
            }
            val id=window?.id ?:return
            for(delay in listOf(2000L,8000L,20000L,31000L))main.postDelayed({
                if(window?.id==id) {
                    report("checkpoint-"+delay)
                    if(delay==31000L)finish("timeout")
                }
            },delay)
        }
    }
    private fun stat(key:String):Stats? {
        if(key in stats)return stats[key]
        if(stats.size>=MAX_ROUTES) { overflow++;return null }
        return Stats().also { stats[key]=it }
    }
    fun event(kind:String,detail:String="") {
        val active=window ?:return
        if(active.until<SystemClock.uptimeMillis())return
        runCatching {
            synchronized(monitor) {
                if(window?.id!=active.id)return
                val s=stat("event:"+kind) ?:return
                s.events++
                if(active.detail && s.events<=4)
                    LogUtil.info("消息差分: id="+active.id+" event="+kind+" "+detail.take(1900))
            }
        }
    }
    private fun finish(reason:String) {
        synchronized(monitor) {
            if(window?.detail==true)report(reason)
            window=null
        }
    }
    private fun report(reason:String) {
        synchronized(monitor) {
            val w=window ?:return
            LogUtil.info("消息差分: SUMMARY id="+w.id+" reason="+reason+" master="+master+" calls="+calls+" routes="+stats.size+" overflow="+overflow)
            val ordered=stats.entries.sortedWith(compareByDescending<Map.Entry<String,Stats>> {
                val s=it.value;s.skip+s.args+s.receiver+s.result+s.error+s.multi
            }.thenByDescending { it.value.calls })
            for((key,s) in ordered.take(90)) {
                LogUtil.info("消息差分: route="+key+" calls="+s.calls+" pass="+s.pass+" args="+s.args+
                    " receiver="+s.receiver+" skip="+s.skip+" result="+s.result+" error="+s.error+
                    " multi="+s.multi+" events="+s.events+" maxUs="+s.maxUs)
            }
        }
    }
    // Compare only primitive wrappers by value, objects by identity. Never call
    // host equals(), hashCode(), toString(), or inspect object fields.
    private fun same(a:Any?,b:Any?):Boolean {
        if(a===b)return true
        return when(a) {
            is Boolean->b is Boolean && a==b
            is Int->b is Int && a==b
            is Long->b is Long && a==b
            is Float->b is Float && a.toRawBits()==b.toRawBits()
            is Double->b is Double && a.toRawBits()==b.toRawBits()
            is Short->b is Short && a==b
            is Byte->b is Byte && a==b
            is Char->b is Char && a==b
            else->false
        }
    }
    private class Observed(private val original:XposedInterface.Chain):XposedInterface.Chain by original {
        var proceeded=0
        var argsChanged=false
        var receiverChanged=false
        var completed=false
        var downstreamFailed=false
        var downstream:Any?=null
        private fun call(block:()->Any?):Any? {
            proceeded++
            return try { block().also { downstream=it;completed=true } }
            catch(e:Throwable) { downstreamFailed=true;throw e }
        }
        private fun compare(args:Array<out Any?>) {
            // Do not allow diagnostic access failures to alter the native call.
            runCatching {
                val old=original.args
                if(old.size!=args.size || args.indices.any { !same(old[it],args[it]) })argsChanged=true
            }
        }
        override fun proceed():Any?=call { original.proceed() }
        override fun proceed(args:Array<out Any?>):Any? {
            compare(args);return call { original.proceed(args) }
        }
        override fun proceedWith(thisObject:Any):Any? {
            receiverChanged=receiverChanged || thisObject!==original.thisObject
            return call { original.proceedWith(thisObject) }
        }
        override fun proceedWith(thisObject:Any,args:Array<out Any?>):Any? {
            receiverChanged=receiverChanged || thisObject!==original.thisObject
            compare(args);return call { original.proceedWith(thisObject,args) }
        }
    }
    fun intercept(member:Executable,id:String,hooker:XposedInterface.Hooker,chain:XposedInterface.Chain):Any? {
        val w=window
        if(w==null || w.until<SystemClock.uptimeMillis() || calls>=(if(w.detail)MAX_CALLS else PRELUDE_CALLS) ||
            id.startsWith("xh_message_web_"))return hooker.intercept(chain)
        // High-frequency platform View callbacks must not exhaust the budget
        // for lower-frequency business decisions. Sample their first calls and
        // periodic subsequent calls; all other hooks retain normal tracing.
        if(member.declaringClass.name.startsWith("android.view.") || member.declaringClass.name.startsWith("android.widget.")) {
            val n=routeSamples.computeIfAbsent(id) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
            if(n>HOT_ROUTE_CALLS && n%64!=0)return hooker.intercept(chain)
        }
        val observed=Observed(chain)
        val start=SystemClock.elapsedRealtimeNanos()
        var returned=false
        var output:Any?=null
        try {
            output=hooker.intercept(observed);returned=true
            return output
        } finally {
            runCatching {
                val changed=returned && observed.completed && !same(output,observed.downstream)
                val skipped=returned && observed.proceeded==0
                val bad=!returned || observed.downstreamFailed
                val altered=skipped || changed || observed.argsChanged || observed.receiverChanged || bad || observed.proceeded>1
                val us=(SystemClock.elapsedRealtimeNanos()-start)/1000L
                synchronized(monitor) {
                    if(window?.id!=w.id)return@synchronized
                    calls++
                    val key=id+"@"+member.declaringClass.name+"#"+member.name
                    val s=stat(key) ?:return@synchronized
                    s.calls++
                    if(!altered)s.pass++
                    if(observed.argsChanged)s.args++
                    if(observed.receiverChanged)s.receiver++
                    if(skipped)s.skip++
                    if(changed)s.result++
                    if(bad)s.error++
                    if(observed.proceeded>1)s.multi++
                    s.maxUs=maxOf(s.maxUs,us)
                    if(window?.detail==true && altered && logged<120 &&
                        (s.skip+s.result+s.args+s.receiver+s.error+s.multi)<=8) {
                        logged++
                        LogUtil.info("消息差分: MUTATION id="+w.id+" hook="+key+" master="+master+
                            " proceed="+observed.proceeded+" argsChanged="+observed.argsChanged+
                            " receiverChanged="+observed.receiverChanged+" returnChanged="+changed+
                            " skipped="+skipped+" error="+bad+" nativeError="+observed.downstreamFailed+
                            " thread="+if(Looper.myLooper()==Looper.getMainLooper())"main" else "worker")
                    }
                }
            }
        }
    }
}
