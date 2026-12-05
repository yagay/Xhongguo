package com.yagay.xhongguo

import android.util.Log
import android.os.Process
import android.os.Looper
import java.io.File
import java.io.BufferedWriter
import java.io.FileWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Never perform file I/O or logcat writes on the playback/input thread.
 * Keep producer-side timestamps, bounded memory and ordered batch flushes. */
object LogUtil {
    private const val LOG_TAG="ZongHe"
    private const val LOG_ROOT="/storage/emulated/0/Android/media"
    private const val LOG_DIR_NAME=ModuleIdentity.LOG_DIR
    private const val LOG_RETENTION_MS=24L*60L*60L*1000L
    private data class Entry(val time:Long,val level:String,val message:String,
        val error:Throwable?=null,val barrier:CountDownLatch?=null)
    private val queue=ArrayBlockingQueue<Entry>(4096)
    private val dropped=AtomicLong()
    private data class RuntimeCounter(val count:AtomicInteger,val ledger:AtomicLong?)
    private val counters=ConcurrentHashMap<String,RuntimeCounter>()
    private val lastDiagDump=AtomicLong()
    @Volatile private var logFile:File?=null
    @Volatile private var initialized=false

    @Synchronized fun init(processName:String?=null) {
        if(initialized)return
        val pkg=processName?.substringBefore(':')
        val owner=when(pkg) {
            "com.phoenix.read","com.phoenix.read.oversea.gp",ModuleIdentity.PACKAGE->pkg
            else->ModuleIdentity.PACKAGE
        }
        val dir=File("$LOG_ROOT/$owner/$LOG_DIR_NAME")
        val safe=(processName ?: "unknown").replace(Regex("[^A-Za-z0-9._-]"),"_").takeLast(56)
        val stamp=SimpleDateFormat("yyyyMMdd_HHmmss",Locale.getDefault()).format(Date())
        val file=File(dir,stamp+"_"+safe+"_"+Process.myPid()+".log")
        logFile=file
        initialized=true
        Thread({ consume(file) },"xh-log-writer").apply { isDaemon=true;start() }
        info("日志系统初始化 | 异步批量写入 | 文件="+file.absolutePath)
        info("日志保留=最近24小时 | 队列上限=4096")
    }
    private fun offer(level:String,msg:String,error:Throwable?=null) {
        if(!initialized) {
            // Startup messages before init are queued, not synchronously written.
        }
        if(!queue.offer(Entry(System.currentTimeMillis(),level,msg.take(32768),error)))dropped.incrementAndGet()
    }
    fun info(msg:String)=offer("INFO",msg)
    fun warn(msg:String)=offer("WARN",msg)
    fun error(msg:String,t:Throwable?=null)=offer("ERROR",msg,t)
    fun debug(msg:String)=offer("DEBUG",msg)
    fun incr(key:String) {
        val c=counters.computeIfAbsent(key) {
            RuntimeCounter(AtomicInteger(),if(FeatureTraceCatalog.routeFeatures(key).isNotEmpty())
                FeatureTrace.counter(key,FeatureTraceCatalog.counterStage(key),"legacy runtime counter") else null)
        }
        c.count.incrementAndGet();c.ledger?.incrementAndGet()
    }
    fun diagDump(force:Boolean=false) {
        val now=System.currentTimeMillis()
        val old=lastDiagDump.get()
        if(!force && (now-old<10000L || !lastDiagDump.compareAndSet(old,now)))return
        if(force)lastDiagDump.set(now)
        offer("RAW","DIAG ──────────────────────────────\nDIAG "+
            counters.entries.joinToString(" | ") { it.key+"="+it.value.count.get() }+
            "\nDIAG ──────────────────────────────")
    }
    fun flush() {
        if(!initialized)return
        val latch=CountDownLatch(1)
        if(!queue.offer(Entry(System.currentTimeMillis(),"FLUSH","",barrier=latch)))return
        // Export/background callers can request a bounded barrier. Never
        // make the UI thread wait for slow shared storage.
        if(Looper.myLooper()!=Looper.getMainLooper())runCatching { latch.await(900,TimeUnit.MILLISECONDS) }
    }
    fun getFilePath()=logFile?.absolutePath ?: "(未初始化)"
    private fun cleanup(dir:File) {
        val now=System.currentTimeMillis()
        runCatching { dir.listFiles()?.forEach {
            if(it.isFile && it.name.endsWith(".log",true) && now-it.lastModified()>LOG_RETENTION_MS)it.delete()
        } }
    }
    private fun consume(file:File) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        val format=SimpleDateFormat("HH:mm:ss.SSS",Locale.getDefault())
        var writer:BufferedWriter?=null
        var reopenAt=0L
        fun open() {
            if(writer!=null || android.os.SystemClock.uptimeMillis()<reopenAt)return
            try {
                file.parentFile?.mkdirs()
                cleanup(file.parentFile ?: return)
                writer=BufferedWriter(FileWriter(file,true),32768)
            } catch(e:Exception) {
                reopenAt=android.os.SystemClock.uptimeMillis()+5000L
                Log.w(LOG_TAG,"日志文件初始化失败",e)
            }
        }
        fun fail() {
            runCatching { writer?.close() };writer=null
            reopenAt=android.os.SystemClock.uptimeMillis()+5000L
        }
        fun raw(s:String) {
            try { writer?.write(s);writer?.newLine() }catch(_:Exception){ fail() }
        }
        fun flushWriter() { try { writer?.flush() }catch(_:Exception){ fail() } }
        val batch=ArrayList<Entry>(128)
        while(true) {
            open()
            val first=queue.poll(250,TimeUnit.MILLISECONDS)
            if(first==null) { flushWriter();continue }
            batch.add(first);queue.drainTo(batch,127)
            val lost=dropped.getAndSet(0)
            if(lost>0) {
                val note="异步日志队列已满，丢弃 "+lost+" 条"
                raw("["+format.format(Date())+"] [WARN] "+note);Log.w(LOG_TAG,note)
            }
            for(e in batch) {
                if(e.barrier!=null) { flushWriter();e.barrier.countDown();continue }
                if(e.level=="RAW") { raw(e.message);continue }
                val full=if(e.error==null)e.message else e.message+" | "+e.error.javaClass.simpleName+": "+e.error.message
                raw("["+format.format(Date(e.time))+"] ["+e.level+"] "+full)
                when(e.level) {
                    "ERROR"->{
                        Log.e(LOG_TAG,full,e.error)
                        e.error?.let { val sw=StringWriter();it.printStackTrace(PrintWriter(sw));raw(sw.toString()) }
                    }
                    "WARN"->Log.w(LOG_TAG,full)
                    "DEBUG"->Log.d(LOG_TAG,full)
                    else->Log.i(LOG_TAG,full)
                }
            }
            batch.clear()
            flushWriter()
        }
    }
}
