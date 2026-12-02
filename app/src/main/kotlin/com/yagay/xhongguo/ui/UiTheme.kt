package com.yagay.xhongguo.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.TextView

/** No app resource IDs here: also safe to construct with the target Activity. */
internal class UiTheme(val context: Context, prefs: SharedPreferences?, modeOverride:Int?=null) {
    val mode = modeOverride ?: prefs?.getInt("ui_theme", 0) ?: 0
    val compact = prefs?.getInt("ui_density", 0) == 1
    val dark = mode == 2 || mode == 3 || mode == 0 &&
        (context.resources.configuration.uiMode and 0x30) == 0x20
    val page = if (mode == 3) Color.BLACK else if (dark) 0xff0d1014.toInt() else 0xfff5f6f8.toInt()
    val surface = if (mode == 3) 0xff111317.toInt() else if (dark) 0xff15191f.toInt() else Color.WHITE
    val muted = if (dark) 0xff222730.toInt() else 0xffedf0f4.toInt()
    val inset = if (dark) 0xff10141a.toInt() else 0xfff4f6f9.toInt()
    val outline = if (dark) 0xff2b323d.toInt() else 0xffe0e4ea.toInt()
    val text = if (dark) 0xfff4f6fa.toInt() else 0xff19212b.toInt()
    val secondary = if (dark) 0xffa9b2bf.toInt() else 0xff596574.toInt()
    val success = if (dark) 0xff9ad7b4.toInt() else 0xff23734b.toInt()
    val warning = if (dark) 0xffebc17e.toInt() else 0xff885813.toInt()
    val danger = if (dark) 0xfff3aaa5.toInt() else 0xffa62f29.toInt()
    val paletteId=UiPalette.choice(prefs?.getInt("ui_color",UiPalette.DEFAULT) ?: UiPalette.DEFAULT).id
    val customRgb=prefs?.getInt("ui_custom_rgb",UiPalette.DEFAULT_RGB) ?: UiPalette.DEFAULT_RGB
    private val chosen=UiPalette.choice(paletteId)
    private val rawAccent=when {
        paletteId==UiPalette.CUSTOM -> customRgb
        paletteId==1 && Build.VERSION.SDK_INT>=31 -> runCatching {
            context.getColor(if(dark)android.R.color.system_accent1_200 else android.R.color.system_accent1_700)
        }.getOrDefault(if(dark)chosen.dark else chosen.light)
        else -> if(dark)chosen.dark else chosen.light
    }
    val accent=0xFF000000.toInt() or UiPalette.readable(rawAccent,dark)
    val onAccent=0xFF000000.toInt() or UiPalette.foreground(accent)
    val metrics=UiMetrics.forDensity(compact)
    val metricsStacked get()=context.resources.configuration.screenWidthDp in 1..340 || context.resources.configuration.fontScale>=1.3f
    val pagePadding get()=metrics.pagePadding
    val cardGap get()=metrics.cardGap
    val cardRadius get()=metrics.cardRadius
    val controlRadius get()=metrics.controlRadius
    val settingsHeight get()=metrics.rowHeight
    val groupHeight get()=metrics.groupHeight
    val separatorColor get()=blend(surface,outline,.7f)
    val accentSoft = blend(surface, accent, if (dark) .16f else .10f)
    private val accordionColors=UiPalette.expandedColors(surface,accent,secondary)
    val expandedHeaderColor=0xFF000000.toInt() or accordionColors.header
    val expandedBodyColor=0xFF000000.toInt() or accordionColors.body
    val expandedDividerColor=blend(expandedBodyColor,secondary,if(dark).23f else .22f)
    fun subsectionColors(expanded:Boolean)=UiPalette.subsectionColors(if(expanded)expandedBodyColor else surface,accent,text)
    val expandedTitleColor=0xFF000000.toInt() or accordionColors.title
    val expandedSummaryColor=0xFF000000.toInt() or accordionColors.summary
    val controlOutline = blend(surface, secondary, if (dark) .35f else .26f)
    val accentOutline = blend(surface, accent, if (dark) .58f else .42f)
    private fun brand() = if (dark) 0xffe9bc74.toInt() else 0xff946018.toInt()
    private fun blend(a: Int, b: Int, f: Float): Int = Color.rgb(
        (Color.red(a) * (1-f) + Color.red(b) * f).toInt(),
        (Color.green(a) * (1-f) + Color.green(b) * f).toInt(),
        (Color.blue(a) * (1-f) + Color.blue(b) * f).toInt())
    fun card(radius: Int = cardRadius, color: Int = surface) = shape(color, radius).apply { setStroke(dp(1), outline) }
    /** The opaque fill defines the clipping outline; the transparent stroke
     * is drawn as a View foreground after all children, including their ripples.
     * Never use a background-only stroke for a container with edge-to-edge rows. */
    fun applyCardSurface(view:View,radius:Int=cardRadius,color:Int=surface) {
        view.background=shape(color,radius)
        view.foregroundGravity=Gravity.FILL
        view.foreground=shape(Color.TRANSPARENT,radius).apply { setStroke(dp(1).coerceAtLeast(1),outline) }
        view.clipToOutline=true
    }
    fun pill(value: String, tint: Int = secondary): TextView = label(value, 12, tint, true).apply {
        background = shape(blend(surface, tint, .13f), 50).apply { setStroke(dp(1), blend(surface, tint, .24f)) }
        setPadding(dp(10), dp(5), dp(10), dp(5)); gravity = Gravity.CENTER
    }
    fun sectionTitle(value: String): LinearLayout = row().apply {
        setPadding(dp(4), dp(metrics.sectionGap), dp(4), dp(metrics.sectionBottom))
        addView(label(value, metrics.sectionText, secondary, true), LinearLayout.LayoutParams(0, -2, 1f))
    }
    fun pageSummary(value:String)=label(value,metrics.bodyText,secondary).apply { setPadding(dp(4),0,dp(4),dp(metrics.sectionBottom)) }
    fun button(value: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        label(value, 14, if (primary) onAccent else text, true).apply {
            gravity = Gravity.CENTER; minimumHeight = dp(48)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = if (primary) clickBackground(accent, controlRadius) else outlinedClick(surface,accentOutline,controlRadius)
            isFocusable = true; setOnClickListener { onClick() }
        }
    fun dp(value: Int) = (context.resources.displayMetrics.density * value + .5f).toInt()
    fun shape(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    fun clickBackground(color: Int = surface, radius: Int = 12) =
        RippleDrawable(ColorStateList.valueOf(if (dark) 0x24ffffff else 0x16000000),
            shape(color, radius), shape(Color.WHITE, radius))
    /** A list row inherits its card/page fill. The mask keeps press feedback bounded. */
    fun rowBackground(radius:Int=controlRadius)=clickBackground(Color.TRANSPARENT,radius)
    /** Shared, visibly bounded interactive surfaces for both settings hosts. */
    fun outlinedClick(color:Int=surface,stroke:Int=controlOutline,radius:Int=10) =
        RippleDrawable(ColorStateList.valueOf(if(dark) 0x28ffffff else 0x18000000),
            shape(color,radius).apply { setStroke(dp(1),stroke) },shape(Color.WHITE,radius))
    fun categoryBackground(expanded:Boolean)=outlinedClick(
        if(expanded)accentSoft else surface,if(expanded)accentOutline else controlOutline,12)
    fun groupBackground(expanded:Boolean)=if(expanded)clickBackground(expandedHeaderColor,0) else rowBackground(0)
    fun counter(expanded:Boolean=false)=label("",12,if(expanded)expandedTitleColor else secondary,true).apply {
        background=shape(if(expanded)expandedHeaderColor else muted,7)
        gravity=Gravity.CENTER;setPadding(dp(7),dp(4),dp(7),dp(4))
        minWidth=dp(38)
    }
    fun segment(value:String,selected:Boolean,onClick:()->Unit)=label(value,14,
        if(selected)onAccent else text,true).apply {
        gravity=Gravity.CENTER; minimumHeight=dp(48);isFocusable=true;isSelected=selected
        background=if(selected)clickBackground(accent,controlRadius) else clickBackground(muted,controlRadius)
        setPadding(dp(8),dp(4),dp(8),dp(4));setOnClickListener { onClick() }
    }
    fun valueBackground(active:Boolean=false,available:Boolean=true)=outlinedClick(
        if(active && available)accentSoft else muted,
        if(active && available)accentOutline else controlOutline,8)
    fun outlinedAction(value:String,icon:String?=null,stacked:Boolean=false,onClick:()->Unit):LinearLayout {
        val button=LinearLayout(context).apply {
            orientation=if(stacked)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER;minimumHeight=dp(48)
            background=outlinedClick(surface,accentOutline,10)
            setPadding(dp(6),dp(4),dp(6),dp(4));isFocusable=true
            contentDescription=value;setOnClickListener { onClick() }
        }
        if(icon!=null)button.addView(UiIcon(context,icon,accent).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(22),dp(22)).apply {
            if(!stacked)marginEnd=dp(5)
        })
        button.addView(label(value,if(compact)12 else 13,accent,true).apply {
            gravity=Gravity.CENTER;maxLines=2
        },LinearLayout.LayoutParams(if(stacked)-1 else -2,-2))
        return button
    }
    /** Borderless secondary action, never a full-width filled button. */
    fun textAction(value:String,tint:Int=accent,onClick:()->Unit):TextView=label(value,metrics.bulkText,tint,true).apply {
        gravity=Gravity.CENTER;minimumHeight=dp(metrics.touchTarget);minimumWidth=dp(metrics.touchTarget)
        setPaddingRelative(dp(metrics.bulkPadding),0,dp(metrics.bulkPadding),0)
        background=rowBackground()
        isFocusable=true
        setOnClickListener { onClick() }
    }
    /** Low-emphasis management action; still a full accessible touch target. */
    fun quietAction(value:String,icon:String,onClick:()->Unit):LinearLayout = row().apply {
        gravity=Gravity.CENTER
        minimumHeight=dp(48)
        setPadding(dp(8),dp(4),dp(8),dp(4))
        background=clickBackground(Color.TRANSPARENT,8)
        isFocusable=true
        contentDescription=value
        addView(UiIcon(context,icon,secondary).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(18),dp(18)).apply { marginEnd=dp(4) })
        addView(label(value,12,secondary,false).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        setOnClickListener { onClick() }
    }
    fun sectionHint(value:String)=label(value,12,secondary,true).apply {
        setPadding(dp(2),dp(8),dp(2),dp(5))
    }
    fun cardSectionHint(value:String)=label(value,metrics.subsectionText,text,true).apply {
        setPadding(dp(12),dp(14),dp(12),dp(6))
    }
    fun label(value: String, size: Int = 14, tint: Int = text, bold: Boolean = false) =
        TextView(context).apply {
            this.text = value; textSize = size.toFloat(); setTextColor(tint)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    fun toggle()=android.widget.Switch(dialogContext()).apply {
        // Opaque explicit drawables avoid OEM/platform track alpha and black checked thumbs.
        val states=arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf(android.R.attr.state_checked),intArrayOf())
        fun drawable(colors:IntArray,w:Int,h:Int)=android.graphics.drawable.StateListDrawable().apply {
            for(i in states.indices)addState(states[i],shape(colors[i],h/2).apply { setSize(dp(w),dp(h)) })
        }
        thumbTintList=null;trackTintList=null
        thumbDrawable=drawable(intArrayOf(blend(surface,secondary,.55f),Color.WHITE,secondary),16,16)
        trackDrawable=drawable(intArrayOf(muted,UiPalette.switchTrack(accent),controlOutline),40,22)
        switchMinWidth=dp(40);splitTrack=false
        setShowText(false);minimumHeight=dp(metrics.touchTarget)
    }
    fun checkBox()=android.widget.CheckBox(dialogContext()).apply {
        buttonTintList=ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf(android.R.attr.state_checked),intArrayOf()),
            intArrayOf(controlOutline,accent,secondary))
        minimumHeight=dp(48);minimumWidth=dp(48)
    }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun action(value: String, onClick: () -> Unit): TextView = label(value, 14, accent, true).apply {
        gravity = Gravity.CENTER; minimumHeight = dp(48); minimumWidth = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        background = outlinedClick(surface,controlOutline,controlRadius); isFocusable = true; setOnClickListener { onClick() }
    }
    fun window(window: Window) {
        window.statusBarColor = page; window.navigationBarColor = page
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }
    fun dialogContext(): Context = android.view.ContextThemeWrapper(context,
        if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
}
