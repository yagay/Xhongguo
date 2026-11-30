package com.yagay.xhongguo.hooks

import java.lang.reflect.Method

/** Exact radio-mode bridge to the player's SDK option, independent of wrapper names. */
internal object NativeRadioModeContract {
    const val OPTION=480
    data class Match(val owner:String,val setter:String,val engine:String) {
        fun encode()=listOf(owner,setter,engine).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==3 && p.all { it.isNotBlank() && it.length<=512 })Match(p[0],p[1],p[2]) else null
            }
        }
    }
    private val key=NativeContractRegistry.Key("radio-mode",Method::class.java)

    // The DEX reader separately validates the field and method operands.
    fun exactBody(registers:Int,ins:Int,words:IntArray):Boolean = registers==4 && ins==2 && words.size==10 &&
        words[0]==0x2054 && words[2]==0x0038 && words[3]==7 && words[4]==0x0113 && words[5]==OPTION &&
        words[6]==0x306e && words[8]==0x0310 && words[9]==0x000e

    fun accept(loader:ClassLoader,m:Match):Boolean=runCatching {
        val host=requireNotNull(NativeHostContractResolver.resolve(loader))
        require(host.wrapper.name==m.owner && host.engine.name==m.engine)
        val method=NativeMethodRole.concrete(host.wrapper,m.setter,Void.TYPE,java.lang.Boolean.TYPE)
        NativeMethodRole.interfaceDispatch(host.wrapperInterface,m.setter,Void.TYPE,java.lang.Boolean.TYPE)
        NativeContractRegistry.put(loader,key,method)
        true
    }.getOrDefault(false)

    fun resolve(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
}
