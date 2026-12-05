package com.yagay.xhongguo.hooks

import android.os.SystemClock
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/** Bounded session-local stream evidence. Never identify a source by VID or
 * resolution alone, and never retain URLs, tokens, model objects or raw hashes
 * in logs. Geometry is observed from SDK VideoInfo, not invented from enums. */
internal object VideoStreamRepository {
    data class Geometry(val width:Int,val height:Int)
    private data class Key(val hash:String,val name:String,val geometry:Geometry)
    private data class Evidence(val geometry:Geometry?,val key:Key?)
    // 'prepared' is the selected VideoInfo, NOT proof of a live decoder.
    enum class Phase { SELECTED, INFO_SELECTED, PLAY_SELECTED, RENDER_OBSERVED }
    data class Snapshot(val preload:Any?,val prepared:Any?,val play:Any?,val geometry:Geometry?,val phase:Phase)
    private data class Render(val engine:WeakReference<Any>,val model:WeakReference<Any>,val generation:Long,val resolution:Any)
    private var rendered:Render?=null
    private data class Entry(val model:WeakReference<Any>,val epoch:Long,var at:Long,
        var preload:Any?=null,var prepared:Any?=null,var play:Any?=null,
        var preloadSize:Geometry?=null,var preparedSize:Geometry?=null,var playSize:Geometry?=null,
        var preparedKey:Key?=null)
    private val lock=Any()
    private val expired=java.lang.ref.ReferenceQueue<Any>()
    private class ModelKey(value:Any,queue:java.lang.ref.ReferenceQueue<Any>?=null):WeakReference<Any>(value,queue) {
        private val hash=System.identityHashCode(value)
        override fun hashCode()=hash
        override fun equals(other:Any?):Boolean {
            if(this===other)return true
            val value=get() ?: return false
            return other is ModelKey && other.get()===value
        }
    }
    private val entries=LinkedHashMap<ModelKey,Entry>()
    private val preparedKeys=HashMap<Key,Int>()
    private var nextExpiry=Long.MAX_VALUE
    private fun keyChange(old:Key?,next:Key?) {
        if(old==next)return
        if(old!=null) {
            val count=(preparedKeys[old] ?: 1)-1
            if(count<=0)preparedKeys.remove(old) else preparedKeys[old]=count
        }
        if(next!=null)preparedKeys[next]=(preparedKeys[next] ?: 0)+1
    }
    private fun remove(key:ModelKey) {
        entries.remove(key)?.let { keyChange(it.preparedKey,null) }
    }
    private var epoch=0L
    private const val TTL=120000L
    private data class Access(val int:Method,val str:Method)
    private val access=object:LinkedHashMap<Class<*>,Access?>(8,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Access?>)=size>8
    }
    @Synchronized private fun resolve(type:Class<*>):Access? {
        if(access.containsKey(type))return access[type]
        val result=runCatching {
            require(type.name=="com.ss.ttvideoengine.model.VideoInfo")
            val i=type.getMethod("getValueInt",Integer.TYPE).apply { require(returnType==Integer.TYPE) }
            val s=type.getMethod("getValueStr",Integer.TYPE).apply { require(returnType==String::class.java) }
            Access(i,s)
        }.getOrNull()
        access[type]=result
        return result
    }
    private fun evidence(info:Any,resolution:Any):Evidence=runCatching {
        val a=resolve(info.javaClass) ?: return@runCatching Evidence(null,null)
        // APK classes19 O/P pass keys 1 and 2 to setFixedSize; classes15
        // getValueStr(15) returns mFileHash or mFileHashVer2.
        val w=a.int.invoke(info,1) as? Int ?: 0
        val h=a.int.invoke(info,2) as? Int ?: 0
        val geo=if(w in 1..16384 && h in 1..16384)Geometry(w,h) else null
        val hash=(a.str.invoke(info,15) as? String)?.trim()?.takeIf {
            it.length in 16..128 && it.all { c->c.isLetterOrDigit() || c=='_' || c=='-' } && it!="null"
        }
        val name=(resolution as? Enum<*>)?.name
        Evidence(geo,if(geo!=null && hash!=null && name!=null)Key(hash,name,geo) else null)
    }.getOrDefault(Evidence(null,null))
    fun reset(next:Long)=synchronized(lock) {
        epoch=next;entries.clear();preparedKeys.clear();nextExpiry=Long.MAX_VALUE;rendered=null
    }
    fun rendered(engine:Any,model:Any,expected:Long,resolution:Any,generation:Long) {
        synchronized(lock) {
            if(expected==epoch)rendered=Render(WeakReference(engine),WeakReference(model),generation,resolution)
        }
    }
    fun released(engine:Any) {
        synchronized(lock) {
            val r=rendered ?: return@synchronized
            if(r.engine.get()!==engine)return@synchronized
            val model=r.model.get()
            if(model!=null)remove(ModelKey(model))
            rendered=null
        }
    }
    private fun prune(now:Long) {
        while(true) {
            val key=expired.poll() as? ModelKey ?: break
            remove(key)
        }
        if(now<nextExpiry)return
        nextExpiry=Long.MAX_VALUE
        val iterator=entries.entries.iterator()
        while(iterator.hasNext()) {
            val (key,e)=iterator.next()
            if(key.get()==null || e.epoch!=epoch || now-e.at !in 0L..TTL) {
                keyChange(e.preparedKey,null);iterator.remove()
            } else nextExpiry=minOf(nextExpiry,e.at+TTL+1L)
        }
    }
    fun read(model:Any,expected:Long):Snapshot?=synchronized(lock) {
        if(expected!=epoch)return@synchronized null
        prune(SystemClock.uptimeMillis())
        entries[ModelKey(model)]?.let {
            Snapshot(it.preload,it.prepared,it.play,it.playSize ?: it.preparedSize ?: it.preloadSize,
                when {
                    rendered?.model?.get()===model -> Phase.RENDER_OBSERVED
                    it.play!=null -> Phase.PLAY_SELECTED
                    it.prepared!=null -> Phase.INFO_SELECTED
                    else -> Phase.SELECTED
                })
        }
    }
    fun record(model:Any,expected:Long,stage:Int,resolution:Any,info:Any):Boolean {
        val ev=evidence(info,resolution)
        val now=SystemClock.uptimeMillis()
        return synchronized(lock) {
            if(expected!=epoch)return@synchronized false
            prune(now)
            val lookup=ModelKey(model)
            val e=entries[lookup] ?: run {
                val key=ModelKey(model,expired)
                Entry(key,epoch,now).also {
                    entries[key]=it
                    while(entries.size>64)remove(entries.keys.first())
                }
            }
            e.at=now
            nextExpiry=minOf(nextExpiry,now+TTL+1L)
            val oldPrepared=e.preparedKey
            val prior=when(stage) {0->e.preload;1->e.prepared;else->e.play}
            when(stage) {
                0->{ if(prior!==resolution) { e.prepared=null;e.preparedSize=null;e.preparedKey=null }
                    e.preload=resolution;e.preloadSize=ev.geometry }
                1->{ e.prepared=resolution;e.preparedSize=ev.geometry;e.preparedKey=ev.key }
                else->{ e.play=resolution;e.playSize=ev.geometry }
            }
            keyChange(oldPrepared,e.preparedKey)
            prior!==resolution
        }
    }
    fun hasPrepared(expected:Long):Boolean=synchronized(lock) {
        if(expected!=epoch)return@synchronized false
        prune(SystemClock.uptimeMillis());preparedKeys.isNotEmpty()
    }
    fun wasPrepared(info:Any,resolution:Any,expected:Long):Boolean {
        val key=evidence(info,resolution).key ?: return false
        return synchronized(lock) {
            if(expected!=epoch)return@synchronized false
            prune(SystemClock.uptimeMillis());preparedKeys.containsKey(key)
        }
    }
}
