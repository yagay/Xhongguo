package com.yagay.xhongguo

/** Only versions explicitly adapted by this build may be offered for installation. */
internal object CompatibleApkPolicy {
    const val PACKAGE = "com.phoenix.read"
    const val MAX_BYTES = 536870912L
    // Exact reference APK from docs/architecture/rewrite-acceptance.md.
    // A remote manifest cannot expand the locally audited download allowlist.
    const val REFERENCE_VERSION = "7.4.7.67"
    const val REFERENCE_CODE = 74767L
    const val REFERENCE_SHA256 = "af92873f9e37d984c69adfa4afcaa7a8205facf128c217cceeeab730522f453c"
    private val versionPattern=Regex("[0-9]+(?:\\.[0-9]+){3}")
    private val digestPattern=Regex("[a-f0-9]{64}")
    fun tag(version:String):String? = if(versionPattern.matches(version) && version==REFERENCE_VERSION && version in VerifiedVersionDisplay.versions)
        "hongguo-compatible-"+version else null
    fun releaseRoot(version:String):String? = tag(version)?.let {
        "https://github.com/yagay/Xhongguo/releases/download/"+it+"/"
    }
    fun apkName(version:String)="hongguo-"+version+".apk"
    data class Entry(val version:String,val packageName:String,val versionCode:Long,val size:Long,
                     val sha256:String,val signerSha256:String) {
        val valid get()=tag(version)!=null && packageName==PACKAGE && versionCode==REFERENCE_CODE &&
            size in 1..MAX_BYTES && sha256==REFERENCE_SHA256 && digestPattern.matches(signerSha256)
    }
}
