package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference

/** Native bottom-navigation discovery, shopping visibility and touch routing.
 * Independent from the legacy player cleanup backend. */
internal class NativeNavigationController(
    private val settings:()->RuntimeFeatureSettings,
    private val pkg:()->String,
    private val current:()->Activity?
) {
    private val gMasterOn get()=settings().master
    private val gDisableShoppingMall get()=settings().shoppingMall
    private val gMiniPlayerOn get()=PlaybackRuntimeConfig.current().videoMini
    private val gPkg get()=pkg()
    private val gCurrentActivity get()=current()
    private fun dp(ctx:Context,value:Float)=(value*ctx.resources.displayMetrics.density+0.5f).toInt()
    fun invalidateShoppingScan() { gNextShoppingTabScanAt=0L }
    // Only the shopping tab and its dedicated activity are blocked. In particular
    // SeriesBookMallTabFragment and SeriesMallFragment are SHORT-DRAMA screens,
    // not the e-commerce shopping mall, and must remain functional.
    val SHOP_ACTIVITY =
        "com.dragon.read.component.biz.impl.mall.activity.MallPageActivity"
    val MAIN_TAB_ACTIVITY =
        "com.dragon.read.pages.main.MainFragmentActivity"
    private val tabBar="com.dragon.read.widget.BottomTabBarLayout"
    private val tabFrame="com.dragon.read.widget.BottomTabFrameLayout"
    private val shoppingTabClaims=UiVisibilityOwner("shopping-tab")
    private val tabSignals=NativeTabSignals<Activity>()
    private var gNextShoppingTabScanAt = 0L

    fun isShoppingMallDisabled(): Boolean =
        gMasterOn && gDisableShoppingMall && gPkg == TargetNames.CN_PACKAGE

    private fun hasExactText(view: View?, value: String, depth: Int = 0): Boolean {
        if (view == null || depth > 5) return false
        if (view is TextView &&
            view.text?.toString()?.trim()?.replace(" ", "") == value) return true
        if (view.contentDescription?.toString()?.trim()?.replace(" ", "")==value)return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasExactText(view.getChildAt(i), value, depth + 1)) return true
            }
        }
        return false
    }

    fun findMallBottomBarRoot(act:Activity):ViewGroup? {
        if(!NativeMetadataAccess.extendsType(act.javaClass,MAIN_TAB_ACTIVITY) || act.isFinishing || act.isDestroyed)return null
        return NativeNavigationIndex.resolve(act) { discoverMallBottomBarRoot(act) }
    }
    private fun discoverMallBottomBarRoot(act:Activity):ViewGroup? {
        val decor=act.window.decorView
        for(name in listOf(tabBar,tabFrame)) {
            val fieldView=runCatching {
                val type=Class.forName(name,false,act.classLoader)
                ContractResolver.typedField(act.javaClass,type)?.get(act) as? ViewGroup
            }.getOrNull()
            if(fieldView!=null && fieldView.isAttachedToWindow && fieldView.rootView===decor.rootView)
                return fieldView
        }
        val views=UiTraversalEngine.collect(decor).filterIsInstance<ViewGroup>().filter { it.isAttachedToWindow }
        return views.singleOrNull { NativeMetadataAccess.extendsType(it.javaClass,tabBar) }
            ?: views.singleOrNull { NativeMetadataAccess.extendsType(it.javaClass,tabFrame) }
    }

    private fun findShoppingTabView(root: ViewGroup): View? {
        val matches = mutableListOf<View>()
        fun collectMallLabels(view: View?, depth: Int) {
            if (view == null || depth > 15 || matches.size >= 3) return
            if ((view as? TextView)?.text?.toString()?.trim()?.replace(" ","")=="商城" ||
                view.contentDescription?.toString()?.trim()?.replace(" ","")=="商城") {
                matches.add(view)
                return
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    collectMallLabels(view.getChildAt(i), depth + 1)
                }
            }
        }
        collectMallLabels(root, 0)
        if (matches.isEmpty()) return null

        val otherNames = setOf("首页", "剧场", "我的", "赚钱")
        for (match in matches) {
            val location = IntArray(2)
            try { match.getLocationOnScreen(location) } catch (_: Throwable) { continue }
            if (location[1] < match.resources.displayMetrics.heightPixels * 0.68f) continue

            var item: View = match
            for (level in 0 until 8) {
                val parent = item.parent as? ViewGroup ?: break
                val siblings = (0 until parent.childCount).mapNotNull { parent.getChildAt(it) }
                if (siblings.size in 3..7 &&
                    siblings.count { child -> otherNames.any { hasExactText(child, it) } } >= 2 &&
                    siblings.count { child -> hasExactText(child, "商城") } == 1) {
                    // The item contains only "商城"; the siblings contain other tabs.
                    return item
                }
                if (parent === root) break
                item = parent
            }
        }
        return null
    }

    fun isKnownShoppingTabView(view:View?):Boolean=view!=null && shoppingTabClaims.owns(view)

    fun isWithinShoppingTab(view: View?): Boolean {
        var node = view
        repeat(12) {
            if (node == null) return false
            if (isKnownShoppingTabView(node)) return true
            node = node?.parent as? View
        }
        return false
    }

    fun restoreShoppingTabViews() {
        val count=shoppingTabClaims.restoreAll()
        if(count>0)LogUtil.info("商城导航已恢复: "+count)
    }

    private fun enforceShoppingTabHidden(act: Activity?) {
        if (!isShoppingMallDisabled()) {
            if(shoppingTabClaims.active())restoreShoppingTabViews()
            return
        }
        if (act?.javaClass?.name != MAIN_TAB_ACTIVITY || act.isFinishing) return
        try {
            val root = findMallBottomBarRoot(act) ?: return
            val item = findShoppingTabView(root) ?: return
            val changed=item.visibility!=View.GONE
            shoppingTabClaims.hide(item)
            if(changed) {
                LogUtil.info("首页仅隐藏商城 Tab, parent=" +
                    (item.parent as? View)?.javaClass?.name)
                LogUtil.incr("shoppingTabHide")
            }
        } catch (e: Throwable) {
            LogUtil.warn("商城 Tab 隐藏失败: " + e.message)
        }
    }

    fun scanShoppingTabIfNeeded(act: Activity?, force: Boolean = false) {
        if (!isShoppingMallDisabled()) {
            restoreShoppingTabViews()
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now < gNextShoppingTabScanAt) return
        gNextShoppingTabScanAt = now + 850L
        enforceShoppingTabHidden(act)
    }

    fun isShoppingActivityIntent(intent: Intent?): Boolean =
        intent?.component?.className == SHOP_ACTIVITY

    // Mini-player activation uses only a confirmed native video rendering host.
    // Never remove or resize the whole feed holder or the bottom tabs.
    private data class TabTouch(val owner:WeakReference<Activity>,val tab:String,
        val downTime:Long,val x:Float,val y:Float)
    private var touch:TabTouch?=null

    /**
     * Home tabs sometimes handle MotionEvent directly instead of calling
     * View.performClick(). Observe Activity.dispatchTouchEvent before native
     * handling and resolve the bottom tab from its exact on-screen labels.
     */
    private fun nativeTabFromTouch(act: Activity, rawX: Float, rawY: Float): String? {
        if (act.javaClass.name != MAIN_TAB_ACTIVITY) return null
        val bar = findMallBottomBarRoot(act) ?: return null
        if(!bar.isShown)return null
        val origin = IntArray(2)
        try { bar.getLocationOnScreen(origin) } catch (_: Throwable) { return null }
        if (bar.width < dp(act, 180f) || bar.height < dp(act, 32f) ||
            rawX < origin[0] || rawX > origin[0] + bar.width ||
            rawY < origin[1] || rawY > origin[1] + bar.height) return null

        val labeled=ArrayList<Pair<String,Float>>()
        val loc=IntArray(2)
        for((view,label) in NativeNavigationIndex.visibleLabels(bar))runCatching {
            view.getLocationOnScreen(loc)
            labeled.add(label to (loc[0]+view.width/2f))
        }
        val closest = labeled.minByOrNull { kotlin.math.abs(it.second - rawX) } ?: return null
        val slotWidth = bar.width.toFloat() / labeled.size.coerceAtLeast(3)
        if (kotlin.math.abs(closest.second - rawX) > slotWidth * 0.8f) return null
        return closest.first
    }

    fun observeNativeTabTouch(
        ev: android.view.MotionEvent?, act: Activity?,
    ) {
        val activity = act ?: return
        if (!gMasterOn || (!gMiniPlayerOn && !InAppPlaybackContinuity.enabled) || ev == null ||
            activity.javaClass.name != MAIN_TAB_ACTIVITY) return
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val tab=nativeTabFromTouch(activity,ev.rawX,ev.rawY)
                touch=tab?.let { TabTouch(WeakReference(activity),it,ev.downTime,ev.rawX,ev.rawY) }
                if (tab != null) {
                    LogUtil.info("应用内小窗: 底部 Tab 触摸开始=" + tab)
                    LogUtil.incr("inAppMiniTabTouchDown")
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                val start=touch
                touch=null
                if(start!=null && start.owner.get()===activity && ev.downTime==start.downTime &&
                    kotlin.math.abs(ev.rawX-start.x)<dp(activity,24f) &&
                    kotlin.math.abs(ev.rawY-start.y)<dp(activity,24f) &&
                    nativeTabFromTouch(activity,ev.rawX,ev.rawY)==start.tab) {
                    beforeNativeTabAction(activity,start.tab,NativeTabSignals.Source.TOUCH)
                }
            }
            android.view.MotionEvent.ACTION_CANCEL,
            android.view.MotionEvent.ACTION_POINTER_DOWN -> touch=null
        }
    }

    private fun nativeTabAction(view:View,bottom:ViewGroup):String? {
        val labels=NativeNavigationIndex.labels
        var current: View = view
        var depth = 0
        while (current !== bottom && depth++ < 16) {
            val parent = current.parent as? ViewGroup ?: break
            if (parent.childCount in 3..7) {
                val distinctLabels = labels.count { name ->
                    (0 until parent.childCount).any { idx ->
                        hasExactText(parent.getChildAt(idx), name)
                    }
                }
                if (distinctLabels >= 2) {
                    return labels.firstOrNull { hasExactText(current, it) }
                }
            }
            current = parent
        }
        return null
    }

    fun nativeTabClickForLabel(act: Activity, label: String): View? {
        val root = findMallBottomBarRoot(act) ?: return null
        val labeled=UiTraversalEngine.collect(root).filter { view->
            view.isAttachedToWindow && ((view as? TextView)?.text?.toString()?.trim()==label ||
                view.contentDescription?.toString()?.trim()==label)
        }
        val candidates=labeled.mapNotNull { view->
            var node:View?=view
            var depth=0
            while(node!=null && node!==root && depth++<7) {
                if(node.isClickable)return@mapNotNull node
                node=node.parent as? View
            }
            null
        }
        return candidates.distinct().singleOrNull()
    }

    fun beforeNativeTabClick(view: View?) {
        val act = gCurrentActivity ?: return
        if(view==null || !gMasterOn || !InAppPlaybackContinuity.enabled)return
        val bottom=findMallBottomBarRoot(act) ?: return
        if(!belongsToBottomBar(view,bottom))return
        val direct = nativeTabAction(view,bottom)
        val centerTab = if (direct == null) {
            val loc = IntArray(2)
            try {
                view.getLocationOnScreen(loc)
                nativeTabFromTouch(act, loc[0] + view.width / 2f,
                    loc[1] + view.height / 2f)
            } catch (_: Throwable) { null }
        } else direct
        if(centerTab!=null)beforeNativeTabAction(act,centerTab,NativeTabSignals.Source.CLICK)
    }

    fun beforeDiscoveredNativeTabSwitch(act:Activity,button:View):Boolean {
        if(act!==gCurrentActivity || !button.isAttachedToWindow || !gMasterOn || !InAppPlaybackContinuity.enabled)return false
        val bottom=findMallBottomBarRoot(act) ?: return false
        if(!belongsToBottomBar(button,bottom))return false
        val tab=NativeNavigationIndex.labels.singleOrNull { hasExactText(button,it) } ?: return false
        beforeNativeTabAction(act,tab,NativeTabSignals.Source.NATIVE)
        return true
    }

    private fun belongsToBottomBar(view:View,bottom:ViewGroup):Boolean {
        var ancestor:View?=view.parent as? View
        var depth=0
        while(ancestor!=null && ancestor!==bottom && depth++<15)ancestor=ancestor.parent as? View
        return ancestor===bottom
    }

    private fun beforeNativeTabAction(act:Activity,tab:String,source:NativeTabSignals.Source) {
        if(!gMasterOn || !InAppPlaybackContinuity.enabled || (tab=="商城" && isShoppingMallDisabled()))return
        if(tabSignals.shouldDispatch(act,tab,SystemClock.uptimeMillis(),source))InAppPlaybackContinuity.beforeTab(act,tab)
    }

}
