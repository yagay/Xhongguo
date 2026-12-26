package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.LayoutInflater
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Menu rows are owned by NativeMineMenu. Advertising is restricted to an
 * actual Mine fragment root and an explicitly identified native ad surface.
 * Never discover the Mine page from visible labels, or hide a guessed ancestor. */
internal object MineUiCleaner {
    data class Selection(val shortcuts:Set<String>,val drawer:Set<String>,val ads:Boolean,val drawerConfiguredIds:Set<String> = emptySet(),
        val shortcutAllow:Set<String>?=null,val drawerAllow:Set<String>?=null)
    @Volatile var selection=Selection(emptySet(),emptySet(),false)
        private set
    private val roots=WeakIdentityStore<Any,WeakReference<View>>()
    private val adOwner=UiVisibilityOwner("mine-ad")
    private val fragments=listOf(
        "com.dragon.read.component.biz.impl.mine.KmpHongguoMineFragment",
        "com.dragon.read.component.biz.impl.mine.HongguoMineFragment",
        "com.dragon.read.component.biz.impl.mine.VariantMineFragment"
    )
    private val adResources=setOf("ad_banner","ad_container","advert_view","gold_box_pendant")
    // The KMP large banner is a separate Compose surface; its close semantics
    // must never be interpreted as a shortcut group or as a generic close icon.
    private const val largeBannerCloseResource="kmp_mine_big_banner_close_description"
    fun active()=selection.ads
    fun isMain(activity:Activity?)=activity!=null && !activity.isFinishing && !activity.isDestroyed &&
        NativeMetadataAccess.extendsType(activity.javaClass,NativeBusinessResolver.MAIN)
    fun configure(shortcuts:Set<String>,drawer:Set<String>,ads:Boolean,drawerConfiguredIds:Set<String> = emptySet(),
        shortcutAllow:Set<String>?=null,drawerAllow:Set<String>?=null) {
        selection=Selection(shortcuts.toSet(),drawer.toSet(),ads,drawerConfiguredIds.toSet(),shortcutAllow?.toSet(),drawerAllow?.toSet())
        if(!ads) {
            val restore=Runnable { if(!selection.ads)adOwner.restoreAll() }
            if(Looper.myLooper()==Looper.getMainLooper())restore.run() else Handler(Looper.getMainLooper()).post(restore)
        }
    }
    private fun within(v:View,root:View)=v===root || UiTraversalEngine.contains(root,v,40)
    fun isBoundSurface(v:View):Boolean=roots.snapshot().any { (_,ref)->ref.get()?.let { within(v,it) }==true }
    private fun target(v:View):Boolean=ResourceNameIndex.entry(v) in adResources
    fun isLargeBannerCloseResource(name:String):Boolean=name==largeBannerCloseResource
    /** Independent from uc6.j shortcut filtering. Never infer banner ownership from a close icon. */
    fun largeBannerSelected():Boolean=selection.ads || "推广横幅" in selection.shortcuts
    private fun release(root:View) {
        adOwner.snapshot().filter { within(it,root) }.forEach { adOwner.restore(it) }
    }
    private fun bind(owner:Any?,root:View?) {
        if(owner==null || root==null || Looper.myLooper()!=Looper.getMainLooper())return
        roots[owner]?.get()?.takeIf { it!==root }?.let(::release)
        roots[owner]=WeakReference(root)
    }
    /** Independent Compose banner: intercept before its own composition begins. */
    private fun installLargeBanner(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val owner=Class.forName("com.dragon.read.kmp.mine.page.ui.KmpMineLargeBannerKt",false,loader)
            val candidates=owner.declaredMethods.filter { method ->
                method.name=="b" && java.lang.reflect.Modifier.isStatic(method.modifiers) &&
                    method.returnType==Void.TYPE && method.parameterCount==6 &&
                    method.parameterTypes[0].name=="uc6.c" &&
                    method.parameterTypes[1].name.contains("StateFlow") &&
                    method.parameterTypes[3].name=="kotlin.jvm.functions.Function1" &&
                    method.parameterTypes[4].name.startsWith("androidx.compose.runtime.") &&
                    method.parameterTypes[5]==Integer.TYPE
            }
            if(candidates.size!=1) {
                LogUtil.warn("我的推广横幅: Compose 外层合同不唯一 count="+candidates.size)
                return@runCatching
            }
            val method=candidates.single()
            val installed=registrar.exact(method,"mine-large-banner","mine-kmp-large-banner") { chain ->
                if(!largeBannerSelected())chain.proceed()
                else {
                    LogUtil.incr("mineKmpLargeBannerSuppressed")
                    null // void composable; skip the entire child call, not its parent
                }
            }
            if(installed)LogUtil.info("我的推广横幅: 已注册独立 Compose 拦截 "+method.toGenericString())
        }.onFailure { LogUtil.warn("我的推广横幅: Compose 合同不可用 "+it.javaClass.simpleName) }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,changed:(View)->Unit={}) {
        installLargeBanner(loader,registrar)
        for(name in fragments)runCatching {
            val type=Class.forName(name,false,loader)
            for(method in type.declaredMethods.filter { !java.lang.reflect.Modifier.isAbstract(it.modifiers) && !java.lang.reflect.Modifier.isStatic(it.modifiers) }) {
                val p=method.parameterTypes.toList()
                if(method.name=="onViewCreated" && p==listOf(View::class.java,Bundle::class.java) && method.returnType==Void.TYPE) {
                    registrar.exact(method,"mine-native-root","mine-root:"+name+":"+method.name) { chain->
                        val result=chain.proceed();val root=chain.getArg(0) as? View;bind(chain.thisObject,root);root?.let(changed);result
                    }
                } else if(method.name=="onCreateContent" && p==listOf(LayoutInflater::class.java,ViewGroup::class.java,Bundle::class.java) && View::class.java.isAssignableFrom(method.returnType)) {
                    registrar.exact(method,"mine-native-root","mine-root:"+name+":"+method.name) { chain->
                        val result=chain.proceed();val root=result as? View;bind(chain.thisObject,root);root?.let(changed);result
                    }
                } else if(method.name=="onDestroyView" && p.isEmpty() && method.returnType==Void.TYPE) {
                    registrar.exact(method,"mine-native-root","mine-root:"+name+":"+method.name) { chain->
                        chain.thisObject?.let { owner->roots[owner]?.get()?.let(::release);roots.remove(owner) }
                        chain.proceed()
                    }
                }
            }
        }.onFailure { LogUtil.info("我的页面原生宿主待确认: "+name) }
    }
    fun isNativeAdTarget(view:View)=selection.ads && target(view) && isBoundSurface(view)
    /** No full Mine sweep or row restoration in this narrow first-draw port. */
    fun firstDraw(activity:Activity,region:View,valid:()->Boolean):Boolean {
        if(!selection.ads || !isMain(activity) || !isBoundSurface(region))return true
        val nodes=UiTraversalEngine.collect(region,FirstDrawPolicy.MAX_REGION_NODES+1)
        if(nodes.size>FirstDrawPolicy.MAX_REGION_NODES)return false
        for(v in nodes) {
            if(!valid())return false
            if(!target(v) || !isBoundSurface(v))continue
            val before=v.visibility
            adOwner.hide(v)
            ViewLayoutMutation.ensureLayout(v,before!=v.visibility)
        }
        return true
    }
    fun hasOwnedRows()=adOwner.active()
    fun beforeBind(item:View?) { if(item!=null)release(item) }
    fun scan(activity:Activity?,roots:List<View>) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(!selection.ads || !isMain(activity)) { adOwner.restoreAll();return }
        val decor=activity?.window?.peekDecorView() ?:return
        val surfaces=this.roots.snapshot().mapNotNull { (_,ref)->ref.get() }.distinct().filter {
            it.isAttachedToWindow && it.isShown && it.rootView===decor.rootView
        }
        adOwner.snapshot().filter { v->!v.isAttachedToWindow || !target(v) || surfaces.none { within(v,it) } }.forEach { adOwner.restore(it) }
        for(root in surfaces)for(v in UiTraversalEngine.collect(root,1200)) {
            if(v===root || !target(v))continue
            val before=v.visibility
            adOwner.hide(v)
            ViewLayoutMutation.ensureLayout(v,before!=v.visibility)
        }
    }
    fun restoreAll() { adOwner.restoreAll();roots.clear() }
}
