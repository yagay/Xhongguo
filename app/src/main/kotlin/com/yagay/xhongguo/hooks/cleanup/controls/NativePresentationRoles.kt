package com.yagay.xhongguo.hooks

import android.view.View
import android.widget.TextView
import com.yagay.xhongguo.PlayerControlPolicy.Item
import java.lang.reflect.Modifier

/** Read-only business roles, verified against the native catalogue and info panel.
 * A new or ambiguous physical shape is never permission to hide a larger region. */
internal object NativePresentationRoles {
    private const val CATALOG="com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView"
    private const val PANEL="com.dragon.read.component.shortvideo.impl.infopanel.ShortSeriesInfoPanelV2"
    private const val ALBUM="com.dragon.read.component.shortvideo.data.ugc.AlbumDetailModel"
    private const val DETAIL="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    private const val ACTOR="com.dragon.read.component.shortvideo.impl.seriesdetail.RelativeCelebrityTagLayout"
    private fun isType(v:View,name:String)=NativeMetadataAccess.extendsType(v.javaClass,name)
    private fun methods(t:Class<*>,result:String)=t.methods.filter {
        it.parameterCount==0 && !Modifier.isStatic(it.modifiers) && it.returnType.name==result
    }
    data class CatalogBinding(val role:Item,val model:Any,val video:Any?)
    fun catalogBinding(v:View):CatalogBinding? {
        if(!isType(v,CATALOG))return null
        return runCatching {
            val provider=ClassMemberIndex.fields(v.javaClass).filter { field ->
                !Modifier.isStatic(field.modifiers) && field.type.isInterface &&
                    methods(field.type,ALBUM).size==1 && methods(field.type,DETAIL).size==1
            }.singleOrNull() ?:return@runCatching null
            provider.isAccessible=true
            val bound=provider.get(v) ?:return@runCatching null
            // Invoke the actual public interface declarations, not methods
            // on an obfuscated/non-public provider implementation.
            val album=methods(provider.type,ALBUM).single().apply { isAccessible=true }.invoke(bound)
            val detail=if(album==null)methods(provider.type,DETAIL).single().apply { isAccessible=true }.invoke(bound) else null
            val model=album ?: detail ?:return@runCatching null
            val dataGetter=provider.type.methods.singleOrNull { it.name=="getDataProvider" && it.parameterCount==0 &&
                !Modifier.isStatic(it.modifiers) && it.returnType.isInterface }
            val dataProvider=dataGetter?.apply { isAccessible=true }?.invoke(bound)
            val video=if(dataProvider!=null && dataGetter!=null)
                methods(dataGetter.returnType,DATA).singleOrNull { it.name=="getVideoData" }
                    ?.apply { isAccessible=true }?.invoke(dataProvider)
                else null
            CatalogBinding(if(album!=null)Item.ALBUM_ENTRY else Item.SERIES_SELECTOR,model,video)
        }.getOrNull()
    }
    fun catalog(v:View):Item?=catalogBinding(v)?.role
    fun videoId(binding:CatalogBinding):String?=runCatching {
        binding.video?.let { it.javaClass.getField("vid").get(it) as? String }
    }.getOrNull()
    fun episodeIndex(binding:CatalogBinding):Int?=runCatching {
        val video=binding.video ?:return@runCatching null
        val number=(video.javaClass.getField("vidIndex").get(video) as? Number)?.toLong()
        if(binding.role==Item.SERIES_SELECTOR) {
            val detailId=binding.model.javaClass.getField("episodesId").get(binding.model) as? String
            val videoSeriesId=video.javaClass.getField("episodesId").get(video) as? String
            val seriesId=video.javaClass.getField("seriesId").get(video) as? String
            val total=(binding.model.javaClass.getField("episodeTotalCnt").get(binding.model) as? Number)?.toLong()
            val count=(binding.model.javaClass.getField("episodeCnt").get(binding.model) as? Number)?.toLong()
            SeriesEpisodeLabelPolicy.nativeSeriesNumber(number,detailId,videoSeriesId,seriesId,total,count)
        } else number?.takeIf { it in 1L..5000L }?.toInt()
    }.getOrNull()
    /** Verify the actual native AlbumDetailModel list before changing any
     * composed detail. Unknown server text remains unchanged. */
    fun albumDetail(binding:CatalogBinding,rendered:String,hideName:Boolean,hideCount:Boolean):Pair<String,Set<Item>>?=runCatching {
        if(binding.role!=Item.ALBUM_ENTRY)return@runCatching null
        val m=binding.model
        val raw=m.javaClass.getField("episodeEntranceText").get(m) as? List<*> ?:return@runCatching null
        if(raw.isEmpty() || raw.size>20 || raw.any { it !is String })return@runCatching null
        val list=raw.filterIsInstance<String>()
        if(list.joinToString(" · ")!=rendered)return@runCatching null
        val title=m.javaClass.getField("title").get(m) as? String
        val counts=listOf("episodeCount","episodeTotalCount").mapNotNull { name->
            (m.javaClass.getField(name).get(m) as? Number)?.toInt()?.takeIf { it>0 }
        }.toSet()
        val nameIndexes=if(hideName && !title.isNullOrBlank())list.indices.filter { list[it]==title } else emptyList()
        val countIndexes=if(hideCount)list.indices.filter { index->
            val value=list[index]
            val nums=Regex("[0-9]+").findAll(value).mapNotNull { it.value.toIntOrNull() }.toList()
            AlbumControlText.isCount(value) && nums.size==1 && nums[0] in counts
        } else emptyList()
        val removed=linkedSetOf<Int>();val roles=linkedSetOf<Item>()
        nameIndexes.singleOrNull()?.let { removed.add(it);roles.add(Item.ALBUM_NAME) }
        countIndexes.singleOrNull()?.let { removed.add(it);roles.add(Item.ALBUM_COUNT) }
        if(roles.isEmpty())null else list.filterIndexed { index,_->index !in removed }.joinToString(" · ") to roles
    }.getOrNull()
    fun infoRegions(v:View):List<View> {
        if(!isType(v,PANEL))return listOf(v)
        return listOf("getMainInfoContainer","getSubTitleTextContainer","getSecondaryInfoContainer","getMarqueeInfoContainer").mapNotNull { name ->
            runCatching {
                val getter=v.javaClass.methods.singleOrNull { it.name==name && it.parameterCount==0 &&
                    View::class.java.isAssignableFrom(it.returnType) } ?: return@runCatching null
                (getter.invoke(v) as? View)?.takeIf { it!==v && UiTraversalEngine.contains(v,it) }
            }.getOrNull()
        }.distinct()
    }
    fun model(v:View,t:Class<*>):Any? {
        val getter=when(t.name) { DETAIL->"getSaasVideoDetailModel"; DATA->"getVideoData";else->null }
        if(isType(v,PANEL) && getter!=null) {
            val m=methods(v.javaClass,t.name).singleOrNull { it.name==getter }
            if(m!=null)return runCatching { m.invoke(v) }.getOrNull()
        }
        return runCatching { ContractResolver.typedField(v.javaClass,t)?.get(v) }.getOrNull()
    }
    fun actor(v:View)=isType(v,ACTOR)
    /** Exact official UGC video shade accessors. Do not infer gradients from
     * their drawable, color, size or position on screen. */
    fun shadeRoles(v:View):Map<View,Item> {
        if(!isType(v,"com.dragon.read.social.ui.UgcVideoViewV3"))return emptyMap()
        return listOf("getTopShade" to Item.TOP_MASK,"getBottomShade" to Item.BOTTOM_MASK).mapNotNull { (name,role)->
            runCatching {
                val getter=v.javaClass.methods.single { it.name==name && it.parameterCount==0 &&
                    View::class.java.isAssignableFrom(it.returnType) }
                val child=getter.invoke(v) as? View ?:return@runCatching null
                if(child!==v && UiTraversalEngine.contains(v,child))child to role else null
            }.getOrNull()
        }.toMap()
    }
    private const val PUGC="com.dragon.read.component.shortvideo.impl.infopanel.presenters.maininfo.pugc.PugcMainInfoView"
    private const val USER="com.dragon.read.component.shortvideo.data.ugc.SaaSPostUserInfo"
    /** 74767 classes18: PugcMainInfoView has one native TextView field;
     * the bind method consumes SaaSPostUserInfo and updates that field. */
    fun authorName(v:View):View?=runCatching {
        if(!isType(v,PUGC))return@runCatching null
        val fields=ClassMemberIndex.fields(v.javaClass).filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
        if(fields.count { it.type.name==USER }!=1 ||
            v.javaClass.methods.none { it.name=="getUserNameClickCallback" && it.parameterCount==0 })return@runCatching null
        val name=fields.singleOrNull { it.type==TextView::class.java } ?:return@runCatching null
        name.isAccessible=true
        (name.get(v) as? TextView)?.takeIf { it!==v && UiTraversalEngine.contains(v,it) }
    }.getOrNull()
    /** 74767 classes5/18: the native enter-episode/fullscreen widget has two
     * independent fields. getEnterEpisodeButton returns the text action;
     * setFullScreenButtonVisible(boolean) writes only the ImageView. The
     * new form also exposes getFullScreenButton. No obfuscated owner name,
     * resource number, display label or child position participates. */
    data class EntryButtons(val episode:View,val fullscreen:View)
    private data class EntryContract(val enter:java.lang.reflect.Method,val iconGetter:java.lang.reflect.Method?,val iconField:java.lang.reflect.Field?)
    private val entryContracts=object:LinkedHashMap<Class<*>,EntryContract?>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,EntryContract?>)=size>256
    }
    @Synchronized private fun entryContract(type:Class<*>):EntryContract? {
        if(entryContracts.containsKey(type))return entryContracts[type]
        return resolveEntryContract(type).also { entryContracts[type]=it }
    }
    private fun resolveEntryContract(type:Class<*>):EntryContract?=runCatching {
        val methods=type.methods.filter { !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }
        val enter=methods.singleOrNull { it.name=="getEnterEpisodeButton" && it.parameterCount==0 &&
            TextView::class.java.isAssignableFrom(it.returnType) } ?:return@runCatching null
        if(methods.none { it.name=="setFullScreenButtonVisible" && it.returnType==Void.TYPE &&
            it.parameterTypes.toList()==listOf(Boolean::class.javaPrimitiveType) })return@runCatching null
        val iconGetter=methods.singleOrNull { it.name=="getFullScreenButton" && it.parameterCount==0 &&
            android.widget.ImageView::class.java.isAssignableFrom(it.returnType) }
        val field=if(iconGetter==null) {
            ClassMemberIndex.fields(enter.declaringClass).filter { !Modifier.isStatic(it.modifiers) &&
                !it.isSynthetic && it.type==android.widget.ImageView::class.java }.singleOrNull()
                ?.apply { isAccessible=true } ?:return@runCatching null
        } else null
        EntryContract(enter,iconGetter,field)
    }.getOrNull()
    fun entryButtons(v:View):EntryButtons?=runCatching {
        if(v !is android.widget.LinearLayout)return@runCatching null
        val contract=entryContract(v.javaClass) ?:return@runCatching null
        val episode=contract.enter.invoke(v) as? View ?:return@runCatching null
        val icon=(if(contract.iconGetter!=null)contract.iconGetter.invoke(v) else contract.iconField?.get(v)) as? View
            ?:return@runCatching null
        if(episode===icon || episode===v || icon===v || !UiTraversalEngine.contains(v,episode) ||
            !UiTraversalEngine.contains(v,icon))return@runCatching null
        EntryButtons(episode,icon)
    }.getOrNull()
    fun entryRole(v:View):Item? {
        // Limit inspection to the nearest native widget. An arbitrary
        // ancestor sharing the screen with the player is not an anchor.
        var parent=v.parent as? View
        repeat(3) {
            val root=parent ?:return null
            entryButtons(root)?.let { if(it.episode===v)return Item.FULL_SERIES;if(it.fullscreen===v)return Item.WATCH_FULLSCREEN }
            parent=root.parent as? View
        }
        return null
    }
    fun isNativeEntry(v:View)=v is android.widget.LinearLayout && entryButtons(v)!=null
    fun authorRole(v:View):Boolean {
        var parent=v.parent as? View
        repeat(3) {
            val root=parent ?:return false
            if(authorName(root)===v)return true
            parent=root.parent as? View
        }
        return false
    }
    /** Bind notifications use proven method signatures rather than obfuscated names. */
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,changed:(View)->Unit) {
        NativeComposeCatalog.install(loader,registrar)
        NativeCatalogEpisode.install(registrar)
        NativeTextCatalogEpisode.install(registrar)
        val owners=listOf(CATALOG,PANEL,
            "com.dragon.read.component.shortvideo.impl.infoheader.ShortSeriesInfoHeaderView",
            "com.dragon.read.component.shortvideo.impl.infobottom.ShortSeriesInfoBottomView",
            "com.dragon.read.component.shortvideo.impl.infopanel.hotcomment.SeriesHotCommentView")
        for(name in owners)runCatching {
            val c=try { Class.forName(name,false,loader) } catch(e:ClassNotFoundException) {
                if(name.endsWith("ShortSeriesInfoBottomView") && runCatching {
                    val panel=Class.forName(PANEL,false,loader)
                    ContractResolver.method(panel,"getMainInfoContainer","android.widget.FrameLayout")!=null &&
                        ContractResolver.method(panel,"getSecondaryInfoContainer","android.widget.FrameLayout")!=null
                }.getOrDefault(false)) {
                    com.yagay.xhongguo.FeatureTrace.route("native-presentation-bind",
                        com.yagay.xhongguo.FeatureTrace.Stage.OBSERVED,"legacy bottom absent; V2 panel contract available")
                    return@runCatching
                }
                throw e
            }
            val binds=c.declaredMethods.filter { m->
                if(Modifier.isStatic(m.modifiers) || m.isSynthetic || m.isBridge || m.returnType!=Void.TYPE)return@filter false
                val args=m.parameterTypes
                (m.name=="onAttachedToWindow" && args.isEmpty()) ||
                (name==CATALOG && args.size==1 && args[0].isInterface &&
                    methods(args[0],ALBUM).size==1 && methods(args[0],DETAIL).size==1) ||
                (name==PANEL && ((m.name in setOf("setVideoData","setVideoDetailModel","setSaasVideoDetailModel","setAlbumDetailModel") &&
                    args.size==1 && args[0].name in setOf(DATA,DETAIL,ALBUM)) ||
                    (args.size==4 && args[0].isInterface && methods(args[0],DETAIL).size==1 &&
                    args[2]==Integer.TYPE && args[3].name==ALBUM))) ||
                (name.endsWith("ShortSeriesInfoBottomView") && args.size==1 && args[0].isInterface &&
                    methods(args[0],DATA).size==1)
            }
            for((i,m) in binds.withIndex())registrar.exact(m,"native-presentation-bind","xh_presentation_"+c.simpleName+"_"+i) { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run("native-presentation-bind") { (chain.thisObject as? View)?.let(changed) }
                result
            }
        }.onFailure { com.yagay.xhongguo.LogUtil.warn("原生展示合同 "+name+" "+it.javaClass.simpleName) }
    }
    fun statement(v:View):Boolean=runCatching {
        val label=ContractResolver.typedField(v.javaClass,TextView::class.java)?.get(v) as? TextView
            ?:return@runCatching false
        if(!UiTraversalEngine.contains(v,label))return@runCatching false
        val service=v.javaClass.methods.singleOrNull { it.name=="setBaseInfoPriorityService" &&
            it.parameterCount==1 && it.returnType==Void.TYPE }?.parameterTypes?.single() ?:return@runCatching false
        service.methods.any { m-> m.returnType==Void.TYPE && m.parameterCount==2 &&
            m.parameterTypes[0].isEnum && m.parameterTypes[1]==String::class.java &&
            m.parameterTypes[0].enumConstants.any { (it as? Enum<*>)?.name=="Statement" } }
    }.getOrDefault(false)
}
