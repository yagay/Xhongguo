package com.yagay.xhongguo

/** Original settings keys retained wherever their semantics still apply. */
internal object TimelinePreferences {
    data class Spec(val key:String,val title:String,val summary:String,val values:IntRange,
        val default:Int,val unit:String="",val labels:List<String> = emptyList()) {
        fun normalize(value:Int)=value.coerceIn(values.first,values.last)
        fun label(value:Int):String { val v=normalize(value);return labels.getOrNull(v-values.first) ?: "$v$unit" }
    }
    val retired=setOf("timeline_thickness","timeline_thumb","timeline_height","timeline_touch")
    val specs=listOf(
        Spec("timeline_mode","时间布局","自动预留原生轨道两端空间；仅文字模式只使用原生已有空白，不改变轨道",0..1,0,labels=listOf("自动原生同行","仅独立文字")),
        Spec("timeline_horizontal","横向位置偏好","偏左或偏右；居中时选择可用空间较多的一端，保持原生轨道连续",0..100,100,"%"),
        Spec("timeline_font","时间字体大小","横竖屏共用字号；同行显示按数字实际高度自动紧凑适配",9..18,11,"sp"),
        Spec("timeline_weight","字体粗细","时间文字字重",0..2,1,labels=listOf("细体","常规","粗体")),
        Spec("timeline_color","时间颜色","当前时间与总时长",0..3,0,labels=listOf("白色","黑色","浅灰色","浅黄色")),
        Spec("timeline_opacity","时间文字不透明度","仅影响时间文字",20..100,90,"%"),
        Spec("timeline_background","文字背景","0% 为透明",0..80,0,"%"),
        Spec("timeline_margin","左右安全边距","文字离原生进度条边缘的距离",4..24,14,"dp"),
        Spec("timeline_gap","文字与进度条间距","时间与原生轨道及滑块的安全距离",2..16,8,"dp"),
        Spec("timeline_timing","显示时机","跟随原生进度条可见状态",0..2,0,labels=listOf("跟随原生进度条","仅播放时","仅暂停时"))
    )
    val keys=specs.map { it.key }.toSet()
    fun spec(key:String)=specs.first { it.key==key }
    fun valid(key:String,value:Int)=value in spec(key).values
    data class Appearance(val mode:Int,val horizontal:Int,val font:Int,val weight:Int,val color:Int,val opacity:Int,
        val background:Int,val margin:Int,val gap:Int,val timing:Int)
    fun read(get:(String,Int)->Int):Appearance {
        fun v(key:String):Int { val s=spec("timeline_"+key);return s.normalize(get(s.key,s.default)) }
        return Appearance(v("mode"),v("horizontal"),v("font"),v("weight"),v("color"),v("opacity"),
            v("background"),v("margin"),v("gap"),v("timing"))
    }
}
