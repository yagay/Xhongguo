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
import com.yagay.xhongguo.TimelinePreferences
import com.yagay.xhongguo.PanelPreferences

/** Shared native renderer: settings behavior and layouts cannot diverge between the two hosts. */
internal class SettingsSurface(
    private val activity: Activity,
    private val prefs: SharedPreferences,
    private val write: (Map<String, Any>) -> Boolean,
    private val close: () -> Unit,
    private val standalone: Boolean,
    private val tools: () -> Unit,
    private val statusNote: () -> String = { "" },
    private val onNavigationChanged:(Boolean)->Unit = {}
) {
    private val accordion = AccordionState()
    val page get() = accordion.page
    val isRoot get()=page==SettingsCatalog.Page.HOME && !searching
    private val scrollPositions=mutableMapOf<SettingsCatalog.Page,Int>()
    private val openGroups=mutableMapOf<SettingsCatalog.Page,String?>()
    private fun rememberPosition() {
        if(!searching && ::scroll.isInitialized) { scrollPositions[page]=scroll.scrollY;openGroups[page]=accordion.group }
    }
    private val components get()=UiComponents(theme)
    private var searching = false
    private var query = ""
    private var searchRefresh: (() -> Unit)? = null
    private var theme = UiTheme(activity, prefs, !standalone)
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private lateinit var header: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var expandedBody:View?=null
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
    private fun visibleItems()=SettingsSchema.visibleItems.filter { PanelPreferences.visible(it.key,rawEnabled(PanelPreferences.ENTRY),standalone) }
    private fun availablePage(target: SettingsCatalog.Page) = visibleItems().any { it.page == target }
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
        if (rebuild) { if(PanelPreferences.STATUS in values && !standalone && !searching) renderTree(true) else refresh() }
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
        val nextTheme = UiTheme(activity,prefs, !standalone)
        val keys = visibleItems().map { it.key }.toSet()
        val styleChanged = nextTheme.mode != theme.mode || nextTheme.compact != theme.compact ||
            nextTheme.accent != theme.accent || nextTheme.dark != theme.dark || nextTheme.paletteId != theme.paletteId || nextTheme.customRgb != theme.customRgb
        val pos = if (::scroll.isInitialized) scroll.scrollY else 0
        if (searching) {
            if (styleChanged || keys != boundKeys) renderSearch(query) else refreshBindings()
        } else if (styleChanged || keys != boundKeys) {
            render()
            scroll.post { scroll.scrollTo(0,pos) }
        } else refreshBindings()
    }
    fun open(target: SettingsCatalog.Page, key: String? = null) {
        val previousPage=page
        val primary=key?.let(com.yagay.xhongguo.SettingsConsolidation::primary)
        val item = visibleItems().firstOrNull { it.key == primary }
        rememberPosition()
        item?.let { SettingsGroups.scope(it)?.let(accordion::selectScope) }
        val group = item?.let { value -> SettingsGroups.groups(value.page,accordion.scope,visibleItems())
            .firstOrNull { g -> g.items.any { it.key == value.key } }?.id }
        val destination=item?.page ?: target
        accordion.open(destination,if(key!=null)group else openGroups[destination])
        val wasSearching = searching
        searching = false
        if (wasSearching || !::content.isInitialized) render() else renderTree(false)
        if(wasSearching || previousPage!=destination)UiMotion.enter(content,if(destination==SettingsCatalog.Page.HOME)UiMotion.Route.BACK else UiMotion.Route.FORWARD)
        if(key!=null)focusRow(primary?.let(rows::get) ?: group?.let(groupRows::get),true)
        else { val pos=scrollPositions[destination] ?: 0;scroll.post { scroll.scrollTo(0,pos) } }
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
            searching = false; render();val pos=scrollPositions[page] ?: 0;scroll.post { scroll.scrollTo(0,pos) }; UiMotion.enter(content,UiMotion.Route.BACK);return true
        }
        if(page==SettingsCatalog.Page.HOME)return false
        open(SettingsCatalog.Page.HOME)
        return true
    }
    private fun updateHeader() {
        header.removeAllViews()
        val actions=theme.row()
        if(page==SettingsCatalog.Page.HOME)actions.addView(if(standalone) theme.action("搜索") { showSearch() } else components.iconButton("search","搜索设置") { showSearch() },LinearLayout.LayoutParams(if(standalone)-2 else theme.dp(48),theme.dp(48)))
        if(!standalone)actions.addView(components.iconButton("close","关闭设置",close),LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        header.addView(components.toolbar(if(page==SettingsCatalog.Page.HOME) { if(standalone) "功能设置" else "X红果设置" } else page.title,
            if(page==SettingsCatalog.Page.HOME)null else { { back();Unit } },actions),LinearLayout.LayoutParams(-1,-2))
        onNavigationChanged(isRoot)
    }
    private fun render() {
        searchRefresh = null
        availability = FeatureAvailabilityRegistry.forUi(activity)
        if (page != SettingsCatalog.Page.HOME && !availablePage(page)) accordion.open(SettingsCatalog.Page.HOME)
        theme = UiTheme(activity,prefs, !standalone)
        if(::content.isInitialized)UiMotion.reset(content)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        view.removeAllViews(); view.setBackgroundColor(theme.page)
        header=theme.column()
        view.addView(header,LinearLayout.LayoutParams(-1,-2))
        scroll = ScrollView(activity).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; setBackgroundColor(theme.page) }
        content = theme.column().apply { setPadding(theme.dp(theme.pagePadding),theme.dp(4),theme.dp(theme.pagePadding),theme.dp(20)) }
        scroll.addView(content,ViewGroup.LayoutParams(-1,-2))
        view.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        renderTree(false)
    }
    private fun renderTree(animate: Boolean) {
        // Whole-tree Fade/AutoTransition made the settings surface briefly transparent.
        // Build the next content off-tree, then swap it synchronously; keep header and scroll.
        val oldContent = content
        UiMotion.reset(oldContent)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        val previousY = scroll.scrollY
        rows.clear(); pageRows.clear(); groupRows.clear(); bindings.clear()
        boundKeys = visibleItems().map { it.key }.toSet()
        content = theme.column().apply {
            setBackgroundColor(theme.page)
            setPadding(theme.dp(theme.pagePadding),theme.dp(4),theme.dp(theme.pagePadding),theme.dp(20))
        }
        updateHeader()
        if(page==SettingsCatalog.Page.HOME)home() else category(content,page)
        refreshBindings()
        scroll.removeView(oldContent)
        scroll.addView(content,ViewGroup.LayoutParams(-1,-2))
        if (animate) scroll.post { scroll.scrollTo(0,previousY) }
    }
    private fun title(parent: LinearLayout, value: String) {
        parent.addView(theme.sectionTitle(value))
    }
    private fun group(parent:LinearLayout)=components.card(parent)
    private fun separator(parent:LinearLayout)=components.divider(parent)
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
        title(content, "常用功能")
        val common = group(content)
        visibleItems().filter { it.key == "master_on" || (it.key in pinned && !com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it.key) && !com.yagay.xhongguo.PlayerControlPolicy.isSetting(it.key)) }
            .distinctBy { it.key }.forEach { addItem(common, it, false) }
        entry(common, "管理常用功能", "选择固定在首页的功能", "›") { chooseFavorites() }
        for((section,pages) in SettingsGroups.sections) {
            val visible=pages.filter(::availablePage)
            if(visible.isEmpty())continue
            title(content,section)
            val card=group(content)
            for(category in visible) {
                separator(card)
                val icon=when(category) {
                    SettingsCatalog.Page.BACKGROUND->"layers"
                    SettingsCatalog.Page.AUDIO->"audio"
                    SettingsCatalog.Page.PLAYER->"play"
                    SettingsCatalog.Page.DISPLAY->"display"
                    SettingsCatalog.Page.CONTENT->"grid"
                    SettingsCatalog.Page.ADS->"scan"
                    SettingsCatalog.Page.ADVANCED->"status"
                    SettingsCatalog.Page.TOOLS->"file"
                    else->"tune"
                }
                val count=theme.counter()
                val row=components.navigationRow(category.title,category.summary,icon,count) { open(category) }
                card.addView(row);pageRows[category]=row
                bindings.add { count.text=countLabel(visibleItems().filter { it.page==category }) }
            }
        }
        if (!standalone) {
            title(content,"工具")
            val toolsGroup=group(content)
            entry(toolsGroup,"模块工具与运行状态","打开 Xhongguo 独立 App","›",tools)
            val note=statusNote()
            if(note.isNotBlank() && rawEnabled(PanelPreferences.STATUS)) entry(toolsGroup,"版本兼容状态","查看当前及推荐版本","›") {
                AlertDialog.Builder(theme.dialogContext()).setTitle("版本兼容状态").setMessage(note).setPositiveButton("关闭",null).showStyled(theme)
            }
        } else {
            val note=statusNote()
            if(note.isNotBlank()) content.addView(theme.label(note,12,theme.secondary).apply { setPadding(theme.dp(10),theme.dp(8),theme.dp(10),0) })
        }
    }
    private fun countLabel(items: List<SettingsSchema.Item>): String {
        val switches = items.filter { it.kind == SettingsSchema.Kind.SWITCH || it.kind == SettingsSchema.Kind.ACTION_VISIBILITY }
        return if (switches.isEmpty()) "${items.size} 项" else "${switches.count { if(it.kind==SettingsSchema.Kind.ACTION_VISIBILITY) actionMode(it.key)!=0 else enabled(it.key) }}/${switches.size}"
    }
    private fun category(parent: LinearLayout, category: SettingsCatalog.Page) {
        val list = visibleItems().filter { it.page == category }
        parent.addView(theme.label(category.summary,12,theme.secondary).apply { setPadding(theme.dp(4),0,theme.dp(4),theme.dp(8)) })
        val direct=list.filter(SettingsGroups::direct)
        if(direct.isNotEmpty()) {
            val card=group(parent)
            direct.forEach { addItem(card,it) }
        }
        if (category == SettingsCatalog.Page.CONTROLS) {
            val tabs = theme.row().apply {
                background=theme.card(12,theme.muted)
                setPadding(theme.dp(3),theme.dp(3),theme.dp(3),theme.dp(3))
            }
            for (scope in SettingsGroups.scopes) {
                val current = scope == accordion.scope
                tabs.addView(theme.segment(scope.title,current) {
                    if(scope!=accordion.scope) {
                        accordion.selectScope(scope);renderTree(true)
                        UiMotion.enter(content,UiMotion.Route.SCOPE)
                    }
                },LinearLayout.LayoutParams(0,-2,1f).apply {
                    if(scope==SettingsGroups.scopes.first())marginEnd=theme.dp(4)
                })
            }
            parent.addView(tabs,LinearLayout.LayoutParams(-1,-2).apply { topMargin=theme.dp(6);bottomMargin=theme.dp(6) })
            val destination = SettingsGroups.scopes.first { it != accordion.scope }
            parent.addView(theme.outlinedAction("复制当前配置到" + destination.title,"copy") {
                val values = SettingsGroups.copyScope(accordion.scope,::enabled).filterKeys(::allowed)
                AlertDialog.Builder(theme.dialogContext()).setTitle("复制控件配置")
                    .setMessage("覆盖" + destination.title + "中共有控件的选择；其他控件和总开关不变。")
                    .setNegativeButton("取消",null).setPositiveButton("复制") { _,_ -> set(values) }.showStyled(theme)
            })
            parent.addView(theme.sectionHint("快捷预设"))
            parent.addView(theme.label("保留原生兼容规则，不再禁用其他独立设置",11,theme.secondary).apply { setPadding(0,0,0,theme.dp(5)) })
            val presetRows=listOf(listOf("一键清屏" to "clear","仅保留播放控件" to "playback"),listOf("隐藏所有进度条" to "progress","恢复默认显示" to "reset"))
            for (presetRow in presetRows) {
                val actions=theme.row()
                for ((label,id) in presetRow) actions.addView(theme.outlinedAction(label,when(id) { "clear"->"scan";"playback"->"play";"progress"->"eye-off";else->"refresh" }) {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(label)
                        .setMessage(if(id=="progress" || id=="reset")"将修改首页和全集的相关配置" else "将修改当前播放页面的控件预设；旧版整组规则仍可能影响两种页面")
                        .setNegativeButton("取消",null).setPositiveButton("应用") { _,_ ->
                            val changes=com.yagay.xhongguo.SettingsConsolidation.preset(id,accordion.scope,rawEnabled("progress_off"))
                                .filter { (key,value) -> value!=true || allowed(key) }
                            set(changes)
                        }.showStyled(theme)
                },LinearLayout.LayoutParams(0,-2,1f).apply { if(id==presetRow.first().second)marginEnd=theme.dp(6) })
                parent.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=theme.dp(6) })
            }
        }
        if(category==SettingsCatalog.Page.CONTROLS)parent.addView(theme.sectionHint("控件分类"))
        val groupList=SettingsGroups.groups(category,accordion.scope,list)
        val groupsCard=if(groupList.isNotEmpty())group(parent) else parent
        for (g in groupList) {
            separator(groupsCard)
            val expanded = accordion.group == g.id
            val row = theme.row().apply {
                minimumHeight=theme.dp(theme.groupHeight); setPadding(theme.dp(10),theme.dp(3),theme.dp(10),theme.dp(3))
                background=theme.groupBackground(expanded)
                isFocusable=true
                setOnClickListener {
                    accordion.toggleGroup(g.id);renderTree(true)
                    expandedBody?.let { UiMotion.enter(it,UiMotion.Route.GROUP) }
                    revealRow(groupRows[g.id])
                }
            }
            val groupIcon=when(g.title) {
                "顶部控件"->"panel-top";"右侧控件"->"panel-right";"底部导航"->"panel-bottom"
                "视频信息"->"info";"播放控件","播放","播放时间","播放器界面"->"play"
                "原有清屏模式"->"layers";"沉浸显示","外观"->"display";"手势"->"tune"
                else->"grid"
            }
            row.addView(UiIcon(activity,groupIcon,if(expanded)theme.accent else theme.secondary),LinearLayout.LayoutParams(theme.dp(24),theme.dp(24)).apply { marginEnd=theme.dp(6) })
            row.addView(theme.label(g.title,15,if (expanded) theme.accent else theme.text,true),LinearLayout.LayoutParams(0,-2,1f))
            val count = theme.counter(expanded)
            row.addView(count)
            bindings.add { count.text=countLabel(g.items) }
            row.addView(UiIcon(activity,if(expanded)"chevron-up" else "chevron-down",if(expanded)theme.accent else theme.secondary),LinearLayout.LayoutParams(theme.dp(20),theme.dp(20)).apply { marginStart=theme.dp(4) })
            row.contentDescription = g.title + if (expanded) "，已展开" else "，已收起"
            groupsCard.addView(row,LinearLayout.LayoutParams(-1,-2)); groupRows[g.id]=row
            if (expanded) {
                val body = theme.column().apply {
                    background=theme.shape(theme.surface,theme.controlRadius)
                    clipToOutline=true
                    setPadding(theme.dp(4),theme.dp(4),theme.dp(4),theme.dp(4))
                }
                groupsCard.addView(body,LinearLayout.LayoutParams(-1,-2))
                expandedBody=body
                val selectable = g.items.filter { SettingsGroups.compact(it) || it.kind==SettingsSchema.Kind.ACTION_VISIBILITY }
                if (selectable.size > 1) {
                    val actions = theme.row()
                    fun bulk(label: String, value: (SettingsSchema.Item) -> Boolean) {
                        val action = theme.outlinedAction(label) {
                            val changes = selectable.filter { allowed(it.key) && dependencyReady(it) }.flatMap { item ->
                                (if(item.kind==SettingsSchema.Kind.ACTION_VISIBILITY)
                                    com.yagay.xhongguo.SettingsConsolidation.modeValues(item.key,if(value(item))2 else 0)
                                else switchValues(item.key,value(item))).entries
                            }.associate { it.key to it.value }
                            if (changes.isNotEmpty()) set(changes)
                        }
                        actions.addView(action,LinearLayout.LayoutParams(0,-2,1f).apply { if(label!="反选")marginEnd=theme.dp(4) })
                        bindings.add { action.isEnabled=selectable.any { allowed(it.key) && dependencyReady(it) }; action.alpha=if (action.isEnabled) 1f else .5f }
                    }
                    bulk("全选") { true }; bulk("全不选") { false }; bulk("反选") { if(it.kind==SettingsSchema.Kind.ACTION_VISIBILITY)actionMode(it.key)==0 else !enabled(it.key) }
                    body.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=theme.dp(5) })
                }
                g.items.forEach { addItem(body,it,compact=SettingsGroups.compact(it)) }
            }
        }
        parent.addView(theme.quietAction("重置本分类","refresh") {
            confirmReset(SettingsSchema.items.filter { it.page == category },"重置本分类")
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin=theme.dp(4) })
    }
    fun confirmReset(items: List<SettingsSchema.Item> = SettingsSchema.items, heading: String = "恢复默认设置") {
        AlertDialog.Builder(theme.dialogContext()).setTitle(heading)
            .setMessage("将恢复所选设置的默认值，不清除账号、收藏或视频缓存。")
            .setNegativeButton("取消", null).setPositiveButton("恢复") { _, _ ->
                set(items.filter { allowed(it.key) && (standalone || it.key !in PanelPreferences.keys) }.flatMap { SettingsSchema.defaults(it).entries }.associate { it.key to it.value })
            }.showStyled(theme)
    }
    private fun chooseFavorites() {
        val options = visibleItems().filter { it.kind in setOf(SettingsSchema.Kind.SWITCH,SettingsSchema.Kind.SPEED_MODE,SettingsSchema.Kind.DOWNLOAD_MODE) && it.key != "master_on" && it.key !in PanelPreferences.keys && !com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it.key) && !com.yagay.xhongguo.PlayerControlPolicy.isSetting(it.key) && allowed(it.key) }
        val draft = options.map { it.key in pinned }.toBooleanArray()
        AlertDialog.Builder(theme.dialogContext()).setTitle("常用功能")
            .setMultiChoiceItems(options.map { it.title }.toTypedArray(), draft) { _, i, checked -> draft[i] = checked }
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                pinned.removeAll { com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it) || it in options.map { option -> option.key } }; pinned.addAll(options.filterIndexed { i, _ -> draft[i] }.map { it.key })
                favorites.edit().putStringSet("keys", pinned.toSet()).apply(); renderTree(false)
            }.showStyled(theme)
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
        SettingsSchema.Kind.PANEL_MODE -> arrayOf("底部面板","居中面板","全屏设置")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.PANEL_DENSITY -> arrayOf("跟随模块","标准","紧凑")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.PANEL_PERCENT -> int(item.key,PanelPreferences.defaultInt(item.key)).toString()+"%"
        SettingsSchema.Kind.MODE -> arrayOf("关闭","持续播放","迷你播放条","小窗播放")[mode()]
        SettingsSchema.Kind.SPEED -> "${prefs.getFloat(item.key,1f)}×"
        SettingsSchema.Kind.ACTION_VISIBILITY -> arrayOf("正常显示","隐藏数字","全部隐藏")[actionMode(item.key)]
        SettingsSchema.Kind.SPEED_MODE -> if(rawEnabled("default_speed")) "${prefs.getFloat("default_speed_value",1f)}×" else "关闭"
        SettingsSchema.Kind.DOWNLOAD_MODE -> if(rawEnabled("download_limit_unlimit")) "自定义" else "关闭"
        SettingsSchema.Kind.TIMELINE_PARAMETER -> TimelinePreferences.spec(item.key).let { it.label(int(it.key,it.default)) }
        SettingsSchema.Kind.MINI_RATIO -> arrayOf("自动适配","固定 9:16","裁剪填充")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.DELAY -> "${ModuleSettingsStore.externalResumeDelay(prefs)/1000.0} 秒"
        SettingsSchema.Kind.THEME -> arrayOf("跟随系统","浅色","深色","纯黑")[int(item.key).coerceIn(0,3)]
        SettingsSchema.Kind.DENSITY -> arrayOf("标准","紧凑")[int(item.key).coerceIn(0,1)]
        SettingsSchema.Kind.COLOR -> UiPalette.choice(int(item.key,UiPalette.DEFAULT)).name
        SettingsSchema.Kind.CUSTOM_COLOR -> "#%06X".format(int(item.key,UiPalette.DEFAULT_RGB) and 0xFFFFFF)
        else -> "设置"
    }
    private fun addItem(parent: LinearLayout,item: SettingsSchema.Item,remember: Boolean = true,
                        locate: (() -> Unit)? = null,compact: Boolean = false) {
        separator(parent)
        val row = theme.row().apply {
            minimumHeight=theme.dp(if(compact)48 else theme.settingsHeight)
            setPadding(theme.dp(8),theme.dp(if (compact) 3 else 7),theme.dp(6),theme.dp(if (compact) 3 else 7))
            background=theme.clickBackground()
            isFocusable=true
        }
        val labels=theme.column()
        labels.addView(theme.label(item.title,if (compact) 14 else 15,theme.text,false))
        val detail=theme.label("",12,theme.secondary)
        labels.addView(detail)
        row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val status=theme.label("",12,theme.secondary,true).apply {
            gravity=Gravity.CENTER;setPadding(theme.dp(8),theme.dp(5),theme.dp(8),theme.dp(5))
            maxLines=2;maxWidth=theme.dp(116)
        }
        row.addView(status,LinearLayout.LayoutParams(-2,-2).apply { marginStart=theme.dp(5) })
        val control: CompoundButton? = if (item.kind == SettingsSchema.Kind.SWITCH) {
            val button = if (compact) CheckBox(theme.dialogContext()).apply {
                buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(theme.accent,theme.secondary))
            } else theme.toggle()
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
                gravity=Gravity.CENTER; minimumWidth=theme.dp(32); minimumHeight=theme.dp(48)
                background=theme.clickBackground(theme.surface,8)
                contentDescription=item.title+"的说明"; isFocusable=true
                setOnClickListener {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(item.title)
                        .setMessage(description(item)).setPositiveButton("关闭",null).showStyled(theme)
                }
            }
            row.addView(info)
        } else if (locate != null) row.addView(theme.action("›",locate).apply { contentDescription="定位到设置" })
        val update = {
            val supported=allowed(item.key)
            val ready=supported && dependencyReady(item)
            detail.text=description(item)
            detail.visibility=if (compact && ready) View.GONE else View.VISIBLE
            val modified=when(item.kind) {
                SettingsSchema.Kind.ACTION_VISIBILITY -> actionMode(item.key)!=0
                SettingsSchema.Kind.SPEED_MODE -> rawEnabled("default_speed")
                SettingsSchema.Kind.DOWNLOAD_MODE -> rawEnabled("download_limit_unlimit")
                else -> false
            }
            status.text=if (!supported) "不支持" else if (!ready) "未启用上级" else if (control==null) displayValue(item)+"  ›" else ""
            status.background=theme.valueBackground(modified,ready)
            status.setTextColor(if(modified && ready)theme.accent else theme.secondary)
            status.setOnClickListener(if(control==null && ready)View.OnClickListener { edit(item) } else null)
            status.isClickable=control==null && ready
            status.isFocusable=control==null && ready
            status.visibility=if (status.text.isEmpty()) View.GONE else View.VISIBLE
            row.alpha=if (ready) 1f else .68f
            row.isClickable=ready
            control?.let { it.isEnabled=ready; it.isChecked=enabled(item.key) }
            Unit
        }
        bindings.add(update)
        updating=true
        try { update() } finally { updating=false }
        parent.addView(row)
        if (remember) rows[item.key]=row
    }
    private fun mode() = if (enabled("in_app_continuous_playback") && allowed("in_app_continuous_playback"))
        if(rawEnabled("in_app_audio_bar")) 2 else 1
        else if (enabled("in_app_mini_player") && allowed("in_app_mini_player")) 3 else 0
    private fun choices(title: String, labels: Array<String>, checked: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(theme.dialogContext()).setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, i -> dialog.dismiss(); apply(i) }
            .setNegativeButton("取消", null).showStyled(theme)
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
            SettingsSchema.Kind.PANEL_MODE -> choices(item.title,arrayOf("底部面板","居中面板","全屏设置"),int(item.key).coerceIn(0,2)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.PANEL_DENSITY -> choices(item.title,arrayOf("跟随模块","标准","紧凑"),int(item.key).coerceIn(0,2)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.PANEL_PERCENT -> editPanelPercent(item)
            SettingsSchema.Kind.TIMELINE_PARAMETER -> editTimelineParameter(item)
            SettingsSchema.Kind.MINI_RATIO -> choices(item.title,arrayOf("自动适配","固定 9:16","裁剪填充"),int(item.key).coerceIn(0,2)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.THEME -> choices(item.title, arrayOf("跟随系统", "浅色", "深色", "纯黑"), int(item.key)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.DENSITY -> choices(item.title, arrayOf("标准", "紧凑"), int(item.key)) { set(mapOf(item.key to it)) }
            SettingsSchema.Kind.COLOR -> choosePalette(item.title)
            SettingsSchema.Kind.CUSTOM_COLOR -> editCustomColor()
            SettingsSchema.Kind.LIMITS -> editLimits()
            else -> Unit
        }
    }
    private fun choosePalette(title:String) {
        val box=theme.column().apply { setPadding(theme.dp(12),theme.dp(4),theme.dp(12),theme.dp(8)) }
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle(title).setView(box).setNegativeButton("取消",null).create()
        for(choice in UiPalette.choices) {
            val selected=choice.id==theme.paletteId
            val row=theme.row().apply {
                minimumHeight=theme.dp(48);background=theme.clickBackground(if(selected)theme.accentSoft else theme.surface)
                setPadding(theme.dp(8),theme.dp(4),theme.dp(8),theme.dp(4))
                val rgb=if(choice.id==UiPalette.CUSTOM)theme.customRgb else if(theme.dark)choice.dark else choice.light
                addView(View(activity).apply { background=theme.shape(0xFF000000.toInt() or UiPalette.readable(rgb,theme.dark),50) },LinearLayout.LayoutParams(theme.dp(28),theme.dp(28)).apply { marginEnd=theme.dp(12) })
                addView(theme.label(choice.name,15,if(selected)theme.accent else theme.text,selected),LinearLayout.LayoutParams(0,-2,1f))
                if(selected)addView(theme.label("✓",18,theme.accent,true))
                isFocusable=true;setOnClickListener {
                    dialog.dismiss()
                    if(choice.id==UiPalette.CUSTOM)editCustomColor() else set(mapOf("ui_color" to choice.id))
                }
            }
            box.addView(row)
        }
        dialog.show();UiDialogs.style(dialog,theme)
    }
    private fun editCustomColor() {
        val box=theme.column().apply { setPadding(theme.dp(20),theme.dp(8),theme.dp(20),theme.dp(8)) }
        val input=EditText(theme.dialogContext()).apply {
            setSingleLine(true);setText("#%06X".format(theme.customRgb and 0xFFFFFF));setTextColor(theme.text)
            hint="#287C68";selectAll()
        }
        box.addView(theme.label("输入六位 HEX 色值，自动适配浅色及深色对比度。",12,theme.secondary))
        box.addView(input)
        val preview=theme.label("颜色预览",14,theme.onAccent,true).apply { gravity=Gravity.CENTER;minimumHeight=theme.dp(48) }
        box.addView(preview)
        fun updatePreview() { UiPalette.parse(input.text.toString())?.let { rgb->
            val c=UiPalette.readable(rgb,theme.dark)
            preview.background=theme.shape(0xFF000000.toInt() or c,theme.controlRadius)
            preview.setTextColor(0xFF000000.toInt() or UiPalette.foreground(c))
        } }
        input.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){ updatePreview() }
            override fun afterTextChanged(s:Editable?){}
        })
        updatePreview()
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle("自定义主题颜色").setView(box)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).create()
        dialog.show();UiDialogs.style(dialog,theme)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val rgb=UiPalette.parse(input.text.toString())
            if(rgb==null)input.error="请输入六位 HEX 色值" else if(set(mapOf("ui_custom_rgb" to rgb,"ui_color" to UiPalette.CUSTOM)))dialog.dismiss()
        }
    }
    private fun editPanelPercent(item:SettingsSchema.Item) {
        val min=if(item.key==PanelPreferences.HEIGHT)30 else 0
        val max=if(item.key==PanelPreferences.HEIGHT)100 else 80
        val initial=int(item.key,PanelPreferences.defaultInt(item.key)).coerceIn(min,max)
        val box=theme.column().apply { setPadding(theme.dp(20),theme.dp(12),theme.dp(20),theme.dp(8)) }
        val value=theme.label(initial.toString()+"%",18,theme.text,true).apply { gravity=Gravity.CENTER }
        val slider=SeekBar(theme.dialogContext()).apply { this.max=max-min;progress=initial-min;contentDescription=item.title }
        box.addView(value);box.addView(slider)
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean){value.text=(p+min).toString()+"%"}
            override fun onStartTrackingTouch(bar:SeekBar){}
            override fun onStopTrackingTouch(bar:SeekBar){}
        })
        AlertDialog.Builder(theme.dialogContext()).setTitle(item.title).setView(box).setNegativeButton("取消",null)
            .setNeutralButton("恢复默认"){ _,_->set(mapOf(item.key to PanelPreferences.defaultInt(item.key))) }
            .setPositiveButton("保存"){ _,_->set(mapOf(item.key to slider.progress+min)) }.showStyled(theme)
    }
    fun savePanelPosition() {
        if(standalone)return
        val local=activity.getSharedPreferences("xh_panel_position",Context.MODE_PRIVATE)
        if(!rawEnabled(PanelPreferences.POSITION)){local.edit().clear().apply();return}
        rememberPosition()
        local.edit().putString("page",page.name).putString("group",accordion.group)
            .putString("scope",accordion.scope.name).putInt("scroll",scrollPositions[page] ?: 0).apply()
    }
    fun restorePanelPosition() {
        if(standalone || !rawEnabled(PanelPreferences.POSITION))return
        val local=activity.getSharedPreferences("xh_panel_position",Context.MODE_PRIVATE)
        val dest=runCatching { SettingsCatalog.Page.valueOf(local.getString("page","HOME") ?: "HOME") }.getOrDefault(SettingsCatalog.Page.HOME)
        val scope=runCatching { PlayerControlPolicy.Scope.valueOf(local.getString("scope","HOME") ?: "HOME") }.getOrDefault(PlayerControlPolicy.Scope.HOME)
        accordion.selectScope(scope)
        if(dest!=SettingsCatalog.Page.HOME && !availablePage(dest))return
        val y=local.getInt("scroll",0)
        if(dest!=SettingsCatalog.Page.HOME) {
            openGroups[dest]=local.getString("group",null)
            scrollPositions[dest]=y
            open(dest)
        }
        scroll.post { scroll.scrollTo(0,y) }
    }
    private fun editTimelineParameter(item:SettingsSchema.Item) {
        val spec=TimelinePreferences.spec(item.key)
        val initial=spec.normalize(int(spec.key,spec.default))
        if(spec.labels.isNotEmpty()) {
            choices(item.title,spec.labels.toTypedArray(),initial-spec.values.first) { set(mapOf(spec.key to it+spec.values.first)) }
            return
        }
        val box=theme.column().apply { setPadding(theme.dp(20),theme.dp(12),theme.dp(20),theme.dp(8)) }
        val value=theme.label(spec.label(initial),18,theme.text,true).apply { gravity=Gravity.CENTER }
        box.addView(value)
        val slider=SeekBar(theme.dialogContext()).apply {
            max=spec.values.last-spec.values.first
            progress=initial-spec.values.first
            progressTintList=ColorStateList.valueOf(theme.accent)
            thumbTintList=ColorStateList.valueOf(theme.accent)
            contentDescription=item.title
        }
        box.addView(slider,LinearLayout.LayoutParams(-1,-2))
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { value.text=spec.label(p+spec.values.first) }
            override fun onStartTrackingTouch(bar:SeekBar) {}
            override fun onStopTrackingTouch(bar:SeekBar) {}
        })
        box.addView(theme.label(item.summary,12,theme.secondary))
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle(item.title).setView(box)
            .setNegativeButton("取消",null)
            .setNeutralButton("默认",null)
            .setPositiveButton("保存") { _,_->set(mapOf(spec.key to slider.progress+spec.values.first)) }.create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            slider.progress=spec.default-spec.values.first
        } }
        dialog.show();UiDialogs.style(dialog,theme)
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
        dialog.show();UiDialogs.style(dialog,theme)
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
    fun showSearch() { rememberPosition();searching = true; query = ""; renderSearch("");UiMotion.enter(content,UiMotion.Route.SEARCH) }
    private fun renderSearch(value: String) {
        if(::content.isInitialized)UiMotion.reset(content)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        theme = UiTheme(activity, prefs, !standalone); boundKeys=visibleItems().map { it.key }.toSet(); view.removeAllViews(); view.setBackgroundColor(theme.page); rows.clear(); bindings.clear()
        onNavigationChanged(false)
        val bar = theme.row().apply { setPadding(theme.dp(theme.pagePadding), theme.dp(4), theme.dp(theme.pagePadding), theme.dp(4)) }
        bar.addView(theme.action("‹") { back() }.apply { contentDescription = "返回" })
        val input = EditText(theme.dialogContext()).apply {
            hint = "搜索设置"; setSingleLine(true); textSize = 16f; setText(value); setSelection(text.length)
            setTextColor(theme.text); setHintTextColor(theme.secondary)
            background=theme.outlinedClick(theme.surface,theme.controlOutline,theme.controlRadius)
            setPadding(theme.dp(12),0,theme.dp(12),0)
        }
        bar.addView(input, LinearLayout.LayoutParams(0, theme.dp(48), 1f).apply { marginStart=theme.dp(6);marginEnd=theme.dp(6) })
        bar.addView(theme.action("清除") { input.setText("") })
        if(!standalone)bar.addView(components.iconButton("close","关闭设置",close),LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        view.addView(bar)
        scroll = ScrollView(activity)
        content = theme.column().apply { setPadding(theme.dp(theme.pagePadding), 0, theme.dp(theme.pagePadding), theme.dp(20)) }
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
            val items = SettingsSchema.search(q).filter { PanelPreferences.visible(it.key,rawEnabled(PanelPreferences.ENTRY),standalone) }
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
