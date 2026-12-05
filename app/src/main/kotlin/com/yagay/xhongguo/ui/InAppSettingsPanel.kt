package com.yagay.xhongguo.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Presentation-only host for SettingsSurface. No target resource IDs or playback hooks. */
internal class InAppSettingsPanel(
    private val activity: Activity,
    private val modulePrefs: SharedPreferences
) : Dialog(activity, if (UiTheme(activity,modulePrefs).dark)
    android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar) {
    private val local = activity.getSharedPreferences("xh_in_app_panel", Context.MODE_PRIVATE)
    private var defaultHeight = local.getInt("default_height",90).coerceIn(30,100)
    private var remember = local.getBoolean("remember_height",true)
    private var percent = if(remember) local.getInt("last_height",defaultHeight).coerceIn(30,100) else defaultHeight
    private var mode = local.getInt("mode",0).coerceIn(0,2)
    private var outside = local.getBoolean("outside_close",true)
    private var dim = local.getInt("dim",40).coerceIn(0,80)
    private var imeVisible = false
    private val root = FrameLayout(activity)
    private val panel = LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; isClickable=true; clipToOutline=true }
    private val handle = FrameLayout(activity)
    private val grip = View(activity)
    private val indicator = TextView(activity)
    private var lastPageColor: Int? = null
    private fun theme()=UiTheme(activity,modulePrefs)
    private fun dp(v:Int)=theme().dp(v)

    fun attach(content: View) {
        root.setBackgroundColor(Color.TRANSPARENT)
        root.setOnClickListener { if(outside) dismiss() }
        handle.isFocusable=true
        handle.isClickable=true
        handle.setOnClickListener { showOptions() }
        handle.addView(grip,FrameLayout.LayoutParams(dp(36),dp(4),Gravity.CENTER))
        indicator.gravity=Gravity.CENTER_VERTICAL or Gravity.END
        indicator.textSize=12f
        indicator.setPadding(0,0,dp(16),0)
        handle.addView(indicator,FrameLayout.LayoutParams(-2,-1,Gravity.END))
        panel.addView(handle,LinearLayout.LayoutParams(-1,dp(36)))
        panel.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        root.addView(panel,FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        setCanceledOnTouchOutside(false)
        root.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> resize() }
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
        setOnShowListener {
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_FULLSCREEN)
                setDimAmount(dim/100f)
                setGravity(Gravity.CENTER)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                if(Build.VERSION.SDK_INT>=30) {
                    setDecorFitsSystemWindows(false)
                    statusBarColor=Color.TRANSPARENT
                    navigationBarColor=Color.TRANSPARENT
                }
                setLayout(-1,-1)
            }
            root.requestApplyInsets()
            root.post { resize() }
        }
        repaint()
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
        handle.contentDescription="面板高度 "+indicator.text+"，上下拖动调整，点击面板设置"
    }

    private fun availableHeight()=(root.height-root.paddingTop-root.paddingBottom).coerceAtLeast(0)
    private fun resize() {
        val available=availableHeight()
        val width=root.width-root.paddingLeft-root.paddingRight
        if(available<=0 || width<=0)return
        val height=if(mode==2 || imeVisible) available else
            (available*percent/100f).roundToInt().coerceIn(minOf(dp(200),available),available)
        val targetWidth=minOf(width,dp(620))
        val gravity=(if(mode==1) Gravity.CENTER_VERTICAL else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        val lp=panel.layoutParams as FrameLayout.LayoutParams
        if(lp.height!=height || lp.width!=targetWidth || lp.gravity!=gravity) {
            lp.height=height;lp.width=targetWidth;lp.gravity=gravity
            panel.layoutParams=lp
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
                    if(!imeVisible && (dragging || abs(delta)>slop)) {
                        dragging=true
                        val available=availableHeight()
                        if(available>0) {
                            if(mode==2)mode=0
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
                        val edit=local.edit().putInt("mode",mode)
                        if(remember)edit.putInt("last_height",percent)
                        edit.apply()
                    } else v.performClick()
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

    private fun showOptions() {
        if(activity.isFinishing || activity.isDestroyed || !isShowing)return
        val t=theme()
        val body=t.column().apply { setPadding(dp(20),dp(8),dp(20),dp(8)) }
        body.addView(t.label("显示方式",14,t.secondary,true))
        val choices=RadioGroup(t.dialogContext()).apply { orientation=RadioGroup.VERTICAL }
        val ids=listOf(View.generateViewId(),View.generateViewId(),View.generateViewId())
        listOf("底部面板","居中面板","全屏设置").forEachIndexed { i,label ->
            choices.addView(RadioButton(t.dialogContext()).apply { id=ids[i];text=label;setTextColor(t.text);minimumHeight=dp(44) })
        }
        choices.check(ids[mode]);body.addView(choices)
        fun slider(title:String,min:Int,max:Int,initial:Int):SeekBar {
            val label=t.label("",14,t.text,true)
            val bar=SeekBar(t.dialogContext()).apply { this.max=max-min;progress=initial-min }
            fun update(p:Int){label.text=title+" "+(p+min)+"%"}
            update(bar.progress);body.addView(label);body.addView(bar)
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean){update(progress)}
                override fun onStartTrackingTouch(seekBar:SeekBar?){}
                override fun onStopTrackingTouch(seekBar:SeekBar?){}
            })
            return bar
        }
        val height=slider("面板高度",30,100,percent)
        val darkness=slider("背景遮罩",0,80,dim)
        val keep=CheckBox(t.dialogContext()).apply { text="记住拖动后的高度";isChecked=remember;setTextColor(t.text) }
        val tap=CheckBox(t.dialogContext()).apply { text="点击面板外部关闭";isChecked=outside;setTextColor(t.text) }
        body.addView(keep);body.addView(tap)
        body.addView(t.label("拖动顶部横条可自由调节高度；内容列表独立滚动。",12,t.secondary))
        val scroll=ScrollView(t.dialogContext()).apply { addView(body) }
        AlertDialog.Builder(t.dialogContext()).setTitle("面板设置").setView(scroll)
            .setNegativeButton("取消",null)
            .setNeutralButton("恢复默认") { _,_ -> applyOptions(0,90,40,true,true) }
            .setPositiveButton("保存") { _,_ ->
                applyOptions(ids.indexOf(choices.checkedRadioButtonId).coerceAtLeast(0),height.progress+30,darkness.progress,keep.isChecked,tap.isChecked)
            }.showStyled(t)
    }

    private fun applyOptions(newMode:Int,height:Int,newDim:Int,keep:Boolean,tap:Boolean) {
        mode=newMode;defaultHeight=height;percent=height;dim=newDim;remember=keep;outside=tap
        local.edit().putInt("mode",mode).putInt("default_height",defaultHeight)
            .putInt("last_height",percent).putInt("dim",dim)
            .putBoolean("remember_height",remember).putBoolean("outside_close",outside).apply()
        window?.setDimAmount(dim/100f)
        resize()
    }
}
