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
    private fun relevant(item:SettingsSchema.Item)=item.key==forcedVisibleKey || (SettingsGroups.modeRelevant(item.key,mode(),rawEnabled("mini_fallback_bar")) && (item.key!="ui_custom_rgb" || int("ui_color",UiPalette.DEFAULT)==UiPalette.CUSTOM) && (!SettingsRowPolicy.hideWhenParentOff(item) || item.parents.all { enabled(it) && allowed(it) }))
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
        val oldRelevant=SettingsSchema.visibleItems.filter { it.page==page && relevant(it) }.map { it.key }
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
        } else if(oldRelevant!=SettingsSchema.visibleItems.filter { it.page==page && relevant(it) }.map { it.key }) {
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
            .firstOrNull { g -> SettingsGroups.collapsible(value.page,g) && g.items.any { it.key == value.key } }?.id }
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
        if(accordion.group!=null) { accordion.toggleGroup(accordion.group!!);renderTree(true);return true }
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
    private fun renderTree(animate: Boolean,anchorGroup:String?=null) {
        // Whole-tree Fade/AutoTransition made the settings surface briefly transparent.
        // Build the next content off-tree, then swap it synchronously; keep header and scroll.
        val oldContent = content
        UiMotion.reset(oldContent)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        val previousY = scroll.scrollY
        val anchorOffset=anchorGroup?.let(groupRows::get)?.let { row ->
            val rect=android.graphics.Rect();row.getDrawingRect(rect)
            oldContent.offsetDescendantRectToMyCoords(row,rect);rect.top-previousY
        }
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
        if (animate) {
            val nextContent=content
            scroll.post {
                if(content!==nextContent)return@post
                val anchor=anchorGroup?.let(groupRows::get)
                val target=if(anchor!=null && anchorOffset!=null && anchor.isAttachedToWindow) {
                    val rect=android.graphics.Rect();anchor.getDrawingRect(rect)
                    nextContent.offsetDescendantRectToMyCoords(anchor,rect);rect.top-anchorOffset
                } else previousY
                scroll.scrollTo(0,target.coerceAtLeast(0))
            }
        }
    }
    private fun title(parent: LinearLayout, value: String) {
        parent.addView(theme.sectionTitle(value))
    }
    private fun group(parent:LinearLayout)=components.card(parent)
    private fun separator(parent:LinearLayout,subtle:Boolean=false)=components.divider(parent,subtle)
    private fun entry(parent: LinearLayout, name: String, desc: String, value: String = "",
                      action: () -> Unit): LinearLayout {
        separator(parent)
        val row=components.actionRow(name,desc,value=value.replace("›","").trim(),click=action)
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
                val count=if(SettingsGroups.counted(SettingsSchema.visibleItems.filter { SettingsCatalog.contains(category,it.page) }).isNotEmpty() && category in setOf(SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.ADS))theme.counter() else null
                val row=components.navigationRow(category.title,category.summary,icon,count) { open(category) }
                card.addView(row);pageRows[category]=row
                if(count!=null)bindings.add { bindCount(count,SettingsSchema.visibleItems.filter { SettingsCatalog.contains(category,it.page) }) }
            }
        }
        if (!standalone) {
            title(content,"工具")
            entry(group(content),"模块工具与运行状态","打开 Xhongguo 独立 App","›",tools)
        }
    }
    private fun countLabel(items: List<SettingsSchema.Item>): String {
        val switches = SettingsGroups.counted(items)
        return "${switches.count { if(it.kind==SettingsSchema.Kind.ACTION_VISIBILITY) actionMode(it.key)!=0 else enabled(it.key) }}/${switches.size}"
    }
    private fun bindCount(view:TextView,items:List<SettingsSchema.Item>) {
        val value=countLabel(items)
        view.text=value
        view.contentDescription="已选择 "+value.replace("/", " 项，共 ")+" 项"
    }
    private fun category(parent: LinearLayout, category: SettingsCatalog.Page) {
        val list = SettingsSchema.visibleItems.filter { it.page == category && relevant(it) }
        parent.addView(theme.pageSummary(category.summary + if(category in setOf(SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.CONTROLS,SettingsCatalog.Page.MENUS,SettingsCatalog.Page.ADS))" · 数字为已选择/可选项" else ""))
        val direct=list.filter { SettingsGroups.direct(it) && !SettingsGroups.trailingDirect(it) }
        if(direct.isNotEmpty()) {
            val card=group(parent)
            direct.forEach { addItem(card,it) }
        }
        val children=SettingsCatalog.children(category).filter(::availablePage)
        if(children.isNotEmpty()) {
            if(category==SettingsCatalog.Page.CONTENT)title(parent,"播放器")
            val card=group(parent)
            for(child in children) {
                val count=theme.counter()
                separator(card)
                card.addView(components.navigationRow(child.title,child.summary,child.icon,count) { open(child) })
                bindings.add { bindCount(count,SettingsSchema.visibleItems.filter { it.page==child }) }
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
            val presetCard=group(parent)
            val presetId="CONTROLS:presets"
            val presetsExpanded=accordion.group==presetId
            presetCard.addView(components.groupRow("快捷预设与配置复制","tune",presetsExpanded,null) { accordion.toggleGroup(presetId);renderTree(true) })
            if(presetsExpanded) {
            val presetBody=components.expandedBody(presetCard,startInset=theme.metrics.horizontalInset,endInset=theme.metrics.horizontalInset,verticalInset=theme.metrics.compactVertical)
            presetBody.addView(components.actionRow("复制当前配置到" + destination.title,"","copy") {
                val values = SettingsGroups.copyScope(accordion.scope,::enabled).filterKeys(::allowed)
                AlertDialog.Builder(theme.dialogContext()).setTitle("复制控件配置")
                    .setMessage("覆盖" + destination.title + "中共有控件的选择；其他控件和总开关不变。")
                    .setNegativeButton("取消",null).setPositiveButton("复制") { _,_ -> set(values) }.showStyled(theme)
            })
            presetBody.addView(theme.sectionHint("快捷预设"))
            presetBody.addView(theme.label("预设只调整播放器控件；旧版清屏规则在本页下方管理，进度条单独设置位于播放器显示",11,theme.secondary).apply { setPadding(0,0,0,theme.dp(5)) })
            val presetRows=listOf(listOf("一键清屏" to "clear","仅保留播放控件" to "playback"),listOf("恢复自定义控件" to "reset"))
            for (presetRow in presetRows) {
                val actions=theme.row()
                for ((label,id) in presetRow) {
                    val applyPreset:()->Unit = {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(label)
                        .setMessage(if(id=="progress" || id=="reset")"将修改首页和全集的播放器控件配置，不修改页面导航" else "将修改当前播放页面的独立控件，不修改页面导航；旧版规则仍独立生效")
                        .setNegativeButton("取消",null).setPositiveButton("应用") { _,_ ->
                            val changes=com.yagay.xhongguo.SettingsConsolidation.preset(id,accordion.scope,rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS))
                                .filter { (key,value) -> value!=true || allowed(key) }
                            set(changes)
                        }.showStyled(theme)
                    Unit
                    }
                    val action=if(id=="reset")theme.textAction(label,theme.expandedTitleColor,applyPreset) else theme.outlinedAction(label,if(id=="clear")"scan" else "play",onClick=applyPreset)
                    actions.addView(action,LinearLayout.LayoutParams(0,-2,1f).apply { if(presetRow.size>1 && id==presetRow.first().second)marginEnd=theme.dp(6) })
                }
                presetBody.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=theme.dp(6) })
            }
            }
        }
        if(category==SettingsCatalog.Page.CONTROLS)parent.addView(theme.sectionHint("按显示位置清理控件"))
        val groupList=SettingsGroups.groups(category,accordion.scope,list)
        var accordionCard:LinearLayout?=null
        var previousSection=""
        for (g in groupList) {
            val section=SettingsGroups.sectionLabel(category,g)
            if(section!=previousSection) {
                accordionCard=null
                if(section.isNotBlank())title(parent,section)
                previousSection=section
            }
            if(SettingsGroups.timelineStyle(g)) {
                accordionCard=null
                val card=group(parent)
                val styleRow=entry(card,"时间样式","位置、字体、颜色、透明度、显示时机","") {
                    if(!saving && g.items.all { allowed(it.key) && dependencyReady(it) })edit(g.items.first())
                }
                g.items.forEach { rows[it.key]=styleRow }
                bindings.add {
                    val ready=!saving && g.items.all { allowed(it.key) && dependencyReady(it) }
                    styleRow.isClickable=ready;styleRow.alpha=if(ready)1f else .65f
                    styleRow.stateDescription=if(ready)"可编辑" else "需开启播放时间显示或当前版本不支持"
                }
                continue
            }
            if(!SettingsGroups.collapsible(category,g)) {
                accordionCard=null
                if(g.items.size>1 || g.id.endsWith(":host_features"))title(parent,g.title)
                val staticBody=group(parent)
                g.items.forEach { addItem(staticBody,it,compact=SettingsGroups.compact(it),nested=it.parents.any { key->g.items.any { candidate->candidate.key==key } }) }
                continue
            }
            val groupsCard=accordionCard ?: group(parent).also { accordionCard=it }
            separator(groupsCard)
            val expanded = accordion.group == g.id
            val count=if(SettingsGroups.counted(g.items).isNotEmpty())theme.counter(expanded) else null
            val row=components.groupRow(g.title,g.icon,expanded,count,SettingsGroups.summary(g)) {
                accordion.toggleGroup(g.id);renderTree(true,g.id)
                expandedBody?.let { UiMotion.enter(it,UiMotion.Route.GROUP) }
            }
            if(count!=null)bindings.add { bindCount(count,g.items) }
            groupsCard.addView(row,LinearLayout.LayoutParams(-1,-2)); groupRows[g.id]=row
            if (expanded) {
                val body = components.expandedBody(groupsCard)
                expandedBody=body
                if(category==SettingsCatalog.Page.DISPLAY && g.items.any { it.key in SettingsCatalog.progressKeys }) {
                    entry(body,"播放器控件隐藏总开关","单独隐藏某页进度条需启用；跳转到播放器控件设置","›") { open(SettingsCatalog.Page.CONTROLS,PlayerControlPolicy.MASTER) }
                }
                // Progress switches can atomically split the old global flag; do not combine them as a bulk edit.
                val hasSubsections=g.items.any { SettingsGroups.subsection(g,it).isNotBlank() }
                val masters=g.items.filter { SettingsGroups.isGroupMaster(it,g.items) && (!hasSubsections || SettingsGroups.subsection(g,it).isBlank()) }
                masters.forEach { master -> addItem(body,master,nested=master.parents.any { key->masters.any { it.key==key } }) }
                val childrenItems=g.items.filterNot { it in masters || SettingsGroups.independentTail(it) }
                val selectable=SettingsBulkSelection.candidates(category,g.items)
                val dependentItems=g.items.filter { it.parents.isNotEmpty() && !SettingsGroups.independentTail(it) }
                if(dependentItems.isNotEmpty()) {
                    val dependencyHint=theme.label("上级功能未启用 · 保留原选择",theme.metrics.bodyText,theme.secondary).apply {
                        setPadding(theme.dp(12),theme.dp(6),theme.dp(12),theme.dp(6))
                    }
                    body.addView(dependencyHint)
                    bindings.add { dependencyHint.visibility=if(dependentItems.none { dependencyReady(it) })View.VISIBLE else View.GONE }
                }
                if(selectable.size>=SettingsBulkSelection.MIN_ITEMS) {
                    fun eligible()=selectable.filter { allowed(it.key) && dependencyReady(it) }.map { item ->
                        SettingsBulkSelection.Selection(item.key,if(item.kind==SettingsSchema.Kind.ACTION_VISIBILITY)actionMode(item.key) else if(enabled(item.key))2 else 0)
                    }
                    val byKey=selectable.associateBy { it.key }
                    val (actions,buttons)=components.bulkActions { action ->
                        val changes=SettingsBulkSelection.plan(action,eligible(),saving).flatMap { (key,next) ->
                            (if(byKey.getValue(key).kind==SettingsSchema.Kind.ACTION_VISIBILITY)
                                com.yagay.xhongguo.SettingsConsolidation.modeValues(key,next)
                            else switchValues(key,next!=0)).entries
                        }.associate { it.key to it.value }
                        if(changes.isNotEmpty())set(changes)
                    }
                    separator(body,true)
                    body.addView(actions,LinearLayout.LayoutParams(-1,-2))
                    bindings.add {
                        val current=eligible()
                        buttons.forEach { (action,button)->
                            button.isEnabled=SettingsBulkSelection.enabled(action,current,saving)
                            button.alpha=if(button.isEnabled)1f else .45f
                        }
                    }
                }
                childrenItems.groupBy { SettingsGroups.subsection(g,it) }.forEach { (label,items)->
                    if(label.isNotBlank()) { separator(body,true);body.addView(theme.cardSectionHint(label)) }
                    val sectionMasters=items.filter { SettingsGroups.isGroupMaster(it,g.items) }
                    (sectionMasters+items.filterNot { it in sectionMasters }).forEach { item ->
                        addItem(body,item,compact=SettingsGroups.compact(item),nested=item.parents.any { key->g.items.any { it.key==key } })
                    }
                }
                g.items.filter(SettingsGroups::independentTail).forEach { addItem(body,it) }
            }
        }
        val trailing=list.filter(SettingsGroups::trailingDirect)
        if(trailing.isNotEmpty()) {
            title(parent,"内容过滤")
            val card=group(parent)
            trailing.forEach { addItem(card,it) }
        }
        parent.addView(theme.quietAction("重置当前页面","refresh") {
            confirmReset(SettingsSchema.items.filter { SettingsCatalog.contains(category,it.page) },if(SettingsCatalog.children(category).isEmpty())"重置当前页面" else "重置当前页面及子页面")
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
        val draft=options.filter { it.key in pinned }.map { it.key }.toMutableSet()
        val body=UiDialogs.content(theme)
        options.groupBy { it.page }.forEach { (destination,items)->
            body.addView(theme.sectionTitle(destination.title))
            items.forEach { item->
                val check=theme.checkBox().apply {
                    text=item.title;setTextColor(theme.text);isChecked=item.key in draft
                    setOnCheckedChangeListener { _,checked->if(checked)draft.add(item.key) else draft.remove(item.key) }
                }
                body.addView(check,LinearLayout.LayoutParams(-1,-2))
            }
        }
        AlertDialog.Builder(theme.dialogContext()).setTitle("常用功能")
            .setView(UiDialogs.scrollable(theme,body))
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                pinned.removeAll { com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it) || it in options.map { option -> option.key } }; pinned.addAll(draft)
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
                        locate: (() -> Unit)? = null,compact: Boolean = false,nested:Boolean=false) {
        separator(parent,compact)
        val stack=theme.metricsStacked
        val role=SettingsRowPolicy.role(item,SettingsSchema.visibleItems)
        val row=components.settingRow(role,nested,stack)
        val controls=if(stack)theme.row().apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL } else row
        val labels=components.labels(item.title,bold=role==SettingsRowPolicy.Role.MASTER)
        val detail=theme.label("",theme.metrics.bodyText,theme.secondary)
        labels.addView(detail)
        row.addView(labels,if(stack)LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f))
        if(stack)row.addView(controls,LinearLayout.LayoutParams(-1,-2))
        val status=components.settingValue().apply { if(!stack)maxWidth=theme.dp(140) }
        controls.addView(status,LinearLayout.LayoutParams(-2,-2).apply { marginStart=theme.dp(5) })
        val control: CompoundButton? = if (item.kind == SettingsSchema.Kind.SWITCH) {
            val button = if (role==SettingsRowPolicy.Role.CLEANUP || compact) theme.checkBox() else theme.toggle()
            button.contentDescription=item.title; button.minimumHeight=theme.dp(48)
            controls.addView(button,LinearLayout.LayoutParams(-2,-2))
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
        if (locate != null) {
            controls.addView(components.iconButton("chevron-right","定位到设置",locate),LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        } else {
            fun explain() {
                AlertDialog.Builder(theme.dialogContext()).setTitle(item.title)
                    .setMessage(description(item)).setPositiveButton("关闭",null).showStyled(theme)
            }
            row.setOnLongClickListener { explain();true }
            if(SettingsRowPolicy.showInfo(role)) {
                val info=components.iconButton("info",item.title+"的说明") { explain() }
                controls.addView(info,LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
            }
        }
        var previousStyle:Pair<Boolean,Boolean>?=null
        var previousClickable:Boolean?=null
        val update = {
            val supported=allowed(item.key)
            val ready=supported && dependencyReady(item)
            val shortDetail=if(!supported)"当前版本不支持" else if(!ready)"" else listOf(if(SettingsRowPolicy.showSummary(role))item.summary else "",if(state(item.key)==FeatureAvailabilityPolicy.State.PARTIAL)"部分适配 · 待验证" else "").filter { it.isNotBlank() }.joinToString("\n")
            if(detail.text.toString()!=shortDetail)detail.text=shortDetail
            val detailVisibility=if(shortDetail.isBlank())View.GONE else View.VISIBLE
            if(detail.visibility!=detailVisibility)detail.visibility=detailVisibility
            val modified=when(item.kind) {
                SettingsSchema.Kind.ACTION_VISIBILITY -> actionMode(item.key)!=0
                SettingsSchema.Kind.QUALITY_MODE -> qualityMode()!=0
                SettingsSchema.Kind.SPEED_MODE -> rawEnabled("default_speed")
                SettingsSchema.Kind.DOWNLOAD_MODE -> rawEnabled("download_limit_unlimit")
                else -> false
            }
            val label=if(control!=null)"" else if(!supported)"不支持" else if(!ready)"未启用上级" else displayValue(item)+"  ›"
            if(status.text.toString()!=label)status.text=label
            val style=modified to ready
            if(previousStyle!=style) {
                previousStyle=style
                status.background=null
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
            val alpha=if(ready)1f else .85f
            if(labels.alpha!=alpha)labels.alpha=alpha
            row.isClickable=ready && !saving
            row.stateDescription=if(!supported)"当前版本不支持" else if(!ready)"需满足上级条件；原设置保留" else null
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
    private fun edit(item:SettingsSchema.Item) {
        SettingsEditors(activity,prefs,theme,::rawEnabled,::int,{ key,default->revision.getFloat(key,default) },
            ::actionMode,::qualityMode,::mode,::set).edit(item)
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
        bar.addView(components.iconButton("chevron-right","返回") { back() }.apply { rotation=180f },LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        val input = EditText(theme.dialogContext()).apply {
            hint = "搜索设置"; setSingleLine(true); textSize = 16f; setText(value); setSelection(text.length)
            setTextColor(theme.text); setHintTextColor(theme.secondary)
            background=theme.outlinedClick(theme.surface,theme.controlOutline,theme.controlRadius)
            setPadding(theme.dp(12),0,theme.dp(12),0)
        }
        bar.addView(input, LinearLayout.LayoutParams(0, theme.dp(48), 1f).apply { marginStart=theme.dp(6);marginEnd=theme.dp(6) })
        bar.addView(theme.action("清除") { input.setText("") })
        view.addView(bar)
        scroll = ScrollView(activity).apply { isFillViewport=true;isVerticalScrollBarEnabled=false;setBackgroundColor(theme.page) }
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
            if(items.isEmpty()) { content.addView(theme.pageSummary("试试功能名称或关键词"));return }
            items.groupBy { it.page }.forEach { (destination,results)->
            title(content,destination.title)
            val g = group(content)
            results.forEach { item ->
                val go = {
                    recordQuery(q)
                    (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.hideSoftInputFromWindow(input.windowToken, 0)
                    open(item.page, item.key)
                }
                val trail=SettingsGroups.groupName(item)
                entry(g,item.title,trail+when { !allowed(item.key)->" · 当前版本不支持";!dependencyReady(item)->" · 需满足上级条件";else->"" },"",go)
            }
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
