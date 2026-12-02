package com.yagay.xhongguo.hooks

import java.lang.reflect.Method

/** Native wrapper speed contract. Resolve the complete set before installing
 * any mutating hook. Do not infer an obfuscated class from a similar signature. */
internal object NativeSpeedContract {
    private val universalKey=NativeContractRegistry.Key("native-wrapper-speed",Method::class.java)
    /** Both audited native wrapper families expose the same percent setter.
     * The original method maintains native rate state and hongguo_play_rate
     * reporting; use it instead of guessing an obfuscated controller. */
    fun universal(loader:ClassLoader):Method? {
        NativeContractRegistry.get(loader,universalKey)?.let { return it }
        val method=runCatching {
            val host=requireNotNull(NativeHostContractResolver.resolve(loader))
            NativeMethodRole.interfaceDispatch(host.wrapperInterface,"setPlaySpeed",Void.TYPE,Integer.TYPE)
            NativeMethodRole.concrete(host.wrapper,"setPlaySpeed",Void.TYPE,Integer.TYPE)
        }.getOrNull() ?: return null
        return NativeContractRegistry.put(loader,universalKey,method)
    }
}
