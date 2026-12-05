package com.yagay.xhongguo.ui

/** Density changes spacing, not accessible target size or font scaling. */
internal data class UiMetrics(val pagePadding:Int,val cardGap:Int,val cardRadius:Int,val controlRadius:Int,
    val rowHeight:Int,val compactRowHeight:Int,val groupHeight:Int,val rowText:Int,val sectionText:Int,
    val horizontalInset:Int=12,val iconSize:Int=24,val touchTarget:Int=48,val bodyText:Int=12,
    val sectionGap:Int=12,val sectionBottom:Int=6,val rowVertical:Int=8,val compactVertical:Int=4,
    val buttonIcon:Int=20,val arrowSize:Int=20,val nestedInset:Int=12,val iconGap:Int=10,
    val dialogInset:Int=20,val dialogRadius:Int=20,val expandedInset:Int=8,
    val bulkText:Int=13,val bulkPadding:Int=8,val bulkGap:Int=2,
    val valueText:Int=13,val subsectionText:Int=13,val subsectionGap:Int=8,
    val subsectionInset:Int=4,val subsectionTitleGap:Int=5,val subsectionRadius:Int=10) {
    companion object {
        fun forDensity(compact:Boolean)=if(compact)UiMetrics(12,6,12,8,52,48,48,14,12,sectionGap=10,buttonIcon=18,compactVertical=0,rowVertical=4,subsectionGap=6,subsectionInset=3,subsectionRadius=8)
            else UiMetrics(16,8,16,10,56,48,56,15,13,sectionGap=14,compactVertical=0,rowVertical=6)
    }
}
