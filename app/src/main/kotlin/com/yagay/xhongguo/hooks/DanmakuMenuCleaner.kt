package com.yagay.xhongguo.hooks

import android.content.SharedPreferences
import com.yagay.xhongguo.DanmakuMenuPolicy
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier
import java.lang.reflect.Field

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
    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE || version!="7.4.2.32")return
        try {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load("lt2.a")
            val clicked=load("bu2.c0")
            val provider=load("bu2.e0")
            val action=load("com.dragon.community.kmp_video_danmaku.core.DanmakuActionId")
            require(action.isEnum)
            val show=owner.getDeclaredMethod("P",clicked,List::class.java)
            val alternate=owner.getDeclaredMethod("B",clicked)
            require(show.returnType==Void.TYPE && alternate.returnType==Void.TYPE && !Modifier.isStatic(show.modifiers) && !Modifier.isStatic(alternate.modifiers))
            val known=listOf("nt2.r","ot2.b","pt2.i","qt2.j","rt2.k","tt2.c","xt2.c","yt2.c")
            val fields=known.mapNotNull { name->runCatching {
                val cls=load(name)
                require(provider.isAssignableFrom(cls))
                val field=cls.declaredFields.single { it.type==action && !Modifier.isStatic(it.modifiers) }.apply { isAccessible=true }
                cls to field
            }.getOrNull() }.toMap()
            val logged=mutableSetOf<String>()
            audit.attempt("danmaku-click-menu",show.toGenericString()) {
                module.hook(show).setId("xh_danmaku_click_menu").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    val c=config
                    if(c.disable) {
                        if(synchronized(logged){logged.add("disabled")})LogUtil.info("弹幕点击菜单: 已拦截原生动作菜单 P")
                        return@Hooker null
                    }
                    if(c.hidden.isEmpty())return@Hooker chain.proceed()
                    val original=chain.getArg(1) as? List<*> ?: return@Hooker chain.proceed()
                    val filtered=runCatching { original.filter { item->
                        val id=item?.let { (fields[it.javaClass]?.get(it) as? Enum<*>)?.name }
                        if(id!=null && id in c.hidden) {
                            if(synchronized(logged){logged.add(id)})LogUtil.info("弹幕点击菜单: 隐藏动作 "+id)
                            false
                        } else true
                    } }.getOrElse { return@Hooker chain.proceed() }
                    if(filtered.size==original.size)return@Hooker chain.proceed()
                    if(filtered.isEmpty())return@Hooker null
                    val args=chain.args.toTypedArray();args[1]=filtered
                    chain.proceed(args)
                })
            }
            audit.attempt("danmaku-click-menu-alternate",alternate.toGenericString()) {
                module.hook(alternate).setId("xh_danmaku_click_menu_alternate").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                    if(config.disable) null else chain.proceed()
                })
            }
            LogUtil.info("弹幕菜单: 已绑定原生动作模型，已识别 "+fields.size+" 个动作提供者")
        }catch(e:Throwable){LogUtil.error("弹幕菜单合同未匹配，保留官方行为",e)}
    }
}
