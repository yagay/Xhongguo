package com.yagay.xhongguo.ui

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Resource-independent components shared by the module and injected settings. */
internal class UiComponents(private val t:UiTheme) {
    fun toolbar(title:String,back:(()->Unit)?=null,action:View?=null):LinearLayout=t.row().apply {
        minimumHeight=t.dp(56)
        setPadding(t.dp(t.pagePadding),0,t.dp(t.pagePadding),0)
        if(back!=null)addView(iconButton("chevron-right","返回",back).apply { rotation=180f },LinearLayout.LayoutParams(t.dp(48),t.dp(48)).apply { marginEnd=t.dp(4) })
        addView(t.label(title,22,t.text,true),LinearLayout.LayoutParams(0,-2,1f))
        action?.let { addView(it,LinearLayout.LayoutParams(-2,-2)) }
    }
    fun iconButton(icon:String,label:String,click:()->Unit):View=UiIcon(t.context,icon,t.secondary,t.metrics.buttonIcon).apply {
        minimumWidth=t.dp(t.metrics.touchTarget);minimumHeight=t.dp(t.metrics.touchTarget)
        background=t.clickBackground(Color.TRANSPARENT,10)
        contentDescription=label;isFocusable=true;setOnClickListener { click() }
    }
    fun card(parent:LinearLayout):LinearLayout=t.column().apply {
        t.applyCardSurface(this)
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=t.dp(t.cardGap) })
    }
    fun divider(parent:LinearLayout,subtle:Boolean=false) {
        if(parent.childCount>0)parent.addView(View(t.context).apply { setBackgroundColor(if(parent is SettingsSectionRenderer.Body)parent.lineColor else if((parent.background as? android.graphics.drawable.ColorDrawable)?.color==t.expandedBodyColor)t.expandedDividerColor else if(subtle)t.separatorColor else t.outline) },
            LinearLayout.LayoutParams(-1,t.dp(1)).apply { marginStart=t.dp(12);marginEnd=t.dp(12) })
    }
    fun arrow(kind:String="chevron-right",selected:Boolean=false)=UiIcon(t.context,kind,if(selected)t.expandedTitleColor else t.secondary).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun listRow(compact:Boolean=false,nested:Boolean=false,interactive:Boolean=true,stacked:Boolean=false):LinearLayout=t.row().apply {
        if(stacked) { orientation=LinearLayout.VERTICAL;gravity=Gravity.START }
        minimumHeight=t.dp(if(compact)t.metrics.compactRowHeight else t.settingsHeight)
        setPaddingRelative(t.dp(t.metrics.horizontalInset+(if(nested)t.metrics.nestedInset else 0)),t.dp(if(compact)t.metrics.compactVertical else t.metrics.rowVertical),t.dp(t.metrics.horizontalInset),t.dp(if(compact)t.metrics.compactVertical else t.metrics.rowVertical))
        if(interactive) { background=t.rowBackground();isFocusable=true }
    }
    fun labels(title:String,summary:String="",bold:Boolean=false,tint:Int=t.text,summaryTint:Int=t.secondary):LinearLayout=t.column().apply {
        addView(t.label(title,t.metrics.rowText,tint,bold))
        if(summary.isNotBlank())addView(t.label(summary,t.metrics.bodyText,summaryTint).apply { setPadding(0,t.dp(2),0,0) })
    }
    fun settingRow(role:SettingsRowPolicy.Role,nested:Boolean,stacked:Boolean)=
        listRow(compact=role!=SettingsRowPolicy.Role.MASTER && role!=SettingsRowPolicy.Role.COMPLEX,nested=nested,stacked=stacked)
    fun settingValue()=t.label("",t.metrics.valueText,t.secondary).apply {
        gravity=Gravity.END or Gravity.CENTER_VERTICAL
        setPaddingRelative(t.dp(4),t.dp(3),t.dp(2),t.dp(3))
    }
    fun symbol(icon:String,tint:Int=t.secondary)=UiIcon(t.context,icon,tint).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun addSymbol(row:LinearLayout,icon:String,tint:Int=t.secondary) {
        row.addView(symbol(icon,tint),LinearLayout.LayoutParams(t.dp(t.metrics.iconSize),t.dp(t.metrics.iconSize)).apply { marginEnd=t.dp(t.metrics.iconGap) })
    }
    fun actionRow(title:String,summary:String="",icon:String?=null,value:String="",danger:Boolean=false,click:(()->Unit)?=null):LinearLayout=listRow(interactive=click!=null).apply {
        if(icon!=null)addSymbol(this,icon,if(danger)t.danger else t.secondary)
        addView(labels(title,summary,click!=null,if(danger)t.danger else t.text),LinearLayout.LayoutParams(0,-2,1f))
        if(value.isNotBlank())addView(t.label(value,12,t.secondary).apply { maxWidth=t.dp(116) })
        if(click!=null) {
            addView(arrow(),LinearLayout.LayoutParams(t.dp(20),t.dp(20)).apply { marginStart=t.dp(6) })
            setOnClickListener { click() }
        }
    }
    private fun categoryRow(title:String,summary:String,icon:String,count:TextView?,expanded:Boolean?,click:()->Unit):LinearLayout=listRow().apply {
        val selected=expanded==true
        if(expanded!=null)background=t.groupBackground(selected)
        if(summary.isBlank())minimumHeight=t.dp(t.metrics.groupHeight)
        addSymbol(this,icon,if(selected)t.expandedTitleColor else t.secondary)
        addView(labels(title,summary,true,if(selected)t.expandedTitleColor else t.text,if(selected)t.expandedSummaryColor else t.secondary),LinearLayout.LayoutParams(0,-2,1f))
        count?.let { addView(it) }
        addView(arrow(when(expanded){true->"chevron-up";false->"chevron-down";null->"chevron-right"},selected),
            LinearLayout.LayoutParams(t.dp(t.metrics.arrowSize),t.dp(t.metrics.arrowSize)).apply { marginStart=t.dp(6) })
        if(expanded!=null)stateDescription=if(selected)"已展开" else "已收起"
        setOnClickListener { click() }
    }
    /** A continuous region inside its existing card, not an independent surface.
     * Only the parent card has a border and rounded clipping. */
    fun expandedBody(parent:LinearLayout,startInset:Int=t.metrics.expandedInset,endInset:Int=4,verticalInset:Int=0):LinearLayout=t.column().apply {
        setBackgroundColor(t.expandedBodyColor)
        setPaddingRelative(t.dp(startInset),t.dp(verticalInset),t.dp(endInset),t.dp(verticalInset))
        parent.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    /** Compact, trailing-aligned inline actions; no separate card or outline.
     * Large text uses equal flexible widths so all three remain reachable. */
    fun bulkActions(onClick:(SettingsBulkSelection.Action)->Unit):Pair<LinearLayout,Map<SettingsBulkSelection.Action,TextView>> {
        val row=t.row().apply {
            gravity=Gravity.END or Gravity.CENTER_VERTICAL
            setPaddingRelative(t.dp(t.metrics.bulkPadding),0,t.dp(t.metrics.bulkPadding),0)
        }
        val buttons=linkedMapOf<SettingsBulkSelection.Action,TextView>()
        for(action in SettingsBulkSelection.Action.entries) {
            val button=t.textAction(action.label,t.expandedTitleColor) { onClick(action) }
            buttons[action]=button
            row.addView(button,LinearLayout.LayoutParams(if(t.metricsStacked)0 else -2,-2,if(t.metricsStacked)1f else 0f).apply {
                if(action!=SettingsBulkSelection.Action.ALL)marginStart=t.dp(t.metrics.bulkGap)
            })
        }
        return row to buttons
    }
    fun groupRow(title:String,icon:String,expanded:Boolean,count:TextView?,summary:String="",click:()->Unit)=
        categoryRow(title,summary,icon,count,expanded,click)
    fun navigationRow(title:String,summary:String,icon:String,count:TextView?=null,click:()->Unit)=
        categoryRow(title,summary,icon,count,null,click)
}
