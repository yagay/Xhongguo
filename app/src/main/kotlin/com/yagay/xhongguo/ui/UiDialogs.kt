package com.yagay.xhongguo.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.AbsListView
import android.widget.TextView

/** Platform dialogs are safe inside the host process. Apply module palette after creation. */
internal object UiDialogs {
    fun content(t:UiTheme):android.widget.LinearLayout=t.column().apply {
        setPadding(t.dp(t.metrics.dialogInset),t.dp(t.metrics.rowVertical),t.dp(t.metrics.dialogInset),t.dp(t.metrics.rowVertical))
    }
    fun scrollable(t:UiTheme,body:android.view.View)=android.widget.ScrollView(t.context).apply {
        isFillViewport=false
        addView(body,android.widget.FrameLayout.LayoutParams(-1,-2))
    }
    fun style(dialog:AlertDialog,t:UiTheme):AlertDialog {
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(t.card(t.metrics.dialogRadius),t.dp(t.metrics.horizontalInset),t.dp(t.metrics.cardGap),t.dp(t.metrics.horizontalInset),t.dp(t.metrics.cardGap)))
        for(which in intArrayOf(AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL)) {
            dialog.getButton(which)?.setTextColor(if(which==AlertDialog.BUTTON_POSITIVE)t.accent else t.secondary)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(t.text)
        val list=dialog.listView
        list?.setBackgroundColor(t.surface)
        list?.setSelector(t.rowBackground())
        list?.divider=null
        list?.dividerHeight=0
        return dialog
    }
    fun show(builder:AlertDialog.Builder,t:UiTheme):AlertDialog=style(builder.show(),t)
}
internal fun AlertDialog.Builder.showStyled(theme:UiTheme):AlertDialog=UiDialogs.show(this,theme)
