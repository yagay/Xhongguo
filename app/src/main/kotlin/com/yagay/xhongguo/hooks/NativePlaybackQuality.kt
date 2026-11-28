package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil

/** One confirmed engine/model policy; bounded verification, never select cached lower quality. */
internal object NativePlaybackQuality {
    private var appliedEngine = WeakReference<Any>(null)
    private var appliedModel = WeakReference<Any>(null)
    private var appliedGeneration = -1L
    private var appliedVideoId: String? = null
    private var attempts = 0
    private var lastRequest = 0L
    private var verified = false
    @Synchronized fun reset() {
        appliedEngine.clear(); appliedModel.clear()
        appliedGeneration = -1L; appliedVideoId = null
        attempts = 0; lastRequest = 0L; verified = false
    }
    @Synchronized fun apply(): Boolean {
        val engine = NativePlaybackSession.engine() ?: return false
        if (!NativePlaybackSession.playing(engine)) return false
        val generation = NativePlaybackSession.generation()
        val videoId = NativePlaybackSession.videoId(engine)
        return try {
            val loader = engine.javaClass.classLoader ?: return false
            val c = NativeHookContract
            val resolution = c.load(loader, c.RESOLUTION) ?: return false
            val engineType = c.load(loader, c.ENGINE) ?: return false
            val model = engineType.getMethod("getIVideoModel").invoke(engine) ?: return false
            val current = engineType.getMethod("getCurrentResolution").invoke(engine) ?: return false
            val supported = model.javaClass.getMethod("getSupportResolutions").invoke(model) as? Array<*> ?: return false
            val highest = ResolutionPolicy.highest(supported) ?: return false
            if (!resolution.isInstance(highest)) return false
            if (appliedEngine.get() !== engine || appliedModel.get() !== model ||
                appliedGeneration != generation || appliedVideoId != videoId) {
                reset()
                appliedEngine = WeakReference(engine); appliedModel = WeakReference(model)
                appliedGeneration = generation; appliedVideoId = videoId
                LogUtil.info("最高画质V2: source=" + supported.joinToString() + " target=$highest current=$current")
            }
            if (NativePlaybackSession.engine() !== engine ||
                NativePlaybackSession.generation() != generation ||
                engineType.getMethod("getIVideoModel").invoke(engine) !== model) return false
            val currentRank = ResolutionPolicy.rank((current as? Enum<*>)?.name)
            val targetRank = ResolutionPolicy.rank((highest as? Enum<*>)?.name)
            if (currentRank >= targetRank) {
                if (!verified) {
                    LogUtil.info("最高画质V2: SDK当前画质已确认 current=$current target=$highest")
                    LogUtil.incr("maxQualityVerified")
                }
                verified = true
                return true
            }
            if (verified) {
                LogUtil.info("最高画质V2: SDK画质变化 current=$current target=$highest")
                verified = false
            }
            val now = SystemClock.elapsedRealtime()
            if (attempts >= 2 || (attempts > 0 && now - lastRequest < 1200L)) return false
            attempts++; lastRequest = now
            engineType.getMethod("configResolution", resolution).invoke(engine, highest)
            LogUtil.info("最高画质V2: 请求 current=$current target=$highest attempt=$attempts")
            LogUtil.incr("maxQualityRequested")
            false
        } catch (ex: Throwable) {
            LogUtil.debug("最高画质V2: 当前原生接口未就绪 " + ex.javaClass.simpleName)
            false
        }
    }
}
