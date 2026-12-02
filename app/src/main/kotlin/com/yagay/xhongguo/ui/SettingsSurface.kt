package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsKeys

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
import com.yagay.xhongguo.hooks.RuntimeSettingsValues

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
    private var theme = UiTheme(activity, prefs)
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
    private var saving = false
    private var boundSaving=false
    private var revision=RuntimeSettingsValues(prefs.all)
    private val pendingWrites=linkedMapOf<String,Any>()
    private val pendingSaved=ArrayList<()->Unit>()
    private val history = activity.getSharedPreferences("ui_search_history", Context.MODE_PRIVATE)
    private val favorites = activity.getSharedPreferences("ui_favorites", Context.MODE_PRIVATE)
    private val pinned = linkedSetOf("system_media_playback").apply {
        if (favorites.contains("keys")) {
            clear()
            addAll(favorites.getStringSet("keys", emptySet()).orEmpty().map(com.yagay.xhongguo.SettingsConsolidation::primary))
        }
    }
    private fun rawEnabled(key:String)=if(key==PlayerControlPolicy.NAVIGATION_MASTER)revision.navigationEnabled() else revision.getBoolean(key,SettingsCatalog.definition(key).defaultEnabled)
    private fun enabled(key: String): Boolean = when(key) {
        in PlayerControlPolicy.authorGroups -> PlayerControlPolicy.authorHidden(key,::rawEnabled)
        com.yagay.xhongguo.SettingsConsolidation.MALL -> com.yagay.xhongguo.SettingsConsolidation.mallDisabled(revision.navigationEnabled(),::rawEnabled)
        com.yagay.xhongguo.SettingsConsolidation.timer -> rawEnabled(key) || rawEnabled(com.yagay.xhongguo.SettingsConsolidation.timerAlias)
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.HOME),
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.SERIES) -> rawEnabled(key) || rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS)
        else -> rawEnabled(key)
    }
    private fun switchValues(key:String,value:Boolean):Map<String,Any> =
        if(key in PlayerControlPolicy.Scope.entries.map(com.yagay.xhongguo.SettingsConsolidation::progressKey))
            com.yagay.xhongguo.SettingsConsolidation.progressValues(key,value,rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS))
        else com.yagay.xhongguo.SettingsConsolidation.booleanValues(key,value)
    private fun actionMode(key:String)=com.yagay.xhongguo.SettingsConsolidation.mode(rawEnabled(key),
        rawEnabled(com.yagay.xhongguo.SettingsConsolidation.pairs.getValue(key)))
    private fun int(key: String, fallback: Int = 0) = revision.getInt(key, fallback)
    private var availability = FeatureAvailabilityRegistry.forUi(activity)
    private fun state(key: String) = (availability[key] ?: availability[FeatureAvailabilityPolicy.key(key)])?.state ?: FeatureAvailabilityPolicy.State.UNKNOWN
    private fun allowed(key: String) = state(key) != FeatureAvailabilityPolicy.State.UNSUPPORTED
    // Availability and dependencies affect interaction, never visibility.
    private fun dependencyReady(item: SettingsSchema.Item): Boolean =
        item.parents.all { enabled(it) && allowed(it) } &&
            (item.key !in setOf("continuity_protect_unknown_pause","continuity_protect_unknown_stop") || mode()!=0) &&
            SettingsGroups.modeRelevant(item.key,mode(),rawEnabled("mini_fallback_bar")) &&
            (item.key==com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE || item.key !in com.yagay.xhongguo.DanmakuMenuPolicy.keys || !rawEnabled(com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE)) &&
            (item.key != "restore_controls_pause" || listOf(SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, SettingsKeys.LEGACY_HIDE_PROGRESS, PlayerControlPolicy.MASTER).any { enabled(it) && allowed(it) })
    private fun availablePage(target: SettingsCatalog.Page) = SettingsSchema.visibleItems.any { SettingsCatalog.contains(target,it.page) }
    private var forcedVisibleKey:String?=null
    private fun relevant(item:SettingsSchema.Item)=item.key==forcedVisibleKey || SettingsGroups.modeRelevant(item.key,mode(),rawEnabled("mini_fallback_bar"))
    private fun set(values: Map<String, Any>, onSaved: () -> Unit = {}) {
        if (values.any { (key, value) -> value == true && !allowed(key) }) {
            Toast.makeText(activity, "当前客户端不支持此功能", Toast.LENGTH_SHORT).show()
            refresh()
            return
        }
        pendingWrites.putAll(values)
        pendingSaved.add(onSaved)
        flushWrites()
    }
    private fun flushWrites() {
        if(saving || pendingWrites.isEmpty())return
        val transaction=pendingWrites.toMap()
        val callbacks=pendingSaved.toList()
        pendingWrites.clear();pendingSaved.clear()
        saving=true
        if(!activity.isDestroyed && !activity.isFinishing)refreshBindings()
        com.yagay.xhongguo.SettingsWriteDispatcher.submit({ write(transaction) }) { ok ->
            saving=false
            try {
                if(!activity.isDestroyed && !activity.isFinishing) {
                    refresh()
                    if(ok)callbacks.forEach { callback->runCatching(callback) }
                    else Toast.makeText(activity,"保存或同步失败，请检查当前设置",Toast.LENGTH_LONG).show()
                }
            } finally {
                // Persist queued edits even if the settings Activity was closed.
                flushWrites()
            }
        }
    }
    init { com.yagay.xhongguo.MineMenuPolicy.remember(prefs.all.keys); render() }
    private fun refreshBindings() {
        updating = true
        try { bindings.toList().forEach { it() };boundSaving=saving } finally { updating = false }
    }
    fun refresh() {
        val oldRelevant=if(page==SettingsCatalog.Page.BACKGROUND)SettingsSchema.visibleItems.filter { it.page==page && relevant(it) }.map { it.key } else emptyList()
        val nextRevision=RuntimeSettingsValues(prefs.all)
        com.yagay.xhongguo.MineMenuPolicy.remember(nextRevision.keys)
        val nextAvailability=FeatureAvailabilityRegistry.forUi(activity)
        val stateChanged=revision!=nextRevision || availability!=nextAvailability || boundSaving!=saving
        revision=nextRevision
        availability=nextAvailability
        val nextTheme = UiTheme(activity,prefs)
        val keys = SettingsSchema.visibleItems.map { it.key }.toSet()
        val styleChanged = nextTheme.mode != theme.mode || nextTheme.compact != theme.compact ||
            nextTheme.accent != theme.accent || nextTheme.dark != theme.dark || nextTheme.paletteId != theme.paletteId || nextTheme.customRgb != theme.customRgb
        val pos = if (::scroll.isInitialized) scroll.scrollY else 0
        if (searching) {
            if (styleChanged || keys != boundKeys) renderSearch(query)
            else if(stateChanged) { searchRefresh?.invoke();refreshBindings() }
        } else if (styleChanged || keys != boundKeys) {
            render()
            scroll.post { scroll.scrollTo(0,pos) }
        } else if(page==SettingsCatalog.Page.BACKGROUND && oldRelevant!=SettingsSchema.visibleItems.filter { it.page==page && relevant(it) }.map { it.key }) {
            renderTree(true)
        } else if(stateChanged)refreshBindings()
    }
    fun open(target: SettingsCatalog.Page, key: String? = null) {
        val previousPage=page
        val primary=key?.let(com.yagay.xhongguo.SettingsConsolidation::primary)
        val item = SettingsSchema.visibleItems.firstOrNull { it.key == primary }
        rememberPosition()
        item?.let { SettingsGroups.scope(it)?.let(accordion::selectScope) }
        val group = item?.let { value -> SettingsGroups.groups(value.page,accordion.scope,SettingsSchema.visibleItems)
            .firstOrNull { g -> g.items.any { it.key == value.key } }?.id }
        val destination=item?.page ?: SettingsCatalog.canonical(target)
        forcedVisibleKey=primary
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
        open(SettingsCatalog.parent(page))
        return true
    }
    private fun updateHeader() {
        header.removeAllViews()
        val actions=theme.row()
        if(page==SettingsCatalog.Page.HOME)actions.addView(theme.action("搜索") { showSearch() })
        if(!standalone && page==SettingsCatalog.Page.HOME)actions.addView(theme.action("关闭",close),LinearLayout.LayoutParams(-2,-2).apply { marginStart=theme.dp(4) })
        header.addView(components.toolbar(if(page==SettingsCatalog.Page.HOME)"功能设置" else page.title,
            if(page==SettingsCatalog.Page.HOME)null else { { back();Unit } },actions),LinearLayout.LayoutParams(-1,-2))
        onNavigationChanged(isRoot)
    }
    private fun render() {
        revision=RuntimeSettingsValues(prefs.all)
        searchRefresh = null
        availability = FeatureAvailabilityRegistry.forUi(activity)
        if (page != SettingsCatalog.Page.HOME && !availablePage(page)) accordion.open(SettingsCatalog.Page.HOME)
        theme = UiTheme(activity,prefs)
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
        boundKeys = SettingsSchema.visibleItems.map { it.key }.toSet()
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
        SettingsSchema.visibleItems.filter { it.key == "master_on" || (it.key in pinned && SettingsGroups.favorite(it)) }
            .distinctBy { it.key }.forEach { addItem(common, it, false) }
        entry(common, "管理常用功能", "选择固定在首页的功能", "›") { chooseFavorites() }
        val note = statusNote()
        if (note.isNotBlank()) content.addView(theme.label(note, 12, theme.secondary).apply {
            setPadding(theme.dp(10), theme.dp(8), theme.dp(10), 0)
        })
        for((section,pages) in SettingsGroups.sections) {
            val visible=pages.filter(::availablePage)
            if(visible.isEmpty())continue
            title(content,section)
            val card=group(content)
            for(category in visible) {
                separator(card)
                val icon=category.icon
                val count=theme.counter()
                val row=components.navigationRow(category.title,category.summary,icon,count) { open(category) }
                card.addView(row);pageRows[category]=row
                bindings.add { count.text=countLabel(SettingsSchema.visibleItems.filter { SettingsCatalog.contains(category,it.page) }) }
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
        val list = SettingsSchema.visibleItems.filter { it.page == category && (category!=SettingsCatalog.Page.BACKGROUND || relevant(it)) }
        parent.addView(theme.label(category.summary,12,theme.secondary).apply { setPadding(theme.dp(4),0,theme.dp(4),theme.dp(8)) })
        val direct=list.filter(SettingsGroups::direct)
        if(direct.isNotEmpty()) {
            val card=group(parent)
            direct.forEach { addItem(card,it) }
        }
        val children=SettingsCatalog.children(category).filter(::availablePage)
        if(children.isNotEmpty()) {
            val card=group(parent)
            for(child in children) {
                val count=theme.counter()
                card.addView(components.navigationRow(child.title,child.summary,child.icon,count) { open(child) })
                bindings.add { count.text=countLabel(SettingsSchema.visibleItems.filter { it.page==child }) }
            }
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
            parent.addView(theme.label("预设只调整播放器控件；旧版清屏规则在本页下方管理，进度条单独设置位于播放器显示",11,theme.secondary).apply { setPadding(0,0,0,theme.dp(5)) })
            val presetRows=listOf(listOf("一键清屏" to "clear","仅保留播放控件" to "playback"),listOf("恢复自定义控件" to "reset"))
            for (presetRow in presetRows) {
                val actions=theme.row()
                for ((label,id) in presetRow) actions.addView(theme.outlinedAction(label,when(id) { "clear"->"scan";"playback"->"play";"progress"->"eye-off";else->"refresh" }) {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(label)
                        .setMessage(if(id=="progress" || id=="reset")"将修改首页和全集的播放器控件配置，不修改页面导航" else "将修改当前播放页面的独立控件，不修改页面导航；旧版规则仍独立生效")
                        .setNegativeButton("取消",null).setPositiveButton("应用") { _,_ ->
                            val changes=com.yagay.xhongguo.SettingsConsolidation.preset(id,accordion.scope,rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS))
                                .filter { (key,value) -> value!=true || allowed(key) }
                            set(changes)
                        }.showStyled(theme)
                },LinearLayout.LayoutParams(0,-2,1f).apply { if(id==presetRow.first().second)marginEnd=theme.dp(6) })
                parent.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=theme.dp(6) })
            }
        }
        if(category==SettingsCatalog.Page.CONTROLS)parent.addView(theme.sectionHint("按显示位置清理控件"))
        val groupList=SettingsGroups.groups(category,accordion.scope,list)
        var accordionCard:LinearLayout?=null
        for (g in groupList) {
            if(!SettingsGroups.collapsible(category,g)) {
                accordionCard=null
                val staticBody=group(parent)
                staticBody.addView(theme.sectionHint(g.title))
                g.items.forEach { addItem(staticBody,it,compact=SettingsGroups.compact(it)) }
                continue
            }
            val groupsCard=accordionCard ?: group(parent).also { accordionCard=it }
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
            val groupIcon=g.icon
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
                if(category==SettingsCatalog.Page.DISPLAY && g.items.any { it.key in SettingsCatalog.progressKeys }) {
                    entry(body,"播放器控件隐藏总开关","单独隐藏某页进度条需启用；跳转到播放器控件设置","›") { open(SettingsCatalog.Page.CONTROLS,PlayerControlPolicy.MASTER) }
                }
                // Progress switches can atomically split the old global flag; do not combine them as a bulk edit.
                val selectable = g.items.filter { it.key !in SettingsCatalog.progressKeys && (SettingsGroups.compact(it) || it.kind==SettingsSchema.Kind.ACTION_VISIBILITY) }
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
                if(category==SettingsCatalog.Page.MENUS && g.items.any { it.key==com.yagay.xhongguo.VideoMenuPolicy.MASTER }) {
                    g.items.filter { it.key==com.yagay.xhongguo.VideoMenuPolicy.MASTER }.forEach { addItem(body,it) }
                    g.items.filter { it.key!=com.yagay.xhongguo.VideoMenuPolicy.MASTER }.groupBy { SettingsGroups.menuSection(it.key) }.forEach { (label,items)->
                        body.addView(theme.sectionHint(label))
                        items.forEach { addItem(body,it,compact=SettingsGroups.compact(it)) }
                    }
                } else g.items.forEach { addItem(body,it,compact=SettingsGroups.compact(it)) }
            }
        }
        parent.addView(theme.quietAction("重置当前页面","refresh") {
            confirmReset(SettingsSchema.items.filter { it.page == category },"重置当前页面")
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin=theme.dp(4) })
    }
    fun confirmReset(items: List<SettingsSchema.Item> = SettingsSchema.items, heading: String = "恢复默认设置") {
        AlertDialog.Builder(theme.dialogContext()).setTitle(heading)
            .setMessage("将恢复所选设置的默认值，不清除账号、收藏或视频缓存。")
            .setNegativeButton("取消", null).setPositiveButton("恢复") { _, _ ->
                set(items.filter { allowed(it.key) }.flatMap { SettingsSchema.defaults(it).entries }.associate { it.key to it.value })
            }.showStyled(theme)
    }
    private fun chooseFavorites() {
        val options = SettingsSchema.visibleItems.filter { SettingsGroups.favorite(it) && allowed(it.key) }
        val draft = options.map { it.key in pinned }.toBooleanArray()
        AlertDialog.Builder(theme.dialogContext()).setTitle("常用功能")
            .setMultiChoiceItems(options.map { it.title }.toTypedArray(), draft) { _, i, checked -> draft[i] = checked }
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                pinned.removeAll { com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it) || it in options.map { option -> option.key } }; pinned.addAll(options.filterIndexed { i, _ -> draft[i] }.map { it.key })
                favorites.edit().putStringSet("keys", pinned.toSet()).apply(); renderTree(false)
            }.showStyled(theme)
    }
    private fun description(item: SettingsSchema.Item): String {
        val status = availability[item.key] ?: availability[FeatureAvailabilityPolicy.key(item.key)]
        return listOf(item.summary,item.note,
            if (item.key in FeatureAvailabilityPolicy.experimental) "实验功能" else "",
            if (!dependencyReady(item)) when {
                item.key in SettingsCatalog.progressKeys -> "需开启播放器控件隐藏总开关；原设置保留"
                item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE -> "弹幕点击菜单已禁用；原设置保留"
                item.key in setOf("mini_window_ratio","mini_fallback_bar","mini_audio_bar_theme","continuity_protect_unknown_pause","continuity_protect_unknown_stop") -> "当前持续播放模式不适用；原设置保留"
                else -> "需开启上级功能；原设置保留"
            } else "",

            when (status?.state) {
                FeatureAvailabilityPolicy.State.UNSUPPORTED -> status.reason
                FeatureAvailabilityPolicy.State.PARTIAL -> "部分适配 · 实际效果待验证"
                FeatureAvailabilityPolicy.State.UNKNOWN -> "尚未检测"
                else -> ""
            }).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }
    private fun displayValue(item: SettingsSchema.Item): String = when(item.kind) {
        SettingsSchema.Kind.MODE -> com.yagay.xhongguo.AppPlaybackModePolicy.labels[mode()]
        SettingsSchema.Kind.SPEED -> "${revision.getFloat(item.key,1f)}×"
        SettingsSchema.Kind.ACTION_VISIBILITY -> arrayOf("正常显示","仅隐藏数字","全部隐藏")[actionMode(item.key)]
        SettingsSchema.Kind.QUALITY_MODE -> com.yagay.xhongguo.QualityModePolicy.labels.toTypedArray()[qualityMode()]
        SettingsSchema.Kind.SPEED_MODE -> if(rawEnabled("default_speed")) "${revision.getFloat("default_speed_value",1f)}×" else "关闭"
        SettingsSchema.Kind.DOWNLOAD_MODE -> if(rawEnabled("download_limit_unlimit")) "自定义" else "关闭"
        SettingsSchema.Kind.TIMELINE_PARAMETER -> TimelinePreferences.spec(item.key).let { it.label(int(it.key,it.default)) }
        SettingsSchema.Kind.MINI_AUDIO_THEME -> arrayOf("自动跟随","始终浅色","始终深色")[int(item.key).coerceIn(0,2)]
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
                if (!updating && !saving && allowed(item.key) && dependencyReady(item)) {
                    if (searching) recordQuery(query)
                    set(switchValues(item.key,checked))
                }
            }
            row.setOnClickListener { if (button.isEnabled) button.isChecked=!button.isChecked }
            button
        } else {
            row.setOnClickListener { if (!saving && allowed(item.key) && dependencyReady(item)) edit(item) }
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
        var previousStyle:Pair<Boolean,Boolean>?=null
        var previousClickable:Boolean?=null
        val update = {
            val supported=allowed(item.key)
            val ready=supported && dependencyReady(item)
            val description=description(item)
            if(detail.text.toString()!=description)detail.text=description
            val detailVisibility=if(compact && ready)View.GONE else View.VISIBLE
            if(detail.visibility!=detailVisibility)detail.visibility=detailVisibility
            val modified=when(item.kind) {
                SettingsSchema.Kind.ACTION_VISIBILITY -> actionMode(item.key)!=0
                SettingsSchema.Kind.QUALITY_MODE -> qualityMode()!=0
                SettingsSchema.Kind.SPEED_MODE -> rawEnabled("default_speed")
                SettingsSchema.Kind.DOWNLOAD_MODE -> rawEnabled("download_limit_unlimit")
                else -> false
            }
            val label=if(!supported)"不支持" else if(!ready)"未启用上级" else if(control==null)displayValue(item)+"  ›" else ""
            if(status.text.toString()!=label)status.text=label
            val style=modified to ready
            if(previousStyle!=style) {
                previousStyle=style
                status.background=theme.valueBackground(modified,ready)
                status.setTextColor(if(modified && ready)theme.accent else theme.secondary)
            }
            val clickable=control==null && ready && !saving
            if(previousClickable!=clickable) {
                previousClickable=clickable
                status.setOnClickListener(if(clickable)View.OnClickListener { edit(item) } else null)
                status.isClickable=clickable
                status.isFocusable=clickable
            }
            val visibility=if(label.isEmpty())View.GONE else View.VISIBLE
            if(status.visibility!=visibility)status.visibility=visibility
            val alpha=if(ready)1f else .68f
            if(row.alpha!=alpha)row.alpha=alpha
            row.isClickable=ready && !saving
            control?.let { 
                val active=ready && !saving
                if(it.isEnabled!=active)it.isEnabled=active
                val checked=enabled(item.key)
                if(it.isChecked!=checked)it.isChecked=checked
            }
            Unit
        }
        bindings.add(update)
        updating=true
        try { update() } finally { updating=false }
        parent.addView(row)
        if (remember) rows[item.key]=row
    }
    private fun qualityMode()=com.yagay.xhongguo.QualityModePolicy.read(true,rawEnabled(SettingsKeys.MAX_QUALITY),
        revision.getBoolean(SettingsKeys.QUALITY_SMOOTH,false),revision.getBoolean(SettingsKeys.QUALITY_BALANCED,false))
    private fun mode()=com.yagay.xhongguo.AppPlaybackModePolicy.read(
        enabled("in_app_continuous_playback") && allowed("in_app_continuous_playback"),
        rawEnabled("in_app_audio_bar"),enabled("in_app_mini_player") && allowed("in_app_mini_player"))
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
            SettingsSchema.Kind.QUALITY_MODE -> choices(item.title,com.yagay.xhongguo.QualityModePolicy.labels.toTypedArray(),qualityMode()) {
                set(com.yagay.xhongguo.QualityModePolicy.values(it))
            }
            SettingsSchema.Kind.SPEED_MODE -> {
                val options=SettingsSchema.speedOptions
                val selected=if(!rawEnabled("default_speed"))0 else 1+(options.indices.minByOrNull { kotlin.math.abs(options[it]-revision.getFloat("default_speed_value",1f)) } ?: 1)
                choices(item.title,arrayOf("关闭")+options.map { "${it}×" }.toTypedArray(),selected) { i ->
                    set(if(i==0)mapOf("default_speed" to false) else mapOf("default_speed" to true,"default_speed_value" to options[i-1]))
                }
            }
            SettingsSchema.Kind.DOWNLOAD_MODE -> editLimits(true)
            SettingsSchema.Kind.MODE -> choices(item.title,com.yagay.xhongguo.AppPlaybackModePolicy.labels.toTypedArray(),mode()) { i ->
                set(com.yagay.xhongguo.AppPlaybackModePolicy.values(i))
            }
            SettingsSchema.Kind.SPEED -> {
                val options = SettingsSchema.speedOptions
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - revision.getFloat(item.key, 1f)) } ?: 1
                choices(item.title, options.map { "${it}×" }.toTypedArray(), selected) { i -> set(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.DELAY -> {
                val options = ModuleSettingsStore.EXTERNAL_RESUME_DELAYS
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - ModuleSettingsStore.externalResumeDelay(prefs)) } ?: 0
                choices(item.title, options.map { "${it / 1000} 秒" }.toTypedArray(), selected) { i -> set(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.TIMELINE_PARAMETER -> editTimelineParameter(item)
            SettingsSchema.Kind.MINI_AUDIO_THEME -> choices(item.title,arrayOf("自动跟随","始终浅色","始终深色"),int(item.key).coerceIn(0,2)) { set(mapOf(item.key to it)) }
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
            if(rgb==null)input.error="请输入六位 HEX 色值"
            else set(mapOf("ui_custom_rgb" to rgb,"ui_color" to UiPalette.CUSTOM)) { if(dialog.isShowing)dialog.dismiss() }
        }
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
            } else {
                val transaction=SettingsSchema.limitKeys.mapIndexed { i,key -> key to values[i]!! }.toMap() +
                    if(combined)mapOf("download_limit_unlimit" to active.isChecked) else emptyMap<String,Any>()
                set(transaction) {
                    if(dialog.isShowing)dialog.dismiss()
                    Toast.makeText(activity,"请重新启动红果使下载进程读取新设置",Toast.LENGTH_LONG).show()
                }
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
        revision=RuntimeSettingsValues(prefs.all)
        if(::content.isInitialized)UiMotion.reset(content)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        theme = UiTheme(activity, prefs); view.removeAllViews(); view.setBackgroundColor(theme.page); rows.clear(); bindings.clear()
        boundKeys=SettingsSchema.visibleItems.map { it.key }.toSet()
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
        refreshBindings()
    }
}
