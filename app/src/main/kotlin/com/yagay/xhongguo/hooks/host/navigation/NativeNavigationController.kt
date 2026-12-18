package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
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
    private val shoppingTabClaims get()=NativeBottomTabCleaner.mallOwner
    private val tabSignals=NativeTabSignals<Activity>()
    private var gNextShoppingTabScanAt = 0L

    fun isShoppingMallDisabled(): Boolean =
        gMasterOn && gDisableShoppingMall && gPkg == TargetNames.CN_PACKAGE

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

    private fun findShoppingTabView(root:ViewGroup):View? =
        NativeNavigationIndex.nativeButtons(root).filter { it.second=="商城" }.map { it.first }.singleOrNull()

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

        // Use actual native tab bounds; no nearest-label guess.
        val loc=IntArray(2)
        return NativeNavigationIndex.visibleLabels(bar).filter { (view,_)->
            view.getLocationOnScreen(loc)
            rawX>=loc[0] && rawX<loc[0]+view.width && rawY>=loc[1] && rawY<loc[1]+view.height
        }.map { it.second }.singleOrNull()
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

    private fun nativeTabAction(view:View,bottom:ViewGroup):String? =
        NativeNavigationIndex.nativeButtons(bottom).filter { (button,_)->
            button===view || UiTraversalEngine.contains(button,view)
        }.map { it.second }.singleOrNull()

    fun nativeTabClickForLabel(act:Activity,label:String):View? {
        val root=findMallBottomBarRoot(act) ?:return null
        return NativeNavigationIndex.nativeButtons(root).filter { (button,role)->
            role==label && button.isAttachedToWindow && button.isEnabled && button.hasOnClickListeners()
        }.map { it.first }.singleOrNull()
    }

    fun beforeNativeTabClick(view: View?) {
        val act = gCurrentActivity ?: return
        if(view==null || !gMasterOn || !InAppPlaybackContinuity.enabled)return
        val bottom=findMallBottomBarRoot(act) ?: return
        if(!belongsToBottomBar(view,bottom))return
        val direct=nativeTabAction(view,bottom) ?:return
        beforeNativeTabAction(act,direct,NativeTabSignals.Source.CLICK)
    }

    fun beforeDiscoveredNativeTabSwitch(act:Activity,button:View):Boolean {
        if(act!==gCurrentActivity || !button.isAttachedToWindow || !gMasterOn || !InAppPlaybackContinuity.enabled)return false
        val bottom=findMallBottomBarRoot(act) ?: return false
        if(!belongsToBottomBar(button,bottom))return false
        val tab=nativeTabAction(button,bottom) ?: return false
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
