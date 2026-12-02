package com.yagay.xhongguo.ui

/** Density changes spacing, not accessible target size or font scaling. */
internal data class UiMetrics(val pagePadding:Int,val cardGap:Int,val cardRadius:Int,val controlRadius:Int,
    val rowHeight:Int,val compactRowHeight:Int,val groupHeight:Int,val rowText:Int,val sectionText:Int,
    val horizontalInset:Int=12,val iconSize:Int=24,val touchTarget:Int=48,val bodyText:Int=12) {
    companion object {
        fun forDensity(compact:Boolean)=if(compact)UiMetrics(12,8,12,8,52,48,52,14,12)
            else UiMetrics(16,12,16,10,60,52,56,15,13)
    }
}
