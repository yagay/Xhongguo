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
    fun configure(pause:Boolean) { restorePause=pause }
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
            val view=owner.get()
            val original=chain.getArg(0)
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
                if(NativePresentationRoles.catalog(view)!=Item.ALBUM_ENTRY)return@prepare null
                val values=b.fields.map { it.get(original) }.toTypedArray()
                val changed=linkedSetOf<Item>()
                // Constructor slot 2 controls the catalogue icon branch.
                if(PlayerControlCleaner.selected(scope,Item.ALBUM_ICON) && values[2]==true) {
                    values[2]=false;changed.add(Item.ALBUM_ICON)
                }
                // Slot 4 gates the combined detail content. Do not erase
                // one semantic part of an inseparable model when only one is selected.
                if(PlayerControlCleaner.selected(scope,Item.ALBUM_NAME) && PlayerControlCleaner.selected(scope,Item.ALBUM_COUNT) && values[4]==true) {
                    values[4]=false;changed.add(Item.ALBUM_NAME);changed.add(Item.ALBUM_COUNT)
                }
                if(changed.isEmpty())return@prepare null
                val args=chain.args.toTypedArray()
                args[0]=b.constructor.newInstance(*values)
                args[4]=(args[4] as Int) and 14.inv()
                args to changed.map { PlayerControlPolicy.Option(scope,it).key }
            }
            if(replacement==null)chain.proceed() else {
                val result=chain.proceed(replacement.first)
                for(key in replacement.second)FeatureTrace.featureBatched(key,FeatureTrace.Stage.OBSERVED,"native Compose render state copied; visual confirmation pending",ROUTE)
                result
            }
        })registered=b.render
    }
}
