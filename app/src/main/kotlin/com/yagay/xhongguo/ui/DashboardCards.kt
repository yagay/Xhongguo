package com.yagay.xhongguo.ui

import android.view.View
import android.widget.LinearLayout
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State

/** Shared dashboard primitives; intentionally no host-specific resource lookups. */
internal class DashboardCards(val theme: UiTheme, private val hostContainer: LinearLayout) {
    private val t get() = theme
    private val ctx get() = t.context
    fun heading(text: String) { hostContainer.addView(t.sectionTitle(text)) }
    fun card(): LinearLayout = t.column().apply {
        background = t.card(); clipToOutline = true
        hostContainer.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = t.dp(8) })
    }
    fun hero(): LinearLayout = t.column().apply {
        background = t.hero()
        setPadding(t.dp(18), t.dp(18), t.dp(18), t.dp(18))
        hostContainer.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    fun clientHeader(group: LinearLayout, name: String, status: String, tint: Int) {
        val row = t.row().apply {
            setPadding(t.dp(14), t.dp(14), t.dp(14), t.dp(8))
            val icon = UiIcon(ctx, "play", t.accent).apply { background = t.shape(t.accentSoft, 12) }
            addView(icon, LinearLayout.LayoutParams(t.dp(38), t.dp(38)).apply { marginEnd = t.dp(10) })
            addView(t.label(name, 17, t.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(t.pill(status, tint))
        }
        group.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    private fun divider(group: LinearLayout) {
        if (group.childCount == 0) return
        group.addView(View(ctx).apply { setBackgroundColor(t.outline) },
            LinearLayout.LayoutParams(-1, t.dp(1)).apply { marginStart = t.dp(14); marginEnd = t.dp(14) })
    }
    fun line(group: LinearLayout, name: String, desc: String, icon: String, action: (() -> Unit)? = null) {
        divider(group)
        val row = t.row().apply {
            minimumHeight = t.dp(if (t.compact) 58 else 70)
            setPadding(t.dp(14), t.dp(10), t.dp(14), t.dp(10))
            val symbol = UiIcon(ctx, icon, t.accent).apply { background = t.shape(t.accentSoft, 12) }
            addView(symbol, LinearLayout.LayoutParams(t.dp(40), t.dp(40)).apply { marginEnd = t.dp(12) })
            val labels = t.column()
            labels.addView(t.label(name, 16, t.text, true))
            if (desc.isNotBlank()) labels.addView(t.label(desc, 12, t.secondary).apply { setPadding(0, t.dp(3), 0, 0) })
            addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            if (action != null) {
                addView(t.label("›", 24, t.secondary).apply { setPadding(t.dp(8), 0, 0, 0) })
                background = t.clickBackground(); isFocusable = true; setOnClickListener { action() }
            }
        }
        group.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    fun buttons(left: String, leftAction: () -> Unit, right: String, rightAction: () -> Unit, primary: Boolean = true) {
        val row = t.row()
        row.addView(t.button(left, primary, leftAction), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = t.dp(5) })
        row.addView(t.button(right, false, rightAction), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = t.dp(5) })
        hostContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = t.dp(10) })
    }
    fun counts(group: LinearLayout, counts: Map<State, Int>) {
        // Two columns keep four states readable even with increased font size.
        for (pair in listOf(listOf(State.READY, State.PARTIAL), listOf(State.UNSUPPORTED, State.UNKNOWN))) {
            val row = t.row()
            for (state in pair) {
                val (label, color) = when (state) {
                    State.READY -> "已注册" to t.success
                    State.PARTIAL -> "部分支持" to t.warning
                    State.UNSUPPORTED -> "不支持" to t.danger
                    else -> "待检测" to t.secondary
                }
                val tile = t.column().apply {
                    background = t.card(14, t.inset)
                    setPadding(t.dp(12), t.dp(10), t.dp(12), t.dp(10))
                    addView(t.label((counts[state] ?: 0).toString(), 23, color, true))
                    addView(t.label(label, 12, t.secondary))
                }
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = t.dp(4); marginEnd = t.dp(4)
                })
            }
            group.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(t.dp(8), t.dp(4), t.dp(8), t.dp(4))
            })
        }
    }
    fun evidence(group: LinearLayout, name: String, desc: String) {
        divider(group)
        val observed = desc.startsWith("已观察")
        val row = t.row().apply {
            minimumHeight = t.dp(if (t.compact) 52 else 60)
            setPadding(t.dp(14), t.dp(9), t.dp(14), t.dp(9))
            addView(View(ctx).apply { background = t.shape(if (observed) t.success else t.secondary, 50) },
                LinearLayout.LayoutParams(t.dp(8), t.dp(8)).apply { marginEnd = t.dp(10) })
            val labels = t.column()
            labels.addView(t.label(name, 15, t.text, true))
            labels.addView(t.label(desc, 12, t.secondary))
            addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        }
        group.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
}
