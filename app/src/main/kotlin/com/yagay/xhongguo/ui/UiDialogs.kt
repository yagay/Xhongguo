package com.yagay.xhongguo.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.AbsListView
import android.widget.TextView

/** Platform dialogs are safe inside the host process. Apply module palette after creation. */
internal object UiDialogs {
    fun style(dialog:AlertDialog,t:UiTheme):AlertDialog {
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(t.card(20),t.dp(12),t.dp(6),t.dp(12),t.dp(6)))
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
