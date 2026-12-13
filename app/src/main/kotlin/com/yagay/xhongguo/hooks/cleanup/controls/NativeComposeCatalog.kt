package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.PlayerControlPolicy.Item
import com.yagay.xhongguo.PlayerControlPolicy.Scope
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Copy only the rendering state, not the provider or its stored data.
 * Native Composition remains responsible for click actions and layout. */
internal object NativeComposeCatalog {
    const val ROUTE="native-compose-catalog"
    private const val OWNER="com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView"
    data class Match(val owner:String,val render:String,val model:String,val fields:List<String>) {
        fun encode()=(listOf(owner,render,model)+fields).joinToString("|")
        companion object {
            fun decode(s:String):Match? {
                val p=s.split('|')
                return if(p.size==15 && p.all { it.isNotBlank() && it.length<=512 } && p.drop(3).distinct().size==12)
                    Match(p[0],p[1],p[2],p.drop(3)) else null
            }
        }
    }
    private data class Binding(val render:Method,val constructor:Constructor<*>,val fields:List<Field>)
    @Volatile private var binding:Binding?=null
    @Volatile private var restorePause=false
    fun configure(pause:Boolean) { restorePause=pause;refresh() }
    private val main=Handler(Looper.getMainLooper())
    private var revisionState:Any?=null
    private var stateGet:Method?=null
    private var stateSet:Method?=null
    private var revision=0
    private val refreshTask=Runnable {
        val state=revisionState ?:return@Runnable
        runCatching { stateSet?.invoke(state,++revision) }
    }
    fun refresh() { main.removeCallbacks(refreshTask);main.post(refreshTask) }
    private val modelOwners=WeakIdentityStore<Any,java.lang.ref.WeakReference<View>>()
    private val originals=WeakIdentityStore<Any,java.lang.ref.WeakReference<Any>>()
    private var registrar:NativeHookRegistrar?=null
    private var registered:Method?=null
    private val owner=ThreadLocal<View>()
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(Match.decode(match.encode())==match)
        fun load(name:String)=Class.forName(name,false,loader)
        val model=load(match.model)
        val fields=match.fields.map { name->model.getDeclaredField(name).apply {
            require(!Modifier.isStatic(modifiers) && Modifier.isFinal(modifiers));isAccessible=true
        } }
        val bool=java.lang.Boolean.TYPE
        val int=java.lang.Integer.TYPE
        require(fields.take(11).map { it.type }==listOf(bool,bool,bool,bool,bool,String::class.java,String::class.java,int,int,bool,bool))
        val ctor=model.getDeclaredConstructor(*fields.map { it.type }.toTypedArray()).apply { isAccessible=true }
        val render=load(match.owner).getDeclaredMethod(match.render,model,load("kotlin.jvm.functions.Function0"),
            load("androidx.compose.ui.Modifier"),load("androidx.compose.runtime.Composer"),int,int)
        require(Modifier.isStatic(render.modifiers) && render.returnType==Void.TYPE)
        binding=Binding(render,ctor,fields)
        Handler(Looper.getMainLooper()).post { registerRenderer() }
        true
    }.getOrDefault(false)
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        this.registrar=registrar
        runCatching {
            val state=Class.forName("androidx.compose.runtime.MutableState",false,loader)
            val policy=Class.forName("androidx.compose.runtime.SnapshotMutationPolicy",false,loader)
            val factory=Class.forName("androidx.compose.runtime.SnapshotStateKt",false,loader).getDeclaredMethod("mutableStateOf\$default",Any::class.java,policy,Integer.TYPE,Any::class.java)
            val get=state.getMethod("getValue");val set=state.getMethod("setValue",Any::class.java)
            require(state.isAssignableFrom(factory.returnType) && set.returnType==Void.TYPE)
            revisionState=factory.invoke(null,0,null,2,null);stateGet=get;stateSet=set
        }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native recomposition state unavailable") }
        runCatching {
            val c=Class.forName(OWNER,false,loader)
            val composer=Class.forName("androidx.compose.runtime.Composer",false,loader)
            val content=c.declaredMethods.single { m->
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic &&
                    m.returnType==Void.TYPE && m.parameterTypes.toList()==listOf(composer,java.lang.Integer.TYPE)
            }
            registrar.exact(content,ROUTE,"xh_compose_catalog_owner") { chain->
                val view=chain.thisObject as? View
                val before=owner.get()
                if(view!=null)owner.set(view)
                try { chain.proceed() } finally {
                    if(before==null)owner.remove() else owner.set(before)
                }
            }
        }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"catalogue composition owner unresolved") }
        registerRenderer()
    }
    private fun registerRenderer() {
        val b=binding ?:return
        val r=registrar ?:return
        if(registered==b.render)return
        if(r.exact(b.render,ROUTE,"xh_compose_catalog_render") { chain->
            val incoming=chain.getArg(0)
            val original=incoming?.let { originals[it]?.get() ?:it }
            val view=owner.get() ?: original?.let { modelOwners[it]?.get() }
            if(view!=null && original!=null && Looper.myLooper()==Looper.getMainLooper()) {
                modelOwners[original]=java.lang.ref.WeakReference(view)
                runCatching { revisionState?.let { stateGet?.invoke(it) } }
            }
            val replacement=FeatureFaultGuard.prepare(ROUTE) {
                if(view==null || original==null || original.javaClass!=b.constructor.declaringClass ||
                    Looper.myLooper()!=Looper.getMainLooper() || !view.isAttachedToWindow)return@prepare null
                val activity=MessagePageBoundary.activity(view.context) ?:return@prepare null
                if(MessagePageBoundary.protected(activity) || (restorePause && NativePlaybackSession.pausedFor(activity)==true))return@prepare null
                val scope=when(NativeBusinessResolver.knownPage(activity.javaClass)) {
                    NativeBusinessResolver.Page.FEED->Scope.HOME
                    NativeBusinessResolver.Page.SERIES->Scope.SERIES
                    else->return@prepare null
                }
                val catalogue=NativePresentationRoles.catalogBinding(view) ?:run {
                    if(SeriesEpisodeLabel.active())FeatureTrace.featureBatched("series_current_episode_label",FeatureTrace.Stage.MISSING,
                        "native catalogue provider not bound",ROUTE)
                    return@prepare null
                }
                val values=b.fields.map { it.get(original) }.toTypedArray()
                val changed=linkedSetOf<Item>()
                var episodeChanged=false
                val album=catalogue.role==Item.ALBUM_ENTRY
                if(SeriesEpisodeLabel.active() && values[3]==true) {
                    // This exact catalogue is already bound to its own current
                    // video. Ordinary series labels must work even before the
                    // engine publishes its VID, and in both HOME and SERIES.
                    // UGC album identity still needs an exact engine match.
                    val boundVid=NativePresentationRoles.videoId(catalogue)
                    val engineVid=if(album)NativePlaybackSession.currentFor(activity)?.let(NativePlaybackSession::videoId) else null
                    val number=if(!boundVid.isNullOrBlank() && (!album || boundVid==engineVid))
                        NativePresentationRoles.episodeIndex(catalogue) else null
                    if(number!=null && values[5]!="第"+number+"集") {
                        values[5]="第"+number+"集";episodeChanged=true
                    } else if(number==null)FeatureTrace.featureBatched("series_current_episode_label",FeatureTrace.Stage.MISSING,
                        "native catalogue video/series identity or episode number unavailable; scope="+scope.name+" album="+album,ROUTE)
                }
                // Constructor slot 2 controls the catalogue icon branch.
                if(album && PlayerControlCleaner.selected(scope,Item.ALBUM_ICON) && values[2]==true) {
                    values[2]=false;changed.add(Item.ALBUM_ICON)
                }
                // Slot 4 gates the combined detail content. Do not erase
                // one semantic part of an inseparable model when only one is selected.
                if(album && values[4]==true) {
                    val name=PlayerControlCleaner.selected(scope,Item.ALBUM_NAME)
                    val count=PlayerControlCleaner.selected(scope,Item.ALBUM_COUNT)
                    if(name && count) { values[4]=false;changed.add(Item.ALBUM_NAME);changed.add(Item.ALBUM_COUNT) }
                    else if(name || count) {
                        val detail=NativePresentationRoles.albumDetail(catalogue,values[6] as? String ?: "",name,count)
                        if(detail!=null) {
                            values[6]=detail.first;values[7]=0;values[8]=0
                            if(detail.first.isEmpty())values[4]=false
                            changed.addAll(detail.second)
                        } else FeatureTrace.featureBatched(PlayerControlPolicy.Option(scope,if(name)Item.ALBUM_NAME else Item.ALBUM_COUNT).key,
                            FeatureTrace.Stage.MISSING,"native album detail components are not separable",ROUTE)
                    }
                }
                if(changed.isEmpty() && !episodeChanged && incoming===original)return@prepare null
                val args=chain.args.toTypedArray()
                val copied=if(changed.isEmpty() && !episodeChanged)original else b.constructor.newInstance(*values)
                if(copied!==original)originals[copied]=java.lang.ref.WeakReference(original)
                args[0]=copied
                args[4]=(args[4] as Int) and 14.inv()
                args to (changed.map { PlayerControlPolicy.Option(scope,it).key }+if(episodeChanged)listOf("series_current_episode_label") else emptyList())
            }
            if(replacement==null) {
                if(incoming!=null && original!=null && incoming!==original) {
                    val args=chain.args.toTypedArray();args[0]=original;args[4]=(args[4] as Int) and 14.inv();chain.proceed(args)
                } else chain.proceed()
            } else {
                val result=chain.proceed(replacement.first)
                for(key in replacement.second)FeatureTrace.featureBatched(key,FeatureTrace.Stage.OBSERVED,"native Compose render state copied; visual confirmation pending",ROUTE)
                result
            }
        })registered=b.render
    }
}
