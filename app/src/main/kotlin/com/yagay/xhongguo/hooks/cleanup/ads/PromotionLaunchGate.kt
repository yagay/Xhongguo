package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import java.lang.reflect.Modifier

/** Only explicit, structurally verified host pages. Never infer ads from a URL or title. */
internal object PromotionLaunchGate {
    val pages=buildMap {
        put("com.dragon.read.ad.openingscreenad.OpeningScreenADActivity",Category.SPLASH)
        for(name in listOf("AdLandingActivity","NewAdLandingActivity","AdSubmitDialogActivity","NewAdSubmitDialogActivity"))
            put("com.dragon.read.ad.dark.ui."+name,Category.LANDING)
        put("com.dragon.read.ad.dark.download.webmanager.AdDownloadManagerActivity",Category.LANDING)
        put("com.dragon.read.pages.splash.ad.NormalAdLandingActivity",Category.LANDING)
        put("com.dragon.read.ad.exciting.video.AdBrowserActivity",Category.REWARD_LINK)
        for(name in listOf("ImmersiveActivity","ImmersiveNaActivity","ImmersiveWebActivity"))
            put("com.dragon.read.ad.immersive."+name,Category.IMMERSIVE)
    }
    fun target(pkg:String?,name:String?,verified:Set<String>,enabled:(Category)->Boolean):Category? {
        if(pkg!=TargetNames.CN_PACKAGE || name==null || name !in verified)return null
        return pages[name]?.takeIf(enabled)
    }
    @Volatile private var verified:Set<String> = emptySet()
    fun block(intent:Intent?,enabled:(Category)->Boolean):Boolean {
        val c=intent?.component ?: return false
        val category=target(c.packageName,c.className,verified,enabled) ?: return false
        val id="adStartBlocked"+c.className.substringAfterLast('.')
        AdRuntimeEvidence.record(id)
        FeatureTrace.featureBatched(category.key,FeatureTrace.Stage.APPLIED,"explicit launch blocked before dispatch",id)
        return true
    }
    fun install(registrar:NativeHookRegistrar,audit:HookBindingAudit,loader:ClassLoader,enabled:(Category)->Boolean) {
        verified=pages.keys.filter { name ->
            runCatching {
                val owner=Class.forName(name,false,loader)
                val method=owner.getDeclaredMethod("onCreate",Bundle::class.java)
                Activity::class.java.isAssignableFrom(owner) && !Modifier.isAbstract(owner.modifiers) &&
                    !Modifier.isStatic(method.modifiers) && method.returnType==Void.TYPE
            }.getOrDefault(false)
        }.toSet()
        FeatureTrace.route("adLaunchTargets",if(verified.isEmpty())FeatureTrace.Stage.MISSING else FeatureTrace.Stage.MATCHED,
            "verified="+verified.size+"/"+pages.size)
        // Context launches and launches expecting a result also pass through Instrumentation.
        for(caller in listOf("android.app.Activity","java.lang.String","android.app.Fragment")) {
            val id="adExecStart"+caller.substringAfterLast('.')
            if(audit.count(id)>0)continue
            runCatching {
                val signature=listOf("android.content.Context","android.os.IBinder","android.os.IBinder",
                    caller,"android.content.Intent","int","android.os.Bundle")
                val method=Instrumentation::class.java.declaredMethods.single {
                    it.name=="execStartActivity" && it.parameterTypes.map { p->p.name }==signature &&
                        it.returnType==Instrumentation.ActivityResult::class.java && !Modifier.isStatic(it.modifiers)
                }
                registrar.exact(method,id,"xh_"+id) { chain ->
                    if(!block(chain.getArg(4) as? Intent,enabled))chain.proceed()
                    else if((chain.getArg(5) as Int)>=0)Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null)
                    else null
                }
            }.onFailure { FeatureTrace.route(id,FeatureTrace.Stage.MISSING,"platform signature unavailable") }
        }
    }
}
