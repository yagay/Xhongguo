package com.yagay.xhongguo

/** New allow selections never reuse, overwrite or invert a stored hide preference. */
internal object SurfaceAllowlist {
    const val PREFIX="display_allow_"
    enum class Region(val mode:String,val title:String) {
        VIDEO(VideoMenuPolicy.ALLOWLIST,"播放器长按菜单"),
        BOTTOM("bottom_navigation_allowlist_mode","底部导航"),
        RIGHT("player_control_right_allowlist_mode","播放器右侧控件"),
        SHORTCUTS("mine_shortcuts_allowlist_mode","我的快捷入口"),
        DRAWER("mine_drawer_allowlist_mode","我的右侧菜单"),
        TOP("player_control_home_top_allowlist_mode","首页顶部分类"),
        EXTRAS("player_control_extras_allowlist_mode","视频标签及推广入口")
    }
    val modes=Region.entries.map(Region::mode).toSet()
    val extras=setOf(PlayerControlPolicy.Item.TAGS,PlayerControlPolicy.Item.PREMIERE,
        PlayerControlPolicy.Item.GUIDE_BUBBLES,PlayerControlPolicy.Item.SAME_PRODUCT_HOTSPOTS)
    val bottom=PlayerControlPolicy.options.filter { it.item in setOf(PlayerControlPolicy.Item.HOME_NAV,
        PlayerControlPolicy.Item.THEATER_NAV,PlayerControlPolicy.Item.MINE_NAV) }.map { it.key }.toSet()
    private val extraKeys=PlayerControlPolicy.options.filter { it.item in extras }.map { it.key }.toSet()
    fun key(base:String)=PREFIX+base
    fun legacy(key:String)=key.removePrefix(PREFIX)
    fun region(key:String):Region? {
        if(!key.startsWith(PREFIX))return Region.entries.firstOrNull { it.mode==key }
        val base=legacy(key)
        return when {
            VideoMenuPolicy.isDynamic(base) || base in VideoMenuPolicy.keys && VideoMenuPolicy.protectedAllowlist.none { VideoMenuPolicy.key(it)==base } -> Region.VIDEO
            base in bottom -> Region.BOTTOM
            base in PlayerControlPolicy.rightKeys -> Region.RIGHT
            base in extraKeys -> Region.EXTRAS
            base in HomeCategoryPolicy.keys || HomeCategoryPolicy.isDynamic(base) -> Region.TOP
            base in MineMenuPolicy.shortcuts && base !in AdCleanupPolicy.minePromotionKeys || MineMenuPolicy.isShortcutKey(base) -> Region.SHORTCUTS
            base in MineMenuPolicy.legacyDrawer || MineMenuPolicy.isDynamicKey(base) -> Region.DRAWER
            else -> null
        }
    }
    fun choices(bases:Iterable<String>)=bases.map(::key).filter { region(it)!=null }.toSet()
    fun hide(id:String?,selected:Set<String>,allowlist:Boolean,protected:Boolean=false):Boolean =
        !protected && if(allowlist) id==null || id !in selected else id!=null && id in selected
}
