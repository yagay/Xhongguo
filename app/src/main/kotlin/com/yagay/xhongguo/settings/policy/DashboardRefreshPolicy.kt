package com.yagay.xhongguo

/** Only dashboard content affected by a preference/evidence change is rebuilt.
 * The settings renderer keeps its own fine-grained bindings. */
internal object DashboardRefreshPolicy {
    private val themeKeys=setOf("ui_theme","ui_density","ui_color","ui_custom_rgb")
    fun rebuild(tab:Int,keys:Set<String>,availability:Boolean):Boolean {
        if(tab==1)return false
        if("*" in keys || keys.any { it in themeKeys })return true
        return when(tab) {
            0->"master_on" in keys || availability
            2->availability
            else->false
        }
    }
}
