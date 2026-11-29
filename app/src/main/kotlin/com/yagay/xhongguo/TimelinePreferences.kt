package com.yagay.xhongguo

/** Shared settings schema, validation, defaults and runtime appearance. */
internal object TimelinePreferences {
    data class Spec(val key:String,val title:String,val summary:String,val values:IntRange,
        val default:Int,val unit:String="",val labels:List<String> = emptyList()) {
        fun normalize(value:Int)=value.coerceIn(values.first,values.last)
        fun label(value:Int):String {
            val v=normalize(value)
            return labels.getOrNull(v-values.first) ?: "$v$unit"
        }
    }
    val specs=listOf(
        Spec("timeline_font","时间字体大小","两个页面共用字号；受共同安全高度限制，不单独缩放",9..18,11,"sp"),
        Spec("timeline_weight","字体粗细","时间文字字重",0..2,1,labels=listOf("细体","常规","粗体")),
        Spec("timeline_color","时间颜色","左右时间的文字颜色",0..3,0,labels=listOf("白色","黑色","浅灰色","浅黄色")),
        Spec("timeline_opacity","时间文字不透明度","仅影响时间文字",20..100,90,"%"),
        Spec("timeline_background","文字背景","时间文字背后的黑色底；0% 为透明",0..80,0,"%"),
        Spec("timeline_thickness","进度条粗细","已播放和未播放轨道的线宽",1..5,2,"dp"),
        Spec("timeline_thumb","滑块大小","两个页面共用滑块直径；超出安全高度时统一限制",3..14,6,"dp"),
        Spec("timeline_height","最大行高（自动适配）","仅限制原生进度区内的高度；不会移动其他控件",18..36,24,"dp"),
        Spec("timeline_margin","左右边距","进度行两侧留白",4..24,14,"dp"),
        Spec("timeline_gap","文字与进度条间距","文字和轨道之间最小距离",2..16,8,"dp"),
        Spec("timeline_touch","拖动触摸范围","横向扩展，限制在进度行内且不覆盖时间",0..12,4,"dp"),
        Spec("timeline_timing","显示时机","不满足条件时恢复官方进度条",0..2,0,labels=listOf("跟随原生进度条","仅播放时","仅暂停时"))
    )
    val keys=specs.map { it.key }.toSet()
    fun spec(key:String)=specs.first { it.key==key }
    fun valid(key:String,value:Int)=value in spec(key).values
    data class Appearance(val font:Int,val weight:Int,val color:Int,val opacity:Int,val background:Int,
        val thickness:Int,val thumb:Int,val height:Int,val margin:Int,val gap:Int,val touch:Int,val timing:Int)
    fun read(get:(String,Int)->Int):Appearance {
        fun v(key:String):Int { val s=spec("timeline_"+key);return s.normalize(get(s.key,s.default)) }
        return Appearance(v("font"),v("weight"),v("color"),v("opacity"),v("background"),v("thickness"),
            v("thumb"),v("height"),v("margin"),v("gap"),v("touch"),v("timing"))
    }
}
