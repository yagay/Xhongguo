package com.yagay.xhongguo.hooks

/** Bounded metadata store: each field has its own age and source priority.
 * A sparse update cannot extend the lifetime of an unrelated cached field. */
internal class ObservedMetadataCache {
    private data class Stamp<T>(val value:T,val at:Long,val rank:Int)
    private data class Video(val series:Stamp<String>?,val title:Stamp<String>?,val poster:Stamp<String>?)
    private data class Detail(val title:Stamp<String>?,val cover:Stamp<String>?,val total:Stamp<Long>?)
    data class VideoSnapshot(val seriesId:String?,val title:String?,val poster:String?)
    data class DetailSnapshot(val title:String?,val artworkUrl:String?,val total:Long?)
    private val videos=LinkedHashMap<String,Video>()
    private val details=LinkedHashMap<String,Detail>()
    private val videoTtl=15L*60L*1000L
    private val detailTtl=30L*60L*1000L
    private fun <T> live(stamp:Stamp<T>?,now:Long,ttl:Long)=stamp?.takeIf { now-it.at in 0L..ttl }
    private fun <T> merge(old:Stamp<T>?,value:T?,now:Long,ttl:Long,rank:Int):Stamp<T>? {
        val current=live(old,now,ttl)
        if(value==null)return current
        if(current!=null && (now<current.at || rank<current.rank))return current
        return Stamp(value,now,rank)
    }
    private fun <K,V> trim(map:LinkedHashMap<K,V>,limit:Int) {
        while(map.size>limit) { val iterator=map.keys.iterator();iterator.next();iterator.remove() }
    }
    @Synchronized fun video(id:String,now:Long):VideoSnapshot? {
        val v=videos[id] ?: return null
        val result=VideoSnapshot(live(v.series,now,videoTtl)?.value,live(v.title,now,videoTtl)?.value,live(v.poster,now,videoTtl)?.value)
        if(result.seriesId==null && result.title==null && result.poster==null) { videos.remove(id);return null }
        return result
    }
    @Synchronized fun recordVideo(id:String,series:String?,title:String?,poster:String?,now:Long,titleRank:Int):Boolean {
        val before=video(id,now)
        val previous=videos.remove(id)
        val old=previous?.takeIf { before?.seriesId==null || series==null || before?.seriesId==series }
        videos[id]=Video(merge(old?.series,series,now,videoTtl,1),merge(old?.title,title,now,videoTtl,titleRank),merge(old?.poster,poster,now,videoTtl,1))
        trim(videos,250)
        return before!=video(id,now)
    }
    @Synchronized fun detail(id:String,now:Long):DetailSnapshot? {
        val d=details[id] ?: return null
        val result=DetailSnapshot(live(d.title,now,detailTtl)?.value,live(d.cover,now,detailTtl)?.value,live(d.total,now,detailTtl)?.value)
        if(result.title==null && result.artworkUrl==null && result.total==null) { details.remove(id);return null }
        return result
    }
    @Synchronized fun recordDetail(id:String,title:String?,cover:String?,total:Long?,now:Long):Boolean {
        val before=detail(id,now)
        val old=details.remove(id)
        details[id]=Detail(merge(old?.title,title,now,detailTtl,2),merge(old?.cover,cover,now,detailTtl,2),merge(old?.total,total,now,detailTtl,2))
        trim(details,24)
        return before!=detail(id,now)
    }
}
