package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Adapter positions and display episode numbers are different native values. */
internal object NativeEpisodeQueue {
    const val ROUTE="native-episode-queue"
    const val OWNER="com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment"
    private const val ALBUM="com.dragon.read.component.shortvideo.data.ugc.AlbumDetailModel"
    private const val POST="com.dragon.read.component.shortvideo.data.ugc.SaaSUgcPostData"
    private const val VIDEO=NativeMetadataAccess.VIDEO

    enum class Kind { SERIES, ALBUM }
    data class Group(val kind:Kind,val id:String) {
        val key get()=if(kind==Kind.ALBUM)"album:$id" else id
    }
    data class Item(val id:String,val group:Group)
    data class Neighbor(val index:Int,val id:String)
    fun group(albumId:String?,relatedAlbumId:String?,episodeId:String?):Group? =
        (albumId ?: relatedAlbumId)?.let { Group(Kind.ALBUM,it) }
            ?: episodeId?.let { Group(Kind.SERIES,it) }

    fun ownsPage(pagerIndex:Int,queueCount:Int,lookupIndex:Int?,activeId:String,rowId:String?):Boolean =
        pagerIndex in 0 until queueCount && lookupIndex==pagerIndex && rowId==activeId

    /** Only a non-video slot can be skipped. A playable item in another
     * collection or an unreadable video entry ends the confirmed run. */
    fun adjacent(index:Int,count:Int,direction:Int,current:Item,
                 isVideo:(Int)->Boolean,read:(Int)->Item?):Neighbor? {
        if(index !in 0 until count || (direction!=1 && direction!=-1))return null
        var i=index+direction
        while(i in 0 until count) {
            if(isVideo(i)) {
                val item=read(i) ?: return null
                return if(item.group==current.group && item.id!=current.id)Neighbor(i,item.id) else null
            }
            i+=direction
        }
        return null
    }

