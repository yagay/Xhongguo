package com.yagay.xhongguo.ui

/** Stable IDs: old 0=gold and 1=system retain their meanings. RGB is 24-bit. */
internal object UiPalette {
    const val DEFAULT=2
    const val CUSTOM=7
    const val DEFAULT_RGB=0x287C68
    data class Choice(val id:Int,val name:String,val light:Int,val dark:Int)
    val choices=listOf(
        Choice(0,"琥珀金",0x946018,0xE9BC74),
        Choice(1,"系统动态取色",0x287C68,0x80CFB5),
        Choice(2,"青松绿",0x287C68,0x80CFB5),
        Choice(3,"雾霾蓝",0x426DA9,0xA0BFF0),
        Choice(4,"莫兰迪紫",0x7862A3,0xC7B0EE),
        Choice(5,"珊瑚红",0xC05A55,0xFFA8A0),
        Choice(6,"石墨灰",0x485460,0xBCC7D2),
        Choice(7,"自定义颜色",DEFAULT_RGB,0x80CFB5)
    )
    fun choice(id:Int)=choices.firstOrNull { it.id==id } ?: choices[DEFAULT]
    fun parse(value:String):Int? {
        val text=value.trim().removePrefix("#")
        return text.takeIf { it.length==6 && it.all { c->c in '0'..'9' || c.lowercaseChar() in 'a'..'f' } }?.toIntOrNull(16)
    }
    private fun luminance(rgb:Int):Double {
        fun linear(n:Int):Double { val x=n/255.0;return if(x<=.04045)x/12.92 else Math.pow((x+.055)/1.055,2.4) }
        return .2126*linear(rgb shr 16 and 255)+.7152*linear(rgb shr 8 and 255)+.0722*linear(rgb and 255)
    }
    fun contrast(a:Int,b:Int):Double {
        val x=luminance(a);val y=luminance(b)
        return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
    }
    fun readable(rgb:Int,dark:Boolean):Int {
        val bg=if(dark)0x15191F else 0xFFFFFF
        var c=rgb and 0xFFFFFF
        val target=if(dark)255 else 0
        repeat(32) {
            if(contrast(c,bg)>=4.5)return c
            fun move(x:Int)=if(x==target)x else if(dark)minOf(255,x+8) else maxOf(0,x-8)
            c=(move(c shr 16 and 255) shl 16) or (move(c shr 8 and 255) shl 8) or move(c and 255)
        }
        return c
    }
    /** Keep a white switch thumb distinguishable even with very light custom accents. */
    fun switchTrack(rgb:Int):Int {
        var c=rgb and 0xFFFFFF
        while(contrast(c,0xFFFFFF)<3.0) {
            fun lower(n:Int)=maxOf(0,n-8)
            c=(lower(c shr 16 and 255) shl 16) or (lower(c shr 8 and 255) shl 8) or lower(c and 255)
        }
        return 0xFF000000.toInt() or c
    }
    fun foreground(rgb:Int):Int=if(contrast(rgb,0xFFFFFF)>=contrast(rgb,0))0xFFFFFF else 0
}
