package com.yagay.xhongguo

/** APK classes24.dex DanmakuActionId enum. The display renderer is not touched. */
internal object DanmakuMenuPolicy {
    const val DISABLE="danmaku_click_menu_disable"
    val actions=linkedMapOf("DIGG" to "点赞","ADD_ONE" to "+1","REPLY" to "回复","VIEW_COMMENT" to "查看评论","DISLIKE" to "不喜欢","MORE" to "更多","DELETE" to "删除","CLOSE_DANMAKU" to "关闭弹幕")
    fun key(id:String)="danmaku_click_menu_hide_"+id.lowercase(java.util.Locale.ROOT)
    val options=listOf(DISABLE to "禁用弹幕点击菜单")+actions.map { (id,label)->key(id) to "隐藏菜单中的"+label }
    val keys=options.map { it.first }.toSet()
    fun hidden(read:(String)->Boolean)=actions.keys.filter { read(key(it)) }.toSet()
}
