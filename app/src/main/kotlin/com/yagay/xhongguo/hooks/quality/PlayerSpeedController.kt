package com.yagay.xhongguo.hooks


import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Existing speed contracts only. Owns weak players, reflection cache and retry lifecycle. */
internal class PlayerSpeedController(
    private val enabled:()->Boolean,
    private val speed:()->Float,
    private val activity:()->Activity?
) {
    private val main=Handler(Looper.getMainLooper())
    /** The same stable VideoShop speed path for feed and full series.
     * Does not depend on a percentage-player/controller's obfuscated name. */
    private fun applyUniversalSpeed(reason: String): Boolean {
        if (!enabled()) return false
        val activity = activity() ?: return false
        val engine = NativePlaybackSession.currentFor(activity) ?: return false
        val identity=NativePlaybackSession.identity(engine) ?: return false
        if (!NativePlaybackSession.playing(engine)) return false
        return try {
            val requested=normalize(speed())
            val wrapper=NativeHostContractResolver.observedWrapper(engine)
            val native=NativeSpeedContract.universal(activity.classLoader)
            if(wrapper!=null && native!=null && native.declaringClass.isInstance(wrapper)) {
                val actual=PlaybackSdkContract.speed(engine)
                if(actual!=null && kotlin.math.abs(actual-requested)<0.005f)return true
                if(!enabled() || normalize(speed())!=requested || NativePlaybackSession.currentFor(activity)!==engine ||
                    !PlaybackDisplaySnapshot.valid(identity) || NativeHostContractResolver.existingEngine(wrapper)!==engine)return false
                native.invoke(wrapper,percent(requested))
                if(!PlaybackDisplaySnapshot.valid(identity))return false
                LogUtil.incr("defaultSpeedNativeWrapperApply")
                return true
            }
            val sdk=universalSpeed(activity.classLoader) ?: return false
            val context=sdk.resumedContext.invoke(null) ?: return false
            if (!NativePlaybackSession.matches(context, engine)) return false
            // Preserve native pitch and fallback parameters; never change a
            // different context's speed or fabricate unavailable parameters.
            val params=sdk.getParams.invoke(context) ?: return false
            val old=(sdk.getSpeed.invoke(params) as? Number)?.toFloat()
            if (old != null && kotlin.math.abs(old-requested)<0.005f)return true
            if (!enabled() || NativePlaybackSession.currentFor(activity)!==engine || !NativePlaybackSession.matches(context,engine) || !PlaybackDisplaySnapshot.valid(identity))return false
            sdk.setSpeed.invoke(params,requested)
            if (!enabled() || normalize(speed())!=requested || NativePlaybackSession.currentFor(activity)!==engine ||
                !NativePlaybackSession.matches(context,engine) || !PlaybackDisplaySnapshot.valid(identity))return false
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
        val applied=if(applyUniversalSpeed(reason))1 else 0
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
            if(NativePlaybackSession.generation()==epoch)applyNow("$reason/$delay")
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
    fun installNativeWrapper(classLoader:ClassLoader,registrar:NativeHookRegistrar):Boolean {
        val native=NativeSpeedContract.universal(classLoader) ?: return false
        return registrar.exact(native,"defaultSpeedNativeWrapper","defaultSpeedNativeWrapper") { chain ->
            if(!enabled())return@exact chain.proceed()
            val target=percent(speed())
            val requested=chain.getArg(0) as? Int
            if(requested==null || requested==target)return@exact chain.proceed()
            val args=chain.args.toTypedArray();args[0]=target
            LogUtil.incr("defaultSpeedNativeWrapperForce")
            chain.proceed(args)
        }
    }
    fun install(classLoader:ClassLoader,registrar:NativeHookRegistrar):Boolean {
        var bound=installNativeWrapper(classLoader,registrar)
            // SDK path remains for playback contexts that do not expose the
            // native wrapper. Do not lose it if one optional binding fails.
            try {
                val sdk=universalSpeed(classLoader) ?: return bound
                val sdkBound=registrar.exact(sdk.setSpeed,"universalPlaybackParamsSpeed","universalPlaybackParamsSpeed") { chain ->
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
                bound=bound || sdkBound
                if(sdkBound)LogUtil.info("  ✓ 通用默认倍速 PlaybackParams.setSpeed(float)" +
                    " + VideoContext.setPlayBackParams")
            } catch (e: Throwable) {
                LogUtil.warn("  通用默认倍速 Hook 无法绑定: " + e.javaClass.simpleName)
            }

        return bound
    }

}
