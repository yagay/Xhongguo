package com.yagay.xhongguo.hooks


import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlaybackSpeedPolicy
import com.yagay.xhongguo.FeatureTrace
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Existing speed contracts only. Owns weak players, reflection cache and retry lifecycle. */
internal class PlayerSpeedController(
    private val enabled:()->Boolean,
    private val speed:()->Float,
    private val activity:()->Activity?,
    private val locked:()->Boolean={true}
) {
    private val main=Handler(Looper.getMainLooper())
    private var appliedGeneration=-1L
    private var appliedPercent=-1
    @Volatile private var experimentalAttemptGeneration=-1L
    @Volatile private var experimentalAttemptPercent=-1
    private fun experimentalRequested()=percent(speed())>PlaybackSpeedPolicy.NORMAL_MAX_PERCENT
    // Never globally rewrite SDK speed setters to an unverified experimental value.
    private fun forceEnabled()=enabled() && locked() && !experimentalRequested()
    private fun markExperimentalAttempt(generation:Long,requested:Float) {
        if(percent(requested)>PlaybackSpeedPolicy.NORMAL_MAX_PERCENT) {
            experimentalAttemptGeneration=generation;experimentalAttemptPercent=percent(requested)
        }
    }
    private fun verifyReadback(engine:Any,requested:Float):Boolean {
        val actual=PlaybackSdkContract.speed(engine)
        if(actual!=null && kotlin.math.abs(actual-requested)<0.005f) {
            FeatureTrace.featureBatched("default_speed",FeatureTrace.Stage.APPLIED,"engine readback="+formatSpeed(actual),"defaultSpeedVerified")
            return true
        }
        FeatureTrace.featureBatched("default_speed",FeatureTrace.Stage.OBSERVED,"requested="+formatSpeed(requested)+" actual="+(actual?.toString() ?: "unavailable"),"defaultSpeedReadback")
        return false
    }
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
                if(actual!=null && kotlin.math.abs(actual-requested)<0.005f)return verifyReadback(engine,requested)
                if(!enabled() || normalize(speed())!=requested || NativePlaybackSession.currentFor(activity)!==engine ||
                    !PlaybackDisplaySnapshot.valid(identity) || NativeHostContractResolver.existingEngine(wrapper)!==engine)return false
                markExperimentalAttempt(identity.generation,requested)
                native.invoke(wrapper,percent(requested))
                if(!PlaybackDisplaySnapshot.valid(identity))return false
                LogUtil.incr("defaultSpeedNativeWrapperApply")
                verifyReadback(engine,requested)
                return true
            }
            val sdk=universalSpeed(activity.classLoader) ?: return false
            val context=sdk.resumedContext.invoke(null) ?: return false
            if (!NativePlaybackSession.matches(context, engine)) return false
            // Preserve native pitch and fallback parameters; never change a
            // different context's speed or fabricate unavailable parameters.
            val params=sdk.getParams.invoke(context) ?: return false
            val old=(sdk.getSpeed.invoke(params) as? Number)?.toFloat()
            if (old != null && kotlin.math.abs(old-requested)<0.005f && verifyReadback(engine,requested))return true
            if (!enabled() || NativePlaybackSession.currentFor(activity)!==engine || !NativePlaybackSession.matches(context,engine) || !PlaybackDisplaySnapshot.valid(identity))return false
            markExperimentalAttempt(identity.generation,requested)
            sdk.setSpeed.invoke(params,requested)
            if (!enabled() || normalize(speed())!=requested || NativePlaybackSession.currentFor(activity)!==engine ||
                !NativePlaybackSession.matches(context,engine) || !PlaybackDisplaySnapshot.valid(identity))return false
            sdk.setParams.invoke(context,params)
            LogUtil.info("通用默认倍速: ${formatSpeed(requested)} source=$reason")
            LogUtil.incr("defaultSpeedUniversalApply")
            verifyReadback(engine,requested)
            true
        } catch (ex: Throwable) {
            LogUtil.debug("通用默认倍速暂不可用: " + ex.javaClass.simpleName)
            FeatureTrace.featureBatched("default_speed",FeatureTrace.Stage.ERROR,ex.javaClass.name,"defaultSpeedApplyError")
            false
        }
    }


    private fun applyNow(reason:String) {
        if(!enabled())return
        val generation=NativePlaybackSession.generation()
        val target=percent(speed())
        if(!locked() && generation>=0 && appliedGeneration==generation && appliedPercent==target)return
        if(experimentalRequested() && generation>=0 && experimentalAttemptGeneration==generation && experimentalAttemptPercent==target)return
        val applied=if(applyUniversalSpeed(reason))1 else 0
        if(applied>0 && generation>=0 && generation==NativePlaybackSession.generation()) {
            appliedGeneration=generation;appliedPercent=target
        }
        if(experimentalRequested() && generation>=0 && (applied>0 || experimentalAttemptGeneration==generation)) {
            val requested=target/100f
            main.postDelayed({
                if(enabled() && percent(speed())==target && NativePlaybackSession.generation()==generation) {
                    val owner=activity()
                    val engine=owner?.let { NativePlaybackSession.currentFor(it) }
                    if(engine!=null && !verifyReadback(engine,requested)) {
                        FeatureTrace.featureBatched("default_speed",FeatureTrace.Stage.OBSERVED,"experimental speed unconfirmed; no repeated force","defaultSpeedExperimental")
                        LogUtil.warn("实验性倍速未确认: "+formatSpeed(requested)+"；本会话不重复强制设置")
                    }
                }
            },500L)
        }
        LogUtil.info("默认倍速立即应用 | speed="+formatSpeed(speed())+" | players="+applied+" | reason="+reason)
    }
    private val retryToken=Any()
    fun schedule(reason:String) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { schedule(reason) };return }
        main.removeCallbacksAndMessages(retryToken)
        if(!enabled()) { appliedGeneration=-1L;appliedPercent=-1;experimentalAttemptGeneration=-1L;experimentalAttemptPercent=-1;return }
        if(reason=="module-settings") { appliedGeneration=-1L;appliedPercent=-1;experimentalAttemptGeneration=-1L;experimentalAttemptPercent=-1 }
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
        fun normalize(value:Float):Float=PlaybackSpeedPolicy.normalize(value)
        fun percent(value:Float):Int=PlaybackSpeedPolicy.percent(value)
        fun formatSpeed(value:Float):String=PlaybackSpeedPolicy.format(value)+"x"
    }
    fun installNativeWrapper(classLoader:ClassLoader,registrar:NativeHookRegistrar):Boolean {
        val native=NativeSpeedContract.universal(classLoader) ?: return false
        return registrar.exact(native,"defaultSpeedNativeWrapper","defaultSpeedNativeWrapper") { chain ->
            if(!forceEnabled())return@exact chain.proceed()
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
                        if (!forceEnabled()) return@exact chain.proceed()
                        val requested = chain.getArg(0) as? Float
                        val target=normalize(speed())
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
