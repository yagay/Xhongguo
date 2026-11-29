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
        background=t.card();clipToOutline=true
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=t.dp(t.cardGap) })
    }
    fun divider(parent:LinearLayout) {
        if(parent.childCount>0)parent.addView(View(t.context).apply { setBackgroundColor(t.outline) },
            LinearLayout.LayoutParams(-1,t.dp(1)).apply { marginStart=t.dp(12);marginEnd=t.dp(12) })
    }
    fun arrow(kind:String="chevron-right",selected:Boolean=false)=UiIcon(t.context,kind,if(selected)t.accent else t.secondary).apply {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun navigationRow(title:String,summary:String,icon:String,count:TextView?=null,click:()->Unit):LinearLayout=t.row().apply {
        minimumHeight=t.dp(if(t.compact)56 else 64)
        setPadding(t.dp(12),t.dp(6),t.dp(10),t.dp(6))
        background=t.clickBackground(t.surface,t.controlRadius);isFocusable=true
        addView(UiIcon(t.context,icon,t.secondary),LinearLayout.LayoutParams(t.dp(28),t.dp(28)).apply { marginEnd=t.dp(8) })
        val labels=t.column()
        labels.addView(t.label(title,if(t.compact)16 else 17,t.text,true))
        if(summary.isNotBlank())labels.addView(t.label(summary,12,t.secondary))
        addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        count?.let { addView(it) }
        addView(arrow(),LinearLayout.LayoutParams(t.dp(22),t.dp(22)).apply { marginStart=t.dp(4) })
        setOnClickListener { click() }
    }
}
