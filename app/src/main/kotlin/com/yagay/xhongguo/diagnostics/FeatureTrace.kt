package com.yagay.xhongguo
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Bounded local ledger. Details are code-defined roles and signatures only;
 * no title, account, URL, payload, raw video ID or exception message. */
internal object FeatureTrace {
    enum class Stage { CONFIG, DISCOVERY, REGISTERED, MISSING, TRIGGERED, MATCHED, APPLIED, BLOCKED, ERROR, RESTORED, ISOLATED, RECOVERED, OBSERVED }
    private data class Entry(val route:String,val feature:String,val stage:Stage,val detail:String,var count:Long=1,var last:Long=System.currentTimeMillis())
    private val lock=Any()
    private val events=LinkedHashMap<String,Entry>()
    private val configuration=linkedMapOf<String,Any>()
    private val executor=Executors.newSingleThreadScheduledExecutor { r->Thread(r,"xh-feature-ledger").apply { isDaemon=true } }
    private var identity=""
    private var target=""
    private var fingerprint=""
    private var revision=0L
    private var scheduled=false
    private var dropped=0L
    @Volatile private var runtimeContext:Context?=null
    @Volatile private var configStamp=""
    private data class RuntimeEvent(val route:String,val feature:String,val stage:Stage)
    private val runtimeEvents=linkedSetOf<RuntimeEvent>()
    private fun clean(s:String,n:Int)=s.take(n).replace('\r',' ').replace('\n',' ').replace('\t',' ')
    fun initialize(ctx:Context,prefs:SharedPreferences) {
        runCatching {
            val pi=ctx.packageManager.getPackageInfo(ctx.packageName,0)
            val next=ctx.packageName+":"+pi.versionName+":"+pi.longVersionCode+":"+pi.lastUpdateTime+":"+BuildConfig.BUILD_REVISION
            val values=prefs.all
            val stamp=FeatureRuntimeEvidence.configStamp(values)
            if(android.app.Application.getProcessName()==ctx.packageName && ctx.packageName in FeatureAvailabilityRegistry.packages)runtimeContext=ctx.applicationContext ?: ctx
            val keys=FeatureTraceCatalog.features().flatMap { it.defaults.entries }.associate { it.key to it.value }
            val config=keys.mapValues { (key,default)->values[key]?.takeIf { it is Boolean || it is Number } ?: default }
            synchronized(lock) {
                if(identity!=next || configStamp!=stamp) {
                    configStamp=stamp;runtimeEvents.clear()
                }
                if(identity!=next || configuration!=config) {
                    identity=next;target=ctx.packageName
                    configuration.clear();configuration.putAll(config)
                    revision++;scheduleLocked()
                }
            }
        }
    }
    fun fingerprint(value:String) { synchronized(lock) { if(value!=fingerprint) { fingerprint=clean(value,128);revision++;scheduleLocked() } } }
    private data class CounterKey(val route:String,val feature:String,val stage:Stage,val detail:String,val stamp:String?=null)
    private val counters=java.util.concurrent.ConcurrentHashMap<CounterKey,java.util.concurrent.atomic.AtomicLong>()
    private val drainStarted=java.util.concurrent.atomic.AtomicBoolean()
    /** Register once at binding; hot calls only increment a counter. The
     * ledger retains exact counts, aggregated off the UI thread. */
    private fun startDrain() {
        if(drainStarted.compareAndSet(false,true))executor.scheduleWithFixedDelay({
            runCatching {
                for((key,value) in counters) {
                    val n=value.getAndSet(0L)
                    if(n>0L)record(key.route,key.feature,key.stage,key.detail,n,key.stamp)
                }
            }
        },1,1,TimeUnit.SECONDS)
    }
    fun counter(route:String,stage:Stage,detail:String=""):java.util.concurrent.atomic.AtomicLong {
        startDrain()
        return counters.computeIfAbsent(CounterKey(route,"",stage,detail)) { java.util.concurrent.atomic.AtomicLong() }
    }
    fun featureBatched(id:String,stage:Stage,detail:String="",route:String=id) {
        startDrain()
        val key=CounterKey(route,id,stage,detail,configStamp)
        val existing=counters[key]
        if(existing!=null)existing.incrementAndGet()
        else if(counters.size<1200)counters.computeIfAbsent(key) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet()
        else record(route,id,stage,detail,stamp=key.stamp)
    }
    fun route(route:String,stage:Stage,detail:String="")=record(route,"",stage,detail)
    fun feature(id:String,stage:Stage,detail:String="",route:String=id)=record(route,id,stage,detail)
    private fun record(route:String,id:String,stage:Stage,detail:String,amount:Long=1L,stamp:String?=null) {
        try {
            val safeRoute=clean(route,120);val safeId=clean(id,120);val safe=clean(detail,320)
            val key=safeRoute+"|"+safeId+"|"+stage.name+"|"+safe
            synchronized(lock) {
                if(configStamp.isNotEmpty() && (stamp==null || stamp==configStamp) && stage in setOf(Stage.REGISTERED,Stage.MATCHED,Stage.MISSING,Stage.TRIGGERED,Stage.APPLIED,Stage.ERROR)) {
                    if(runtimeEvents.size<1800)runtimeEvents.add(RuntimeEvent(safeRoute,safeId,stage))
                }
                val old=events[key]
                if(old!=null) { old.count+=amount;old.last=System.currentTimeMillis() }
                else if(events.size<900)events[key]=Entry(safeRoute,safeId,stage,safe,count=amount)
                else { dropped+=amount;revision++;scheduleLocked();return }
                revision++;scheduleLocked()
            }
        }catch(_:Exception) {}
    }
    private fun scheduleLocked() {
        if(scheduled)return
        scheduled=true
        executor.schedule({ flush() },3,TimeUnit.SECONDS)
    }
    fun publishRuntimeEvidence() {
        val ctx=runtimeContext ?: return
        val (stamp,entries)=synchronized(lock) { configStamp to runtimeEvents.toList() }
        if(stamp.isBlank() || entries.isEmpty())return
        runCatching {
            val pi=ctx.packageManager.getPackageInfo(ctx.packageName,0)
            val id=FeatureAvailabilityRegistry.fingerprint(pi)
            val stages=linkedMapOf<String,MutableSet<Stage>>()
            for(e in entries) {
                val key=e.feature.takeIf { it.isNotBlank() } ?: FeatureTraceCatalog.routeFeatures(e.route).singleOrNull() ?: continue
                stages.getOrPut(key){linkedSetOf()}.add(e.stage)
            }
            FeatureRuntimeEvidence.save(ctx,ctx.packageName,id,stamp,stages.mapValues { FeatureRuntimeEvidence.classify(it.value) })
        }.onFailure { LogUtil.warn("运行证据保存失败: "+it.javaClass.simpleName) }
    }
    private fun flush() {
        publishRuntimeEvidence()
        data class Ledger(val revision:Long,val identity:String,val target:String,val fingerprint:String,
            val dropped:Long,val configuration:Map<String,Any>,val events:List<Entry>)
        // Only bounded value copies while holding the event lock. JSON
        // allocation/encoding and file I/O run outside it.
        val ledger=synchronized(lock) {
            Ledger(revision,identity,target,fingerprint,dropped,configuration.toMap(),events.values.map { it.copy() })
        }
        val doc=JSONObject().put("schema",1).put("identity",ledger.identity).put("package",ledger.target)
            .put("process",android.app.Application.getProcessName()).put("pid",Process.myPid()).put("generated",System.currentTimeMillis()).put("dexInventoryFingerprint",ledger.fingerprint)
            .put("dropped",ledger.dropped).put("settings",JSONObject(ledger.configuration))
        val arr=JSONArray()
        for(e in ledger.events)arr.put(JSONObject().put("route",e.route).put("feature",e.feature)
            .put("stage",e.stage.name).put("detail",e.detail).put("count",e.count).put("last",e.last))
        doc.put("events",arr)
        val snap=ledger.revision to doc.toString()
        val path=LogUtil.getFilePath()
        if(path!="(未初始化)")runCatching {
            val dest=File(path.removeSuffix(".log")+".xhfeatures")
            val tmp=File(dest.path+".tmp")
            tmp.writeText(snap.second,Charsets.UTF_8)
            if(!tmp.renameTo(dest)) { tmp.delete();error("feature snapshot rename failed") }
            dest.parentFile?.listFiles()?.filter { it.name.endsWith(".xhfeatures") &&
                System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
        }
        synchronized(lock) { scheduled=false;if(revision!=snap.first)scheduleLocked() }
    }
    fun manifest():String {
        val arr=JSONArray()
        for(f in FeatureTraceCatalog.features())arr.put(JSONObject().put("id",f.id).put("title",f.title)
            .put("category",f.category).put("parents",JSONArray(f.parents)).put("defaults",JSONObject(f.defaults))
            .put("contract",f.contract).put("anchors",JSONArray(FeatureTraceCatalog.anchors(f.contract))))
        return JSONObject().put("schema",1).put("features",arr).toString(2)
    }
    private fun currentMainSnapshots(ctx:Context,snapshots:Map<String,String>):List<Pair<String,JSONObject>> {
        return snapshots.mapNotNull { (name,json)->runCatching { name to JSONObject(json) }.getOrNull() }
            .filter { (name,doc)->
                runCatching {
                    val pkg=doc.optString("package")
                    if(pkg !in FeatureAvailabilityRegistry.packages)return@runCatching false
                    val pi=ctx.packageManager.getPackageInfo(pkg,0)
                    val expected=pkg+":"+pi.versionName+":"+pi.longVersionCode+":"+pi.lastUpdateTime+":"+BuildConfig.BUILD_REVISION
                    // Older exports have no process field. Their filenames contain the exact process name.
                    val main=if(doc.has("process"))doc.optString("process")==pkg
                        else name.substringAfterLast('/').contains("_"+pkg+"_")
                    main && doc.optString("identity")==expected
                }.getOrDefault(false)
            }.groupBy { it.second.optString("package") }.values.mapNotNull { g->g.maxByOrNull { it.second.optLong("generated") } }
    }
    /** Use current main-process evidence in both exported reports. Shared routes are
     * capability hints, never proof that an individual child setting was applied. */
    fun availabilitySummary(ctx:Context,snapshots:Map<String,String>,pkg:String):Map<String,String> {
        val doc=currentMainSnapshots(ctx,snapshots).firstOrNull { it.second.optString("package")==pkg }?.second ?: return emptyMap()
        val arr=doc.optJSONArray("events") ?: JSONArray()
        val current=ModuleSettingsStore.prefs(ctx).all
        val configured=doc.optJSONObject("settings")
        val catalog=FeatureTraceCatalog.features().associateBy { it.id }
        val historical=runCatching { FeatureRuntimeEvidence.read(ctx,pkg,FeatureAvailabilityRegistry.fingerprint(ctx.packageManager.getPackageInfo(pkg,0))) }.getOrDefault(emptyMap())
        return FeatureAvailabilityRegistry.features.associateWith { key->
            val f=catalog[key]
            val enabled=current[key] ?: f?.defaults?.get(key)
            val parentOff=f?.parents?.any { parent->(current[parent] ?: ModuleSettingsStore.defaultBoolean(parent))==false }==true
            val masterOff=(current["master_on"] ?: ModuleSettingsStore.defaultBoolean("master_on"))==false
            val direct=linkedSetOf<String>();val route=linkedSetOf<String>();val shared=linkedSetOf<String>()
            for(i in 0 until arr.length()) {
                val e=arr.optJSONObject(i) ?: continue
                val id=e.optString("feature");val stage=e.optString("stage")
                if(id==key)direct.add(stage)
                else if(id.isBlank()) {
                    val candidates=FeatureTraceCatalog.routeFeatures(e.optString("route"))
                    if(key in candidates) { if(candidates.size==1)route.add(stage) else shared.add(stage) }
                }
            }
            val specific=direct+route
            when {
                masterOff || enabled==false || key in VideoFillPolicy.keys && (current[key] as? Int ?: 0)==0 -> "未启用"
                parentOff -> "依赖未启用"
                configured!=null && f!=null && f.defaults.keys.any { k->configured.has(k) && ((current[k] ?: f.defaults[k]) is Boolean || k in VideoFillPolicy.keys) && configured.opt(k)!=(current[k] ?: f.defaults[k]) } -> "配置已变化 · 等待新证据"
                "ERROR" in specific && specific.any { it in setOf("REGISTERED","TRIGGERED","APPLIED") } -> "部分生效待核实 · 同时存在异常"
                "ERROR" in specific -> "执行异常 · 查看 FEATURES.txt"
                "APPLIED" in specific && "MISSING" in specific -> "部分生效 · 同时存在缺失目标"
                "APPLIED" in direct -> "已观察生效 · 本会话功能专属证据"
                "APPLIED" in route -> "已观察生效 · 本会话独立路由证据"
                historical[key]?.state==FeatureAvailabilityPolicy.State.VERIFIED && "MISSING" !in specific -> "已观察生效 · 相同版本及配置历史证据"
                "TRIGGERED" in specific -> "已触发 · 效果待验证"
                "REGISTERED" in specific && "MISSING" in specific -> "部分注册 · 仍有缺失目标"
                "REGISTERED" in specific -> "已注册 · 效果待验证"
                "MATCHED" in specific -> "已匹配 · 等待注册"
                "MISSING" in specific -> "等待匹配 · 存在缺失目标"
                "REGISTERED" in shared || "TRIGGERED" in shared -> "公共 Hook 已注册或触发 · 子功能待验证"
                else -> "尚未检测 · 当前主进程无专属证据"
            }
        }
    }
    fun report(ctx:Context,snapshots:Map<String,String>):String=buildString {
        appendLine("全功能诊断 v1 — 注册、触发、执行分离；未观测不等于失败")
        val prefs=ModuleSettingsStore.prefs(ctx);val values=prefs.all
        val parsed=snapshots.mapNotNull { (name,json)->runCatching { name to JSONObject(json) }.getOrNull() }
        val latest=currentMainSnapshots(ctx,snapshots)
        if(parsed.size!=latest.size)appendLine("其余进程或历史版本快照保留于 ZIP，不合并为当前功能效果。")
        for((name,doc) in latest)appendLine("会话 "+name+" "+doc.optString("identity")+" DEX="+doc.optString("dexInventoryFingerprint")+" dropped="+doc.optLong("dropped"))
        if(latest.isEmpty())appendLine("没有可读的结构化目标进程快照；检查作用域、Root 和复现步骤。")
        for(f in FeatureTraceCatalog.features()) {
            val config=f.defaults.map { (k,v)->"$k="+(values[k]?:v) }.joinToString()
            val parentOff=f.parents.any { !prefs.getBoolean(it,ModuleSettingsStore.defaultBoolean(it)) }
            appendLine(f.id+" | "+f.title+" | "+f.contract+" | "+config+" | parentOff="+parentOff)
            for((_,doc) in latest) {
                val arr=doc.optJSONArray("events") ?: JSONArray()
                val matched=ArrayList<JSONObject>()
                for(i in 0 until arr.length()) {
                    val e=arr.optJSONObject(i) ?: continue
                    if(e.optString("feature")==f.id || e.optString("feature").isBlank() && f.id in FeatureTraceCatalog.routeFeatures(e.optString("route")))matched.add(e)
                }
                val stages=matched.groupBy { it.optString("stage") }.mapValues { it.value.sumOf { e->e.optLong("count") } }
                appendLine("  "+doc.optString("package")+" "+(if(stages.isEmpty())"尚无专属证据" else stages.toString()))
                val targetSettings=doc.optJSONObject("settings")
                if(targetSettings!=null)appendLine("    target="+f.defaults.keys.joinToString { k->k+"="+targetSettings.opt(k) })
                matched.takeLast(5).forEach { e->appendLine("    "+e.optString("route")+" "+e.optString("stage")+" "+e.optString("detail")) }
            }
        }
        appendLine("未映射路由（原始 ID 保留，便于补齐覆盖）")
        for((_,doc) in latest) {
            val arr=doc.optJSONArray("events") ?: JSONArray();val unmapped=linkedSetOf<String>()
            for(i in 0 until arr.length()) {
                val e=arr.optJSONObject(i) ?: continue;val r=e.optString("route")
                if(e.optString("feature").isBlank() && FeatureTraceCatalog.routeFeatures(r).isEmpty())unmapped.add(r)
            }
            appendLine(doc.optString("package")+": "+unmapped.joinToString())
        }
    }
}
