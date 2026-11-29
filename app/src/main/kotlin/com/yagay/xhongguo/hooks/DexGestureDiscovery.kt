package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.io.File
import java.lang.reflect.Method
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Scan only the target APK on a worker, cache by the complete DEX inventory,
 * and re-validate every cached candidate against the loaded class loader.
 * No native dependency and no global gesture hook. */
internal object DexGestureDiscovery {
    private const val CACHE_SCHEMA="native-contract-inventory-v9"
    private const val MAX_TOTAL=384L*1024*1024
    private val dexName=Regex("classes[0-9]*\\.dex")
    private data class Job(val pkg:String,val loader:ClassLoader,val complete:(Context,List<Method>,DexSignatureIndex.Popup?,DexSignatureIndex.QualitySelector?,DexSignatureIndex.QualityController?,List<String>,List<LiveFeedRoutes.Match>,String)->Unit)
    private data class Result(val methods:List<Method>,val popup:DexSignatureIndex.Popup?,val quality:DexSignatureIndex.QualitySelector?,val controller:DexSignatureIndex.QualityController?,val prepared:List<String>,val live:List<LiveFeedRoutes.Match>,val evidence:String)
    private var job:Job?=null
    private var started=false
    @Synchronized fun arm(pkg:String,loader:ClassLoader,complete:(Context,List<Method>,DexSignatureIndex.Popup?,DexSignatureIndex.QualitySelector?,DexSignatureIndex.QualityController?,List<String>,List<LiveFeedRoutes.Match>,String)->Unit) {
        if(job==null)job=Job(pkg,loader,complete)
    }
    fun attach(context:Context) {
        val app=context.applicationContext ?: context
        val selected=synchronized(this) {
            val j=job ?: return
            if(started || app.packageName!=j.pkg || Application.getProcessName()!=j.pkg)return
            started=true;j
        }
        Thread({
            val result=runCatching { resolve(app,selected.loader) }
            val methods=result.getOrNull()?.methods.orEmpty()
            val popup=result.getOrNull()?.popup
            val quality=result.getOrNull()?.quality
            val controller=result.getOrNull()?.controller
            val prepared=result.getOrNull()?.prepared.orEmpty()
            val live=result.getOrNull()?.live.orEmpty()
            val evidence=result.getOrNull()?.evidence ?: "DEX discovery failed: "+result.exceptionOrNull()?.javaClass?.simpleName
            FeatureTrace.route("video-double-tap",if(methods.isEmpty())Stage.MISSING else Stage.MATCHED,"candidates="+methods.size)
            FeatureTrace.route("danmaku-click-menu",if(popup==null)Stage.MISSING else Stage.MATCHED,popup?.encode().orEmpty())
            LogUtil.info("通用视频手势: "+evidence+" candidates="+methods.map { it.declaringClass.name })
            Handler(Looper.getMainLooper()).post { selected.complete(app,methods,popup,quality,controller,prepared,live,evidence) }
        },"xh-dex-gesture").apply { isDaemon=true;start() }
    }
    private fun resolve(ctx:Context,loader:ClassLoader):Result {
        val info=ctx.applicationInfo
        val files=(listOf(info.sourceDir)+info.splitSourceDirs.orEmpty()).distinct().sorted()
        val entries=ArrayList<Triple<String,String,Long>>()
        val fingerprint=MessageDigest.getInstance("SHA-256")
        fun add(value:String) { fingerprint.update(value.toByteArray(Charsets.UTF_8));fingerprint.update(0) }
        add(CACHE_SCHEMA);add(ctx.packageName)
        var total=0L
        for(path in files)ZipFile(File(path)).use { zip->
            val dex=zip.entries().asSequence().filter { !it.isDirectory && dexName.matches(it.name) }.sortedBy { it.name }.toList()
            for(entry in dex) {
                require(entry.size in 112L..(32L*1024*1024) && entry.crc>=0)
                total+=entry.size;require(total<=MAX_TOTAL && entries.size<96)
                add(path);add(entry.name);add(entry.size.toString());add(entry.crc.toString())
                entries.add(Triple(path,entry.name,entry.size))
            }
        }
        require(entries.isNotEmpty())
        val id=fingerprint.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        FeatureTrace.fingerprint(id)
        val prefs=ctx.getSharedPreferences("xhongguo_dex_contract_cache",Context.MODE_PRIVATE)
        val menuOwner=MoreMenuContract.resolve(loader)?.model?.name
        fun validate(names:Collection<String>)=names.sorted().mapNotNull { NativeDoubleTapContract.resolveDiscovered(loader,it) }.distinct()
        if(prefs.getString("fingerprint",null)==id) {
            val cached=prefs.getStringSet("owners",emptySet()).orEmpty()
            val verified=validate(cached)
            val encoded=prefs.getString("popup",null)
            val popup=encoded?.let(DexSignatureIndex.Popup::decode)?.takeIf { DanmakuMenuCleaner.validate(loader,it) }
            val q=prefs.getString("quality",null)
            val quality=q?.let(DexSignatureIndex.QualitySelector::decode)?.takeIf { NativePlaybackQuality.validate(loader,it) }
            val c=prefs.getString("quality_controller",null)
            val controller=c?.let(DexSignatureIndex.QualityController::decode)?.takeIf {
                quality!=null && NativePlaybackQuality.validateController(loader,it,quality)
            }
            val stored=prefs.getStringSet("quality_prepared",emptySet()).orEmpty()
            val prepared=stored.sorted().filter { NativePlaybackQuality.validatePrepared(loader,it) }
            val menu=prefs.getString("menu_fields",null)?.split("|")
            val menuValid=menuOwner==null || (menu!=null && MoreMenuContract.acceptOrder(loader,menu)) ||
                prefs.getBoolean("menu-layout-no-match",false)
            val storedLive=prefs.getStringSet("live_routes",emptySet()).orEmpty()
            val live=storedLive.mapNotNull(LiveFeedRoutes.Match::decode).filter { LiveFeedCleaner.resolve(loader,it)!=null }
            val liveValid=live.size==storedLive.size && LiveFeedRoutes.unique(live).size==live.size
            if(verified.size==cached.size && (encoded==null || popup!=null) && (q==null || quality!=null) &&
                (c==null || controller!=null) && prepared.size==stored.size && menuValid && liveValid)
                return Result(verified,popup,quality,controller,prepared,live,"DEX inventory cache hit; reflection revalidated")
        }
        val base=NativeDoubleTapContract.gestureBase(loader)?.name
        val owners=linkedSetOf<String>()
        val popups=linkedSetOf<DexSignatureIndex.Popup>()
        val qualities=linkedSetOf<DexSignatureIndex.QualitySelector>()
        val controllers=linkedSetOf<DexSignatureIndex.QualityController>()
        val preparedOwners=linkedSetOf<String>()
        val failed=linkedSetOf<String>()
        val menuLayouts=linkedSetOf<List<String>>()
        val liveRoutes=linkedSetOf<LiveFeedRoutes.Match>()
        for((path,name,size) in entries)ZipFile(File(path)).use { zip->
            val entry=zip.getEntry(name) ?: error("DEX changed")
            require(entry.size==size)
            val data=zip.getInputStream(entry).use { stream->
                val bytes=ByteArray(size.toInt())
                var n=0
                while(n<bytes.size) { val read=stream.read(bytes,n,bytes.size-n);require(read>0);n+=read }
                require(stream.read()==-1);bytes
            }
            val inventory=runCatching { DexSignatureIndex.inventory(data,menuOwner) }.getOrElse {
                failed.addAll(listOf("gesture","popup","selector","controller","prepared","menu-layout","live-feed"))
                return@use
            }
            failed.addAll(inventory.failed)
            if(inventory.menuFields.isNotEmpty())menuLayouts.add(inventory.menuFields)
            liveRoutes.addAll(inventory.liveRoutes)
            if(liveRoutes.size>24) { failed.add("live-feed");liveRoutes.clear() }
            for(shape in inventory.gestures)if(NativeDoubleTapContract.matchesShape(shape,base))owners.add(shape.name)
            popups.addAll(inventory.popups)
            qualities.addAll(inventory.selectors)
            controllers.addAll(inventory.controllers)
            preparedOwners.addAll(inventory.prepared)
            if(owners.size>24) { failed.add("gesture");owners.clear() }
            if(popups.size>8) { failed.add("popup");popups.clear() }
            if(qualities.size>8) { failed.add("selector");qualities.clear() }
            if(controllers.size>8) { failed.add("controller");controllers.clear() }
            if(preparedOwners.size>24) { failed.add("prepared");preparedOwners.clear() }
        }
        val verified=if("gesture" in failed)emptyList() else validate(owners)
        val popup=popups.singleOrNull()?.takeIf { "popup" !in failed && DanmakuMenuCleaner.validate(loader,it) }
        val quality=qualities.singleOrNull()?.takeIf { "selector" !in failed && NativePlaybackQuality.validate(loader,it) }
        val controller=controllers.singleOrNull()?.takeIf { "controller" !in failed && quality!=null && NativePlaybackQuality.validateController(loader,it,quality) }
        val prepared=if("prepared" in failed)emptyList() else preparedOwners.sorted().filter { NativePlaybackQuality.validatePrepared(loader,it) }
        val menu=menuLayouts.singleOrNull()?.takeIf { "menu-layout" !in failed && MoreMenuContract.acceptOrder(loader,it) }
        val live=if("live-feed" in failed)emptyList() else LiveFeedRoutes.unique(liveRoutes)
            .filter { LiveFeedCleaner.resolve(loader,it)!=null }
        if(menuOwner!=null)FeatureTrace.route("video-menu-cleaner",if(menu!=null)Stage.MATCHED else Stage.MISSING,"constructor field order DEX")
        if(failed.isNotEmpty())LogUtil.warn("原生合同部分发现失败: "+failed.joinToString())
        // Never persist an incomplete inventory as a successful negative result.
        if(failed.isEmpty())prefs.edit().putString("fingerprint",id).putStringSet("owners",verified.map { it.declaringClass.name }.toSet()).putString("popup",popup?.encode()).putString("quality",quality?.encode()).putString("quality_controller",controller?.encode()).putStringSet("quality_prepared",prepared.toSet()).putString("menu_fields",menu?.joinToString("|"))
            .putBoolean("menu-layout-no-match",menuOwner!=null && menuLayouts.isEmpty())
            .putStringSet("live_routes",live.map { it.encode() }.toSet()).apply()
        LogUtil.info("画质控制器 DEX candidates="+controllers.size+" verified="+(controller!=null))
        return Result(verified,popup,quality,controller,prepared,live,"DEX structural discovery; fingerprint="+id.take(12)+" inspected="+entries.size+" popup="+(popup!=null))
    }
}
