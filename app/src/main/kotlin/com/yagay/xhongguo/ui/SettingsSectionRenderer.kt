package com.yagay.xhongguo.ui

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** A real subsection within a continuous parent card. No stroke or additional expansion state. */
internal class SettingsSectionRenderer(private val theme:UiTheme) {
    class Body(context:Context,val lineColor:Int):LinearLayout(context)
    data class Section(val container:LinearLayout,val body:Body)
    fun create(parent:LinearLayout,title:String,icon:String?=null,expanded:Boolean=true):Section {
        val colors=theme.subsectionColors(expanded)
        val outer=theme.column().apply {
            setPaddingRelative(theme.dp(theme.metrics.subsectionInset),theme.dp(theme.metrics.subsectionGap),theme.dp(theme.metrics.subsectionInset),0)
        }
        val heading=theme.row().apply {
            setPaddingRelative(theme.dp(4),0,theme.dp(4),theme.dp(theme.metrics.subsectionTitleGap))
            if(icon!=null)addView(UiIcon(theme.context,icon,colors.title,16).apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(theme.dp(18),theme.dp(18)).apply { marginEnd=theme.dp(6) })
            addView(theme.label(title,theme.metrics.subsectionText,colors.title,true).apply {
                isAccessibilityHeading=true
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        outer.addView(heading)
        val body=Body(theme.context,colors.divider).apply {
            orientation=LinearLayout.VERTICAL
            background=theme.shape(colors.body,theme.metrics.subsectionRadius)
            clipToOutline=true
            setPadding(0,theme.dp(2),0,theme.dp(2))
        }
        outer.addView(body,LinearLayout.LayoutParams(-1,-2))
        parent.addView(outer,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=theme.dp(theme.metrics.subsectionGap) })
        return Section(outer,body)
    }
    companion object {
        fun lineVisible(parent:LinearLayout,container:View,master:Boolean):Boolean {
            val index=parent.indexOfChild(container)
            val previous=(index-1 downTo 0).map { parent.getChildAt(it) }.firstOrNull { it.visibility==View.VISIBLE }
            return previous!=null && (parent !is Body || previous.tag==SettingsRowPolicy.Role.MASTER || master)
        }
    }
}
