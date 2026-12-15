package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Exact native catalogue bind port. Compose reads the host's ordinary state;
 * this feature has no render hook, playback-engine dependency or view scan. */
internal object NativeCatalogEpisode {
    const val ROUTE="native-catalog-episode"
    const val OWNER="com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView"
    private const val FEATURE="series_current_episode_label"
    data class Match(val bind:String,val provider:String,val providerField:String,val stateField:String,
        val model:String,val album:String,val detail:String,val source:String,val sourceType:String,val video:String) {
        fun encode()=listOf(bind,provider,providerField,stateField,model,album,detail,source,sourceType,video).joinToString("|")
        companion object {
            fun decode(s:String):Match? {
                val p=s.split('|')
                return if(p.size==10 && p.all { it.isNotBlank() && it.length<=512 })
                    Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9]) else null
            }
        }
    }
    private data class Binding(val bind:Method,val provider:Field,val state:Field,
        val get:Method,val set:Method,val ctor:Constructor<*>,val fields:List<Field>,
        val album:Method,val detail:Method,val source:Method,val video:Method)
    @Volatile private var binding:Binding?=null
    private val main=Handler(Looper.getMainLooper())
    private var registrar:NativeHookRegistrar?=null
    private var installed:Method?=null
    private val views=WeakIdentityStore<View,Unit>()
    private data class Lease(val original:String,val applied:String)
    private val leases=WeakIdentityStore<View,Lease>()
    private val policy=SeriesEpisodeLabelPolicy
    fun accept(loader:ClassLoader,match:Match,modelMatch:NativeComposeCatalog.Match):Boolean {
        val b=runCatching {
            require(Match.decode(match.encode())==match && match.model==modelMatch.model)
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER);val provider=load(match.provider);val source=load(match.sourceType)
            val model=load(match.model);val state=owner.getDeclaredField(match.stateField).type
            require(View::class.java.isAssignableFrom(owner) && provider.isInterface && source.isInterface && ComposeRuntimeRoles.mutableState(state))
            fun field(type:Class<*>,name:String,expected:Class<*>)=type.getDeclaredField(name).apply {
                require(this.type==expected && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val fields=modelMatch.fields.map { name->model.getDeclaredField(name).apply {
                require(!Modifier.isStatic(modifiers) && Modifier.isFinal(modifiers));isAccessible=true
            } }
            require(fields.size==12 && fields.take(11).map { it.type }==listOf(Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,String::class.java,
                String::class.java,Integer.TYPE,Integer.TYPE,Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType))
            val constructor=model.getDeclaredConstructor(*fields.map { it.type }.toTypedArray()).apply { isAccessible=true }
            val get=state.getMethod("getValue").apply { require(returnType==Any::class.java) }
            val set=state.getMethod("setValue",Any::class.java).apply { require(returnType==Void.TYPE) }
            Binding(NativeMethodRole.concrete(owner,match.bind,Void.TYPE,provider),
                field(owner,match.providerField,provider),field(owner,match.stateField,state),get,set,constructor,fields,
                NativeMethodRole.interfaceDispatch(provider,match.album,load("com.dragon.read.component.shortvideo.data.ugc.AlbumDetailModel")),
                NativeMethodRole.interfaceDispatch(provider,match.detail,load("com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel")),
                NativeMethodRole.interfaceDispatch(provider,match.source,source),
                NativeMethodRole.interfaceDispatch(source,match.video,load("com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData")))
        }.onFailure { LogUtil.warn("原生选集绑定合同失败: "+match.encode()+" "+it.javaClass.simpleName+": "+it.message.orEmpty().take(240)) }.getOrNull() ?:return false
        binding=b
        main.post { register() }
        return true
    }
    fun install(registrar:NativeHookRegistrar) {
        this.registrar=registrar
        register()
    }
    private fun register() {
        val b=binding ?:return
        val r=registrar ?:return
        if(installed==b.bind)return
        if(r.exact(b.bind,ROUTE,"xh_native_catalog_episode_bind") { chain->
            val result=chain.proceed()
            FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.TRIGGERED,"native Compose catalogue bind invoked",ROUTE)
            val view=chain.thisObject as? View
            if(view!=null && Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(ROUTE) {
                // Host just generated a new state. Discard the previous
                // title lease, even when two different episodes share a title.
                leases.remove(view)
                views.touch(view) { Unit }
                views.trimOldest(256)
                update(b,view,chain.getArg(0))
            }
            result
        }) {
            installed=b.bind
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MATCHED,b.bind.toGenericString())
            LogUtil.info("原生选集绑定: "+b.bind.toGenericString()+" state="+b.state.name+" title="+b.fields[5].name)
        }
    }
    private fun number(b:Binding,provider:Any):Int? {
        val source=b.source.invoke(provider) ?:return null
        val video=b.video.invoke(source) ?:return null
        val vid=video.javaClass.getField("vid").get(video) as? String
        if(vid.isNullOrBlank())return null
        val index=(video.javaClass.getField("vidIndex").get(video) as? Number)?.toLong()
        val album=b.album.invoke(provider)
        if(album!=null) {
            // Native album metadata must itself prove the relationship.
            // A generic feed position is not an album episode number.
            val albumId=album.javaClass.getField("albumId").get(album) as? String
            val episodes=video.javaClass.getField("episodesId").get(video) as? String
            val series=video.javaClass.getField("seriesId").get(video) as? String
            val total=(album.javaClass.getField("episodeTotalCount").get(album) as? Number)?.toLong()
            val count=(album.javaClass.getField("episodeCount").get(album) as? Number)?.toLong()
            return policy.nativeSeriesNumber(index,albumId,episodes,series,total,count)
        }
        val detail=b.detail.invoke(provider) ?:return null
        if((detail.javaClass.getField("videoContentType").get(detail) as? Enum<*>)?.name=="Movie")return null
        return policy.nativeSeriesNumber(index,detail.javaClass.getField("episodesId").get(detail) as? String,
            video.javaClass.getField("episodesId").get(video) as? String,video.javaClass.getField("seriesId").get(video) as? String,
            (detail.javaClass.getField("episodeTotalCnt").get(detail) as? Number)?.toLong(),
            (detail.javaClass.getField("episodeCnt").get(detail) as? Number)?.toLong())
    }
    fun reconcile(view:View,activity:android.app.Activity,vid:String):Boolean {
        val b=binding ?:return false
        if(!b.bind.declaringClass.isInstance(view) || !view.isShown || !view.isAttachedToWindow)return false
        return runCatching {
            if(MessagePageBoundary.activity(view.context)!==activity)return@runCatching false
            val provider=b.provider.get(view) ?:return@runCatching false
            val source=b.source.invoke(provider) ?:return@runCatching false
            val video=b.video.invoke(source) ?:return@runCatching false
            if(video.javaClass.getField("vid").get(video)!=vid)return@runCatching false
            views.touch(view) { Unit };views.trimOldest(256)
            update(b,view,provider)
            val lease=leases[view] ?:return@runCatching false
            val state=b.state.get(view) ?:return@runCatching false
            val model=b.get.invoke(state) ?:return@runCatching false
            b.fields[5].get(model)==lease.applied
        }.getOrDefault(false)
    }
    private fun update(b:Binding,view:View,expectedProvider:Any?=null) {
        val state=b.state.get(view) ?:return
        val model=b.get.invoke(state) ?:return
        if(model.javaClass!=b.ctor.declaringClass)return
        val values=b.fields.map { it.get(model) }.toTypedArray()
        val current=values[5] as? String ?:return
        val lease=leases[view]
        val original=policy.baselineTitle(current,lease?.original,lease?.applied)
        val provider=b.provider.get(view)
        val activity=MessagePageBoundary.activity(view.context)
        val allowed=activity!=null && !MessagePageBoundary.protected(activity) &&
            (NativeBusinessResolver.knownPage(activity.javaClass) in setOf(NativeBusinessResolver.Page.FEED,NativeBusinessResolver.Page.SERIES) ||
                NativeBusinessResolver.isAlbumDetail(activity.javaClass))
        val active=SeriesEpisodeLabel.active() && allowed && provider!=null &&
            (expectedProvider==null || expectedProvider===provider)
        val index=if(active)runCatching { number(b,requireNotNull(provider)) }.getOrNull() ?: runCatching {
            val source=b.source.invoke(provider) ?:return@runCatching null
            val video=b.video.invoke(source) ?:return@runCatching null
            val vid=video.javaClass.getField("vid").get(video) as? String ?:return@runCatching null
            val album=b.album.invoke(provider)!=null
            SeriesEpisodeLabel.confirmedEpisode(requireNotNull(activity),vid,album,values[6] as? String ?: "")
        }.getOrNull() else null
        val title=policy.boundTitle(index,values[3]==true)
        val target=title ?:original
        if(current!=target) {
            // Preserve all current values, including any later host changes
            // to status, total, flags, font and styling.
            values[5]=target
            if(b.get.invoke(state)!==model)return
            b.set.invoke(state,b.ctor.newInstance(*values))
        }
        if(title!=null && title!=original) {
            leases[view]=Lease(original,title)
            FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.APPLIED,"native bound state title="+title,ROUTE)
        } else {
            leases.remove(view)
            if(active && values[3]==true && index==null)FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.MISSING,
                "bound native episode or series identity unavailable",ROUTE)
        }
    }
    private val refreshTask=Runnable {
        val b=binding ?:return@Runnable
        // Only the bounded weak set of actual bound catalogues, not the view tree.
        for(view in views.keys())FeatureFaultGuard.run(ROUTE) {
            update(b,view)
        }
    }
    fun refresh() {
        main.removeCallbacks(refreshTask)
        main.post(refreshTask)
    }
}
