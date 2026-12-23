package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.SettingsConsolidation
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.VideoMenuPolicy
import com.yagay.xhongguo.DanmakuMenuPolicy
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.SurfaceAllowlist

/** Selection rules independent of rendering and configured-count badges. */
internal object SettingsBulkSelection {
    const val MIN_ITEMS=3
    enum class Action(val label:String) { ALL("全选"), NONE("全不选"), INVERT("反选") }
    data class Selection(val key:String,val mode:Int)
    fun candidates(page:SettingsCatalog.Page,items:List<SettingsSchema.Item>):List<SettingsSchema.Item> {
        if(page !in setOf(SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.CONTROLS,SettingsCatalog.Page.MENUS,SettingsCatalog.Page.ADS))return emptyList()
        return items.filter { item ->
            val key=item.key
            item.page==page && !SettingsGroups.isGroupMaster(item,items) &&
                key !in SettingsCatalog.progressKeys && key !in SettingsConsolidation.aliases &&
                key!=DanmakuMenuPolicy.DISABLE && key!=AdCleanupPolicy.Category.LIVE.key && !SettingsGroups.independentNavigation(item) &&
                item.kind==SettingsSchema.Kind.SWITCH &&
                (key.startsWith(SurfaceAllowlist.PREFIX) || when(page) {
                    SettingsCatalog.Page.CONTENT -> key in PlayerControlPolicy.navigationKeys || key in MineMenuPolicy.shortcuts || key in MineMenuPolicy.drawer
                    SettingsCatalog.Page.CONTROLS -> key in PlayerControlPolicy.keys || com.yagay.xhongguo.HomeCategoryPolicy.isDynamic(key)
                    SettingsCatalog.Page.MENUS -> key in VideoMenuPolicy.keys || VideoMenuPolicy.isDynamic(key) || key in DanmakuMenuPolicy.keys
                    SettingsCatalog.Page.ADS -> key in AdCleanupPolicy.keys || key in AdCleanupPolicy.minePromotionKeys
                    else -> false
                })
        }
    }
    fun target(action:Action,mode:Int)=when(action) {
        Action.ALL -> 2
        Action.NONE -> 0
        Action.INVERT -> if(mode==0)2 else 0
    }
    fun enabled(action:Action,eligible:List<Selection>,saving:Boolean)=
        !saving && eligible.any { target(action,it.mode)!=it.mode }
    fun plan(action:Action,eligible:List<Selection>,saving:Boolean):Map<String,Int> =
        if(saving)emptyMap() else eligible.mapNotNull { item ->
            val next=target(action,item.mode)
            if(next==item.mode)null else item.key to next
        }.toMap()
}
