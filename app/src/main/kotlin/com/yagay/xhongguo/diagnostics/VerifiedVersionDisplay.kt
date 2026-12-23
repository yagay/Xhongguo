package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames

/** Version labels describe APK provenance only; runtime evidence is per feature. */
internal object VerifiedVersionDisplay {
    val clients = listOf("红果短剧" to TargetNames.CN_PACKAGE)
    val versions = listOf("7.3.7.32","7.4.7.32")
    const val title = "使用建议"
    const val summary = "建议使用红果官方正式版，不建议使用测试版。功能是否可用，请查看当前版本的检测结果。"
    const val note = "识别到版本、匹配原生功能和观察到生效是不同阶段。暂无证据不代表不支持。"
    fun installedVersion(version:String?,code:Long?):String {
        val name=version?.trim()?.takeIf { it.isNotBlank() } ?: "未识别版本"
        return code?.takeIf { it>0 }?.let { name+" · "+it } ?: name
    }
    fun state(version:String?):String = when {
        version.isNullOrBlank()->"未识别版本"
        version.trim().substringBefore(' ') in versions->"已识别 · 正式版对照基准"
        else->"已识别 · 未纳入正式版对照"
    }
    fun evidenceLines(evidence:Map<String,FeatureAvailabilityPolicy.Evidence>):Pair<String,String> {
        val ready=setOf(FeatureAvailabilityPolicy.State.MATCHED,FeatureAvailabilityPolicy.State.READY,
            FeatureAvailabilityPolicy.State.TRIGGERED,FeatureAvailabilityPolicy.State.VERIFIED)
        val matched=evidence.values.count { it.state in ready }
        val applied=evidence.values.count { it.state==FeatureAvailabilityPolicy.State.VERIFIED }
        return (if(matched==0)"暂无匹配证据" else "已有 "+matched+" 项匹配或注册证据") to
            (if(applied==0)"暂无生效证据" else "已观察 "+applied+" 项生效")
    }
}
