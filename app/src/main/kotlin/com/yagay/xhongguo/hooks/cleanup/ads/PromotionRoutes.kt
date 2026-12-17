package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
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
        fun bind(owner:String,name:String,params:List<String>,result:String,category:Category,page:Boolean=false) {
            val id="promotion"+owner.substringAfterLast('.')+name
            if(audit.count(id)>0)return
            runCatching {
                val type=Class.forName("com.dragon.read."+owner,false,loader)
                if(page)require(Activity::class.java.isAssignableFrom(type))
                val method=type.declaredMethods.single { m ->
                    m.name==name && !m.isBridge && !m.isSynthetic && !Modifier.isStatic(m.modifiers) &&
                        !Modifier.isAbstract(m.modifiers) && m.returnType.name==result && m.parameterTypes.map { it.name }==params
                }
                FeatureTrace.route(id,FeatureTrace.Stage.MATCHED,"verified owner and method signature")
                registrar.exact(method,id,"xh_"+id) { chain ->
                    when {
                        !enabled(category)->chain.proceed()
                        page->{
                            val value=chain.proceed()
                            val activity=chain.thisObject as? Activity
                            if(activity!=null && !activity.isFinishing && !activity.isDestroyed) {
                                runCatching { activity.finish() }.onSuccess { evidence(category,id) }
                                    .onFailure { LogUtil.warn("广告页面关闭失败 "+id) }
                            }
                            value
                        }
                        else->{ evidence(category,id); if(result=="boolean")false else null }
                    }
                }
            }.onFailure { missing(id) }
        }
        fun page(owner:String,category:Category)=bind(owner,"onCreate",listOf("android.os.Bundle"),"void",category,true)
        page("ad.openingscreenad.OpeningScreenADActivity",Category.SPLASH)
        for(type in listOf("AdLandingActivity","NewAdLandingActivity","AdSubmitDialogActivity","NewAdSubmitDialogActivity"))
            page("ad.dark.ui."+type,Category.LANDING)
        page("ad.dark.download.webmanager.AdDownloadManagerActivity",Category.LANDING)
        page("pages.splash.ad.NormalAdLandingActivity",Category.LANDING)
        page("ad.exciting.video.AdBrowserActivity",Category.REWARD_LINK)
        for(type in listOf("ImmersiveActivity","ImmersiveNaActivity","ImmersiveWebActivity"))
            page("ad.immersive."+type,Category.IMMERSIVE)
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
