package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native View catalogue paths in the same official APK as the Compose path.
 * Only the structurally proven heading is changed. Status/total, styles and
 * native click actions are left alone. No string search or general view scan. */
internal object NativeTextCatalogEpisode {
    const val FRAME="native-catalog-frame"
    const val HANDLER="native-catalog-handler"
    private const val FEATURE="series_current_episode_label"
    data class Match(val handler:Boolean,val owner:String,val bind:String,val provider:String,
        val album:String,val detail:String,val holderGetter:String,val holderType:String,val nested:String,
        val headingOwner:String,val title:String,val detailText:String,val providerField:String) {
        fun encode()=listOf(if(handler)"1" else "0",owner,bind,provider,album,detail,holderGetter,holderType,nested,
            headingOwner,title,detailText,providerField).joinToString("|")
        companion object {
            fun decode(s:String):Match? {
                val p=s.split('|')
                if(p.size!=13 || p.any { it.isBlank() || it.length>512 } || p[0] !in setOf("0","1"))return null
                return Match(p[0]=="1",p[1],p[2],p[3],p[4],p[5],p[6],p[7],p[8],p[9],p[10],p[11],p[12])
            }
        }
    }
    private data class Binding(val route:String,val bind:Method,val holder:Method?,val nested:Field?,
        val providerField:Field,val heading:Field,val detailText:Field,val album:Method,val detail:Method,
        val source:Method,val video:Method,val arg:Int)
    private data class Bound(val binding:Binding,val holder:WeakReference<Any>,val provider:WeakReference<Any>)
    private data class Lease(val original:CharSequence,val applied:String)
    private val main=Handler(Looper.getMainLooper())
    private val bindings=java.util.concurrent.ConcurrentHashMap<String,Binding>()
    private var registrar:NativeHookRegistrar?=null
    private val installed=linkedSetOf<Method>()
    private val views=WeakIdentityStore<TextView,Bound>()
    private val leases=WeakIdentityStore<TextView,Lease>()
    private val policy=SeriesEpisodeLabelPolicy
    fun accept(loader:ClassLoader,m:Match,handler:Boolean):Boolean {
        val route=if(handler)HANDLER else FRAME
        val b=runCatching {
            require(m.handler==handler && Match.decode(m.encode())==m && m.title!=m.detailText)
            fun load(n:String)=Class.forName(n,false,loader)
            val owner=load(m.owner);val provider=load(m.provider);val headingOwner=load(m.headingOwner)
            require(provider.isInterface && View::class.java.isAssignableFrom(headingOwner))
            fun field(o:Class<*>,n:String,t:Class<*>)=o.getDeclaredField(n).apply {
                require(type==t && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val holderType=if(handler)load(m.holderType) else owner
            require(View::class.java.isAssignableFrom(holderType))
            val holder=if(handler)NativeMethodRole.concrete(owner,m.holderGetter,holderType) else null
            val nested=if(handler)field(holderType,m.nested,headingOwner) else null
            if(!handler)require(owner==headingOwner)
            val source=provider.methods.single { it.name=="getDataProvider" && it.parameterCount==0 &&
                !Modifier.isStatic(it.modifiers) && it.returnType.isInterface }.apply { isAccessible=true }
            val video=source.returnType.methods.single { it.name=="getVideoData" && it.parameterCount==0 &&
                it.returnType.name=="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData" }.apply { isAccessible=true }
            val bind=if(handler)NativeMethodRole.concrete(owner,m.bind,Void.TYPE,Integer.TYPE,provider,java.lang.Boolean.TYPE)
                else NativeMethodRole.concrete(owner,m.bind,Void.TYPE,provider)
            Binding(route,bind,holder,nested,field(holderType,m.providerField,provider),
                field(headingOwner,m.title,TextView::class.java),field(headingOwner,m.detailText,TextView::class.java),
                NativeMethodRole.interfaceDispatch(provider,m.album,load("com.dragon.read.component.shortvideo.data.ugc.AlbumDetailModel")),
                NativeMethodRole.interfaceDispatch(provider,m.detail,load("com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel")),
                source,video,if(handler)1 else 0)
        }.onFailure { LogUtil.warn("原生View选集合约失败 "+route+" "+m.encode()+" "+it.javaClass.simpleName+": "+it.message.orEmpty().take(180)) }
            .getOrNull() ?:return false
        bindings[route]=b
        main.post { register() }
        return true
    }
    fun install(registrar:NativeHookRegistrar) { this.registrar=registrar;register() }
    private fun register() {
        val r=registrar ?:return
        for(b in bindings.values)if(b.bind !in installed &&
            r.exact(b.bind,b.route,"xh_"+b.route.replace('-','_')) { chain->
                val result=chain.proceed()
                FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.TRIGGERED,"native View bind invoked",b.route)
                if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(b.route) {
                    val owner=chain.thisObject ?:return@run
                    val provider=chain.getArg(b.arg) ?:return@run
                    val holder=holder(b,owner) ?:return@run
                    if(b.providerField.get(holder)!==provider)return@run
                    val title=title(b,holder) ?:return@run
                    // New native bind writes the official title. Do not restore
                    // the previous video's title onto a recycled view.
                    leases.remove(title)
                    views[title]=Bound(b,WeakReference(holder),WeakReference(provider))
                    views.trimOldest(256)
                    update(title,views[title] ?:return@run)
                }
                result
            }) {
            installed.add(b.bind)
            LogUtil.info("原生View选集绑定: "+b.bind.toGenericString()+" heading="+b.heading.name+" detail="+b.detailText.name)
        }
    }
    private fun holder(b:Binding,owner:Any):Any?=if(b.holder==null)owner else b.holder.invoke(owner)
    private fun title(b:Binding,holder:Any):TextView? {
        val widget=if(b.nested==null)holder else b.nested.get(holder) ?:return null
        val title=b.heading.get(widget) as? TextView ?:return null
        val detail=b.detailText.get(widget) as? TextView ?:return null
        return title.takeIf { it!==detail && widget is View && UiTraversalEngine.contains(widget,it) && UiTraversalEngine.contains(widget,detail) }
    }
    private fun number(b:Binding,provider:Any):Int? {
        if(b.album.invoke(provider)!=null)return null // Album title is not the ordinary series heading in these two widgets.
        val detail=b.detail.invoke(provider) ?:return null
        val source=b.source.invoke(provider) ?:return null
        val video=b.video.invoke(source) ?:return null
        fun get(obj:Any,name:String)=obj.javaClass.getField(name).get(obj)
        if((get(detail,"videoContentType") as? Enum<*>)?.name=="Movie")return null
        if((get(video,"vid") as? String).isNullOrBlank())return null
        return policy.nativeSeriesNumber((get(video,"vidIndex") as? Number)?.toLong(),
            get(detail,"episodesId") as? String,get(video,"episodesId") as? String,get(video,"seriesId") as? String,
            (get(detail,"episodeTotalCnt") as? Number)?.toLong(),(get(detail,"episodeCnt") as? Number)?.toLong())
    }
    fun owns(view:TextView):Boolean=leases[view]?.let { view.text.toString()==it.applied }==true
    fun reconcile(view:View,activity:android.app.Activity,vid:String):Boolean {
        var applied=false
        for(b in bindings.values) {
            if(!b.providerField.declaringClass.isInstance(view))continue
            runCatching {
                if(MessagePageBoundary.activity(view.context)!==activity)return@runCatching
                val provider=b.providerField.get(view) ?:return@runCatching
                val source=b.source.invoke(provider) ?:return@runCatching
                val video=b.video.invoke(source) ?:return@runCatching
                if(video.javaClass.getField("vid").get(video)!=vid)return@runCatching
                val title=title(b,view) ?:return@runCatching
                if(!title.isShown)return@runCatching
                val bound=Bound(b,WeakReference(view),WeakReference(provider))
                views[title]=bound;views.trimOldest(256)
                update(title,bound)
                if(owns(title))applied=true
            }
        }
        return applied
    }
    private fun update(title:TextView,bound:Bound) {
        val b=bound.binding
        val holder=bound.holder.get() ?:return
        val provider=bound.provider.get() ?:return
        if(b.providerField.get(holder)!==provider || title(b,holder)!==title)return
        val old=leases[title]
        val activity=MessagePageBoundary.activity(title.context)
        val active=SeriesEpisodeLabel.active() && activity!=null && !MessagePageBoundary.protected(activity) &&
            (NativeBusinessResolver.knownPage(activity.javaClass) in setOf(NativeBusinessResolver.Page.FEED,NativeBusinessResolver.Page.SERIES) ||
                NativeBusinessResolver.isAlbumDetail(activity.javaClass))
        val index=if(active)runCatching { number(b,provider) }.onFailure {
            FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.MISSING,"native model read failed: "+it.javaClass.simpleName,b.route)
        }.getOrNull() ?: runCatching {
            // Album widgets may put the heading and details in a different
            // native field. Only update a visible, independently proven heading.
            val source=b.source.invoke(provider) ?:return@runCatching null
            val video=b.video.invoke(source) ?:return@runCatching null
            val vid=video.javaClass.getField("vid").get(video) as? String ?:return@runCatching null
            val album=b.album.invoke(provider)!=null
            val widget=if(b.nested==null)holder else b.nested.get(holder) ?:return@runCatching null
            val detail=(b.detailText.get(widget) as? TextView)?.text?.toString().orEmpty()
            SeriesEpisodeLabel.confirmedEpisode(requireNotNull(activity),vid,album,detail)
        }.getOrNull() else null
        val target=policy.boundTitle(index,title.isShown)
        if(target!=null) {
            SeriesEpisodeLabel.releaseFallback(title)
            val current=title.text
            val original=if(old!=null && current.toString()==old.applied)old.original else current
            // For a native combined heading preserve the suffix; for an
            // independent heading the whole field is the selector title.
            val replaced=policy.replace(original.toString(),index!!) ?: run {
                if(b.album.invoke(provider)!=null)return
                if(original.isBlank())return
                target
            }
            if(current.toString()!=replaced)title.text=replaced
            leases[title]=Lease(original,replaced)
            FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.APPLIED,"native View heading="+target,b.route)
        } else {
            if(old!=null && title.text.toString()==old.applied)title.text=old.original
            leases.remove(title)
            if(active)FeatureTrace.featureBatched(FEATURE,FeatureTrace.Stage.MISSING,"native View heading index or identity unavailable",b.route)
        }
    }
    private val refreshTask=Runnable {
        for((title,bound) in views.snapshot())FeatureFaultGuard.run(bound.binding.route) { update(title,bound) }
    }
    fun refresh() { main.removeCallbacks(refreshTask);main.post(refreshTask) }
}
