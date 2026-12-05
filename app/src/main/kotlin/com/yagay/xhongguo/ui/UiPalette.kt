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
    /** Full-width accordion surfaces; colors stay independent of the selected palette. */
    data class ExpandedColors(val header:Int,val body:Int,val title:Int,val summary:Int)
    fun expandedColors(surface:Int,accent:Int,secondary:Int):ExpandedColors {
        fun mix(a:Int,b:Int,f:Float):Int {
            fun channel(shift:Int)=(((a shr shift and 255)*(1-f)+(b shr shift and 255)*f).toInt() shl shift)
            return channel(16) or channel(8) or channel(0)
        }
        fun readableOn(color:Int,background:Int):Int {
            val target=foreground(background)
            var c=color and 0xFFFFFF
            for(step in 0..32) {
                if(contrast(c,background)>=4.5)return c
                c=mix(color,target,(step+1).coerceAtMost(32)/32f)
            }
            return target
        }
        val header=mix(surface,accent,.24f)
        val body=mix(surface,accent,.10f)
        return ExpandedColors(header,body,readableOn(accent,header),readableOn(secondary,header))
    }
    data class SubsectionColors(val body:Int,val title:Int,val divider:Int)
    /** Use a neutral tonal step, so even custom black/white accents retain a visible section. */
    fun subsectionColors(parent:Int,accent:Int,text:Int):SubsectionColors {
        fun mix(a:Int,b:Int,f:Float):Int {
            fun channel(s:Int)=(((a shr s and 255)*(1-f)+(b shr s and 255)*f).toInt() shl s)
            return channel(16) or channel(8) or channel(0)
        }
        val body=mix(parent,text,.065f)
        val title=if(contrast(accent,parent)>=4.5)accent else {
            var candidate=accent
            for(i in 1..32) {
                candidate=mix(accent,text,i/32f)
                if(contrast(candidate,parent)>=4.5)break
            }
            if(contrast(candidate,parent)>=4.5)candidate else foreground(parent)
        }
        return SubsectionColors(0xFF000000.toInt() or body,0xFF000000.toInt() or title,0xFF000000.toInt() or mix(body,text,.12f))
    }
    fun foreground(rgb:Int):Int=if(contrast(rgb,0xFFFFFF)>=contrast(rgb,0))0xFFFFFF else 0
}
