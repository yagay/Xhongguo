package com.yagay.xhongguo.hooks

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
    private const val CACHE_SCHEMA="gesture-v1"
    private const val MAX_TOTAL=384L*1024*1024
    private val dexName=Regex("classes[0-9]*\\.dex")
    private data class Job(val pkg:String,val loader:ClassLoader,val complete:(Context,List<Method>,String)->Unit)
    private var job:Job?=null
    private var started=false
    @Synchronized fun arm(pkg:String,loader:ClassLoader,complete:(Context,List<Method>,String)->Unit) {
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
            val methods=result.getOrNull()?.first.orEmpty()
            val evidence=result.getOrNull()?.second ?: "DEX discovery failed: "+result.exceptionOrNull()?.javaClass?.simpleName
            LogUtil.info("通用视频手势: "+evidence+" candidates="+methods.map { it.declaringClass.name })
            Handler(Looper.getMainLooper()).post { selected.complete(app,methods,evidence) }
        },"xh-dex-gesture").apply { isDaemon=true;start() }
    }
    private fun resolve(ctx:Context,loader:ClassLoader):Pair<List<Method>,String> {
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
        val prefs=ctx.getSharedPreferences("xhongguo_dex_contract_cache",Context.MODE_PRIVATE)
        fun validate(names:Collection<String>)=names.sorted().mapNotNull { NativeDoubleTapContract.resolveDiscovered(loader,it) }.distinct()
        if(prefs.getString("fingerprint",null)==id) {
            val cached=prefs.getStringSet("owners",emptySet()).orEmpty()
            val verified=validate(cached)
            if(verified.size==cached.size)return verified to "DEX inventory cache hit; reflection revalidated"
        }
        val base=NativeDoubleTapContract.gestureBase(loader)?.name
        val owners=linkedSetOf<String>()
        for((path,name,size) in entries)ZipFile(File(path)).use { zip->
            val entry=zip.getEntry(name) ?: error("DEX changed")
            require(entry.size==size)
            val data=zip.getInputStream(entry).use { stream->
                val bytes=ByteArray(size.toInt())
                var n=0
                while(n<bytes.size) { val read=stream.read(bytes,n,bytes.size-n);require(read>0);n+=read }
                require(stream.read()==-1);bytes
            }
            for(shape in DexSignatureIndex.search(data,"onDoubleTap","Z",listOf("Landroid/view/MotionEvent;"))) {
                if(NativeDoubleTapContract.matchesShape(shape,base))owners.add(shape.name)
            }
            require(owners.size<=24)
        }
        val verified=validate(owners)
        prefs.edit().putString("fingerprint",id).putStringSet("owners",verified.map { it.declaringClass.name }.toSet()).apply()
        return verified to "DEX structural discovery; fingerprint="+id.take(12)+" inspected="+entries.size
    }
}
