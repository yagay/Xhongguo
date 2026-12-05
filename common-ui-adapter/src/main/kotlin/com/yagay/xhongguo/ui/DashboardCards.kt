package com.yagay.xhongguo.ui
import android.widget.LinearLayout
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State

/** App-specific status count mapping; all common dashboard geometry is inherited. */
internal class DashboardCards(theme:UiTheme,hostContainer:LinearLayout):CommonDashboardCards(theme,hostContainer){
    private val t get()=theme
    fun counts(group: LinearLayout, counts: Map<State, Int>) {
        for(pair in listOf(State.READY,State.PARTIAL,State.UNSUPPORTED,State.UNKNOWN).chunked(if(t.metricsStacked)1 else 2)) {
            val row=t.row()
            for(state in pair) {
                val (label,color)=when(state) {
                    State.READY -> "已注册" to t.success
                    State.PARTIAL -> "部分支持" to t.warning
                    State.UNSUPPORTED -> "不支持" to t.danger
                    else -> "待检测" to t.secondary
                }
                val tile=t.row().apply {
                    setPadding(t.dp(12),t.dp(6),t.dp(12),t.dp(6))
                    addView(t.label(label,12,t.secondary),LinearLayout.LayoutParams(0,-2,1f))
                    addView(t.label((counts[state] ?: 0).toString(),16,color,true))
                }
                row.addView(tile,LinearLayout.LayoutParams(0,-2,1f))
            }
            group.addView(row,LinearLayout.LayoutParams(-1,-2))
        }
    }

}
