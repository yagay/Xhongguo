package com.yagay.xhongguo.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.yagay.xhongguo.PanelPreferences
import kotlin.math.abs
import kotlin.math.roundToInt

/** Presentation-only host for SettingsSurface. No target resource IDs or playback hooks. */
internal class InAppSettingsPanel(
    private val activity: Activity,
    private val modulePrefs: SharedPreferences
) : Dialog(activity, if (UiTheme(activity,modulePrefs).dark)
    android.R.style.Theme_Material_Dialog_NoActionBar else android.R.style.Theme_Material_Light_Dialog_NoActionBar) {
    private val local = activity.getSharedPreferences("xh_in_app_panel", Context.MODE_PRIVATE)
    private var defaultHeight = modulePrefs.getInt(PanelPreferences.HEIGHT,90).coerceIn(30,100)
    private var remember = modulePrefs.getBoolean(PanelPreferences.REMEMBER,true)
    private var percent = if(remember && local.getInt("last_default",-1)==defaultHeight) local.getInt("last_height",defaultHeight).coerceIn(30,100) else defaultHeight
    private var mode = modulePrefs.getInt(PanelPreferences.MODE,0).coerceIn(0,2)
    private var outside = modulePrefs.getBoolean(PanelPreferences.OUTSIDE,true)
    private var dim = modulePrefs.getInt(PanelPreferences.DIM,40).coerceIn(0,80)
    private var allowDrag = modulePrefs.getBoolean(PanelPreferences.DRAG,true)
    private var imeVisible = false
    private val root:FrameLayout = object:FrameLayout(activity) {
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            // Resolve the panel before the very first composition, not in an
            // onShow/layout callback after an empty full-window frame.
            sizePanel(View.MeasureSpec.getSize(widthMeasureSpec),View.MeasureSpec.getSize(heightMeasureSpec),false)
            super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        }
    }
    private val panel = LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; isClickable=true; clipToOutline=true }
    private val handle = FrameLayout(activity)
    private val grip = View(activity)
    private val indicator = TextView(activity)
    private var lastPageColor: Int? = null
    private fun theme()=UiTheme(activity,modulePrefs,panel=true)
    private fun dp(v:Int)=theme().dp(v)

    fun attach(content: View) {
        applyScrim()
        root.setOnClickListener { if(outside) dismiss() }
        handle.isFocusable=false
        handle.isClickable=false
        handle.addView(grip,FrameLayout.LayoutParams(dp(36),dp(4),Gravity.CENTER))
        indicator.gravity=Gravity.CENTER_VERTICAL or Gravity.END
        indicator.textSize=12f
        indicator.setPadding(0,0,dp(16),0)
        handle.addView(indicator,FrameLayout.LayoutParams(-2,-1,Gravity.END))
        panel.addView(handle,LinearLayout.LayoutParams(-1,dp(36)))
        panel.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(panel,FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        // The dialog must already be translucent when WindowManager attaches it.
        prepareWindow()
        setContentView(root)
        root.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) { v.requestApplyInsets() }
            override fun onViewDetachedFromWindow(v:View) {}
        })
        setCanceledOnTouchOutside(false)
        installDrag()
        if(Build.VERSION.SDK_INT>=30) {
            root.setOnApplyWindowInsetsListener { _,insets ->
                val safe=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val keyboard=insets.getInsets(WindowInsets.Type.ime())
                imeVisible=insets.isVisible(WindowInsets.Type.ime())
                root.setPadding(safe.left,safe.top,safe.right,maxOf(safe.bottom,keyboard.bottom))
                resize()
                WindowInsets.CONSUMED
            }
        }
        // Seed insets from the existing player window, then let the dialog
        // receive its own insets (including IME) without changing host flags.
        if(Build.VERSION.SDK_INT>=30) {
            activity.window.decorView.rootWindowInsets?.let { insets ->
                val safe=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                root.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            }
        }
        repaint()
    }

    private fun applyScrim() {
        // Render one stable overlay color in this view; no WindowManager dim
        // surface or background blur behind a hardware video SurfaceView.
        root.setBackgroundColor(Color.argb((dim*255/100).coerceIn(0,255),0,0,0))
    }

    @Suppress("DEPRECATION")
    private fun prepareWindow() {
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setFormat(PixelFormat.TRANSLUCENT)
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            setDimAmount(0f)
            if(Build.VERSION.SDK_INT>=31)setBackgroundBlurRadius(0)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if(Build.VERSION.SDK_INT>=29) {
                isNavigationBarContrastEnforced=false
                isStatusBarContrastEnforced=false
            }
            if(Build.VERSION.SDK_INT>=30)setDecorFitsSystemWindows(false)
            statusBarColor=Color.TRANSPARENT
            navigationBarColor=Color.TRANSPARENT
            // Preserve immersive/light-system-bar state of the underlying player.
            decorView.systemUiVisibility=activity.window.decorView.systemUiVisibility
            setLayout(-1,-1)
        }
    }

    private fun repaint() {
        val t=theme()
        if(lastPageColor!=t.page) {
            panel.background=t.shape(t.page,26)
            grip.background=t.shape(t.secondary,4)
            grip.alpha=.65f
            indicator.setTextColor(t.secondary)
            lastPageColor=t.page
        }
        indicator.text=if(mode==2) "100%" else "${percent}%"
        handle.contentDescription="面板高度 "+indicator.text+if(allowDrag && mode!=2) "，上下拖动调整" else ""
    }

    private fun availableHeight()=(root.height-root.paddingTop-root.paddingBottom).coerceAtLeast(0)
    private fun resize() {
        sizePanel(root.width,root.height,true)
    }
    private fun sizePanel(rootWidth:Int,rootHeight:Int,request:Boolean) {
        val available=(rootHeight-root.paddingTop-root.paddingBottom).coerceAtLeast(0)
        val width=rootWidth-root.paddingLeft-root.paddingRight
        if(available<=0 || width<=0 || panel.parent!==root)return
        val height=if(mode==2 || imeVisible) available else
            (available*percent/100f).roundToInt().coerceIn(minOf(dp(200),available),available)
        val targetWidth=minOf(width,dp(620))
        val gravity=(if(mode==1) Gravity.CENTER_VERTICAL else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        val lp=panel.layoutParams as FrameLayout.LayoutParams
        if(lp.height!=height || lp.width!=targetWidth || lp.gravity!=gravity) {
            lp.height=height;lp.width=targetWidth;lp.gravity=gravity
            if(request)panel.layoutParams=lp
        }
        repaint()
    }

    private fun installDrag() {
        val slop=ViewConfiguration.get(activity).scaledTouchSlop
        var downY=0f
        var startHeight=0
        var dragging=false
        var beforePercent=percent
        var beforeMode=mode
        handle.setOnTouchListener { v,e ->
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY=e.rawY;startHeight=panel.height;dragging=false
                    beforePercent=percent;beforeMode=mode
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta=downY-e.rawY
                    if(allowDrag && mode!=2 && !imeVisible && (dragging || abs(delta)>slop)) {
                        dragging=true
                        val available=availableHeight()
                        if(available>0) {
                            val target=startHeight+delta*(if(beforeMode==1)2 else 1)
                            percent=(target*100f/available).roundToInt().coerceIn(30,100)
                            resize()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    if(dragging) {
                        if(remember)local.edit().putInt("last_height",percent).putInt("last_default",defaultHeight).apply()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    if(dragging){percent=beforePercent;mode=beforeMode;resize()}
                    true
                }
                else -> true
            }
        }
    }

    fun reloadPreferences() {
        val nextHeight=modulePrefs.getInt(PanelPreferences.HEIGHT,90).coerceIn(30,100)
        val nextRemember=modulePrefs.getBoolean(PanelPreferences.REMEMBER,true)
        if(nextHeight!=defaultHeight || nextRemember!=remember) {
            percent=nextHeight
            local.edit().remove("last_height").remove("last_default").apply()
        }
        defaultHeight=nextHeight;remember=nextRemember
        mode=modulePrefs.getInt(PanelPreferences.MODE,0).coerceIn(0,2)
        outside=modulePrefs.getBoolean(PanelPreferences.OUTSIDE,true)
        dim=modulePrefs.getInt(PanelPreferences.DIM,40).coerceIn(0,80)
        allowDrag=modulePrefs.getBoolean(PanelPreferences.DRAG,true)
        applyScrim()
        resize()
    }
}
