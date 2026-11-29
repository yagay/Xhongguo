package com.yagay.xhongguo.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.FeatureAvailabilityRegistry
import com.yagay.xhongguo.FeatureAvailabilityPolicy
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.hooks.NativeTimelineRow
import com.yagay.xhongguo.hooks.PlaybackTimelineProvider

/** Shared native renderer: settings behavior and layouts cannot diverge between the two hosts. */
internal class SettingsSurface(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val write: (Map<String, Any>) -> Boolean,
    private val close: () -> Unit,
    private val standalone: Boolean,
    private val tools: () -> Unit,
    private val factory: ((Context) -> CompoundButton)? = null,
    private val statusNote: () -> String = { "" }
) {
    private val accordion = AccordionState()
    val page get() = accordion.page
    private var searching = false
    private var query = ""
    private var searchRefresh: (() -> Unit)? = null
    private var theme = UiTheme(activity, prefs)
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private lateinit var header: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val rows = linkedMapOf<String, View>()
    private val pageRows = linkedMapOf<SettingsCatalog.Page, View>()
    private val groupRows = linkedMapOf<String, View>()
    private val bindings = mutableListOf<() -> Unit>()
    private var boundKeys = emptySet<String>()
    private var updating = false
    private val history = activity.getSharedPreferences("ui_search_history", Context.MODE_PRIVATE)
    private val favorites = activity.getSharedPreferences("ui_favorites", Context.MODE_PRIVATE)
    private val pinned = linkedSetOf("system_media_playback").apply {
        if (favorites.contains("keys")) {
            clear()
            addAll(favorites.getStringSet("keys", emptySet()).orEmpty().map(com.yagay.xhongguo.SettingsConsolidation::primary))
        }
    }
    private fun rawEnabled(key:String)=prefs.getBoolean(key,SettingsCatalog.definition(key).defaultEnabled)
    private fun enabled(key: String): Boolean = when(key) {
        com.yagay.xhongguo.SettingsConsolidation.MALL -> com.yagay.xhongguo.SettingsConsolidation.mallDisabled(::rawEnabled)
        com.yagay.xhongguo.SettingsConsolidation.timer -> rawEnabled(key) || rawEnabled(com.yagay.xhongguo.SettingsConsolidation.timerAlias)
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.HOME),
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.SERIES) -> rawEnabled(key) || rawEnabled("progress_off")
        else -> rawEnabled(key)
    }
    private fun switchValues(key:String,value:Boolean):Map<String,Any> =
        if(key in PlayerControlPolicy.Scope.entries.map(com.yagay.xhongguo.SettingsConsolidation::progressKey))
            com.yagay.xhongguo.SettingsConsolidation.progressValues(key,value,rawEnabled("progress_off"))
        else com.yagay.xhongguo.SettingsConsolidation.booleanValues(key,value)
    private fun actionMode(key:String)=com.yagay.xhongguo.SettingsConsolidation.mode(rawEnabled(key),
        rawEnabled(com.yagay.xhongguo.SettingsConsolidation.pairs.getValue(key)))
    private fun int(key: String, fallback: Int = 0) = prefs.getInt(key, fallback)
    private var availability = FeatureAvailabilityRegistry.forUi(activity)
    private fun state(key: String) = availability[FeatureAvailabilityPolicy.key(key)]?.state ?: FeatureAvailabilityPolicy.State.UNKNOWN
    private fun allowed(key: String) = state(key) != FeatureAvailabilityPolicy.State.UNSUPPORTED
    // Availability and dependencies affect interaction, never visibility.
    private fun dependencyReady(item: SettingsSchema.Item): Boolean =
        item.parents.all { enabled(it) && allowed(it) } &&
            (item.key != "restore_controls_pause" || listOf("control_hide", "player_bar", "progress_off", PlayerControlPolicy.MASTER).any { enabled(it) && allowed(it) })
    private fun availablePage(target: SettingsCatalog.Page) = SettingsSchema.visibleItems.any { it.page == target }
    private fun set(values: Map<String, Any>, rebuild: Boolean = true): Boolean {
        if (values.any { (key, value) -> value == true && !allowed(key) }) {
            Toast.makeText(activity, "当前客户端不支持此功能", Toast.LENGTH_SHORT).show()
            refresh()
            return false
        }
        if (!write(values)) {
            Toast.makeText(activity, "保存或同步失败，原设置保留", Toast.LENGTH_LONG).show()
            refresh()
            return false
        }
        if (rebuild) refresh()
        return true
    }
    init { com.yagay.xhongguo.MineMenuPolicy.remember(prefs.all.keys); render() }
    private fun refreshBindings() {
        updating = true
        try { bindings.toList().forEach { it() } } finally { updating = false }
    }
    fun refresh() {
        com.yagay.xhongguo.MineMenuPolicy.remember(prefs.all.keys)
        availability = FeatureAvailabilityRegistry.forUi(activity)
        val nextTheme = UiTheme(activity,prefs)
        val keys = SettingsSchema.visibleItems.map { it.key }.toSet()
        val styleChanged = nextTheme.mode != theme.mode || nextTheme.compact != theme.compact ||
            nextTheme.accent != theme.accent || nextTheme.dark != theme.dark
        val pos = if (::scroll.isInitialized) scroll.scrollY else 0
        if (searching) {
            if (styleChanged) renderSearch(query) else refreshBindings()
        } else if (styleChanged || keys != boundKeys) {
            render()
            scroll.post { scroll.scrollTo(0,pos) }
        } else refreshBindings()
    }
    fun open(target: SettingsCatalog.Page, key: String? = null) {
        val primary=key?.let(com.yagay.xhongguo.SettingsConsolidation::primary)
        val item = SettingsSchema.visibleItems.firstOrNull { it.key == primary }
        item?.let { SettingsGroups.scope(it)?.let(accordion::selectScope) }
        val group = item?.let { value -> SettingsGroups.groups(value.page,accordion.scope,SettingsSchema.visibleItems)
            .firstOrNull { g -> g.items.any { it.key == value.key } }?.id }
        accordion.open(item?.page ?: target, group)
        val wasSearching = searching
        searching = false
        if (wasSearching || !::content.isInitialized) render() else renderTree(false)
        focusRow(primary?.let(rows::get) ?: pageRows[item?.page ?: target], key != null)
        if (target == SettingsCatalog.Page.HOME && key == null) scroll.scrollTo(0,0)
    }
    private fun revealRow(row: View?) {
        if (row == null) return
        scroll.post {
            if (!row.isAttachedToWindow) return@post
            val rect = android.graphics.Rect()
            row.getDrawingRect(rect)
            content.offsetDescendantRectToMyCoords(row,rect)
            if (rect.top < scroll.scrollY) scroll.scrollTo(0,rect.top.coerceAtLeast(0))
            else if (rect.bottom > scroll.scrollY + scroll.height) scroll.scrollTo(0,(rect.bottom-scroll.height).coerceAtLeast(0))
        }
    }
    private fun focusRow(row: View?, highlight: Boolean = false) {
        if (row == null) return
        scroll.post {
            if (!row.isAttachedToWindow) return@post
            val rect = android.graphics.Rect()
            row.getDrawingRect(rect)
            content.offsetDescendantRectToMyCoords(row,rect)
            scroll.smoothScrollTo(0,(rect.top-theme.dp(8)).coerceAtLeast(0))
            if (highlight) {
                val original = row.background
                row.background = theme.clickBackground(theme.accentSoft)
                row.postDelayed({ row.background = original },1700L)
            }
        }
    }
    fun back(): Boolean {
        if (searching) {
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            searching = false; render(); return true
        }
        val oldPage = page
        val oldGroup = accordion.group
        if (!accordion.back()) return false
        renderTree(true)
        focusRow(if (oldGroup != null) groupRows[oldGroup] else pageRows[oldPage])
        return true
    }
    private fun render() {
        searchRefresh = null
        availability = FeatureAvailabilityRegistry.forUi(activity)
        if (page != SettingsCatalog.Page.HOME && !availablePage(page)) accordion.open(SettingsCatalog.Page.HOME)
        theme = UiTheme(activity,prefs)
        view.removeAllViews(); view.setBackgroundColor(theme.page)
        header = theme.row().apply {
            setPadding(theme.dp(8), 0, theme.dp(8), 0); minimumHeight = theme.dp(58)
            addView(theme.label("功能设置",22,theme.text,true),LinearLayout.LayoutParams(0,-2,1f))
            addView(theme.action("搜索") { showSearch() })
            if (!standalone) addView(theme.action("关闭", close))
        }
        view.addView(header,LinearLayout.LayoutParams(-1,-2))
        scroll = ScrollView(activity).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; setBackgroundColor(theme.page) }
        content = theme.column().apply { setPadding(theme.dp(16),theme.dp(4),theme.dp(16),theme.dp(24)) }
        scroll.addView(content,ViewGroup.LayoutParams(-1,-2))
        view.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        renderTree(false)
    }
    private fun renderTree(animate: Boolean) {
        // Whole-tree Fade/AutoTransition made the settings surface briefly transparent.
        // Build the next content off-tree, then swap it synchronously; keep header and scroll.
        val oldContent = content
        val previousY = scroll.scrollY
        rows.clear(); pageRows.clear(); groupRows.clear(); bindings.clear()
        boundKeys = SettingsSchema.visibleItems.map { it.key }.toSet()
        content = theme.column().apply {
            setBackgroundColor(theme.page)
            setPadding(theme.dp(16),theme.dp(4),theme.dp(16),theme.dp(24))
        }
        home()
        refreshBindings()
        scroll.removeView(oldContent)
        scroll.addView(content,ViewGroup.LayoutParams(-1,-2))
        if (animate) scroll.post { scroll.scrollTo(0,previousY) }
    }
    private fun title(parent: LinearLayout, value: String) {
        parent.addView(theme.sectionTitle(value))
    }
    private fun group(parent: LinearLayout): LinearLayout = theme.column().apply {
        background = theme.card(); clipToOutline = true
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private fun separator(parent: LinearLayout) {
        if (parent.childCount == 0) return
        parent.addView(View(activity).apply { setBackgroundColor(theme.outline) },
            LinearLayout.LayoutParams(-1, theme.dp(1)).apply { marginStart = theme.dp(14); marginEnd = theme.dp(14) })
    }
    private fun entry(parent: LinearLayout, name: String, desc: String, value: String = "",
                      action: () -> Unit): LinearLayout {
        separator(parent)
        val row = theme.row().apply {
            minimumHeight = theme.dp(if (theme.compact) 52 else 64)
            setPadding(theme.dp(14), theme.dp(8), theme.dp(10), theme.dp(8))
            background = theme.clickBackground(); isFocusable = true
        }
        val text = theme.column()
        text.addView(theme.label(name, 16, theme.text, false))
        if (desc.isNotBlank()) text.addView(theme.label(desc, 12, theme.secondary))
        row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        if (value.isNotBlank()) row.addView(theme.label(value, 13, theme.secondary).apply {
            setPadding(theme.dp(8), 0, theme.dp(2), 0)
        })
        row.setOnClickListener { action() }
        parent.addView(row)
        return row
    }
    private fun home() {
        val overview = theme.column().apply {
            background = theme.hero()
            setPadding(theme.dp(16), theme.dp(16), theme.dp(16), theme.dp(16))
            addView(theme.label("功能管理", 21, theme.text, true))
            addView(theme.label("全部功能始终显示 · 未适配功能保留状态说明", 13, theme.secondary).apply {
                setPadding(0, theme.dp(5), 0, 0)
            })
        }
        content.addView(overview, LinearLayout.LayoutParams(-1, -2))
        title(content, "常用功能")
        val common = group(content)
        SettingsSchema.visibleItems.filter { it.key == "master_on" || (it.key in pinned && !com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it.key) && !com.yagay.xhongguo.PlayerControlPolicy.isSetting(it.key)) }
            .distinctBy { it.key }.forEach { addItem(common, it, false) }
        entry(common, "管理常用功能", "选择固定在首页的功能", "›") { chooseFavorites() }
        val note = statusNote()
        if (note.isNotBlank()) content.addView(theme.label(note, 12, theme.secondary).apply {
            setPadding(theme.dp(10), theme.dp(8), theme.dp(10), 0)
        })
        title(content, "功能分类")
        val categories = theme.column().also { content.addView(it) }
        for (category in SettingsCatalog.categories.filter(::availablePage)) {
            val expanded = page == category
            val container = theme.column().apply {
                background = theme.shape(if (expanded) theme.inset else theme.surface, 14)
                clipToOutline = true
            }
            categories.addView(container,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = theme.dp(6) })
            val row = theme.row().apply {
                minimumHeight = theme.dp(if (theme.compact) 56 else 64)
                setPadding(theme.dp(12),theme.dp(8),theme.dp(12),theme.dp(8))
                background = theme.clickBackground(if (expanded) theme.accentSoft else theme.surface)
                isFocusable = true
                setOnClickListener { accordion.togglePage(category); renderTree(true); revealRow(pageRows[category]) }
            }
            val icon = UiIcon(activity,when (category) {
                SettingsCatalog.Page.BACKGROUND -> "layers"
                SettingsCatalog.Page.AUDIO -> "audio"
                SettingsCatalog.Page.PLAYER -> "play"
                SettingsCatalog.Page.DISPLAY -> "display"
                SettingsCatalog.Page.CONTENT -> "grid"
                else -> "tune"
            },if (expanded) theme.accent else theme.secondary)
            row.addView(icon,LinearLayout.LayoutParams(theme.dp(32),theme.dp(32)).apply { marginEnd=theme.dp(10) })
            val labels = theme.column()
            labels.addView(theme.label(category.title,17,if (expanded) theme.accent else theme.text,true))
            labels.addView(theme.label(category.summary,12,theme.secondary))
            row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
            val total = theme.label("",12,theme.secondary)
            row.addView(total)
            bindings.add { total.text = countLabel(SettingsSchema.visibleItems.filter { it.page == category }) }
            row.addView(theme.label(if (expanded) "⌃" else "⌄",20,theme.secondary,true).apply { setPadding(theme.dp(8),0,0,0) })
            row.contentDescription = category.title + if (expanded) "，已展开" else "，已收起"
            container.addView(row); pageRows[category] = row
            if (expanded) {
                val lineRow = theme.row().apply {
                    gravity=Gravity.TOP
                    setPadding(theme.dp(18),theme.dp(4),theme.dp(8),theme.dp(8))
                }
                lineRow.addView(View(activity).apply { background=theme.shape(theme.accent,2) },LinearLayout.LayoutParams(theme.dp(2),-1).apply { marginEnd=theme.dp(10) })
                val body = theme.column()
                lineRow.addView(body,LinearLayout.LayoutParams(0,-2,1f))
                container.addView(lineRow)
                category(body,category)
            }
        }
        if (!standalone) {
            title(content,"工具")
            entry(group(content),"模块工具与运行状态","打开 Xhongguo 独立 App","›",tools)
        }
    }
    private fun countLabel(items: List<SettingsSchema.Item>): String {
        val switches = items.filter { it.kind == SettingsSchema.Kind.SWITCH || it.kind == SettingsSchema.Kind.ACTION_VISIBILITY }
        return if (switches.isEmpty()) "${items.size} 项" else "${switches.count { if(it.kind==SettingsSchema.Kind.ACTION_VISIBILITY) actionMode(it.key)!=0 else enabled(it.key) }}/${switches.size}"
    }
    private fun category(parent: LinearLayout, category: SettingsCatalog.Page) {
        val list = SettingsSchema.visibleItems.filter { it.page == category }
        list.filter(SettingsGroups::direct).forEach { addItem(parent,it) }
        if (category == SettingsCatalog.Page.CONTROLS) {
            val tabs = theme.row().apply { setPadding(0,theme.dp(6),0,theme.dp(6)) }
            for (scope in SettingsGroups.scopes) {
                val current = scope == accordion.scope
                tabs.addView(theme.label(scope.title,14,if (current) theme.accent else theme.secondary,true).apply {
                    gravity=Gravity.CENTER; minimumHeight=theme.dp(48); isFocusable=true
                    background=theme.clickBackground(if (current) theme.accentSoft else theme.muted)
                    setOnClickListener { accordion.selectScope(scope); renderTree(true); revealRow(pageRows[category]) }
                },LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=theme.dp(4) })
            }
            parent.addView(tabs)
            val destination = SettingsGroups.scopes.first { it != accordion.scope }
            parent.addView(theme.action("复制当前配置到" + destination.title) {
                val values = SettingsGroups.copyScope(accordion.scope,::enabled).filterKeys(::allowed)
                AlertDialog.Builder(theme.dialogContext()).setTitle("复制控件配置")
                    .setMessage("覆盖" + destination.title + "中共有控件的选择；其他控件和总开关不变。")
                    .setNegativeButton("取消",null).setPositiveButton("复制") { _,_ -> set(values) }.show()
            })
            parent.addView(theme.label("快捷预设 · 保留原生兼容规则，不再禁用其他独立设置",12,theme.secondary))
            val presetRows=listOf(listOf("一键清屏" to "clear","仅保留播放控件" to "playback"),listOf("隐藏所有进度条" to "progress","恢复默认显示" to "reset"))
            for (presetRow in presetRows) {
                val actions=theme.row()
                for ((label,id) in presetRow) actions.addView(theme.action(label) {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(label)
                        .setMessage(if(id=="progress" || id=="reset")"将修改首页和全集的相关配置" else "将修改当前播放页面的控件预设；旧版整组规则仍可能影响两种页面")
                        .setNegativeButton("取消",null).setPositiveButton("应用") { _,_ ->
                            val changes=com.yagay.xhongguo.SettingsConsolidation.preset(id,accordion.scope,rawEnabled("progress_off"))
                                .filter { (key,value) -> value!=true || allowed(key) }
                            set(changes)
                        }.show()
                },LinearLayout.LayoutParams(0,-2,1f))
                parent.addView(actions)
            }
        }
        for (g in SettingsGroups.groups(category,accordion.scope,list)) {
            val expanded = accordion.group == g.id
            val row = theme.row().apply {
                minimumHeight=theme.dp(48); setPadding(theme.dp(6),0,theme.dp(8),0)
                background=theme.clickBackground(if (expanded) theme.accentSoft else theme.inset)
                isFocusable=true
                setOnClickListener { accordion.toggleGroup(g.id); renderTree(true); revealRow(groupRows[g.id]) }
            }
            row.addView(theme.label(g.title,15,if (expanded) theme.accent else theme.text,true),LinearLayout.LayoutParams(0,-2,1f))
            val count = theme.label("",12,theme.secondary)
            row.addView(count)
            bindings.add { count.text=countLabel(g.items) }
            row.addView(theme.label(if (expanded) "⌃" else "⌄",18,theme.secondary,true).apply { setPadding(theme.dp(8),0,0,0) })
            row.contentDescription = g.title + if (expanded) "，已展开" else "，已收起"
            parent.addView(row); groupRows[g.id]=row
            if (expanded) {
                val body = theme.column().apply {
                    background=theme.shape(theme.surface,10)
                    setPadding(theme.dp(10),0,theme.dp(4),theme.dp(5))
                }
                parent.addView(body,LinearLayout.LayoutParams(-1,-2).apply { marginStart=theme.dp(8); bottomMargin=theme.dp(4) })
                val selectable = g.items.filter { SettingsGroups.compact(it) || it.kind==SettingsSchema.Kind.ACTION_VISIBILITY }
                if (selectable.size > 1) {
                    val actions = theme.row()
                    fun bulk(label: String, value: (SettingsSchema.Item) -> Boolean) {
                        val action = theme.action(label) {
                            val changes = selectable.filter { allowed(it.key) && dependencyReady(it) }.flatMap { item ->
                                (if(item.kind==SettingsSchema.Kind.ACTION_VISIBILITY)
                                    com.yagay.xhongguo.SettingsConsolidation.modeValues(item.key,if(value(item))2 else 0)
                                else switchValues(item.key,value(item))).entries
                            }.associate { it.key to it.value }
                            if (changes.isNotEmpty()) set(changes)
                        }
                        actions.addView(action,LinearLayout.LayoutParams(0,-2,1f))
                        bindings.add { action.isEnabled=selectable.any { allowed(it.key) && dependencyReady(it) }; action.alpha=if (action.isEnabled) 1f else .5f }
                    }
                    bulk("全选") { true }; bulk("全不选") { false }; bulk("反选") { if(it.kind==SettingsSchema.Kind.ACTION_VISIBILITY)actionMode(it.key)==0 else !enabled(it.key) }
                    body.addView(actions)
                }
                if (g.items.any { it.key=="timeline_enabled" }) {
                    g.items.filter { it.key=="timeline_enabled" }.forEach { addItem(body,it) }
                    addTimelinePreview(body)
                    g.items.filter { it.key !in setOf("timeline_enabled","timeline_font","timeline_thickness") }
                        .forEach { addItem(body,it) }
                } else g.items.forEach { addItem(body,it,compact=SettingsGroups.compact(it)) }
            }
        }
        entry(parent,"重置本分类","仅恢复此分类默认值","›") { confirmReset(SettingsSchema.items.filter { it.page == category },"重置本分类") }
    }
    fun confirmReset(items: List<SettingsSchema.Item> = SettingsSchema.items, heading: String = "恢复默认设置") {
        AlertDialog.Builder(theme.dialogContext()).setTitle(heading)
            .setMessage("将恢复所选设置的默认值，不清除账号、收藏或视频缓存。")
            .setNegativeButton("取消", null).setPositiveButton("恢复") { _, _ ->
                set(items.filter { allowed(it.key) }.flatMap { SettingsSchema.defaults(it).entries }.associate { it.key to it.value })
            }.show()
    }
    private fun chooseFavorites() {
        val options = SettingsSchema.visibleItems.filter { it.kind in setOf(SettingsSchema.Kind.SWITCH,SettingsSchema.Kind.SPEED_MODE,SettingsSchema.Kind.DOWNLOAD_MODE) && it.key != "master_on" && !com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it.key) && !com.yagay.xhongguo.PlayerControlPolicy.isSetting(it.key) && allowed(it.key) }
        val draft = options.map { it.key in pinned }.toBooleanArray()
        AlertDialog.Builder(theme.dialogContext()).setTitle("常用功能")
            .setMultiChoiceItems(options.map { it.title }.toTypedArray(), draft) { _, i, checked -> draft[i] = checked }
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                pinned.removeAll { com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it) || it in options.map { option -> option.key } }; pinned.addAll(options.filterIndexed { i, _ -> draft[i] }.map { it.key })
                favorites.edit().putStringSet("keys", pinned.toSet()).apply(); renderTree(false)
            }.show()
    }
    private fun description(item: SettingsSchema.Item): String {
        val status = availability[FeatureAvailabilityPolicy.key(item.key)]
        return listOf(item.summary,item.note,
            if (item.key in FeatureAvailabilityPolicy.experimental) "实验功能" else "",
            if (!dependencyReady(item)) "需开启上级功能；原设置保留" else "",

            when (status?.state) {
                FeatureAvailabilityPolicy.State.UNSUPPORTED -> status.reason
                FeatureAvailabilityPolicy.State.PARTIAL -> "部分适配 · 实际效果待验证"
                FeatureAvailabilityPolicy.State.UNKNOWN -> "尚未检测"
                else -> ""
            }).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }
    private fun displayValue(item: SettingsSchema.Item): String = when(item.kind) {
        SettingsSchema.Kind.MODE -> arrayOf("关闭","持续播放","迷你播放条","小窗播放")[mode()]
        SettingsSchema.Kind.SPEED -> "${prefs.getFloat(item.key,1f)}×"
        SettingsSchema.Kind.ACTION_VISIBILITY -> arrayOf("正常显示","隐藏数字","全部隐藏")[actionMode(item.key)]
        SettingsSchema.Kind.SPEED_MODE -> if(rawEnabled("default_speed")) "${prefs.getFloat("default_speed_value",1f)}×" else "关闭"
        SettingsSchema.Kind.DOWNLOAD_MODE -> if(rawEnabled("download_limit_unlimit")) "自定义" else "关闭"
        SettingsSchema.Kind.TIMELINE_FONT -> "${int(item.key,11).coerceIn(9,18)}sp"
        SettingsSchema.Kind.TIMELINE_THICKNESS -> "${int(item.key,2).coerceIn(1,5)}dp"
        SettingsSchema.Kind.MINI_RATIO -> arrayOf("自动适配","固定 9:16","裁剪填充")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.DELAY -> "${ModuleSettingsStore.externalResumeDelay(prefs)/1000.0} 秒"
        SettingsSchema.Kind.THEME -> arrayOf("跟随系统","浅色","深色","纯黑")[int(item.key).coerceIn(0,3)]
        SettingsSchema.Kind.DENSITY -> arrayOf("标准","紧凑")[int(item.key).coerceIn(0,1)]
        SettingsSchema.Kind.COLOR -> arrayOf("控制台金","系统取色")[int(item.key).coerceIn(0,1)]
        else -> "设置"
    }
    private fun addItem(parent: LinearLayout,item: SettingsSchema.Item,remember: Boolean = true,
                        locate: (() -> Unit)? = null,compact: Boolean = false) {
        separator(parent)
        val row = theme.row().apply {
            minimumHeight=theme.dp(if (compact || theme.compact) 48 else 60)
            setPadding(theme.dp(8),theme.dp(if (compact) 3 else 7),theme.dp(6),theme.dp(if (compact) 3 else 7))
            background=theme.clickBackground()
            isFocusable=true
        }
        val labels=theme.column()
        labels.addView(theme.label(item.title,if (compact) 14 else 15,theme.text,false))
        val detail=theme.label("",12,theme.secondary)
        labels.addView(detail)
        row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val status=theme.label("",11,theme.secondary)
        row.addView(status)
        val control: CompoundButton? = if (item.kind == SettingsSchema.Kind.SWITCH) {
            val button = if (compact) CheckBox(theme.dialogContext()).apply {
                buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(theme.accent,theme.secondary))
            } else factory?.invoke(activity) ?: Switch(activity).apply {
                thumbTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(theme.onAccent,theme.secondary))
                trackTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(theme.accent,theme.muted))
                setShowText(false)
            }
            button.contentDescription=item.title; button.minimumHeight=theme.dp(48)
            row.addView(button,LinearLayout.LayoutParams(-2,-2))
            button.setOnCheckedChangeListener { _, checked ->
                if (!updating && allowed(item.key) && dependencyReady(item)) {
                    if (searching) recordQuery(query)
                    set(switchValues(item.key,checked))
                }
            }
            row.setOnClickListener { if (button.isEnabled) button.isChecked=!button.isChecked }
            button
        } else {
            row.setOnClickListener { if (allowed(item.key) && dependencyReady(item)) edit(item) }
            null
        }
        if (compact) {
            val info=theme.label("ⓘ",17,theme.secondary).apply {
                gravity=Gravity.CENTER; minimumWidth=theme.dp(40); minimumHeight=theme.dp(48)
                contentDescription=item.title+"的说明"; isFocusable=true
                setOnClickListener {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(item.title)
                        .setMessage(description(item)).setPositiveButton("关闭",null).show()
                }
            }
            row.addView(info)
        } else if (locate != null) row.addView(theme.action("›",locate).apply { contentDescription="定位到设置" })
        val update = {
            val supported=allowed(item.key)
            val ready=supported && dependencyReady(item)
            detail.text=description(item)
            detail.visibility=if (compact) View.GONE else View.VISIBLE
            status.text=if (!supported) "不支持" else if (!ready) "未启用上级" else if (control==null) displayValue(item)+" ›" else ""
            status.visibility=if (status.text.isEmpty()) View.GONE else View.VISIBLE
            row.alpha=if (ready) 1f else .65f
            control?.let { it.isEnabled=ready; it.isChecked=enabled(item.key) }
            Unit
        }
        bindings.add(update)
        updating=true
        try { update() } finally { updating=false }
        parent.addView(row)
        if (remember) rows[item.key]=row
    }
    /** The preview uses the real player row, not a second rendering implementation.
     * Preview time is local; only appearance sliders save to module preferences. */
    private fun addTimelinePreview(parent:LinearLayout) {
        val panel=theme.column().apply {
            background=theme.card(16)
            setPadding(theme.dp(12),theme.dp(12),theme.dp(12),theme.dp(10))
        }
        parent.addView(panel,LinearLayout.LayoutParams(-1,-2).apply {
            topMargin=theme.dp(8);bottomMargin=theme.dp(8)
        })
        panel.addView(theme.label("实时布局预览",14,theme.text,true))
        val tabs=theme.row().apply { setPadding(0,theme.dp(8),0,theme.dp(8)) }
        panel.addView(tabs)
        var series=false
        var position=86
        var font=int("timeline_font",11).coerceIn(9,18)
        var thickness=int("timeline_thickness",2).coerceIn(1,5)
        var syncing=false
        fun duration()=if(series)188 else 288
        val tabViews=listOf("首页刷剧","全集播放").map { title ->
            theme.label(title,14,theme.secondary,true).apply {
                gravity=Gravity.CENTER;minimumHeight=theme.dp(40);isFocusable=true
                tabs.addView(this,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=theme.dp(4) })
            }
        }
        val mock=theme.column().apply {
            background=theme.shape(0xff343439.toInt(),10);clipToOutline=true
        }
        panel.addView(mock,LinearLayout.LayoutParams(-1,-2))
        val video=theme.column().apply {
            background=android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xff626267.toInt(),0xff38383d.toInt()))
        }
        mock.addView(video,LinearLayout.LayoutParams(-1,-2))
        val upper=theme.label("",12,Color.WHITE).apply {
            setPadding(theme.dp(14),theme.dp(12),theme.dp(14),theme.dp(10))
            minHeight=theme.dp(50)
        }
        val title=theme.label("",12,Color.WHITE).apply {
            setPadding(theme.dp(14),theme.dp(8),theme.dp(14),theme.dp(8))
            background=theme.shape(0x16ffffff,0)
            maxLines=2
        }
        video.addView(upper);video.addView(title)
        val nav=theme.label("",13,0xffdddddd.toInt(),true).apply {
            gravity=Gravity.CENTER_VERTICAL;setPadding(theme.dp(14),0,theme.dp(14),0)
            background=theme.shape(0xff202024.toInt(),0)
            minimumHeight=theme.dp(44)
        }
        val progress=SeekBar(theme.dialogContext())
        val progressValue=theme.label("",12,theme.secondary)
        lateinit var preview:NativeTimelineRow
        fun renderTime() {
            syncing=true
            try {
                position=position.coerceIn(0,duration())
                progress.max=duration()
                progress.progress=position
                progressValue.text=PlaybackTimelineProvider.format(position*1000L)
                preview.update(PlaybackTimelineProvider.Sample(if(series)2L else 1L,
                    "settings-preview",position*1000L,duration()*1000L,false))
            } finally { syncing=false }
        }
        preview=NativeTimelineRow(activity,font,thickness) { fraction ->
            position=(duration()*fraction).toInt()
            renderTime()
            false // never issue a seek to the real player from settings
        }.apply { elevation=0f }
        video.addView(preview,LinearLayout.LayoutParams(-1,theme.dp(24)))
        mock.addView(nav,LinearLayout.LayoutParams(-1,-2))
        fun renderPage() {
            tabViews.forEachIndexed { index,v ->
                val selected=(index==1)==series
                v.setTextColor(if(selected)theme.accent else theme.secondary)
                v.background=theme.clickBackground(if(selected)theme.accentSoft else theme.muted)
            }
            upper.text=if(series)"我有一块通天宝鉴 ›" else "@天桥短剧\n剧情介绍……展开"
            title.text=if(series)"热评：小阳阳" else "短剧 我有一块通天宝鉴 · 全73集"
            nav.text=if(series)"选集 · 已完结 · 全73集     ⌃" else "首页                 剧场                 我的"
            nav.gravity=if(series)Gravity.CENTER_VERTICAL else Gravity.CENTER
            renderTime()
        }
        tabViews.forEachIndexed { index,v -> v.setOnClickListener { series=index==1;renderPage() } }
        fun heading(label:String,value:TextView):LinearLayout=theme.row().apply {
            setPadding(0,theme.dp(12),0,0)
            addView(theme.label(label,14,theme.text),LinearLayout.LayoutParams(0,-2,1f))
            addView(value)
        }
        fun tint(slider:SeekBar) {
            slider.progressTintList=ColorStateList.valueOf(theme.accent)
            slider.progressBackgroundTintList=ColorStateList.valueOf(theme.muted)
            slider.thumbTintList=ColorStateList.valueOf(theme.accent)
            slider.minimumHeight=theme.dp(44)
        }
        panel.addView(heading("播放进度（预览）",progressValue))
        tint(progress)
        panel.addView(progress,LinearLayout.LayoutParams(-1,-2))
        progress.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,value:Int,fromUser:Boolean) {
                if(fromUser && !syncing) { position=value;renderTime() }
            }
            override fun onStartTrackingTouch(bar:SeekBar) {}
            override fun onStopTrackingTouch(bar:SeekBar) {}
        })
        fun appearanceSlider(key:String,label:String,low:Int,high:Int,unit:String,default:Int,
                             applyPreview:(Int)->Unit) {
            val value=theme.label("",12,theme.secondary)
            val line=heading(label,value)
            panel.addView(line)
            val slider=SeekBar(theme.dialogContext()).apply { max=high-low;contentDescription=label }
            tint(slider)
            panel.addView(slider,LinearLayout.LayoutParams(-1,-2))
            rows[key]=line
            var tracking=false
            fun previewValue(v:Int) { value.text="$v$unit";applyPreview(v);preview.configureAppearance(font,thickness) }
            fun commit(v:Int) {
                if(v!=int(key,default))set(mapOf(key to v))
            }
            slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) {
                    if(!fromUser)return
                    previewValue(p+low)
                    if(!tracking)commit(p+low)
                }
                override fun onStartTrackingTouch(bar:SeekBar) { tracking=true }
                override fun onStopTrackingTouch(bar:SeekBar) { tracking=false;commit(bar.progress+low) }
            })
            val sync={
                if(!tracking) {
                    val v=int(key,default).coerceIn(low,high)
                    slider.progress=v-low;previewValue(v)
                }
                slider.isEnabled=enabled("timeline_enabled") && allowed(key)
                line.alpha=if(slider.isEnabled)1f else .65f
                Unit
            }
            bindings.add(sync)
            sync()
        }
        appearanceSlider("timeline_font","时间字体",9,18,"sp",11) { font=it }
        appearanceSlider("timeline_thickness","进度条粗细",1,5,"dp",2) { thickness=it }
        panel.addView(theme.label("拖动预览进度不会影响正在播放的视频；字体与粗细在松手时保存。",11,theme.secondary))
        renderPage()
    }
    private fun mode() = if (enabled("in_app_continuous_playback") && allowed("in_app_continuous_playback"))
        if(rawEnabled("in_app_audio_bar")) 2 else 1
        else if (enabled("in_app_mini_player") && allowed("in_app_mini_player")) 3 else 0
    private fun choices(title: String, labels: Array<String>, checked: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(theme.dialogContext()).setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, i -> dialog.dismiss(); apply(i) }
            .setNegativeButton("取消", null).show()
    }
    private fun edit(item: SettingsSchema.Item) {
        when (item.kind) {
            SettingsSchema.Kind.ACTION_VISIBILITY -> choices(item.title,arrayOf("正常显示","仅隐藏数字","全部隐藏"),actionMode(item.key)) { i ->
                set(com.yagay.xhongguo.SettingsConsolidation.modeValues(item.key,i))
            }
            SettingsSchema.Kind.SPEED_MODE -> {
                val options=SettingsSchema.speedOptions
                val selected=if(!rawEnabled("default_speed"))0 else 1+(options.indices.minByOrNull { kotlin.math.abs(options[it]-prefs.getFloat("default_speed_value",1f)) } ?: 1)
                choices(item.title,arrayOf("关闭")+options.map { "${it}×" }.toTypedArray(),selected) { i ->
                    set(if(i==0)mapOf("default_speed" to false) else mapOf("default_speed" to true,"default_speed_value" to options[i-1]))
                }
            }
            SettingsSchema.Kind.DOWNLOAD_MODE -> editLimits(true)
            SettingsSchema.Kind.MODE -> choices(item.title, arrayOf("关闭", "持续播放（无显示）", "持续播放（迷你播放条）", "视频小窗播放"), mode()) { i ->
                set(mapOf("in_app_continuous_playback" to (i == 1 || i == 2), "in_app_audio_bar" to (i == 2), "in_app_mini_player" to (i == 3)))
            }
            SettingsSchema.Kind.SPEED -> {
                val options = SettingsSchema.speedOptions
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - prefs.getFloat(item.key, 1f)) } ?: 1
                choices(item.title, options.map { "${it}×" }.toTypedArray(), selected) { i -> set(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.DELAY -> {
                val options = ModuleSettingsStore.EXTERNAL_RESUME_DELAYS
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - ModuleSettingsStore.externalResumeDelay(prefs)) } ?: 0
                choices(item.title, options.map { "${it / 1000} 秒" }.toTypedArray(), selected) { i -> set(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.TIMELINE_FONT -> choices(item.title,(9..18).map { "${it}sp" }.toTypedArray(),int(item.key,11).coerceIn(9,18)-9) { set(mapOf(item.key to it+9)) }
            SettingsSchema.Kind.TIMELINE_THICKNESS -> choices(item.title,(1..5).map { "${it}dp" }.toTypedArray(),int(item.key,2).coerceIn(1,5)-1) { set(mapOf(item.key to it+1)) }
            SettingsSchema.Kind.MINI_RATIO -> choices(item.title,arrayOf("自动适配","固定 9:16","裁剪填充"),int(item.key).coerceIn(0,2)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.THEME -> choices(item.title, arrayOf("跟随系统", "浅色", "深色", "纯黑"), int(item.key)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.DENSITY -> choices(item.title, arrayOf("标准", "紧凑"), int(item.key)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.COLOR -> choices(item.title, arrayOf("控制台金", "系统取色"), int(item.key)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.LIMITS -> editLimits()
            else -> Unit
        }
    }
    private fun editLimits(combined:Boolean=false) {
        val box = theme.column().apply { setPadding(theme.dp(20), 0, theme.dp(20), 0) }
        val active=CheckBox(theme.dialogContext()).apply { text="启用自定义下载限制"; isChecked=rawEnabled("download_limit_unlimit") }
        if(combined)box.addView(active)
        val fields = listOf("单日最大下载集数", "单日最大下载剧数", "总缓存剧数上限").mapIndexed { i, name ->
            box.addView(theme.label(name))
            EditText(theme.dialogContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(true)
                setText(int(SettingsSchema.limitKeys[i], 99999).toString()); box.addView(this)
            }
        }
        val dialog = AlertDialog.Builder(theme.dialogContext()).setTitle("下载限制数值")
            .setView(box).setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val values = fields.map { it.text.toString().toIntOrNull() }
            if (values.any { it == null || it !in 1..999_999_999 }) {
                fields.forEachIndexed { i, field -> if (values[i] == null || values[i] !in 1..999_999_999) field.error = "请输入有效整数" }
            } else if (set(SettingsSchema.limitKeys.mapIndexed { i, key -> key to values[i]!! }.toMap() + if(combined)mapOf("download_limit_unlimit" to active.isChecked) else emptyMap<String,Any>())) {
                dialog.dismiss()
                Toast.makeText(activity, "请重新启动红果使下载进程读取新设置", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun recordQuery(q: String) {
        if (q.isBlank()) return
        history.edit().putString("recent", (listOf(q) + history.getString("recent", "").orEmpty().split("\n"))
            .filter { it.isNotBlank() }.distinct().take(8).joinToString("\n")).apply()
    }
    fun showSearch() { searching = true; query = ""; renderSearch("") }
    private fun renderSearch(value: String) {
        theme = UiTheme(activity, prefs); view.removeAllViews(); view.setBackgroundColor(theme.page); rows.clear(); bindings.clear()
        val bar = theme.row().apply { setPadding(theme.dp(8), 0, theme.dp(8), 0) }
        bar.addView(theme.action("‹") { back() }.apply { contentDescription = "返回" })
        val input = EditText(theme.dialogContext()).apply {
            hint = "搜索设置"; setSingleLine(true); textSize = 16f; setText(value); setSelection(text.length)
            setTextColor(theme.text); setHintTextColor(theme.secondary)
        }
        bar.addView(input, LinearLayout.LayoutParams(0, theme.dp(54), 1f))
        bar.addView(theme.action("清除") { input.setText("") })
        view.addView(bar)
        scroll = ScrollView(activity)
        content = theme.column().apply { setPadding(theme.dp(16), 0, theme.dp(16), theme.dp(24)) }
        scroll.addView(content); view.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fun results(q: String) {
            query = q; content.removeAllViews(); bindings.clear()
            if (q.isBlank()) {
                val recent = history.getString("recent", "").orEmpty().split("\n").filter { it.isNotBlank() }
                if (recent.isNotEmpty()) {
                    title(content, "最近搜索")
                    val recentGroup = group(content)
                    recent.forEach { s -> entry(recentGroup, s, "", "›") { input.setText(s); input.setSelection(s.length) } }
                }
            }
            val items = SettingsSchema.search(q)
            title(content, if (items.isEmpty()) "没有匹配的设置" else "搜索结果 · ${items.size}")
            val g = group(content)
            items.forEach { item ->
                val go = {
                    recordQuery(q)
                    (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.hideSoftInputFromWindow(input.windowToken, 0)
                    open(item.page, item.key)
                }
                if (!allowed(item.key)) {
                    entry(g,item.title,item.page.title + " · " + description(item),"定位 ›",go)
                } else if (item.kind == SettingsSchema.Kind.SWITCH && dependencyReady(item)) {
                    addItem(g, item.copy(summary = "${item.page.title} · ${item.summary}"), false, go)
                } else entry(g, item.title, "${item.page.title} · ${item.summary}" +
                    if (dependencyReady(item)) "" else " · 需满足上级功能条件", "›", go)
            }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { results(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        searchRefresh = { results(input.text.toString()) }
        results(value)
    }
}
