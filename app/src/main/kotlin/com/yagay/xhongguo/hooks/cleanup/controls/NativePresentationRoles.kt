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
    fun catalog(v:View):Item? {
        if(!isType(v,CATALOG))return null
        return runCatching {
            val provider=ClassMemberIndex.fields(v.javaClass).filter { field ->
                !Modifier.isStatic(field.modifiers) && field.type.isInterface &&
                    methods(field.type,ALBUM).size==1 && methods(field.type,DETAIL).size==1
            }.singleOrNull() ?: return@runCatching null
            provider.isAccessible=true
            val bound=provider.get(v) ?: return@runCatching null
            val album=methods(provider.type,ALBUM).single().invoke(bound)
            if(album!=null)Item.ALBUM_ENTRY
            else if(methods(provider.type,DETAIL).single().invoke(bound)!=null)Item.SERIES_SELECTOR
            else null
        }.getOrNull()
    }
    fun infoRegions(v:View):List<View> {
        if(!isType(v,PANEL))return listOf(v)
        return listOf("getMainInfoContainer","getSubTitleTextContainer","getSecondaryInfoContainer").mapNotNull { name ->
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
