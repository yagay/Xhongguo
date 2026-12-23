package com.yagay.xhongguo

/** Local presentation only. The installer never starts a host process. */
internal object UpgradeRestartPrompt {
    fun pending(firstInstall:Long,lastUpdate:Long,versionCode:Long,revision:String,
                seen:String?,hostInstalled:Boolean):String? {
        if(!hostInstalled || firstInstall<=0L || lastUpdate<=firstInstall || versionCode<=0L)return null
        val build="$versionCode:$revision"
        return build.takeUnless { it==seen }
    }
}
