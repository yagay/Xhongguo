package com.yagay.xhongguo.hooks

/** All audio policy values are published together; callback readers never see a half-applied setting. */
internal data class AudioRuntimeConfig(
    val enabled:Boolean=false,val pauseFocus:Boolean=true,val pauseCall:Boolean=true,
    val autoResume:Boolean=false,val resumeCalls:Boolean=true,val pauseDuck:Boolean=false,
    val externalEnabled:Boolean=false,val resumeExternal:Boolean=true,val externalResumeDelayMs:Long=1000L
) {
    fun disabled()=copy(enabled=false,externalEnabled=false)
    companion object {
        fun resolve(active:Boolean,primary:Boolean,focus:Boolean,calls:Boolean,resume:Boolean,
                    callResume:Boolean,duck:Boolean,external:Boolean,externalResume:Boolean,delay:Int):AudioRuntimeConfig {
            val enabled=active && primary && (focus || calls || external)
            return AudioRuntimeConfig(enabled,focus,calls,resume,callResume,duck,enabled && external,
                externalResume,com.yagay.xhongguo.SettingsRegistry.normalizeInt(
                    com.yagay.xhongguo.SettingsRegistry.EXTERNAL_RESUME_DELAY,delay).toLong())
        }
    }
}