    data class Match(val pager:String,val adapter:String,val listOwner:String,val list:String,
                     val indexOwner:String,val index:String,val row:String) {
        fun encode()=listOf(pager,adapter,listOwner,list,indexOwner,index,row).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val parts=value.split('|')
                if(parts.size!=7 || parts.any { it.isBlank() || it.length>512 })return null
                return Match(parts[0],parts[1],parts[2],parts[3],parts[4],parts[5],parts[6])
            }
        }
    }
    private data class Binding(val owner:Class<*>,val pager:Field,val adapter:Class<*>,
        val list:Field,val index:Method,val row:Class<*>,val video:Method,
        val adapterOnPager:Method,val currentPage:Method,val itemCount:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER)
            val adapter=load(match.adapter)
            val row=load(match.row)
            val listOwner=load(match.listOwner)
            val indexOwner=load(match.indexOwner)
            val adapterBase=load("androidx.recyclerview.widget.RecyclerView\$Adapter")
            val pagerType=load("androidx.viewpager2.widget.ViewPager2")
            require(load("androidx.fragment.app.Fragment").isAssignableFrom(owner) &&
                adapterBase.isAssignableFrom(adapter) &&
                listOwner.isAssignableFrom(adapter) && indexOwner.isAssignableFrom(adapter))
            val pager=owner.getDeclaredField(match.pager).apply {
                require(type==pagerType && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            val list=listOwner.getDeclaredField(match.list).apply {
                require(List::class.java.isAssignableFrom(type) && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            Binding(owner,pager,adapter,list,NativeMethodRole.concrete(indexOwner,match.index,Integer.TYPE,String::class.java),
                row,NativeMethodRole.interfaceDispatch(row,"getVideoData",load(VIDEO)),
                NativeMethodRole.concrete(pagerType,"getAdapter",adapterBase),
                NativeMethodRole.concrete(pagerType,"getCurrentItem",Integer.TYPE),
                adapterBase.getMethod("getItemCount").apply { require(returnType==Integer.TYPE) })
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding)
    }

    data class Snapshot(val fragment:Any,val pager:View,val index:Int,val count:Int,
        val item:Item,val previous:Neighbor?,val next:Neighbor?,val info:FullSeriesMediaInfo.Info)
    private fun property(value:Any,name:String):Any?=
        ContractResolver.namedField(value.javaClass,name)?.get(value)
    private fun text(value:Any?)=(value as? String)?.trim()?.takeIf { it.isNotEmpty() && it!="0" }
    private fun positive(value:Any?)=(value as? Number)?.toLong()?.takeIf { it in 1L..5000L }
    private data class Row(val item:Item,val model:Any,val album:Any?)
    private fun row(entry:Any,model:Any,id:String):Row? {
        val album=NativeMetadataAccess.typedFields(entry,ALBUM).singleOrNull()
        val fromWrapper=album?.let { text(property(it,"albumId")) }
        val fromPost=if(NativeMetadataAccess.extendsType(model.javaClass,POST))
            (property(model,"relatedAlbumId") as? Number)?.toLong()?.takeIf { it>0 }?.toString() else null
        // The wrapper identifies the opened collection. relatedAlbumId is
        // the post's associated collection and is only the native fallback.
        val group=group(fromWrapper,fromPost,text(property(model,"episodesId"))) ?: return null
        return Row(Item(id,group),model,album)
    }
    private fun row(binding:Binding,entry:Any?):Row? {
        if(entry==null || !binding.row.isInstance(entry))return null
        val model=binding.video.invoke(entry) ?: return null
        return row(entry,model,text(property(model,"vid")) ?: return null)
    }
    private fun metadata(row:Row):FullSeriesMediaInfo.Info {
        val album=row.album
        val total=album?.let { positive(property(it,"episodeTotalCount")) ?: positive(property(it,"episodeCount")) }
            ?: positive(property(row.model,"episodesCount"))
        val episode=positive(property(row.model,"vidIndex"))?.takeIf { total==null || it<=total }
        return FullSeriesMediaInfo.Info(
            title=album?.let { text(property(it,"title")) } ?: text(property(row.model,"seriesName")),
            episode=episode?.let { if(total!=null)"第${it}集 · 全${total}集" else "第${it}集" },
            source="native-episode-queue",
            artworkUrl=album?.let { text(property(it,"cover")) } ?: text(property(row.model,"cover")),
            seriesId=row.item.group.id.takeIf { row.item.group.kind==Kind.SERIES })
    }

    private enum class Reject {
        CONTRACT_UNAVAILABLE, PLAYBACK_UNCONFIRMED, VIDEO_ID_UNAVAILABLE, NO_ATTACHED_FRAGMENT,
        PAGER_UNAVAILABLE, PAGER_OUTSIDE_FRAGMENT, ADAPTER_UNAVAILABLE, ADAPTER_TYPE_CHANGED,
        QUEUE_UNAVAILABLE, QUEUE_SIZE, PAGER_POSITION, VIDEO_LOOKUP, CURRENT_ROW_TYPE,
        CURRENT_MODEL, CURRENT_VIDEO, COLLECTION_ID, PLAYBACK_CHANGED, AMBIGUOUS_PAGER
    }
    private val reports=java.util.EnumMap<Reject,Long>(Reject::class.java)
    private fun denied(reason:Reject,detail:String=""):Nothing? {
        val now=SystemClock.uptimeMillis()
        if(now-(reports[reason] ?: -12_000L)>=12_000L) {
            reports[reason]=now
            val suffix=if(detail.isEmpty())"" else " $detail"
            LogUtil.info("系统媒体切集: 原生队列拒绝 reason=${reason.name}$suffix")
            FeatureTrace.featureBatched("system_media_playback",FeatureTrace.Stage.BLOCKED,reason.name,ROUTE)
        }
        return null
    }

    fun read(owner:Activity?,engine:Any?):Snapshot? {
        if(owner==null || engine==null || Looper.myLooper()!=Looper.getMainLooper() ||
            NativePlaybackSession.currentFor(owner)!==engine)return null
        val loader=owner.javaClass.classLoader ?: owner.classLoader
        val binding=NativeContractRegistry.get(loader,key) ?: NativeContractRegistry.get(owner.classLoader,key)
            ?: return denied(Reject.CONTRACT_UNAVAILABLE)
        val identity=NativePlaybackSession.identity(engine) ?: return denied(Reject.PLAYBACK_UNCONFIRMED)
        val businessId=MediaMetadataRepository.businessIdentity(engine)
        val id=businessId ?: identity.videoId ?: return denied(Reject.VIDEO_ID_UNAVAILABLE)
        return FeatureFaultGuard.prepare(ROUTE) {
            val fragments=NativeMetadataAccess.episodeFragments(owner).filter(binding.owner::isInstance)
            if(fragments.isEmpty())return@prepare denied(Reject.NO_ATTACHED_FRAGMENT)
            val matches=fragments.mapNotNull { fragment->
                val pager=binding.pager.get(fragment) as? View ?: return@mapNotNull denied(Reject.PAGER_UNAVAILABLE)
                val root=NativeMetadataAccess.call(fragment,"getView") as? View
                if(root==null || !descendsFrom(pager,root))return@mapNotNull denied(Reject.PAGER_OUTSIDE_FRAGMENT)
                val adapter=binding.adapterOnPager.invoke(pager) ?: return@mapNotNull denied(Reject.ADAPTER_UNAVAILABLE)
                if(!binding.adapter.isInstance(adapter))return@mapNotNull denied(Reject.ADAPTER_TYPE_CHANGED)
                val list=binding.list.get(adapter) as? List<*> ?: return@mapNotNull denied(Reject.QUEUE_UNAVAILABLE)
                val count=list.size
                val reportedCount=binding.itemCount.invoke(adapter) as? Int
                if(count !in 1..5000 || count!=reportedCount)
                    return@mapNotNull denied(Reject.QUEUE_SIZE,"rawCount=$count adapterCount=$reportedCount")
                val index=binding.currentPage.invoke(pager) as? Int
                    ?: return@mapNotNull denied(Reject.PAGER_POSITION)
                if(index !in 0 until count)return@mapNotNull denied(Reject.PAGER_POSITION,"page=$index count=$count")
                val nativeIndex=binding.index.invoke(adapter,id) as? Int
                if(nativeIndex!=index)
                    return@mapNotNull denied(Reject.VIDEO_LOOKUP,"page=$index lookup=$nativeIndex businessId=${businessId!=null}")
                val currentEntry=list.getOrNull(index)
                if(currentEntry==null || !binding.row.isInstance(currentEntry))return@mapNotNull denied(Reject.CURRENT_ROW_TYPE)
                val model=binding.video.invoke(currentEntry) ?: return@mapNotNull denied(Reject.CURRENT_MODEL)
                val currentId=text(property(model,"vid"))
                if(!ownsPage(index,count,nativeIndex,id,currentId))return@mapNotNull denied(Reject.CURRENT_VIDEO)
                val current=row(currentEntry,model,id) ?: return@mapNotNull denied(Reject.COLLECTION_ID)
                fun neighbor(direction:Int)=adjacent(index,count,direction,current.item,
                    { list.getOrNull(it)?.let(binding.row::isInstance)==true },
                    { row(binding,list.getOrNull(it))?.item })?.takeIf { binding.index.invoke(adapter,it.id)==it.index }
                val previous=neighbor(-1)
                val next=neighbor(1)
                if(binding.adapterOnPager.invoke(pager)!==adapter || binding.list.get(adapter)!==list ||
                    index!=binding.currentPage.invoke(pager) || list.size!=count ||
                    binding.itemCount.invoke(adapter)!=count || list.getOrNull(index)!==currentEntry ||
                    !PlaybackDisplaySnapshot.valid(identity) ||
                    MediaMetadataRepository.businessIdentity(engine)!=businessId)return@mapNotNull denied(Reject.PLAYBACK_CHANGED)
                Snapshot(fragment,pager,index,count,current.item,previous,next,metadata(current))
            }
            if(matches.size>1)return@prepare denied(Reject.AMBIGUOUS_PAGER)
            matches.singleOrNull()?.also {
                FeatureTrace.featureBatched("system_media_playback",FeatureTrace.Stage.OBSERVED,
                    "kind=${it.item.group.kind} previous=${it.previous!=null} next=${it.next!=null}",ROUTE)
            }
        }
    }

    private fun descendsFrom(view:View,root:View):Boolean {
        var cursor:View?=view
        repeat(24) {
            if(cursor===root)return true
            cursor=cursor?.parent as? View ?: return false
        }
        return false
    }
}
