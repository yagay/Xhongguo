package com.yagay.xhongguo

/** One compatibility codec for the persisted three-boolean quality mode. */
internal object QualityModePolicy {
    val labels=listOf("官方默认","最高画质","流畅优先","最高画质·流畅优先")
    fun read(master:Boolean,highest:Boolean,smooth:Boolean,balanced:Boolean):Int =
        if(!master)0 else if(smooth)2 else if(highest && balanced)3 else if(highest)1 else 0
    fun values(mode:Int):Map<String,Boolean> {
        val m=mode.takeIf { it in 0..3 } ?: 0
        return mapOf("max_quality" to (m==1 || m==3),"quality_smooth" to (m==2),"quality_balanced" to (m==3))
    }
}
