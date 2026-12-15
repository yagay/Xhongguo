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
    @Volatile var discoveredOwners:Set<String> = emptySet()
        internal set
    val requiredGates=listOf("adPauseEnabledBlocked","adCoinBoxBlocked","adMotionEnabledBlocked","adStoryInsertBlocked")
    /** Gclean-inspired passive-position gate. Deliberately allow unknown and reward positions. */
    private val passivePositions = mapOf(
        "short_series_ad" to Category.STORY,
        "landscape_short_series_ad" to Category.STORY,
        "landscape_short_series_pause_ad" to Category.PAUSE,
        "series_pause_ad" to Category.PAUSE,
        "short_series_banner" to Category.ICON,
        "recommend_video" to Category.FEED,
        "story_ad" to Category.STORY,
        "creator_ad" to Category.STORY,
        "processed_ad" to Category.STORY
    )
    private fun installPositionGate(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                                    enabled: (Category) -> Boolean) {
        val owner = "com.dragon.read.component.biz.impl.NsAdImpl"
        try {
            val clazz = Class.forName(owner, false, loader)
            val method = clazz.declaredMethods.singleOrNull { m ->
                m.name == "checkAdAvailable" &&
                    m.parameterTypes.contentEquals(arrayOf(String::class.java, String::class.java)) &&
                    (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == java.lang.Boolean::class.java) &&
                    !java.lang.reflect.Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
            }
            if (method == null) {
                LogUtil.warn("广告位判断: 未找到精确双 String 布尔签名")
                return
            }
            runCatching { module.deoptimize(method) }.onFailure { LogUtil.warn("广告位门面 deoptimize 未生效: " + it.javaClass.simpleName) }
            audit.attempt("adPositionGate", method.toGenericString()) {
                NativeHookRegistrar.install(module, method, "xh_ad_position_gate", Hooker { chain ->
                    val position = chain.getArg(0) as? String
                    val category = passivePositions[position]
                    if (category != null && enabled(category)) {
                        FeatureTrace.feature(category.key, Stage.APPLIED, owner + "#checkAdAvailable", "adPositionGate")
                        AdRuntimeEvidence.record("adPositionGate")
                        false
                    } else chain.proceed()
                })
            }
        } catch (e: Throwable) {
            LogUtil.warn("广告位判断: 绑定失败 " + e.javaClass.simpleName)
        }
    }
    /** APK 7.4.9.32 class_def confirms qg3.a implements NsAdConfigManagerApi.
     * Exact interface and signature checks prevent stale obfuscation names from matching
     * unrelated classes on future versions. */
    private fun installVerifiedConfigImplementationGate(module: MainHook, loader: ClassLoader,
            audit: HookBindingAudit, enabled: (Category) -> Boolean) {
        try {
            val api = Class.forName("com.dragon.read.ad.manager.NsAdConfigManagerApi", false, loader)
            val cls = Class.forName("qg3.a", false, loader)
            if (!api.isAssignableFrom(cls)) return
            val method = cls.getDeclaredMethod("checkAdAvailable", String::class.java, String::class.java)
            if (method.returnType != Boolean::class.javaPrimitiveType ||
                java.lang.reflect.Modifier.isAbstract(method.modifiers)) return
            runCatching { module.deoptimize(method) }.onFailure { LogUtil.warn("广告位实现 deoptimize 未生效: " + it.javaClass.simpleName) }
            audit.attempt("adPositionImplementation", method.toGenericString()) {
                NativeHookRegistrar.install(module, method, "xh_ad_position_implementation", Hooker { chain ->
                    val category = passivePositions[chain.getArg(0) as? String]
                    if (category != null && enabled(category)) {
                        FeatureTrace.feature(category.key, Stage.APPLIED,
                            "NsAdConfigManagerApi#checkAdAvailable", "adPositionImplementation")
                        AdRuntimeEvidence.record("adPositionImplementation")
                        false
                    } else chain.proceed()
                })
            }
        } catch (e: Throwable) {
            LogUtil.warn("广告接口实现: 签名未匹配 " + e.javaClass.simpleName)
        }
    }
    fun installDiscoveredImplementationGates(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
            enabled:(Category)->Boolean) {
        val api=runCatching { Class.forName("com.dragon.read.ad.manager.NsAdConfigManagerApi",false,loader) }.getOrNull() ?: return
        for(owner in discoveredOwners.take(32)) {
            if(owner=="qg3.a" && audit.count("adPositionImplementation")>0)continue // skip only if verified startup hook registered
            try {
                val cls=Class.forName(owner,false,loader)
                if(!api.isAssignableFrom(cls) || cls.isInterface)continue
                val method=cls.getDeclaredMethod("checkAdAvailable",String::class.java,String::class.java)
                if(method.returnType!=Boolean::class.javaPrimitiveType ||
                    java.lang.reflect.Modifier.isAbstract(method.modifiers) || method.isSynthetic || method.isBridge)continue
                val id="adPositionDynamic:"+owner
                audit.attempt(id,method.toGenericString()) {
                    NativeHookRegistrar.install(module,method,"xh_ad_position_dynamic_"+owner,Hooker { chain->
                        val category=passivePositions[chain.getArg(0) as? String]
                        if(category!=null && enabled(category)) {
                            FeatureTrace.feature(category.key,Stage.APPLIED,owner+"#checkAdAvailable",id)
                            AdRuntimeEvidence.record("adPositionDynamic")
                            false
                        } else chain.proceed()
                    })
                }
            } catch(e:Throwable) { LogUtil.warn("动态广告接口: "+owner+" "+e.javaClass.simpleName) }
        }
    }
    /** Additional request gates from Gclean/FanqieHook; no UI or reward paths touched. */
    private fun installSupplementaryGates(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                                          enabled: (Category) -> Boolean) {
        val candidates = listOf(
            Triple("com.dragon.read.ad.onestop.seriesbanner.config.SeriesBannerAdConfig", "enableBanner", Category.ICON),
            Triple("com.dragon.read.ad.onestop.seriesbanner.config.SeriesBannerAdConfig", "enableSdkSettings", Category.ICON),
            Triple("com.dragon.read.ad.banner.impl.HongguoBannerServiceImpl", "enableShortSeriesAdJoinRevert", Category.ICON)
        )
        candidates.forEachIndexed { index, (owner, name, category) ->
            try {
                val clazz = Class.forName(owner, false, loader)
                val method = clazz.getDeclaredMethod(name)
                require(method.returnType == Boolean::class.javaPrimitiveType &&
                    !java.lang.reflect.Modifier.isAbstract(method.modifiers) &&
                    !method.isBridge && !method.isSynthetic)
                val id = "adSupplementaryBanner" + index
                audit.attempt(id, method.toGenericString()) {
                    NativeHookRegistrar.install(module, method, "xh_" + id, Hooker { chain ->
                        if (enabled(category)) {
                            FeatureTrace.feature(category.key, Stage.APPLIED, owner + "#" + name, id)
                            AdRuntimeEvidence.record(id)
                            false
                        } else chain.proceed()
                    })
                }
            } catch (e: Throwable) {
                LogUtil.warn("补充广告闸门: " + owner + "#" + name + " " + e.javaClass.simpleName)
            }
        }
    }
    /** Gclean/Peeler-style Gson post-parse switch rewrite, narrowly scoped to three ad flags. */
    private fun installConfigGates(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                                   enabled: (Category) -> Boolean) {
        val gson = try { Class.forName("com.google.gson.Gson", false, loader) }
                   catch (_: Throwable) { return }
        val targets = setOf("shortVideoAdEnable", "landscapeInsertAdEnable", "enableMultiSeriesFlowAd")
        val fields = java.util.concurrent.ConcurrentHashMap<Class<*>, List<java.lang.reflect.Field>>()
        for (method in gson.declaredMethods) {
            if (method.name != "fromJson" || method.parameterCount != 2 ||
                (method.parameterTypes[0] != String::class.java &&
                 method.parameterTypes[0].name != "com.google.gson.stream.JsonReader") ||
                (method.parameterTypes[1] != Class::class.java &&
                 method.parameterTypes[1] != java.lang.reflect.Type::class.java)) continue
            val id = "adGsonConfig" + method.parameterTypes.joinToString("") { it.simpleName }
            audit.attempt(id, method.toGenericString()) {
                NativeHookRegistrar.install(module, method, "xh_" + id, Hooker { chain ->
                    val result = chain.proceed()
                    if (result != null && enabled(Category.STORY) &&
                        result.javaClass.name.startsWith("com.dragon.read.")) {
                        val matching = fields.computeIfAbsent(result.javaClass) { cls ->
                            cls.declaredFields.filter { field ->
                                field.name in targets && !java.lang.reflect.Modifier.isStatic(field.modifiers) &&
                                    (field.type == Boolean::class.javaPrimitiveType ||
                                     field.type == java.lang.Boolean::class.java)
                            }
                        }
                        for (field in matching) {
                            try {
                                field.isAccessible = true
                                if (field.get(result) == true) {
                                    field.set(result, false)
                                    AdRuntimeEvidence.record(id)
                                }
                            } catch (_: Throwable) { }
                        }
                    }
                    result
                })
            }
        }
    }
    fun installGates(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,cn:Boolean,enabled:(Category)->Boolean) {
        installConfigGates(module,loader,audit,enabled)
        installSupplementaryGates(module,loader,audit,enabled)
        installPositionGate(module,loader,audit,enabled)
        installVerifiedConfigImplementationGate(module,loader,audit,enabled)
        fun bindMethod(m:java.lang.reflect.Method,id:String,block:Any?,category:Category,physicalId:String="xh_ad_"+id) {
            require(!java.lang.reflect.Modifier.isAbstract(m.modifiers) && !m.isSynthetic && !m.isBridge)
            audit.attempt(id,m.toGenericString()) {
                    NativeHookRegistrar.install(module,m,physicalId,Hooker { chain ->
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
        bind(motion,"enableMotionComicPatchAd",emptyList(),bool,"adMotionEnabledBlocked",false,Category.MOTION)
        // This is a dedicated insertion function, not a generic feed/episode callback.
        // Preserve all upstream state and non-ad content.
        try {
            val c = Class.forName(story, false, loader)
            val m = c.getDeclaredMethod("insertStoryAdView", android.view.View::class.java, String::class.java, Integer.TYPE)
            require(m.returnType == bool)
            bindMethod(m,"adStoryInsertBlocked",false,Category.STORY,"xh_ad_story_insert")
        } catch (e: Throwable) { LogUtil.warn("广告清理: 剧情广告插入未绑定 " + e.javaClass.simpleName) }
    }
}
