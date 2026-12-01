package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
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
        val list:Field,val index:Method,val position:Method,val row:Class<*>,val video:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER)
            val adapter=load(match.adapter)
            val row=load(match.row)
            val listOwner=load(match.listOwner)
            val indexOwner=load(match.indexOwner)
            require(load("androidx.fragment.app.Fragment").isAssignableFrom(owner) &&
                load("androidx.recyclerview.widget.RecyclerView\$Adapter").isAssignableFrom(adapter) &&
                listOwner.isAssignableFrom(adapter) && indexOwner.isAssignableFrom(adapter))
            val pager=owner.getDeclaredField(match.pager).apply {
                require(type==load("androidx.viewpager2.widget.ViewPager2") && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            val list=listOwner.getDeclaredField(match.list).apply {
                require(List::class.java.isAssignableFrom(type) && !Modifier.isStatic(modifiers))
                isAccessible=true
            }
            Binding(owner,pager,adapter,list,NativeMethodRole.concrete(indexOwner,match.index,Integer.TYPE,String::class.java),
                NativeMethodRole.concrete(owner,"getCurrentPosition",Integer.TYPE),row,
                NativeMethodRole.interfaceDispatch(row,"getVideoData",load(VIDEO)))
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
    private fun row(binding:Binding,entry:Any?):Row? {
        if(entry==null || !binding.row.isInstance(entry))return null
        val model=binding.video.invoke(entry) ?: return null
        val id=text(property(model,"vid")) ?: return null
        val album=NativeMetadataAccess.typedFields(entry,ALBUM).singleOrNull()
        val fromWrapper=album?.let { text(property(it,"albumId")) }
        val fromPost=if(NativeMetadataAccess.extendsType(model.javaClass,POST))
            (property(model,"relatedAlbumId") as? Number)?.toLong()?.takeIf { it>0 }?.toString() else null
        if(fromWrapper!=null && fromPost!=null && fromWrapper!=fromPost)return null
        val albumId=fromWrapper ?: fromPost
        val group=if(albumId!=null)Group(Kind.ALBUM,albumId)
            else Group(Kind.SERIES,text(property(model,"episodesId")) ?: return null)
        return Row(Item(id,group),model,album)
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

    fun read(owner:Activity?,engine:Any?):Snapshot? {
        if(owner==null || engine==null || Looper.myLooper()!=Looper.getMainLooper() ||
            NativePlaybackSession.currentFor(owner)!==engine)return null
        val binding=NativeContractRegistry.get(owner.classLoader,key) ?: return null
        val identity=NativePlaybackSession.identity(engine) ?: return null
        val businessId=MediaMetadataRepository.businessIdentity(engine)
        val id=businessId ?: identity.videoId ?: return null
        return FeatureFaultGuard.prepare(ROUTE) {
            val matches=NativeMetadataAccess.episodeFragments(owner).mapNotNull { fragment->
                if(!binding.owner.isInstance(fragment))return@mapNotNull null
                val pager=binding.pager.get(fragment) as? View ?: return@mapNotNull null
                val root=NativeMetadataAccess.call(fragment,"getView") as? View ?: return@mapNotNull null
                if(!descendsFrom(pager,root))return@mapNotNull null
                val adapter=NativeMetadataAccess.call(pager,"getAdapter") ?: return@mapNotNull null
                if(!binding.adapter.isInstance(adapter))return@mapNotNull null
                val list=binding.list.get(adapter) as? List<*> ?: return@mapNotNull null
                val count=list.size
                val index=NativeMetadataAccess.call(pager,"getCurrentItem") as? Int ?: return@mapNotNull null
                if(count !in 1..5000 || count!=NativeMetadataAccess.call(adapter,"getItemCount") || index !in 0 until count ||
                    binding.position.invoke(fragment)!=index || binding.index.invoke(adapter,id)!=index)return@mapNotNull null
                val currentEntry=list.getOrNull(index)
                val current=row(binding,currentEntry)?.takeIf { it.item.id==id } ?: return@mapNotNull null
                fun neighbor(direction:Int)=adjacent(index,count,direction,current.item,
                    { list.getOrNull(it)?.let(binding.row::isInstance)==true },
                    { row(binding,list.getOrNull(it))?.item })?.takeIf { binding.index.invoke(adapter,it.id)==it.index }
                val previous=neighbor(-1)
                val next=neighbor(1)
                if(NativeMetadataAccess.call(pager,"getAdapter")!==adapter || binding.list.get(adapter)!==list ||
                    index!=NativeMetadataAccess.call(pager,"getCurrentItem") || list.size!=count ||
                    NativeMetadataAccess.call(adapter,"getItemCount")!=count || list.getOrNull(index)!==currentEntry ||
                    !PlaybackDisplaySnapshot.valid(identity) ||
                    MediaMetadataRepository.businessIdentity(engine)!=businessId)return@mapNotNull null
                Snapshot(fragment,pager,index,count,current.item,previous,next,metadata(current))
            }
            matches.singleOrNull()?.also {
                FeatureTrace.featureBatched("system_media_playback",FeatureTrace.Stage.OBSERVED,
                    "native pager, cursor and active video agree",ROUTE)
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
