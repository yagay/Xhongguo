package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Exact APK contracts: gate ad-specific eligibility or display, never fake reward/entitlement. */
internal object NativeAdCleaner {
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,cn:Boolean,verified74232:Boolean,enabled:(Category)->Boolean) {
        fun bindMethod(m:java.lang.reflect.Method,id:String,block:Any?,category:Category) {
            require(!java.lang.reflect.Modifier.isAbstract(m.modifiers) && !m.isSynthetic && !m.isBridge)
            audit.attempt(id,m.toGenericString()) {
                    NativeHookRegistrar.install(module,m,"xh_ad_" + id,Hooker { chain ->
                            if (!enabled(category)) chain.proceed() else {
                                FeatureTrace.feature(category.key,Stage.APPLIED,m.declaringClass.name+"#"+m.name,id)
                                AdRuntimeEvidence.record(id)
                                block
                            }
                        })
                }
        }
        fun bind(owner:String,name:String,params:List<String>,result:Class<*>,id:String,block:Any?,category:Category) {
            try {
                val c=Class.forName(owner,false,loader)
                val m=c.getDeclaredMethod(name,*params.map { Class.forName(it,false,loader) }.toTypedArray())
                require(m.returnType==result)
                bindMethod(m,id,block,category)
            }catch(e:Throwable){FeatureTrace.feature(category.key,Stage.MISSING,owner+"#"+name+" "+e.javaClass.simpleName,id);LogUtil.warn("广告清理: 未绑定 $id "+e.javaClass.simpleName)}
        }
        if(cn)FeedAdCleaner.install(module,loader,audit,verified74232){enabled(Category.FEED)}
        val pause = "com.dragon.read.ad.onestop.seriespause.impl.SeriesPauseAdImpl"
        val motion = "com.dragon.read.ad.onestop.motioncomicpatch.impl.MotionComicPatchAdImpl"
        val story = "com.dragon.read.ad.onestop.story.controller.StoryAdController"
        val bool = Boolean::class.javaPrimitiveType!!
        // Same three named ad-specific gates take sl4.h in 73532 and
        // iq4.i in 74232. Infer their shared scene parameter, never guess a
        // one-argument method on unrelated business classes.
        val gates=listOf(Triple(pause,"canShowPauseAd",Category.PAUSE),
            Triple(motion,"canShowMotionComicPatchAd",Category.MOTION),
            Triple(story,"canInsertInCurrentScene",Category.STORY))
        val sceneMethods=gates.mapNotNull { (owner,name,category)-> runCatching {
            val type=Class.forName(owner,false,loader)
            val method=type.declaredMethods.single { m->m.name==name && m.returnType==bool &&
                m.parameterCount==1 && !m.parameterTypes[0].isPrimitive &&
                !java.lang.reflect.Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic }
            method to category
        }.getOrNull() }
        val sceneType=sceneMethods.map { it.first.parameterTypes[0] }.distinct().singleOrNull()
        if(cn && sceneMethods.size>=2 && sceneType!=null) {
            for((method,category) in sceneMethods)runCatching {
                val id=when(category) {
                    Category.PAUSE->"adPauseEligibilityBlocked"
                    Category.MOTION->"adMotionEligibilityBlocked"
                    else->"adStoryEligibilityBlocked"
                }
                bindMethod(method,id,false,category)
            }.onFailure { LogUtil.warn("广告场景合同未绑定 "+it.javaClass.simpleName) }
            LogUtil.info("广告清理: 动态场景参数 "+sceneType.name+" gates="+sceneMethods.size)
        } else if(verified74232) {
            bind(pause,"canShowPauseAd",listOf("iq4.i"),bool,"adPauseEligibilityBlocked",false,Category.PAUSE)
            bind(motion,"canShowMotionComicPatchAd",listOf("iq4.i"),bool,"adMotionEligibilityBlocked",false,Category.MOTION)
            bind(story,"canInsertInCurrentScene",listOf("iq4.i"),bool,"adStoryEligibilityBlocked",false,Category.STORY)
        }
        bind(pause, "enablePauseAd", emptyList(), bool, "adPauseEnabledBlocked", false, Category.PAUSE)
        bind(pause, "enableCoinBox", emptyList(), bool, "adCoinBoxBlocked", false, Category.COIN)
        if(cn && sceneType!=null)runCatching {
            val owner=Class.forName(pause,false,loader)
            val holder=owner.getDeclaredField("pauseAdViewHolder")
            val model=owner.getDeclaredField("pauseAdOneStopAdModel")
            require(!java.lang.reflect.Modifier.isStatic(holder.modifiers) &&
                !java.lang.reflect.Modifier.isStatic(model.modifiers))
            val show=owner.declaredMethods.single { method->
                val params=method.parameterTypes
                method.name=="onPauseAdShow" && method.returnType==Void.TYPE &&
                    !java.lang.reflect.Modifier.isStatic(method.modifiers) && params.size==2 &&
                    params[0]==sceneType && params[1].isInterface &&
                    holder.type.declaredConstructors.any { ctor->
                        ctor.parameterTypes.toList()==listOf(Integer.TYPE,android.view.View::class.java,model.type,params[1])
                    }
            }
            bindMethod(show,"adPauseShowBlocked",null,Category.PAUSE)
        }.onFailure { LogUtil.warn("暂停广告展示合同未绑定 "+it.javaClass.simpleName) }
        // Legacy package keeps its audited request and presentation entry points.
        if (verified74232) {
        bind("v53.b", "a", emptyList(), bool, "adPauseRequestGateBlocked", false, Category.PAUSE)
        if(audit.count("adPauseShowBlocked")==0)
            bind(pause,"onPauseAdShow",listOf("iq4.i","f83.a"),Void.TYPE,"adPauseShowBlocked",null,Category.PAUSE)
        val endLayer = "com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer"
        val iconLayer = "com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer"
        bind(endLayer, "F", emptyList(), Void.TYPE, "adEndPresentationBlocked", null, Category.END)
        bind(iconLayer, "handleVideoEvent", listOf("hb8.l"), bool, "adIconEventBlocked", false, Category.ICON)
        try {
            val c = Class.forName(endLayer, false, loader)
            val event = Class.forName("hb8.l", false, loader)
            val getType = event.getMethod("getType")
            val m = c.getDeclaredMethod("handleVideoEvent", event)
            require(getType.returnType == Integer.TYPE && m.returnType == bool)
            audit.attempt("adEndEventBlocked", m.toGenericString()) {
                NativeHookRegistrar.install(module,m,"xh_ad_end_event",Hooker { chain ->
                        val isAdEnd = enabled(Category.END) && runCatching { getType.invoke(chain.getArg(0)) == 102 }.getOrDefault(false)
                        if (isAdEnd) {
                            AdRuntimeEvidence.record("adEndEventBlocked")
                            false
                        } else chain.proceed()
                    })
            }
        } catch (e: Throwable) { LogUtil.warn("广告清理: 片尾事件未绑定 " + e.javaClass.simpleName) }
        }

        bind(motion,"enableMotionComicPatchAd",emptyList(),bool,"adMotionEnabledBlocked",false,Category.MOTION)
        // This is a dedicated insertion function, not a generic feed/episode callback.
        // Preserve all upstream state and non-ad content.
        try {
            val c = Class.forName(story, false, loader)
            val m = c.getDeclaredMethod("insertStoryAdView", android.view.View::class.java, String::class.java, Integer.TYPE)
            require(m.returnType == bool)
            audit.attempt("adStoryInsertBlocked", m.toGenericString()) {
                NativeHookRegistrar.install(module,m,"xh_ad_story_insert",Hooker { chain ->
                        if (!enabled(Category.STORY)) chain.proceed() else {
                            AdRuntimeEvidence.record("adStoryInsertBlocked")
                            false
                        }
                    })
            }
        } catch (e: Throwable) { LogUtil.warn("广告清理: 剧情广告插入未绑定 " + e.javaClass.simpleName) }
        NativeAdLayerViews.install(module, loader, audit, enabled)
    }
}
