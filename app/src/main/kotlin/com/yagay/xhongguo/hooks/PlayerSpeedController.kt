package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Existing speed contracts only. Owns weak players, reflection cache and retry lifecycle. */
internal class PlayerSpeedController(
    private val enabled:()->Boolean,
    private val speed:()->Float,
    private val universal:()->Boolean,
    private val activity:()->Activity?
) {
    private val main=Handler(Looper.getMainLooper())
    private val percentPlayers=java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any,Boolean>())
    private val floatPlayers=java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any,Boolean>())
    private data class Key(val type:Class<*>,val percent:Boolean)
    private val setters=object:LinkedHashMap<Key,Method?>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,Method?>)=size>64
    }
    @Synchronized private fun setter(type:Class<*>,percent:Boolean):Method? {
        val key=Key(type,percent)
        if(setters.containsKey(key))return setters[key]
        val name=if(percent)"setPlaySpeed" else "setSpeed"
        val arg=if(percent)Integer.TYPE else java.lang.Float.TYPE
        val method=runCatching { type.getMethod(name,arg) }.getOrNull()
            ?: runCatching { type.getDeclaredMethod(name,arg).apply { isAccessible=true } }.getOrNull()
        setters[key]=method
        return method
    }
    fun register(player:Any?,percent:Boolean) {
        if(player!=null)(if(percent)percentPlayers else floatPlayers)[player]=true
    }
    fun onCreated(player:Any?,percent:Boolean) {
        register(player,percent)
        if(player==null || !enabled())return
        val ref=WeakReference(player)
        main.postDelayed({ ref.get()?.let { apply(it,percent,"player-ctor") } },120L)
    }
    private fun apply(player:Any,percent:Boolean,reason:String):Boolean {
        if(!enabled())return false
        return try {
            val method=setter(player.javaClass,percent) ?: return false
            if(percent)method.invoke(player,Companion.percent(speed())) else method.invoke(player,speed())
            LogUtil.incr(if(percent)"defaultSpeedImmediatePercent" else "defaultSpeedImmediateFloat")
            true
        } catch(e:Throwable) {
            LogUtil.debug("默认倍速应用失败[$reason]: "+e.javaClass.simpleName)
            false
        }
    }
    /** The same stable VideoShop speed path for feed and full series.
     * Does not depend on a percentage-player/controller's obfuscated name. */
    private fun applyUniversalSpeed(reason: String): Boolean {
        if (!universal() || !enabled()) return false
        val activity = activity() ?: return false
        val engine = NativePlaybackSession.currentFor(activity) ?: return false
        if (!NativePlaybackSession.playing(engine)) return false
        return try {
            val sdk=universalSpeed(activity.classLoader) ?: return false
            val context=sdk.resumedContext.invoke(null) ?: return false
            if (!NativePlaybackSession.matches(context, engine)) return false
            // Preserve native pitch and fallback parameters; never change a
            // different context's speed or fabricate unavailable parameters.
            val params=sdk.getParams.invoke(context) ?: return false
            val old=(sdk.getSpeed.invoke(params) as? Number)?.toFloat()
            val requested=speed()
            if (old != null && kotlin.math.abs(old-requested)<0.005f)return true
            if (!enabled() || NativePlaybackSession.currentFor(activity)!==engine || !NativePlaybackSession.matches(context,engine))return false
            sdk.setSpeed.invoke(params,requested)
            if (!enabled() || speed()!=requested || NativePlaybackSession.currentFor(activity)!==engine ||
                !NativePlaybackSession.matches(context,engine))return false
            sdk.setParams.invoke(context,params)
            LogUtil.info("通用默认倍速: ${formatSpeed(requested)} source=$reason")
            LogUtil.incr("defaultSpeedUniversalApply")
            true
        } catch (ex: Throwable) {
            LogUtil.debug("通用默认倍速暂不可用: " + ex.javaClass.simpleName)
            false
        }
    }


    private fun applyNow(reason:String) {
        if(!enabled())return
        var applied=0
        for((players,percent) in listOf(percentPlayers to true,floatPlayers to false)) {
            val snapshot=synchronized(players) { players.keys.toList() }
            snapshot.forEach { if(apply(it,percent,reason))applied++ }
        }
        if(applyUniversalSpeed(reason))applied++
        LogUtil.info("默认倍速立即应用 | speed="+formatSpeed(speed())+" | players="+applied+" | reason="+reason)
    }
    private val retryToken=Any()
    fun schedule(reason:String) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { schedule(reason) };return }
        main.removeCallbacksAndMessages(retryToken)
        if(!enabled())return
        val epoch=NativePlaybackSession.generation()
        val now=android.os.SystemClock.uptimeMillis()
        for(delay in longArrayOf(0L,120L,420L))main.postAtTime({
            if(!universal() || NativePlaybackSession.generation()==epoch)applyNow("$reason/$delay")
        },retryToken,now+delay)
    }
    companion object {
        private data class UniversalSpeed(val resumedContext:Method,val getParams:Method,val setParams:Method,
                                          val getSpeed:Method,val setSpeed:Method)
        private val speedKey=NativeContractRegistry.Key("sdk-playback-speed",UniversalSpeed::class.java)
        private fun universalSpeed(loader:ClassLoader):UniversalSpeed? {
            NativeContractRegistry.get(loader,speedKey)?.let { return it }
            val contract=runCatching {
                val context=Class.forName("com.ss.android.videoshop.context.VideoContext",false,loader)
                val params=Class.forName("com.ss.ttm.player.PlaybackParams",false,loader)
                val resumed=context.getMethod("getResumedVideoContext").apply {
                    require(returnType==context && Modifier.isStatic(modifiers))
                }
                UniversalSpeed(resumed,NativeMethodRole.concrete(context,"getPlayBackParams",params),
                    NativeMethodRole.concrete(context,"setPlayBackParams",Void.TYPE,params),
                    NativeMethodRole.concrete(params,"getSpeed",java.lang.Float.TYPE),
                    NativeMethodRole.concrete(params,"setSpeed",params,java.lang.Float.TYPE))
            }.getOrNull() ?: return null
            return NativeContractRegistry.put(loader,speedKey,contract)
        }
        private val options=com.yagay.xhongguo.SettingsRegistry.speedOptions
        fun normalize(value:Float):Float=if(value.isFinite()) options.minByOrNull { kotlin.math.abs(it-value) } ?: 1f else 1f
        fun percent(value:Float):Int=(normalize(value)*100f+.5f).toInt()
        fun formatSpeed(value:Float):String {
            val v=normalize(value)
            return if(v==v.toInt().toFloat()) "${v.toInt()}.0x" else ("%.2fx".format(java.util.Locale.US,v)).replace("0x","x")
        }
    }
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,names:TargetNames.Names):Boolean {
        var bound=false
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)
        if (TargetNames.isUniversal(names)) {
            try {
                val sdk=universalSpeed(classLoader) ?: return false
                bound=registrar.exact(sdk.setSpeed,"universalPlaybackParamsSpeed","universalPlaybackParamsSpeed") { chain ->
                        if (!enabled()) return@exact chain.proceed()
                        val requested = chain.getArg(0) as? Float
                        val target=speed()
                        if (requested == null || kotlin.math.abs(requested-target)<0.001f)
                            chain.proceed()
                        else {
                            val args = chain.args.toTypedArray()
                            args[0] = target
                            LogUtil.incr("defaultSpeedUniversalForce")
                            chain.proceed(args)
                        }
                    }
                if(bound)LogUtil.info("  ✓ 通用默认倍速 PlaybackParams.setSpeed(float)" +
                    " + VideoContext.setPlayBackParams")
            } catch (e: Throwable) {
                LogUtil.warn("  通用默认倍速 Hook 无法绑定: " + e.javaClass.simpleName)
            }
        } else try {
            val isNewCn = names.profileId == "CN-7.3.3.18"
            val isOversea = names.profileId == "OVERSEA-7.3.1.32"

            val percentPlayerClassName = when {
                isNewCn -> "nx4.w"
                isOversea -> "ys4.x"
                else -> "ov4.x"
            }
            val controllerClassName = when {
                isNewCn -> "com.dragon.read.component.shortvideo.impl.v2.view.adapter.a"
                isOversea -> "lt4.v"
                else -> "bw4.v"
            }
            val controllerSetMethod = when {
                isNewCn -> "v2"
                isOversea -> "u2"
                else -> "r2"
            }
            val controllerCacheMethod = if (isNewCn) "w" else "getCacheVideoSpeed"

            val playerClass = Class.forName(percentPlayerClassName, false, classLoader)
            hac(playerClass, "defaultSpeedPlayerCtor") { chain ->
                val result = chain.proceed()
                try {
                    onCreated(chain.thisObject,true)
                } catch (_: Throwable) {}
                result
            }
            val setPlaySpeed = playerClass.getDeclaredMethod("setPlaySpeed", Integer.TYPE)
            NativeHookRegistrar.install(module,setPlaySpeed,"defaultSpeedPercentPlayer",Hooker { chain ->
                    try { register(chain.thisObject,true) } catch (_: Throwable) {}
                    if (!enabled()) return@Hooker chain.proceed()
                    val wanted = percent(speed())
                    val requested = try { chain.getArg(0) as? Int } catch (_: Throwable) { null }
                    if (requested == wanted) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[0] = wanted
                    LogUtil.incr("defaultSpeedPercentForce")
                    chain.proceed(args)
                })

            val controllerClass = Class.forName(controllerClassName, false, classLoader)
            val controllerSetter = controllerClass.getDeclaredMethod(
                controllerSetMethod,
                Boolean::class.javaPrimitiveType,
                java.lang.Float.TYPE,
                Boolean::class.javaPrimitiveType,
            )
            NativeHookRegistrar.install(module,controllerSetter,"defaultSpeedControllerSet",Hooker { chain ->
                    if (!enabled()) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[1] = speed()
                    LogUtil.incr("defaultSpeedControllerForce")
                    chain.proceed(args)
                })
            val cacheGetter = controllerClass.getDeclaredMethod(controllerCacheMethod, String::class.java)
            NativeHookRegistrar.install(module,cacheGetter,"defaultSpeedCacheGetter",Hooker { chain ->
                    if (enabled()) speed() else chain.proceed()
                })
            val currentGetter = controllerClass.getDeclaredMethod("getCurrentPlaySpeed")
            NativeHookRegistrar.install(module,currentGetter,"defaultSpeedCurrentGetter",Hooker { chain ->
                    if (enabled()) percent(speed()) else chain.proceed()
                })

            val autoplayClass = Class.forName("com.dragon.read.component.shortvideo.impl.autoplay.o", false, classLoader)
            hac(autoplayClass, "defaultSpeedAutoplayCtor") { chain ->
                val result = chain.proceed()
                try {
                    onCreated(chain.thisObject,false)
                } catch (_: Throwable) {}
                result
            }
            val autoSetSpeed = autoplayClass.getDeclaredMethod("setSpeed", java.lang.Float.TYPE)
            NativeHookRegistrar.install(module,autoSetSpeed,"defaultSpeedFloatPlayer",Hooker { chain ->
                    try { register(chain.thisObject,false) } catch (_: Throwable) {}
                    if (!enabled()) return@Hooker chain.proceed()
                    val requested = try { chain.getArg(0) as? Float } catch (_: Throwable) { null }
                    if (requested != null && kotlin.math.abs(requested - speed()) < 0.001f) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[0] = speed()
                    LogUtil.incr("defaultSpeedFloatForce")
                    chain.proceed(args)
                })

            bound=true
            LogUtil.info("  ✓ 默认倍速 | profile=${names.profileId} | player=$percentPlayerClassName.setPlaySpeed | controller=$controllerClassName.$controllerSetMethod/$controllerCacheMethod | autoplay=setSpeed")
        } catch (e: Throwable) {
            LogUtil.warn("  默认倍速 Hook 失败 | profile=${names.profileId}: $e")
        }

        return bound
    }

}
