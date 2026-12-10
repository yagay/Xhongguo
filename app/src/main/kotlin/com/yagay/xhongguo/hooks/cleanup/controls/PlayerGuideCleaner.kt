package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.PopupWindow
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.PlayerControlPolicy.Scope
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier
import java.util.Locale

/** Only dedicated guide presentation, never ordinary Toast, click results or
 * user-opened menus. Host configuration objects are copied, not mutated. */
internal object PlayerGuidePolicy {
    private val collect=setOf("添加收藏","添加收藏合集","点击收藏","点击添加收藏","收藏追剧")
    private val search=setOf("搜图","点击搜图","试试搜图","点击搜索图片")
    fun kind(text:String):String?=when(text.trim().trimEnd('。','！','!')) {
        in collect->"collect"
        in search->"image-search"
        else->null
    }
    fun marker(name:String):Boolean {
        val n=name.substringAfterLast('.').lowercase(Locale.ROOT)
        return listOf("tooltip","coachmark","guidebubble","guidepop","guidetip","guidancebubble","collectguide","imagesearchtip","imagesearchguide").any { it in n }
    }
    fun popupKind(labels:List<String>,marker:Boolean,anchored:Boolean,interactive:Int):String? {
        val unique=labels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if(unique.size!=1 || interactive>1 || (!marker && !anchored))return null
        return kind(unique.single())
    }
}
internal object PlayerGuideCleaner {
    private const val ROUTE="player-guide-presentation"
    @Volatile private var selected=emptySet<Scope>()
    private var current:(()->Activity?)?=null
    private val owned=WeakIdentityStore<View,Scope>()
    private val observed=linkedSetOf<String>()
    fun configure(master:Boolean,options:Set<PlayerControlPolicy.Option>) {
        selected=if(master)options.filter { it.item==PlayerControlPolicy.Item.GUIDE_BUBBLES }.map { it.scope }.toSet() else emptySet()
        val restore=Runnable {
            for((view,scope) in owned.snapshot())if(scope !in selected)release(view)
        }
        if(Looper.myLooper()==Looper.getMainLooper())restore.run() else Handler(Looper.getMainLooper()).post(restore)
    }
    private fun scope(a:Activity?):Scope? {
        if(a==null || a.isFinishing || a.isDestroyed)return null
        if(NativePlaybackSession.currentFor(a)==null)return null
        return when(NativeBusinessResolver.knownPage(a.javaClass)) {
            NativeBusinessResolver.Page.FEED->Scope.HOME
            NativeBusinessResolver.Page.SERIES->Scope.SERIES
            else->null
        }
    }
    private fun feature(scope:Scope)=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.GUIDE_BUBBLES).key
    private fun applied(scope:Scope,detail:String) {
        FeatureTrace.featureBatched(feature(scope),FeatureTrace.Stage.APPLIED,detail,ROUTE)
    }
    private fun label(v:View):String=if(v is TextView)v.text.toString().trim() else v.contentDescription?.toString()?.trim().orEmpty()
    private fun marker(v:View)=PlayerGuidePolicy.marker(v.javaClass.name) || PlayerGuidePolicy.marker(ResourceNameIndex.entry(v))
    private fun candidate(root:View,anchor:View?,anchored:Boolean):String? {
        val nodes=UiTraversalEngine.collect(root,25)
        if(nodes.size>=25)return null
        val texts=nodes.filterIsInstance<TextView>().map(::label).filter { it.isNotBlank() }
        val labels=if(texts.isEmpty())nodes.map(::label).filter { it.isNotBlank() } else texts
        val explicit=nodes.any(::marker)
        val right=anchored && anchor!=null && PlayerControlCleaner.rightRegion(anchor)!=null &&
            label(anchor) in setOf("收藏","取消收藏","添加收藏")
        val search=anchored && anchor!=null && label(anchor) in setOf("搜索","搜索按钮","搜图","图片搜索")
        val kind=PlayerGuidePolicy.popupKind(labels,explicit,right||search,nodes.count { it.isClickable && it!==root }) ?: return null
        // Anchor wording is never sufficient to suppress a popup.
        if(!explicit)return null
        return kind
    }
    fun blockPopup(popup:PopupWindow,anchor:View?,anchored:Boolean):Boolean {
        if(selected.isEmpty() || popup.isShowing || Looper.myLooper()!=Looper.getMainLooper())return false
        val a=current?.invoke() ?: return false
        val scope=scope(a) ?: return false
        if(scope !in selected || anchor==null || !NativeWindowRoots.acceptsHotView(a,anchor))return false
        val root=popup.contentView ?: return false
        val kind=candidate(root,anchor,anchored) ?: return false
        applied(scope,"popup-before-show "+kind)
        return true
    }
    private fun release(v:View) {
        owned.remove(v)
        ViewMutationRegistry.release(v,ROUTE) { v.visibility=it }
    }
    /** The existing text/addView hooks cover dedicated in-player guide hosts
     * as well as PopupWindow. Ambiguous classes and labels remain untouched. */
    fun observe(view:View) {
        if(Looper.myLooper()!=Looper.getMainLooper() || ViewMutationRegistry.isMutating())return
        if(selected.isEmpty() && owned.isEmpty())return
        val root=UiTraversalEngine.ancestor(view,5,::marker) ?: return
        if(!root.isAttachedToWindow)return
        val a=current?.invoke() ?: return
        val scope=scope(a) ?: return
        if(!NativeWindowRoots.acceptsHotView(a,root))return
        val kind=candidate(root,null,false)
        if(scope !in selected || kind==null) {
            if(owned.containsKey(root))release(root)
            return
        }
        if(!ViewMutationRegistry.owns(root,ROUTE)) {
            owned[root]=scope
            ViewMutationRegistry.hide(root,ROUTE) { root.visibility=it }
            applied(scope,"native guide host "+kind)
        }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,owner:()->Activity?) {
        current=owner
        val prefix="com.dragon.read.component.shortvideo.impl.config."
        val fields=listOf("outerWatchSec","innerWatchSec","likeCount","showDelaySec","maxCollectCount","seriesShowLimit","dailyShowLitmit","dailyIntervalSec","weeklyShowLimit")
        // 7.4.7.67 classes18.dex: dedicated collect-guide models have an
        // enable boolean; preserve all other constructor fields from the
        // actual native result. Find accessor by exact return type/arity.
        for((name,ints) in listOf("ShortVideoCollectGuideConfigV721" to fields,
            "ShortVideoOutterCollectGuideEnablev721" to emptyList<String>())) {
            runCatching {
                val model=Class.forName(prefix+name,false,loader)
                val enable=model.getDeclaredField("enable").apply { require(type==Boolean::class.javaPrimitiveType && !Modifier.isStatic(modifiers));isAccessible=true }
                val values=ints.map { key->model.getDeclaredField(key).apply { require(type==Int::class.javaPrimitiveType && !Modifier.isStatic(modifiers));isAccessible=true } }
                val ctor=model.getDeclaredConstructor(Boolean::class.javaPrimitiveType!!,*Array(ints.size) { Int::class.javaPrimitiveType!! }).apply { isAccessible=true }
                val candidates=listOf(prefix+name+"\$a",prefix+"I"+name+"\$\$Impl")
                for(typeName in candidates)runCatching {
                    val type=Class.forName(typeName,false,loader)
                    val method=type.declaredMethods.single { it.parameterCount==0 && it.returnType==model &&
                        !Modifier.isAbstract(it.modifiers) && !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }
                    registrar.exact(method,"player-guide-config:"+typeName,"player-guide-config:"+typeName) { chain->
                        val original=chain.proceed()
                        FeatureFaultGuard.prepare("player-guide-config") {
                            // Off-main callers have no reliable page identity;
                            // only disable when both player scopes opt in.
                            val s=if(Looper.myLooper()==Looper.getMainLooper())scope(current?.invoke()) else null
                            if(s==null || s !in selected || original==null || !model.isInstance(original) || !enable.getBoolean(original))return@prepare null
                            val args=arrayOfNulls<Any>(1+values.size)
                            args[0]=false
                            values.forEachIndexed { i,field->args[i+1]=field.getInt(original) }
                            ctor.newInstance(*args).also { applied(s,"collect guide config "+name) }
                        } ?: original
                    }
                }
            }.onFailure {
                if(observed.add(name))LogUtil.warn("收藏引导配置合同未匹配 "+name+" "+it.javaClass.simpleName)
            }
        }
    }
}
