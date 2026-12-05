package com.yagay.xhongguo.ui

import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Business policy adapter; common library owns the generic presentation. */
internal class UiComponents(theme:UiTheme):CommonUiComponents(theme) {
    fun settingRow(role:SettingsRowPolicy.Role,nested:Boolean,stacked:Boolean)=
        listRow(compact=role!=SettingsRowPolicy.Role.MASTER && role!=SettingsRowPolicy.Role.COMPLEX,nested=nested,stacked=stacked)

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

}
