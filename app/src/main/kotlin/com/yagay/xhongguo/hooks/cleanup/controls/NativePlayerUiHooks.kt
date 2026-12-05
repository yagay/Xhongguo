package com.yagay.xhongguo.hooks

/** Current SDK UI and reversible background flag. Media callbacks are
 * registered centrally by NativePlaybackHooks. */
internal class NativePlayerUiHooks(private val refreshPauseState:(String,Boolean?)->Unit) {
    fun install(classLoader:ClassLoader,registrar:NativeHookRegistrar) {
        val layer=NativeHookContract.load(classLoader,NativeHookContract.LAYER) ?: return
        val command=NativeHookContract.methods(layer,listOf(NativeHookContract.sig("execCommand","void",
            "com.ss.android.videoshop.command.IVideoLayerCommand"))).singleOrNull()
        if(command!=null)registrar.exact(command,"videoCmd","videoCmd") { chain ->
            val snapshot=FeatureFaultGuard.prepare("videoshop-owner-command") {
                val candidate=chain.thisObject ?: return@prepare null
                val engine=NativePlaybackSession.boundEngine(candidate) ?: return@prepare null
                val identity=NativePlaybackSession.identity(engine) ?: return@prepare null
                val cmd=chain.getArg(0) ?: return@prepare null
                val method=ContractResolver.method(cmd.javaClass,"getCommand","int") ?: return@prepare null
                val value=method.invoke(cmd) as? Int ?: return@prepare null
                identity to value
            }
            val result=chain.proceed()
            FeatureFaultGuard.run("videoshop-owner-command") {
                if(snapshot!=null && PlaybackDisplaySnapshot.valid(snapshot.first)) {
                    when(snapshot.second) {
                        208->refreshPauseState("command=208",true)
                        207,214->refreshPauseState("command=${snapshot.second}",false)
                    }
                }
            }
            result
        }
        val flag=NativeHookContract.methods(layer,listOf(NativeHookContract.sig("setCanPlayBackground","void","boolean"))).singleOrNull()
        if(flag!=null)registrar.exact(flag,"xhNativeVideoBackgroundPermission","xhNativeVideoBackgroundPermission") { chain ->
            val owner=chain.thisObject
            val value=chain.getArg(0) as? Boolean
            val result=chain.proceed()
            FeatureFaultGuard.run("native-background-flag-observe") {
                SystemMediaBridge.rememberOriginalBackgroundSetting(owner,value)
            }
            result
        }
    }
}
