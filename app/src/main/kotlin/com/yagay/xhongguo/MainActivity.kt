package com.yagay.xhongguo

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Bundle
import android.view.View
import android.view.Gravity
import android.widget.*
import java.util.concurrent.TimeUnit
import com.yagay.xhongguo.hooks.TargetNames
import com.yagay.xhongguo.ui.SettingsSurface
import com.yagay.xhongguo.ui.UiTheme
import com.yagay.xhongguo.ui.DashboardCards
import com.yagay.xhongguo.ui.UiComponents
import com.yagay.xhongguo.ui.SingleExpandedGroup
import com.yagay.xhongguo.ui.UiDialogs
import com.yagay.xhongguo.ui.UiMotion
import com.yagay.xhongguo.ui.showStyled
import android.content.res.ColorStateList
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView

/** Standalone shell. All feature settings share the renderer used by the injected panel. */
open class MainActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.yagay.common.sdk.plugin.YPluginRuntime.wrap(base))
    }

    private val prefs by lazy { ModuleSettingsStore.prefs(this) }
    private lateinit var shell: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var navigation: BottomNavigationView
    private var updatingNavigation = false
    private val navigationIds = intArrayOf(100, 101, 102, 103)
    private val scrollOffsets = IntArray(4)
    private var currentScroll: ScrollView? = null
    private var dashboardBuilt = false
    private companion object { const val HOME = 0; const val FEATURES = 1; const val STATUS = 2; const val TOOLS = 3 }
    private lateinit var settings: SettingsSurface
    private var tab = 0
    private var rootStatus = "未检测"
    private var checkingRoot = false
    private var busy = false
    private var upgradeRestartDialog:AlertDialog?=null
    private var stopResult = ""
    private val statusExpansion=SingleExpandedGroup()
    private val changedPreferences=linkedSetOf<String>()
    private var availabilityChanged=false
    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (::settings.isInitialized && !isFinishing && !isDestroyed) {
            changedPreferences.add(key ?: "*")
            shell.removeCallbacks(refreshTask)
            shell.postDelayed(refreshTask, 120L)
        }
    }
    private val refreshTask = Runnable {
        if (!isFinishing && !isDestroyed && ::settings.isInitialized) {
            val keys=changedPreferences.toSet()
            val availability=availabilityChanged
            changedPreferences.clear();availabilityChanged=false
            settings.refresh()
            val rebuild=DashboardRefreshPolicy.rebuild(tab,keys,availability)
            if(rebuild)showTab(tab)
            else if(tab==FEATURES) { theme().window(window);renderNavigation() }
        }
    }
    private val availabilityObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (::shell.isInitialized) {
                availabilityChanged=true
                shell.removeCallbacks(refreshTask); shell.postDelayed(refreshTask, 120L)
            }
        }
    }
    private val runtimeRefresh = Runnable {
        if (!isFinishing && !isDestroyed && (tab == HOME || tab == STATUS)) showTab(tab)
    }
    private val runtimeObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (::shell.isInitialized && (tab == HOME || tab == STATUS)) {
                shell.removeCallbacks(runtimeRefresh); shell.postDelayed(runtimeRefresh, 250L)
            }
        }
    }
    private fun theme() = UiTheme(this, prefs)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("dashboard_tab", HOME)?.coerceIn(HOME, TOOLS) ?: HOME
        statusExpansion.restore(savedInstanceState?.getString("status_group"))
        savedInstanceState?.getIntArray("dashboard_scroll")?.takeIf { it.size == scrollOffsets.size }?.copyInto(scrollOffsets)
        shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body = FrameLayout(this).apply { setBackgroundColor(theme().page);clipChildren=true;clipToPadding=true }
        // This Activity uses the platform-fitted content area. Do not add
        // another navigation inset on top of the framework's safe area.
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        navigation = BottomNavigationView(this).apply {
            labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            isItemHorizontalTranslationEnabled = false
            itemIconSize = theme().dp(24)
            isItemActiveIndicatorEnabled = true
            elevation = 0f
            menu.add(0, navigationIds[HOME], HOME, "首页").setIcon(R.drawable.ic_nav_home)
            menu.add(0, navigationIds[FEATURES], FEATURES, "功能").setIcon(R.drawable.ic_nav_features)
            menu.add(0, navigationIds[STATUS], STATUS, "状态").setIcon(R.drawable.ic_nav_status)
            menu.add(0, navigationIds[TOOLS], TOOLS, "工具").setIcon(R.drawable.ic_nav_tools)
            setOnItemSelectedListener { item ->
                val index = navigationIds.indexOf(item.itemId)
                if (index < 0) false else {
                    if (!updatingNavigation && tab != index) showTab(index)
                    true
                }
            }
            // Material's built-in edge-to-edge padding is not needed in a
            // decor-fitted window. Use one inset owner, not two.
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets -> insets }
            setPadding(0, 0, 0, 0)
        }
        shell.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        shell.addView(navigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        settings = SettingsSurface(this, prefs, { values ->
            ModuleSettingsStore.saveBatch(applicationContext, values)
        }, { finish() }, true, { showTab(TOOLS) }, onNavigationChanged={ root ->
            if(tab==FEATURES)navigation.visibility=if(root)View.VISIBLE else View.GONE
        })
        savedInstanceState?.getString("page")?.let {
            runCatching { SettingsCatalog.Page.valueOf(it) }.getOrNull()?.let { page -> settings.open(page) }
        }
        showTab(tab)
        routeIntent(intent)
        UpdateChecker.checkUpdate(BuildConfig.VERSION_NAME) {
            if(!isFinishing && !isDestroyed && tab==HOME) {
                showTab(HOME)
                if(hasWindowFocus() && !offerUpgradeRestart())UpdateChecker.showUpdateDialogIfNeeded(this)
            }
        }
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus)offerUpgradeRestart()
    }

    private fun offerUpgradeRestart():Boolean {
        if(upgradeRestartDialog?.isShowing==true)return true
        if(!::settings.isInitialized || !hasWindowFocus() || isFinishing || isDestroyed || busy)return false
        val app=packageInfo(packageName) ?: return false
        val pkg=TargetNames.CN_PACKAGE
        val seen=getSharedPreferences("xh_upgrade_restart",MODE_PRIVATE)
        val key="prompted_build"
        val pending=UpgradeRestartPrompt.pending(app.firstInstallTime,app.lastUpdateTime,app.longVersionCode,
            BuildConfig.BUILD_REVISION,seen.getString(key,null),packageInfo(pkg)!=null) ?:return false
        val t=theme()
        val dialog=AlertDialog.Builder(t.dialogContext())
            .setTitle("X红果已更新")
            .setMessage("重启红果后，新版模块才能重新加载。重启会中断当前播放，不清除账号或缓存。")
            .setNegativeButton("稍后",null)
            .setPositiveButton("用 Root 重启红果") { _,_->runTargetStop(pkg,relaunch=true,showTools=false) }
            .showStyled(t)
        upgradeRestartDialog=dialog
        dialog.setOnDismissListener { if(upgradeRestartDialog===dialog)upgradeRestartDialog=null }
        seen.edit().putString(key,pending).apply()
        return true
    }

    private fun routeIntent(source: Intent?) {
        if (source?.getBooleanExtra("xhongguo_open_settings", false) == true) {
            source.removeExtra("xhongguo_open_settings")
            showTab(FEATURES); settings.open(SettingsCatalog.Page.HOME)
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); routeIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        ModuleRemoteConfig.refresh(applicationContext)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        contentResolver.registerContentObserver(FeatureAvailabilityRegistry.URI, false, availabilityObserver)
        contentResolver.registerContentObserver(RuntimeStatus.URI, false, runtimeObserver)
        DiagnosticEvidenceBridge.open(this)
        // Request evidence from already-running target processes; do not start them.
        contentResolver.notifyChange(ModuleSettingsStore.DIAGNOSTIC_REQUEST_URI,null)
        if(::settings.isInitialized) {
            settings.refresh()
            if(tab!=FEATURES)showTab(tab)
            else { theme().window(window);renderNavigation() }
        }
    }
    override fun onPause() {
        DiagnosticEvidenceBridge.close(this)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        contentResolver.unregisterContentObserver(availabilityObserver)
        contentResolver.unregisterContentObserver(runtimeObserver)
        if (::shell.isInitialized) { shell.removeCallbacks(refreshTask); shell.removeCallbacks(runtimeRefresh) }
        changedPreferences.clear();availabilityChanged=false
        super.onPause()
    }
    override fun onDestroy() {
        upgradeRestartDialog?.dismiss()
        upgradeRestartDialog=null
        super.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        currentScroll?.let { scrollOffsets[tab] = it.scrollY }
        outState.putInt("dashboard_tab", tab); outState.putIntArray("dashboard_scroll", scrollOffsets.copyOf())
        outState.putString("page", settings.page.name)
        outState.putString("status_group",statusExpansion.group)
        super.onSaveInstanceState(outState)
    }
    @Deprecated("Activity navigation")
    override fun onBackPressed() {
        if (tab == FEATURES && settings.back()) return
        if (tab != HOME) { showTab(HOME); return }
        super.onBackPressed()
    }
    private fun renderNavigation() {
        val t = theme()
        shell.setBackgroundColor(t.page)
        body.setBackgroundColor(t.page)
        val colors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(t.accent, t.secondary))
        navigation.visibility=if(tab==FEATURES && ::settings.isInitialized && !settings.isRoot)View.GONE else View.VISIBLE
        navigation.backgroundTintList = ColorStateList.valueOf(t.surface)
        navigation.itemIconTintList = colors
        navigation.itemTextColor = colors
        navigation.itemActiveIndicatorColor = ColorStateList.valueOf(t.accentSoft)
        navigation.itemRippleColor = ColorStateList.valueOf(t.accentSoft)
        updatingNavigation = true
        try {
            // Keep the menu views and their geometry stable on theme or
            // preference refresh. Only update selection and colors.
            val id = navigationIds[tab]
            if (navigation.selectedItemId != id) navigation.selectedItemId = id
        } finally {
            updatingNavigation = false
        }
        window.navigationBarColor = t.surface
        window.isNavigationBarContrastEnforced = false
    }
    private fun showTab(index: Int) {
        val destination=index.coerceIn(HOME,TOOLS)
        val switching=dashboardBuilt && tab!=destination
        if (dashboardBuilt) currentScroll?.let { scrollOffsets[tab] = it.scrollY }
        val t=theme()
        // Do not detach the shared settings view for ordinary refresh/onResume.
        if(dashboardBuilt && !switching && destination==FEATURES && settings.view.parent===body) {
            t.window(window);renderNavigation();return
        }
        currentScroll=null
        tab=destination
        dashboardBuilt=true
        val next:View
        if(tab==FEATURES) {
            next=settings.view
        } else {
            // Build the destination before removing the old page. The frame
            // remains opaque and there is no artificial waiting interval.
            val page=t.column().apply { setBackgroundColor(t.page) }
            val toolbar=UiComponents(t).toolbar(when(tab){ HOME->"Xhongguo";STATUS->"运行状态";else->"模块工具" },
                action=if(tab==HOME || tab==STATUS)t.action("刷新"){showTab(tab)} else null)
            page.addView(toolbar,LinearLayout.LayoutParams(-1,-2))
            val scroll=ScrollView(this).apply { isFillViewport=true;isVerticalScrollBarEnabled=false }
            currentScroll=scroll
            val col=t.column().apply { setPadding(t.dp(t.pagePadding),t.dp(4),t.dp(t.pagePadding),t.dp(20)) }
            scroll.addView(col,android.view.ViewGroup.LayoutParams(-1,-2))
            page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
            val cards=DashboardCards(t,col)
            when(tab) {
                HOME->renderHome(cards)
                STATUS->renderStatus(cards)
                TOOLS->renderTools(cards)
            }
            val saved=scrollOffsets[tab]
            scroll.post { if(currentScroll===scroll)scroll.scrollTo(0,saved) }
            next=page
        }
        for(i in 0 until body.childCount)UiMotion.reset(body.getChildAt(i))
        body.removeAllViews()
        body.setBackgroundColor(t.page)
        body.addView(next,FrameLayout.LayoutParams(-1,-1))
        if(switching)UiMotion.enter(next,UiMotion.Route.TAB)
        else UiMotion.reset(next)
        t.window(window);renderNavigation()
    }
    private fun openFeatures() {
        showTab(FEATURES); settings.open(SettingsCatalog.Page.HOME)
    }
    private fun renderHome(c: DashboardCards) {
        val t = c.theme
        val installed = VerifiedVersionDisplay.clients.filter { packageInfo(it.second) != null }
        val master = prefs.getBoolean("master_on", false)
        val observed = installed.any { RuntimeStatus.describe(this, it.second, "hook_init").startsWith("已观察") }
        val hero = c.hero()
        val top = t.row()
        top.addView(ImageView(this).apply {
            // Reuse the launcher adaptive drawable, including its system mask.
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Xhongguo"
        }, LinearLayout.LayoutParams(t.dp(48), t.dp(48)).apply { marginEnd = t.dp(14) })
        val identity = t.column()
        identity.addView(t.label("X红果", 20, t.text, true))
        identity.addView(t.label("模块 " + BuildConfig.VERSION_NAME, 12, t.secondary))
        top.addView(identity, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(t.toggle().apply {
            contentDescription="模块总开关";isChecked=master
            setOnCheckedChangeListener { button,checked ->
                button.isEnabled=false
                val ctx=applicationContext
                SettingsWriteDispatcher.submit({ ModuleSettingsStore.saveBatch(ctx,mapOf("master_on" to checked)) }) { ok ->
                    if(isFinishing || isDestroyed)return@submit
                    if(!ok) {
                        button.setOnCheckedChangeListener(null);button.isChecked=prefs.getBoolean("master_on",master)
                        Toast.makeText(this@MainActivity,"保存失败",Toast.LENGTH_SHORT).show()
                    }
                    button.isEnabled=true
                    if(tab==HOME)showTab(HOME)
                }
            }
        })
        hero.addView(top, LinearLayout.LayoutParams(-1, -2))
        hero.addView(t.row().apply {
            setPadding(0, t.dp(13), 0, 0)
            addView(t.pill(if (observed) "收到 Hook 证据" else "Hook 待验证", if (observed) t.success else t.warning))
        })

        c.heading("运行概况")
        val overview = c.card()
        for ((name, pkg) in VerifiedVersionDisplay.clients) clientSummary(c, overview, name, pkg)
        c.line(overview, VerifiedVersionDisplay.title, VerifiedVersionDisplay.summary, "status")
        c.line(overview, "查看运行状态", "Hook 与功能可用性检测", "status") { showTab(STATUS) }
        c.heading("快捷操作")
        c.quickActions(listOf(Triple("打开红果","play",{chooseTarget { launch(it) }}),
            Triple("重新启动红果","refresh",{stopTarget(true)}),Triple("导出日志","file",{ModuleDiagnostics.chooseDestination(this)})))
        c.line(c.card(),"检查更新",UpdateChecker.statusText(),"refresh"){
            UpdateChecker.checkInteractive(this) {
                if(!isFinishing && !isDestroyed && tab==HOME)showTab(HOME)
            }
        }
    }
    private fun clientSummary(c: DashboardCards, parent: LinearLayout, name: String, pkg: String) {
        val t = c.theme
        val pi = packageInfo(pkg)
        val block = t.column().apply {
            setPadding(t.dp(t.metrics.horizontalInset), t.dp(t.metrics.rowVertical), t.dp(t.metrics.horizontalInset), t.dp(t.metrics.rowVertical))
        }
        parent.addView(block, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0,t.dp(4),0,t.dp(4))
        })
        val row = t.row()
        row.addView(t.label(name, 15, t.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        val observed = pi != null && RuntimeStatus.describe(this, pkg, "hook_init").startsWith("已观察")
        row.addView(t.pill(when { pi == null -> "未安装"; observed -> "已观察"; else -> "待验证" },
            when { pi == null -> t.secondary; observed -> t.success; else -> t.warning }))
        block.addView(row)
        if (pi == null) return
        block.addView(t.label("当前版本 "+VerifiedVersionDisplay.installedVersion(pi.versionName,pi.longVersionCode), 13, t.text).apply {
            setPadding(0, t.dp(7), 0, 0)
        })
        block.addView(t.label(pkg, 12, t.secondary).apply { setPadding(0, t.dp(3), 0, 0) })
    }
    private fun renderStatus(c: DashboardCards) {
        val t = c.theme
        c.note("展示最近运行证据，不代表进程此刻仍在线。")
        c.heading("设备与模块")
        val device = c.card()
        c.line(device, "Root 权限", rootStatus, "status") { checkRoot() }
        c.line(device, "模块版本", BuildConfig.VERSION_NAME + " · " + BuildConfig.BUILD_REVISION, "file")
        c.line(device, VerifiedVersionDisplay.title, VerifiedVersionDisplay.summary, "status")
        c.line(device, "验证说明", VerifiedVersionDisplay.note, "file")
        for ((name, pkg) in VerifiedVersionDisplay.clients) {
            c.heading("客户端运行状态")
            val group = c.card()
            clientSummary(c, group, name, pkg)
            if (packageInfo(pkg) == null) continue
            val evidence = FeatureAvailabilityRegistry.snapshot(this, pkg)
            val (matched, observed)=VerifiedVersionDisplay.evidenceLines(evidence)
            c.line(group, "功能匹配", matched, "status")
            c.line(group, "真机观察", observed, "status")
            val counts = evidence.values.groupingBy { it.state }.eachCount()
            c.counts(group, counts)
            c.line(group, "功能检测详情", "逐项支持状态及原因", "grid") {
                val titles = com.yagay.xhongguo.ui.SettingsSchema.items.associate { it.key to it.title } +
                    mapOf("in_app_mini_player" to "应用内小窗", "in_app_continuous_playback" to "应用内持续播放")
                val latest = FeatureAvailabilityRegistry.snapshot(this, pkg)
                val palette=theme()
                val body=palette.column().apply { setPadding(palette.dp(12),0,palette.dp(12),palette.dp(8)) }
                val filter=android.widget.Spinner(palette.dialogContext())
                val states=latest.values.map { it.state }.distinct().sortedBy { it.ordinal }
                val labels=listOf("全部状态")+states.map { state->state.title+" · "+latest.values.count { it.state==state } }
                filter.adapter=android.widget.ArrayAdapter(palette.dialogContext(),android.R.layout.simple_spinner_item,labels).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                body.addView(filter,LinearLayout.LayoutParams(-1,palette.dp(48)))
                val list=palette.column()
                val scroll=UiDialogs.scrollable(palette,list)
                body.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
                fun showEvidence(index:Int) {
                    list.removeAllViews()
                    val details=DashboardCards(palette,list)
                    val selected=states.getOrNull(index-1)
                    val visible=latest.entries.filter { selected==null || it.value.state==selected }
                    if(visible.isEmpty())details.note("尚无检测结果")
                    else for((state,entries) in visible.groupBy { it.value.state }) {
                        details.heading(state.title+" · "+entries.size)
                        val card=details.card()
                        for((key,value) in entries)details.evidence(card,titles[key] ?: key,value.reason.ifBlank { state.title })
                    }
                    scroll.scrollTo(0,0)
                }
                filter.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:android.view.View?,position:Int,id:Long) { showEvidence(position) }
                    override fun onNothingSelected(parent:android.widget.AdapterView<*>?) { showEvidence(0) }
                }
                showEvidence(0)
                AlertDialog.Builder(palette.dialogContext()).setTitle("$name 功能检测")
                    .setView(body).setPositiveButton("关闭",null).showStyled(palette)
            }
            val evidenceGroups=listOf(
                "模块与同步" to listOf("LSPosed Hook 初始化" to "hook_init","设置同步" to "settings_sync"),
                "播放与原生接口" to listOf("原生接口签名匹配" to "native_contract","播放 Hook 注册（至少一项）" to "native_transport","原生播放确认" to "playback"),
                "系统媒体与音频" to listOf("系统框架音频快照" to "audio_snapshot","系统媒体元数据" to "media_metadata","外部音频自动恢复" to "audio_resume")
            )
            c.heading("最近运行证据")
            val recent=c.card()
            for((title,entries) in evidenceGroups) {
                val id=pkg+":"+title
                val expanded=statusExpansion.group==id
                UiComponents(t).divider(recent)
                recent.addView(UiComponents(t).groupRow(title,"status",expanded,null) {
                    statusExpansion.toggle(id)
                    showTab(STATUS)
                })
                if(expanded) {
                    val details=UiComponents(t).expandedBody(recent)
                    entries.forEach { (label,key)->c.evidence(details,label,RuntimeStatus.describe(this,pkg,key)) }
                }
            }
        }
        c.heading("诊断")
        c.line(c.card(), "导出诊断日志", "用于核对运行和失效原因", "file") { ModuleDiagnostics.chooseDestination(this) }
    }
    private fun renderTools(c: DashboardCards) {
        val t = c.theme

        c.heading("红果版本")
        val compatible=c.card()
        val installed=packageInfo(TargetNames.CN_PACKAGE)
        c.line(compatible,"当前安装版本",installed?.let { VerifiedVersionDisplay.installedVersion(it.versionName,it.longVersionCode) }
            ?: "尚未安装红果国版","file")
        c.line(compatible,"下载正式版","官网或应用宝 · 以渠道页面为准","file") {
            OfficialHongguoDownload.show(this)
        }

        c.heading("配置管理")
        val config=c.card()
        c.line(config,"备份设置","","file") { SettingsBackup.choose(this,false) }
        c.line(config,"恢复设置","导入前预览差异","refresh") { SettingsBackup.choose(this,true) }
        c.line(config,"恢复默认设置","重置模块功能配置","refresh",danger=true){settings.confirmReset()}
        c.heading("诊断工具")
        val diagnostics=c.card()
        c.line(diagnostics,"导出诊断日志","ZIP · Hook 与运行日志","file") { ModuleDiagnostics.chooseDestination(this) }
        c.line(diagnostics,"诊断设置","官方播放接口诊断","tune") { showTab(FEATURES);settings.open(SettingsCatalog.Page.TOOLS) }
        c.heading("关于与支持")
        val u = c.card()
        c.line(u, "QQ群聊：106204749", "点击复制群号", "copy") {
            val clipboard=getSystemService(android.content.ClipboardManager::class.java)
            if(clipboard!=null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("QQ群号","106204749"))
                Toast.makeText(this,"已复制QQ群号",Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this,"无法访问剪贴板，请手动复制群号",Toast.LENGTH_SHORT).show()
            }
        }
        c.heading("进程管理")
        val advanced=c.card()
        c.line(advanced,"强制停止红果",if(stopResult.isBlank())"停止进程，不清除账号或缓存" else stopResult,"status",danger=true){stopTarget(false)}
    }
    private fun targets() = VerifiedVersionDisplay.clients
    private fun packageInfo(pkg: String): PackageInfo? = runCatching { packageManager.getPackageInfo(pkg, 0) }.getOrNull()
    private fun chooseTarget(action: (String) -> Unit) {
        val pkg = TargetNames.CN_PACKAGE
        if (packageInfo(pkg) == null) Toast.makeText(this, "未找到红果国版", Toast.LENGTH_SHORT).show()
        else action(pkg)
    }
    private fun launch(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) startActivity(intent) else Toast.makeText(this, "无法打开红果", Toast.LENGTH_SHORT).show()
    }
    private fun stopTarget(relaunch: Boolean) {
        if (busy) return
        chooseTarget { pkg ->
            AlertDialog.Builder(theme().dialogContext()).setTitle(if (relaunch) "重新启动红果" else "强制停止红果")
                .setMessage("会中断当前播放，需要 Root，不清除账号或缓存。")
                .setNegativeButton("取消", null).setPositiveButton("确认") { _, _ ->
                    runTargetStop(pkg,relaunch,showTools=true)
                }.showStyled(theme())
        }
    }
    private fun runTargetStop(pkg:String,relaunch:Boolean,showTools:Boolean) {
        if(busy || pkg!=TargetNames.CN_PACKAGE || isFinishing || isDestroyed)return
        val intent=if(relaunch)packageManager.getLaunchIntentForPackage(pkg) else null
        if(relaunch && intent==null) {
            Toast.makeText(this,"无法打开红果国版，未执行停止",Toast.LENGTH_LONG).show()
            return
        }
        busy=true;stopResult="正在执行…"
        if(showTools)showTab(TOOLS)
        Thread {
            val success=runCatching { root("id -u").let { it.first==0 && it.second.trim()=="0" } &&
                root("am force-stop $pkg").first==0 }.getOrDefault(false)
            runOnUiThread {
                busy=false
                stopResult=if(success)"已停止" else "操作失败，请检查 Root 授权"
                if(isDestroyed || isFinishing)return@runOnUiThread
                if(!success)Toast.makeText(this,stopResult,Toast.LENGTH_LONG).show()
                if(tab==TOOLS)showTab(TOOLS)
                if(success && intent!=null) {
                    runCatching { startActivity(intent) }.onFailure {
                        Toast.makeText(this,"红果已停止，请手动打开红果",Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }
    private fun root(command: String): Pair<Int, String> {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        try {
            if (!process.waitFor(20L, TimeUnit.SECONDS)) { process.destroyForcibly(); return -1 to "timeout" }
            return process.exitValue() to process.inputStream.bufferedReader().use { it.readText().take(400) }
        } finally { process.destroy() }
    }
    private fun checkRoot() {
        if (checkingRoot) return
        checkingRoot = true; rootStatus = "正在检测…"; showTab(STATUS)
        Thread {
            val result = runCatching { root("id -u") }.getOrNull()
            runOnUiThread {
                checkingRoot = false
                rootStatus = if (result?.first == 0 && result.second.trim() == "0") "已授权" else "未获得 Root"
                if (!isFinishing && !isDestroyed && tab == STATUS) showTab(STATUS)
            }
        }.start()
    }
    @Deprecated("Document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == SettingsBackup.EXPORT || requestCode == SettingsBackup.IMPORT) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) Thread {
                val result = runCatching {
                    if (requestCode == SettingsBackup.EXPORT) { SettingsBackup.export(this, uri); null }
                    else SettingsBackup.read(this, uri)
                }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    val values = result.getOrNull()
                    if (result.isFailure) Toast.makeText(this, "操作失败：" + result.exceptionOrNull()?.message, Toast.LENGTH_LONG).show()
                    else if (values == null) Toast.makeText(this, "备份已导出", Toast.LENGTH_SHORT).show()
                    else {
                        val changes = SettingsBackup.changes(this, values)
                        val palette=theme()
                        val preview=UiDialogs.content(palette)
                        val cards=DashboardCards(palette,preview)
                        if(changes.isEmpty())cards.note("没有配置差异") else changes.groupBy { it.page }.forEach { (page,items)->
                            cards.heading(page.title)
                            val group=cards.card()
                            items.forEach { change->cards.line(group,change.name,change.before+" → "+change.after,"tune") }
                        }
                        AlertDialog.Builder(palette.dialogContext()).setTitle("恢复配置 · ${changes.size} 项变化")
                            .setView(UiDialogs.scrollable(palette,preview)).setNegativeButton("取消", null).setPositiveButton("确认恢复") { _, _ ->
                                val ok = runCatching { SettingsBackup.apply(this, values) }
                                Toast.makeText(this, if (ok.isSuccess) "配置已恢复" else "恢复失败", Toast.LENGTH_LONG).show()
                                settings.refresh(); showTab(tab)
                            }.showStyled(theme())
                    }
                }
            }.start()
            return
        }
        if (ModuleDiagnostics.onActivityResult(this, requestCode, resultCode, data)) return
        super.onActivityResult(requestCode, resultCode, data)
    }
}
