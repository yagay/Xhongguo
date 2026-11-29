package com.yagay.xhongguo.hooks

/** Registration evidence, deliberately independent of runtime effect. */
internal object NativeContractRegistry {
    enum class State { DISCOVERED, REGISTERED, FAILED }
    private val entries=LinkedHashMap<Pair<String,String>,State>()
    @Synchronized fun mark(id:String,signature:String,state:State) {
        val key=id to signature
        if(key in entries || entries.size<4096)entries[key]=state
    }
    @Synchronized fun summary():String=State.entries.joinToString(",") { state->
        state.name+"="+entries.values.count { it==state }
    }
}
