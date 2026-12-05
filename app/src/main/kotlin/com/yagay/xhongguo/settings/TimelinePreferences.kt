package com.yagay.xhongguo

/** Original settings keys retained wherever their semantics still apply. */
internal object TimelinePreferences {
    data class Spec(val key:String,val title:String,val summary:String,val values:IntRange,
        val default:Int,val unit:String="",val labels:List<String> = emptyList(),
        val choices:List<Int> = emptyList()) {
        val optionValues:List<Int> get()=if(choices.isNotEmpty())choices else if(labels.isNotEmpty())values.toList() else emptyList()
        fun normalize(value:Int):Int {
            val v=value.coerceIn(values.first,values.last)
            return if(key=="timeline_horizontal")positionValue(v) else v
        }
        fun label(value:Int):String { val v=normalize(value);return labels.getOrNull(optionValues.indexOf(v)) ?: "$v$unit" }
    }
    /** Preserve legacy 0..100 preferences while exposing only their three effective modes. */
    fun positionValue(value:Int):Int=when {
        value<35->0
        value>65->100
        else->50
    }
    val retired=setOf("timeline_thickness","timeline_thumb","timeline_height","timeline_touch","timeline_mode","timeline_margin","timeline_gap")
    val specs=listOf(
        Spec("timeline_horizontal","时间位置","优先左侧或右侧；自动选择需要调整较少的一端，空间不足时自动避让",0..100,100,labels=listOf("左侧","自动","右侧"),choices=listOf(0,50,100)),
        Spec("timeline_font","时间字体大小","横竖屏共用字号；同行显示按数字实际高度自动紧凑适配",6..10,10,"sp"),
        Spec("timeline_weight","字体粗细","时间文字字重",0..2,1,labels=listOf("细体","常规","粗体")),
        Spec("timeline_color","时间颜色","当前时间与总时长",0..3,0,labels=listOf("白色","黑色","浅灰色","浅黄色")),
        Spec("timeline_opacity","时间文字不透明度","仅影响时间文字",20..100,90,"%"),
        Spec("timeline_background","文字背景","0% 为透明",0..80,0,"%"),
        Spec("timeline_timing","显示时机","跟随原生进度条可见状态",0..2,0,labels=listOf("跟随原生进度条","仅播放时","仅暂停时"))
    )
    val keys=specs.map { it.key }.toSet()
    fun spec(key:String)=specs.first { it.key==key }
    fun valid(key:String,value:Int)=value in spec(key).values
    data class Appearance(val horizontal:Int,val font:Int,val weight:Int,val color:Int,val opacity:Int,
        val background:Int,val timing:Int)
    fun visible(timing:Int,playing:Boolean,trackVisible:Boolean=true)=trackVisible &&
        !(timing==1 && !playing || timing==2 && playing)
    fun read(get:(String,Int)->Int):Appearance {
        fun v(key:String):Int { val s=spec("timeline_"+key);return s.normalize(get(s.key,s.default)) }
        return Appearance(v("horizontal"),v("font"),v("weight"),v("color"),v("opacity"),v("background"),v("timing"))
    }
}
