package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames

/** Version labels describe APK provenance only; runtime evidence is per feature. */
internal object VerifiedVersionDisplay {
    val clients = listOf("红果短剧" to TargetNames.CN_PACKAGE)
    val versions = listOf("7.3.7.32","7.4.7.32")
    const val title = "推荐正式版"
    val summary get() = OfficialHongguoDownloadPolicy.VERSION
    val note get() = "正式版对照基准 "+versions.joinToString("、")+"；功能匹配和真机生效证据分别显示，不由版本推定"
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
