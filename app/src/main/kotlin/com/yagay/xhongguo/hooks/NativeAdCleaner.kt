package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Exact APK contracts: gate ad-specific eligibility or display, never fake reward/entitlement. */
internal object NativeAdCleaner {
    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, enabled: () -> Boolean) {
        fun bind(owner: String, name: String, params: List<String>, result: Class<*>, id: String, block: Any?) {
            try {
                val c = Class.forName(owner, false, loader)
                val m = c.getDeclaredMethod(name, *params.map { Class.forName(it, false, loader) }.toTypedArray())
                require(m.returnType == result)
                audit.attempt(id, m.toGenericString()) {
                    module.hook(m).setId("xh_ad_" + id).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            if (!enabled()) chain.proceed() else {
                                LogUtil.incr(id)
                                block
                            }
                        })
                }
            } catch (e: Throwable) { LogUtil.warn("广告清理: 未绑定 $id " + e.javaClass.simpleName) }
        }
        val pause = "com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl"
        val motion = "com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl"
        val story = "com.dragon.read.ad.onestop.story.controller.StoryAdController"
        val bool = Boolean::class.javaPrimitiveType!!
        bind(pause, "canShowPauseAd", listOf("iq4.i"), bool, "adPauseEligibilityBlocked", false)
        bind(pause, "enablePauseAd", emptyList(), bool, "adPauseEnabledBlocked", false)
        bind(pause, "enableCoinBox", emptyList(), bool, "adCoinBoxBlocked", false)
        bind(motion, "canShowMotionComicPatchAd", listOf("iq4.i"), bool, "adMotionEligibilityBlocked", false)
        bind(motion, "enableMotionComicPatchAd", emptyList(), bool, "adMotionEnabledBlocked", false)
        bind(story, "canInsertInCurrentScene", listOf("iq4.i"), bool, "adStoryEligibilityBlocked", false)
        // This is a dedicated insertion function, not a generic feed/episode callback.
        // Preserve all upstream state and non-ad content.
        try {
            val c = Class.forName(story, false, loader)
            val m = c.getDeclaredMethod("insertStoryAdView", android.view.View::class.java, String::class.java, Integer.TYPE)
            require(m.returnType == bool)
            audit.attempt("adStoryInsertBlocked", m.toGenericString()) {
                module.hook(m).setId("xh_ad_story_insert").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (!enabled()) chain.proceed() else {
                            LogUtil.incr("adStoryInsertBlocked")
                            false
                        }
                    })
            }
        } catch (e: Throwable) { LogUtil.warn("广告清理: 剧情广告插入未绑定 " + e.javaClass.simpleName) }
        // Keep lifecycle and event dispatch intact. Hide only the dedicated native
        // ad layer's View after the original creates or updates it.
        for ((owner, fieldName, id) in listOf(
            Triple("com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer", "c", "adIcon"),
            Triple("com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer", "d", "adEnd"))) {
            try {
                val c = Class.forName(owner, false, loader)
                val field = c.getDeclaredField(fieldName).apply { isAccessible = true }
                require(android.view.View::class.java.isAssignableFrom(field.type))
                val event = Class.forName("hb8.l", false, loader)
                for (m in listOf(c.getDeclaredMethod("onCreateView", android.content.Context::class.java,
                        android.view.LayoutInflater::class.java), c.getDeclaredMethod("handleVideoEvent", event))) {
                    audit.attempt(id, m.toGenericString()) {
                        module.hook(m).setId("xh_${id}_${m.name}").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(Hooker { chain ->
                                val original = chain.proceed()
                                if (enabled()) runCatching {
                                    val view = field.get(chain.thisObject) as? android.view.View
                                    if (view != null && view.visibility == android.view.View.VISIBLE) {
                                        view.visibility = android.view.View.GONE
                                        LogUtil.incr(id + "ViewHidden")
                                    }
                                }.onFailure { LogUtil.warn("广告清理: $id " + it.javaClass.simpleName) }
                                original
                            })
                    }
                }
            } catch (e: Throwable) { LogUtil.warn("广告清理: $id 未绑定 " + e.javaClass.simpleName) }
        }
    }
}
