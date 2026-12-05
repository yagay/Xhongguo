package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsKeys
import com.yagay.xhongguo.PanelPreferences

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
    private var theme = UiTheme(activity, prefs, panel=!standalone)
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private lateinit var header: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var expandedBody:View?=null
    private val expansionRenderer=SettingsExpansionRenderer()
    private val rows = linkedMapOf<String, View>()
    private val pageRows = linkedMapOf<SettingsCatalog.Page, View>()
    private val groupRows = linkedMapOf<String, View>()
    private val bindings = mutableListOf<() -> Unit>()
    private var boundKeys = emptySet<String>()
    private var updating = false
    private val actions=SettingsActions(activity,write,::allowed,::refresh,::refreshBindings)
    private val saving get()=actions.saving
    private fun set(values:Map<String,Any>,onSaved:()->Unit={})=actions.set(values,onSaved)
    private var boundSaving=false
    private val stateModel=SettingsState(activity,prefs)
    private val revision get()=stateModel.revision
    private val availability get()=stateModel.availability
    private fun rawEnabled(key:String)=stateModel.rawEnabled(key)
    private fun enabled(key:String)=stateModel.enabled(key)
    private fun allowed(key:String)=stateModel.allowed(key)
    private fun state(key:String)=stateModel.state(key)
    private fun dependencyReady(item:SettingsSchema.Item)=stateModel.dependencyReady(item)
    private fun switchValues(key:String,value:Boolean)=stateModel.switchValues(key,value)
    private fun actionMode(key:String)=stateModel.actionMode(key)
    private fun int(key:String,fallback:Int=0)=stateModel.int(key,fallback)
    private fun mode()=stateModel.mode()
    private fun qualityMode()=stateModel.qualityMode()
    private val history = activity.getSharedPreferences("ui_search_history", Context.MODE_PRIVATE)
    private val favorites = activity.getSharedPreferences("ui_favorites", Context.MODE_PRIVATE)
    private val pinned = linkedSetOf("system_media_playback").apply {
        if (favorites.contains("keys")) {
            clear()
            addAll(favorites.getStringSet("keys", emptySet()).orEmpty().map(com.yagay.xhongguo.SettingsConsolidation::primary))
        }
    }
    private fun visibleItems()=SettingsSchema.visibleItems.filter { PanelPreferences.visible(it.key,standalone,rawEnabled(PanelPreferences.ENTRY)) }
    private fun availablePage(target: SettingsCatalog.Page) = visibleItems().any { SettingsCatalog.contains(target,it.page) }
    private var forcedVisibleKey:String?=null
    private fun relevant(item:SettingsSchema.Item)=stateModel.relevant(item,forcedVisibleKey)
    // The standalone Activity already owns a preference observer. Injected
    // panels need their own attachment-scoped observer for framework updates
    // and newly discovered menu keys, with one refresh per transaction.
    private val externalRefresh=Runnable {
        if(view.isAttachedToWindow && !activity.isDestroyed && !activity.isFinishing)refresh()
    }
    private val externalPrefsListener=SharedPreferences.OnSharedPreferenceChangeListener { _,_->
        view.removeCallbacks(externalRefresh)
        view.postDelayed(externalRefresh,80L)
    }
    init {
        com.yagay.xhongguo.MineMenuPolicy.remember(prefs.all.keys)
        render()
        if(!standalone)view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) {
                prefs.registerOnSharedPreferenceChangeListener(externalPrefsListener)
                v.post(externalRefresh)
            }
            override fun onViewDetachedFromWindow(v:View) {
                prefs.unregisterOnSharedPreferenceChangeListener(externalPrefsListener)
                v.removeCallbacks(externalRefresh)
            }
        })
    }
    private fun refreshBindings() {
        updating = true
        try { bindings.toList().forEach { it() };boundSaving=saving } finally { updating = false }
    }
    fun refresh() {
        val stateChanged=stateModel.reload() || boundSaving!=saving
        val nextTheme = UiTheme(activity,prefs,panel=!standalone)
        val keys = visibleItems().map { it.key }.toSet()
        val styleChanged = nextTheme.mode != theme.mode || nextTheme.compact != theme.compact ||
            nextTheme.accent != theme.accent || nextTheme.dark != theme.dark || nextTheme.paletteId != theme.paletteId || nextTheme.customRgb != theme.customRgb
        val pos = if (::scroll.isInitialized) scroll.scrollY else 0
        if (searching) {
            if (styleChanged || keys != boundKeys) renderSearch(query)
            else if(stateChanged) { searchRefresh?.invoke();refreshBindings() }
        } else if (styleChanged || keys != boundKeys) {
            render()
            scroll.post { scroll.scrollTo(0,pos) }
        } else if(stateChanged)refreshBindings()
    }
    fun open(target: SettingsCatalog.Page, key: String? = null) {
        val previousPage=page
        val primary=key?.let(com.yagay.xhongguo.SettingsConsolidation::primary)
        val item = visibleItems().firstOrNull { it.key == primary }
        rememberPosition()
        item?.let { SettingsGroups.scope(it)?.let(accordion::selectScope) }
        val group = item?.let { value -> SettingsGroups.groups(value.page,accordion.scope,visibleItems())
            .firstOrNull { g -> SettingsGroups.collapsible(value.page,g) && (g.items.any { it.key == value.key } || value.key in TimelinePreferences.keys && g.id.endsWith(":time")) }?.id }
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
        if(accordion.group!=null) { toggleExpansion(accordion.group!!);return true }
        open(SettingsCatalog.parent(page))
        return true
    }
    private fun updateHeader() {
        header.removeAllViews()
        val actions=theme.row()
        if(page==SettingsCatalog.Page.HOME)actions.addView(if(standalone)theme.action("搜索") { showSearch() } else components.iconButton("search","搜索设置") { showSearch() },LinearLayout.LayoutParams(if(standalone)-2 else theme.dp(48),theme.dp(48)))
        if(!standalone)actions.addView(components.iconButton("close","关闭设置",close),LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        header.addView(components.toolbar(if(page==SettingsCatalog.Page.HOME) { if(standalone) "功能设置" else "X红果设置" } else page.title,
            if(page==SettingsCatalog.Page.HOME)null else { { back();Unit } },actions),LinearLayout.LayoutParams(-1,-2))
        onNavigationChanged(isRoot)
    }
    private fun render() {
        stateModel.reload()
        searchRefresh = null
        if (page != SettingsCatalog.Page.HOME && !availablePage(page)) accordion.open(SettingsCatalog.Page.HOME)
        theme = UiTheme(activity,prefs,panel=!standalone)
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
        rows.clear(); pageRows.clear(); groupRows.clear(); bindings.clear();expansionRenderer.clear()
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
    private fun registerExpansion(id:String,slot:LinearLayout,body:LinearLayout,title:String,icon:String,summary:String,items:List<SettingsSchema.Item>) {
        val counted=SettingsGroups.counted(items).isNotEmpty()
        var counter:TextView?=null
        fun header(open:Boolean):View {
            counter=if(counted)theme.counter(open).also { bindCount(it,items) } else null
            val row=components.groupRow(title,icon,open,counter,summary) { toggleExpansion(id) }
            groupRows[id]=row
            return row
        }
        expansionRenderer.register(id,slot,body,accordion.group==id,::header)
        if(counted)bindings.add { counter?.let { bindCount(it,items) } }
    }
    private fun toggleExpansion(id:String) {
        val row=groupRows[id]
        val before=scroll.scrollY
        val offset=row?.let { val rect=android.graphics.Rect();it.getDrawingRect(rect);content.offsetDescendantRectToMyCoords(it,rect);rect.top-before }
        accordion.toggleGroup(id)
        expansionRenderer.show(accordion.group)
        val current=content
        scroll.post {
            if(content!==current)return@post
            val anchor=groupRows[id]
            if(anchor!=null && offset!=null && anchor.isAttachedToWindow) {
                val rect=android.graphics.Rect();anchor.getDrawingRect(rect);content.offsetDescendantRectToMyCoords(anchor,rect)
                scroll.scrollTo(0,(rect.top-offset).coerceAtLeast(0))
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
        visibleItems().filter { it.key == "master_on" || (it.key in pinned && SettingsGroups.favorite(it)) }
            .distinctBy { it.key }.forEach { addItem(common, it, false) }
        entry(common, "管理常用功能", "选择固定在首页的功能", "›") { chooseFavorites() }
        val note = statusNote()
        if (standalone && note.isNotBlank()) content.addView(theme.label(note,12,theme.secondary))
        for((section,pages) in SettingsGroups.sections) {
            val visible=pages.filter(::availablePage)
            if(visible.isEmpty())continue
            title(content,section)
            val card=group(content)
            for(category in visible) {
                separator(card)
                val icon=category.icon
                val count=if(SettingsGroups.counted(visibleItems().filter { SettingsCatalog.contains(category,it.page) }).isNotEmpty() && category in setOf(SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.ADS))theme.counter() else null
                val row=components.navigationRow(category.title,category.summary,icon,count) { open(category) }
                card.addView(row);pageRows[category]=row
                if(count!=null)bindings.add { bindCount(count,visibleItems().filter { SettingsCatalog.contains(category,it.page) }) }
            }
        }
        if (!standalone) {
            title(content,"工具")
            val toolsGroup=group(content)
            entry(toolsGroup,"模块工具与运行状态","打开 Xhongguo 独立 App","›",tools)
            if(note.isNotBlank() && rawEnabled(PanelPreferences.STATUS)) entry(toolsGroup,"版本兼容状态","查看当前及推荐版本","›") {
                AlertDialog.Builder(theme.dialogContext()).setTitle("版本兼容状态").setMessage(note).setPositiveButton("关闭",null).showStyled(theme)
            }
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
        val model=SettingsModel.page(category,accordion.scope,visibleItems())
        val list=model.items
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
                bindings.add { bindCount(count,visibleItems().filter { it.page==child }) }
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
            val presetBody=components.expandedBody(presetCard,startInset=theme.metrics.horizontalInset,endInset=theme.metrics.horizontalInset,verticalInset=theme.metrics.compactVertical)
            registerExpansion(presetId,presetCard,presetBody,"快捷预设与配置复制","tune","",emptyList())
            run {
            val sections=SettingsSectionRenderer(theme)
            val copyBlock=sections.create(presetBody,"配置复制","copy").body
            copyBlock.addView(components.actionRow("复制当前配置到" + destination.title,"","copy") {
                val values = SettingsGroups.copyScope(accordion.scope,::rawEnabled).filter { (key,value)->!value || allowed(key) }
                AlertDialog.Builder(theme.dialogContext()).setTitle("复制控件配置")
                    .setMessage("覆盖" + destination.title + "中共有控件的选择；导航、进度条和总开关不变。")
                    .setNegativeButton("取消",null).setPositiveButton("复制") { _,_ -> set(values) }.showStyled(theme)
            })
            val presets=sections.create(presetBody,"快捷预设","tune").body
            presets.addView(theme.label("预设不修改底部导航、进度条或旧版清屏；隐藏本页控件不等于完全清屏",11,theme.secondary).apply { setPadding(theme.dp(10),theme.dp(6),theme.dp(10),theme.dp(5)) })
            val presetRows=listOf(listOf("隐藏本页控件" to "clear","仅保留常用播放入口" to "playback"),listOf("恢复独立控件显示" to "reset"))
            for (presetRow in presetRows) {
                val actions=theme.row()
                for ((label,id) in presetRow) {
                    val applyPreset:()->Unit = {
                    AlertDialog.Builder(theme.dialogContext()).setTitle(label)
                        .setMessage(if(id=="reset")"取消首页与全集的独立控件隐藏；旧版清屏、进度条与导航不变" else "仅调整当前播放页面的独立控件；旧版清屏、进度条与导航不变")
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
                presets.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { setMargins(theme.dp(8),0,theme.dp(8),theme.dp(6)) })
            }
            }
        }
        if(category==SettingsCatalog.Page.CONTROLS)parent.addView(theme.sectionHint("按显示位置清理控件"))
        val groupList=model.groups
        var accordionCard:LinearLayout?=null
        var previousSection=""
        for (g in groupList) {
            val section=SettingsGroups.sectionLabel(category,g)
            if(section!=previousSection) {
                accordionCard=null
                if(section.isNotBlank())title(parent,section)
                previousSection=section
            }
            if(SettingsGroups.timelineStyle(g))continue
            if(!SettingsGroups.collapsible(category,g)) {
                accordionCard=null
                val heading=if(g.items.size>1 || g.id.endsWith(":host_features") || category==SettingsCatalog.Page.BACKGROUND || g.id.endsWith(":immersive"))theme.sectionTitle(if(g.id.endsWith(":mini"))"当前模式设置" else g.title).also { parent.addView(it) } else null
                val staticBody=group(parent)
                if(g.id.endsWith(":continuity"))renderSubsections(staticBody,g,g.items,false)
                else g.items.forEach { addItem(staticBody,it,compact=SettingsGroups.compact(it),nested=it.parents.any { key->g.items.any { candidate->candidate.key==key } }) }
                bindings.add {
                    val visibility=if(g.items.any(::relevant))View.VISIBLE else View.GONE
                    staticBody.visibility=visibility;heading?.visibility=visibility
                }
                continue
            }
            val groupsCard=accordionCard ?: group(parent).also { accordionCard=it }
            separator(groupsCard)
            val slot=theme.column()
            groupsCard.addView(slot,LinearLayout.LayoutParams(-1,-2))
            val body=components.expandedBody(slot)
            registerExpansion(g.id,slot,body,g.title,g.icon,SettingsGroups.summary(g),g.items)
            run {
                val sections=SettingsSectionRenderer(theme)
                val isNavigation=g.id.endsWith(":navigation") && category==SettingsCatalog.Page.CONTENT
                val listBody=if(isNavigation)sections.create(body,"导航清理","panel-bottom").body else body
                if(category==SettingsCatalog.Page.DISPLAY && g.items.any { it.key in SettingsCatalog.progressKeys }) {
                    val link=entry(listBody,"播放器控件隐藏总开关","单独隐藏某页进度条需启用","›") { open(SettingsCatalog.Page.CONTROLS,PlayerControlPolicy.MASTER) }
                    bindings.add { link.visibility=if(enabled(PlayerControlPolicy.MASTER) && allowed(PlayerControlPolicy.MASTER))View.GONE else View.VISIBLE }
                }
                // Progress switches can atomically split the old global flag; do not combine them as a bulk edit.
                val hasSubsections=g.items.any { SettingsGroups.subsection(g,it).isNotBlank() }
                val masters=g.items.filter { SettingsGroups.isGroupMaster(it,g.items) && (!hasSubsections || SettingsGroups.subsection(g,it).isBlank()) }
                masters.forEach { master -> addItem(listBody,master,nested=master.parents.any { key->masters.any { it.key==key } }) }
                val childrenItems=g.items.filterNot { it in masters || SettingsGroups.independentTail(it) }
                val selectable=SettingsBulkSelection.candidates(category,g.items)
                val dependentItems=g.items.filter { it.parents.isNotEmpty() && !SettingsGroups.independentTail(it) }
                if(dependentItems.isNotEmpty()) {
                    val dependencyHint=theme.label("上级功能未启用 · 保留原选择",theme.metrics.bodyText,theme.secondary).apply {
                        setPadding(theme.dp(12),theme.dp(6),theme.dp(12),theme.dp(6))
                    }
                    listBody.addView(dependencyHint)
                    bindings.add { dependencyHint.visibility=if(dependentItems.any { SettingsModel.hideInGroup(it) } && dependentItems.none { dependencyReady(it) })View.VISIBLE else View.GONE }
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
                    listBody.addView(actions,LinearLayout.LayoutParams(-1,-2))
                    bindings.add {
                        val current=eligible()
                        actions.visibility=if(current.isNotEmpty())View.VISIBLE else View.GONE
                        buttons.forEach { (action,button)->
                            button.isEnabled=SettingsBulkSelection.enabled(action,current,saving)
                            button.alpha=if(button.isEnabled)1f else .45f
                        }
                    }
                }
                renderSubsections(listBody,g,childrenItems,true)
                val independent=g.items.filter(SettingsGroups::independentTail)
                if(independent.isNotEmpty()) {
                    val independentBlock=sections.create(body,"商城功能","grid").body
                    independent.forEach { addItem(independentBlock,it) }
                }
                if(g.id.endsWith(":time")) {
                    val styles=list.filter { it.key in TimelinePreferences.keys }
                    if(styles.isNotEmpty()) {
                        val styleSection=sections.create(body,"时间样式","tune")
                        val styleBox=styleSection.body
                        val styleRow=entry(styleBox,"编辑时间样式","位置、字体、颜色与显示时机","") {
                            if(!saving && styles.all { allowed(it.key) && dependencyReady(it) })edit(styles.first())
                        }
                        val preview=TimelinePreviewView(theme.context).apply {
                            background=theme.shape(0xff30343a.toInt(),8)
                        }
                        styleBox.addView(preview,LinearLayout.LayoutParams(-1,theme.dp(48)).apply {
                            setMargins(theme.dp(8),theme.dp(4),theme.dp(8),theme.dp(8))
                        })
                        styles.forEach { rows[it.key]=styleRow }
                        bindings.add {
                            val ready=styles.all { allowed(it.key) && dependencyReady(it) }
                            styleSection.container.visibility=if(ready || styles.any { it.key==forcedVisibleKey })View.VISIBLE else View.GONE
                            styleRow.isClickable=ready && !saving
                            val appearance=TimelinePreferences.read { key,default->int(key,default) }
                            preview.update(appearance,playing=appearance.timing!=2)
                        }
                    }
                }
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
                set(SettingsSchema.resetValues(items.filter { standalone || it.key !in PanelPreferences.keys }).filter { (key,value)->value!=true || allowed(key) })
            }.showStyled(theme)
    }
    private fun chooseFavorites() {
        val options = visibleItems().filter { SettingsGroups.favorite(it) && allowed(it.key) }
        val draft=options.filter { it.key in pinned }.map { it.key }.toMutableSet()
        val body=UiDialogs.content(theme)
        options.groupBy { it.page }.forEach { (destination,items)->
            val section=SettingsSectionRenderer(theme).create(body,destination.title,destination.icon,false)
            items.forEach { item->
                val check=theme.checkBox().apply {
                    text=item.title;setTextColor(theme.text);isChecked=item.key in draft
                    setOnCheckedChangeListener { _,checked->if(checked)draft.add(item.key) else draft.remove(item.key) }
                }
                section.body.addView(check,LinearLayout.LayoutParams(-1,-2).apply { marginStart=theme.dp(8);marginEnd=theme.dp(8) })
            }
        }
        AlertDialog.Builder(theme.dialogContext()).setTitle("常用功能")
            .setView(UiDialogs.scrollable(theme,body))
            .setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                pinned.removeAll { com.yagay.xhongguo.AdCleanupPolicy.isAdSetting(it) || it in options.map { option -> option.key } }; pinned.addAll(draft)
                favorites.edit().putStringSet("keys", pinned.toSet()).apply(); renderTree(false)
            }.showStyled(theme)
    }
    private fun itemVisible(item:SettingsSchema.Item)=relevant(item) &&
        (item.key==forcedVisibleKey || !SettingsModel.hideInGroup(item) || dependencyReady(item))
    private fun renderSubsections(parent:LinearLayout,g:SettingsGroups.Group,items:List<SettingsSchema.Item>,expanded:Boolean) {
        val renderer=SettingsSectionRenderer(theme)
        SettingsModel.subsections(g,items).forEach { section->
            val block=if(section.title.isNotBlank())renderer.create(parent,section.title,section.icon,expanded) else null
            val target=block?.body ?: parent
            section.items.forEach { item->
                addItem(target,item,compact=SettingsGroups.compact(item),nested=item.parents.any { key->g.items.any { it.key==key } })
            }
            if(block!=null)bindings.add { block.container.visibility=if(section.items.any(::itemVisible))View.VISIBLE else View.GONE }
        }
    }
    private fun addItem(parent:LinearLayout,item:SettingsSchema.Item,remember:Boolean=true,
                        compact:Boolean=false,nested:Boolean=false) {
        val renderer=SettingsRowRenderer(theme,stateModel,{saving},{updating},{values->set(values)},::edit)
        val model=SettingsModel.row(item,compact)
        val bound=renderer.create(parent,model,nested)
        bindings.add {
            val show=itemVisible(item)
            bound.container.visibility=if(show)View.VISIBLE else View.GONE
            bound.divider.visibility=if(show && SettingsSectionRenderer.lineVisible(parent,bound.container,model.role==SettingsRowPolicy.Role.MASTER))View.VISIBLE else View.GONE
            bound.update()
        }
        if(remember)rows[item.key]=bound.view
    }
    private fun edit(item:SettingsSchema.Item) {
        SettingsEditors(activity,prefs,theme,::rawEnabled,::int,{ key,default->revision.getFloat(key,default) },
            ::actionMode,::qualityMode,::mode,::set).edit(item)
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
        val dest=runCatching { SettingsCatalog.canonical(SettingsCatalog.Page.valueOf(local.getString("page","HOME") ?: "HOME")) }.getOrDefault(SettingsCatalog.Page.HOME)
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
    private fun recordQuery(q: String) {
        if (q.isBlank()) return
        history.edit().putString("recent", (listOf(q) + history.getString("recent", "").orEmpty().split("\n"))
            .filter { it.isNotBlank() }.distinct().take(8).joinToString("\n")).apply()
    }
    fun showSearch() { rememberPosition();searching = true; query = ""; renderSearch("");UiMotion.enter(content,UiMotion.Route.SEARCH) }
    private fun renderSearch(value: String) {
        stateModel.reload()
        if(::content.isInitialized)UiMotion.reset(content)
        expandedBody?.let(UiMotion::reset);expandedBody=null
        theme = UiTheme(activity, prefs, panel=!standalone); view.removeAllViews(); view.setBackgroundColor(theme.page); rows.clear(); bindings.clear();expansionRenderer.clear();groupRows.clear()
        boundKeys=visibleItems().map { it.key }.toSet()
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
        if(!standalone)bar.addView(components.iconButton("close","关闭设置",close),LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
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
            val items = SettingsSchema.search(q).filter { PanelPreferences.visible(it.key,standalone,rawEnabled(PanelPreferences.ENTRY)) }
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
                entry(g,item.title,listOf(trail,stateModel.featureStatus(item).message).filter { it.isNotBlank() }.joinToString(" · "),"",go)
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
