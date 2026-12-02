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
    fun iconButton(icon:String,label:String,click:()->Unit):View=UiIcon(t.context,icon,t.secondary).apply {
        minimumWidth=t.dp(48);minimumHeight=t.dp(48)
        background=t.clickBackground(Color.TRANSPARENT,10)
        contentDescription=label;isFocusable=true;setOnClickListener { click() }
    }
    fun card(parent:LinearLayout):LinearLayout=t.column().apply {
        t.applyCardSurface(this)
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=t.dp(t.cardGap) })
    }
    fun divider(parent:LinearLayout,subtle:Boolean=false) {
        if(parent.childCount>0)parent.addView(View(t.context).apply { setBackgroundColor(if(subtle)t.separatorColor else t.outline) },
            LinearLayout.LayoutParams(-1,t.dp(1)).apply { marginStart=t.dp(12);marginEnd=t.dp(12) })
    }
    fun arrow(kind:String="chevron-right",selected:Boolean=false)=UiIcon(t.context,kind,if(selected)t.accent else t.secondary).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun listRow(compact:Boolean=false,nested:Boolean=false,interactive:Boolean=true,stacked:Boolean=false):LinearLayout=t.row().apply {
        if(stacked) { orientation=LinearLayout.VERTICAL;gravity=Gravity.START }
        minimumHeight=t.dp(if(compact)t.metrics.compactRowHeight else t.settingsHeight)
        setPaddingRelative(t.dp(t.metrics.horizontalInset+(if(nested)12 else 0)),t.dp(if(compact)4 else 8),t.dp(t.metrics.horizontalInset),t.dp(if(compact)4 else 8))
        if(interactive) { background=t.rowBackground();isFocusable=true }
    }
    fun labels(title:String,summary:String="",bold:Boolean=false,tint:Int=t.text):LinearLayout=t.column().apply {
        addView(t.label(title,t.metrics.rowText,tint,bold))
        if(summary.isNotBlank())addView(t.label(summary,t.metrics.bodyText,t.secondary).apply { setPadding(0,t.dp(2),0,0) })
    }
    fun symbol(icon:String,tint:Int=t.secondary)=UiIcon(t.context,icon,tint).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun addSymbol(row:LinearLayout,icon:String,tint:Int=t.secondary) {
        row.addView(symbol(icon,tint),LinearLayout.LayoutParams(t.dp(t.metrics.iconSize),t.dp(t.metrics.iconSize)).apply { marginEnd=t.dp(10) })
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
    fun groupRow(title:String,icon:String,expanded:Boolean,count:TextView?,click:()->Unit):LinearLayout=listRow(compact=true).apply {
        minimumHeight=t.dp(t.groupHeight);background=t.groupBackground(expanded)
        addSymbol(this,icon,if(expanded)t.accent else t.secondary)
        addView(t.label(title,t.metrics.rowText,if(expanded)t.accent else t.text,true),LinearLayout.LayoutParams(0,-2,1f))
        count?.let { addView(it) }
        addView(arrow(if(expanded)"chevron-up" else "chevron-down",expanded),LinearLayout.LayoutParams(t.dp(20),t.dp(20)).apply { marginStart=t.dp(6) })
        contentDescription=title+if(expanded)"，已展开" else "，已收起"
        setOnClickListener { click() }
    }
    fun navigationRow(title:String,summary:String,icon:String,count:TextView?=null,click:()->Unit):LinearLayout=listRow().apply {
        addSymbol(this,icon)
        addView(labels(title,summary,true),LinearLayout.LayoutParams(0,-2,1f))
        count?.let { addView(it) }
        addView(arrow(),LinearLayout.LayoutParams(t.dp(22),t.dp(22)).apply { marginStart=t.dp(4) })
        setOnClickListener { click() }
    }
}
