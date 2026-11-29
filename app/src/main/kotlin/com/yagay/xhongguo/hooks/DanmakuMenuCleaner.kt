package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.content.SharedPreferences
import com.yagay.xhongguo.DanmakuMenuPolicy
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/** APK 7.4.2.32 classes24.dex: lt2.a.P(c0,List<e0>) builds action-popup state
 * o(f0,List<d0>,int,boolean), B(c0) builds the alternate empty-action state.
 * Filter the original action providers before state creation; never intercept the
 * danmaku renderer, Composer, global touch dispatch, or send/settings methods. */
internal object DanmakuMenuCleaner {
    private data class Config(val disable:Boolean=false,val hidden:Set<String> = emptySet())
    @Volatile private var config=Config()
    fun configure(prefs:SharedPreferences,master:Boolean) {
        config=if(master)Config(prefs.getBoolean(DanmakuMenuPolicy.DISABLE,false),DanmakuMenuPolicy.hidden { prefs.getBoolean(it,false) }) else Config()
    }
    @Volatile private var bound=false
    fun installed()=bound
    // The shared DEX discovery worker installs only the unique popup
    // with the expected action-state/provider bytecode evidence.
    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit) {
        if(pkg==TargetNames.CN_PACKAGE)LogUtil.info("弹幕菜单: 等待当前 APK 的 DEX 合同识别")
    }
    private data class Contract(val show:java.lang.reflect.Method,val alternate:java.lang.reflect.Method,val provider:Class<*>,val action:Class<*>)
    private fun resolve(loader:ClassLoader,popup:DexSignatureIndex.Popup):Contract?=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(popup.owner)
            val clicked=load(popup.clicked)
            val provider=load(popup.provider)
            val action=load("com.dragon.community.kmp_video_danmaku.core.DanmakuActionId")
            require(action.isEnum)
            val show=owner.getDeclaredMethod(popup.show,clicked,List::class.java)
            val alternate=owner.getDeclaredMethod(popup.alternate,clicked)
            require(HookBindingAudit.instanceVoid(show,clicked.name,List::class.java.name) && HookBindingAudit.instanceVoid(alternate,clicked.name) && provider.isInterface)
            Contract(show,alternate,provider,action)
    }.getOrNull()
    fun validate(loader:ClassLoader,popup:DexSignatureIndex.Popup)=resolve(loader,popup)!=null
    fun installResolved(module:MainHook,loader:ClassLoader,popup:DexSignatureIndex.Popup,audit:HookBindingAudit) {
        if(bound)return
        val c=resolve(loader,popup) ?: return
        val (show,alternate,provider,action)=c
        try {
            // Discover the action enum on the actual provider object, not a
            // fixed list of concrete obfuscated implementation names.
            fun actionId(item:Any?):String? {
                if(item==null || !provider.isInstance(item))return null
                return (ContractResolver.typedField(item.javaClass,action)?.get(item) as? Enum<*>)?.name
            }
            val logged=mutableSetOf<String>()
            val primary=audit.attempt("danmaku-click-menu",show.toGenericString()) {
                module.hook(show).setId("xh_danmaku_click_menu").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val c=config
                    FeatureTrace.route("danmaku-click-menu",Stage.TRIGGERED)
                    if(c.disable) {
                        FeatureTrace.feature(DanmakuMenuPolicy.DISABLE,Stage.APPLIED,"native popup suppressed","danmaku-click-menu")
                        if(synchronized(logged){logged.add("disabled")})LogUtil.info("弹幕点击菜单: 已拦截原生动作菜单 "+show.name)
                        return@Hooker null
                    }
                    if(c.hidden.isEmpty())return@Hooker chain.proceed()
                    val original=chain.getArg(1) as? List<*> ?: return@Hooker chain.proceed()
                    val removed=linkedSetOf<String>()
                    val filtered=FeatureFaultGuard.prepare("danmaku-menu-actions") { original.filter { item->
                        val id=actionId(item)
                        if(id!=null && id in DanmakuMenuPolicy.actions)FeatureTrace.feature(DanmakuMenuPolicy.key(id),Stage.MATCHED,item?.javaClass?.name.orEmpty(),"danmaku-click-menu")
                        if(id!=null && id in c.hidden) {
                            removed.add(id)
                            if(synchronized(logged){logged.add(id)})LogUtil.info("弹幕点击菜单: 隐藏动作 "+id)
                            false
                        } else true
                    } } ?: return@Hooker chain.proceed()
                    if(filtered.size==original.size)return@Hooker chain.proceed()
                    if(filtered.isEmpty()) {
                        removed.forEach { FeatureTrace.feature(DanmakuMenuPolicy.key(it),Stage.APPLIED,"empty menu suppressed","danmaku-click-menu") }
                        return@Hooker null
                    }
                    val args=chain.args.toTypedArray();args[1]=filtered
                    val result=chain.proceed(args)
                    removed.forEach { FeatureTrace.feature(DanmakuMenuPolicy.key(it),Stage.APPLIED,"native action list dispatched","danmaku-click-menu") }
                    result
                })
            }
            val secondary=audit.attempt("danmaku-click-menu-alternate",alternate.toGenericString()) {
                module.hook(alternate).setId("xh_danmaku_click_menu_alternate").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    FeatureTrace.route("danmaku-click-menu-alternate",Stage.TRIGGERED)
                    if(config.disable) {
                        FeatureTrace.feature(DanmakuMenuPolicy.DISABLE,Stage.APPLIED,"alternate popup suppressed","danmaku-click-menu-alternate");null
                    } else chain.proceed()
                })
            }
            bound=primary && secondary
            LogUtil.info("弹幕菜单: 原生菜单动态合同 primary=$primary alternate=$secondary owner="+popup.owner)
        }catch(e:Throwable){LogUtil.error("弹幕菜单合同未匹配，保留官方行为",e)}
    }
}
