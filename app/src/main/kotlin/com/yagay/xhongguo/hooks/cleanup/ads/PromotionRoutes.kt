package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Modifier

internal object PromotionRoutes {
    @Volatile var commentOwner:String?=null
    private fun evidence(category:Category,id:String) {
        AdRuntimeEvidence.record(id)
        FeatureTrace.featureBatched(category.key,FeatureTrace.Stage.APPLIED,"promotion suppressed",id)
    }
    private fun missing(id:String) {
        FeatureTrace.route(id,FeatureTrace.Stage.MISSING,"missing or ambiguous promotion contract")
    }
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:(Category)->Boolean) {
        val registrar=NativeHookRegistrar(module,audit)
        fun bind(owner:String,name:String,params:List<String>,result:String,category:Category,blockedValue:Boolean=false) {
            val id="promotion"+owner.substringAfterLast('.')+name
            if(audit.count(id)>0)return
            runCatching {
                val type=Class.forName("com.dragon.read."+owner,false,loader)
                val method=type.declaredMethods.single { m ->
                    m.name==name && !m.isBridge && !m.isSynthetic && !Modifier.isStatic(m.modifiers) &&
                        !Modifier.isAbstract(m.modifiers) && m.returnType.name==result && m.parameterTypes.map { it.name }==params
                }
                FeatureTrace.route(id,FeatureTrace.Stage.MATCHED,"verified owner and method signature")
                registrar.exact(method,id,"xh_"+id) { chain ->
                    when {
                        !enabled(category)->chain.proceed()
                        else->{ evidence(category,id); if(result=="boolean")blockedValue else null }
                    }
                }
            }.onFailure { missing(id) }
        }
        PromotionLaunchGate.install(registrar,audit,loader,enabled)
        val ads="component.biz.impl.NsAdImpl"
        bind(ads,"openOpeningScreenAdActivity",listOf("android.content.Context","com.dragon.read.report.PageRecorder"),"void",Category.SPLASH)
        bind(ads,"checkCanShowTopViewInMainPage",listOf("com.dragon.read.base.AbsActivity"),"boolean",Category.SPLASH)
        val box="component.biz.impl.BsGoldBoxServiceImpl"
        bind(box,"enableMainPendant",emptyList(),"boolean",Category.COIN)
        bind(box,"enableVideoPendant",emptyList(),"boolean",Category.COIN)
        bind("ad.feeddraw.FeedDrawAdManager","isEmpty",emptyList(),"boolean",Category.FEED,true)
        val wind="ad.gamelive.WindmillServiceImpl"
        bind(wind,"isWindMillEnable",listOf("long"),"boolean",Category.GAME_LIVE)
        bind(wind,"useNewWindMill",emptyList(),"boolean",Category.GAME_LIVE)
        val string="java.lang.String"
        bind(wind,"requestGetWindmillData",listOf("android.content.Context")+List(6){string}+
            "com.ss.android.article.base.feature.windmill.IWindmillService\$IWindmillRequestCallback","void",Category.GAME_LIVE)
        val reward="ad.exciting.video.ExcitingAdServiceImpl"
        val ad="com.ss.android.excitingvideo.model.BaseAd"
        bind(reward,"openCreative",listOf("android.app.Activity",ad,"org.json.JSONObject"),"void",Category.REWARD_LINK)
        bind(reward,"openWebUrl",listOf("android.content.Context",string,string,string,ad),"void",Category.REWARD_LINK)
    }

    fun installComment(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:(Category)->Boolean) {
        val id="commentPromotionState"
        if(audit.count(id)>0)return
        val owner=commentOwner ?: return missing(id)
        runCatching {
            val type=Class.forName(owner,false,loader)
            val ctor=requireNotNull(CommentPromotionContract.constructor(type))
            val model=ctor.parameterTypes[4]
            require(model.name=="com.dragon.read.saas.ugc.model.UgcScrollBarV2")
            val fields=requireNotNull(CommentPromotionContract.textFields(model))
            FeatureTrace.route(id,FeatureTrace.Stage.MATCHED,"unique state and serialized header/title/schema")
            NativeHookRegistrar(module,audit).exact(ctor,id,"xh_"+id) { chain ->
                if(!enabled(Category.COMMENT_PROMO))return@exact chain.proceed()
                val copy=runCatching { CommentPromotionContract.filterArguments(ctor,fields,chain.args.toTypedArray(),true) }.getOrNull()
                if(copy==null)chain.proceed() else {
                    val result=chain.proceed(copy)
                    evidence(Category.COMMENT_PROMO,id)
                    result
                }
            }
        }.onFailure { missing(id) }
    }
}
