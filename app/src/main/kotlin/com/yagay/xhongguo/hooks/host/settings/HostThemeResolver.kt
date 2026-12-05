package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** Host-only theme detection. Module theme preferences remain independent. */
internal object HostThemeResolver {
    data class Decision(val dark:Boolean,val source:String)
    // Prefer the actual native navigation surface over a potentially static
    // Activity theme. Never sample video pixels or our own playback bar.
    private fun neutralTone(color:Int):Boolean? {
        if(Color.alpha(color)<230)return null
        val r=Color.red(color);val g=Color.green(color);val b=Color.blue(color)
        if(maxOf(r,g,b)-minOf(r,g,b)>36)return null
        val l=Color.luminance(color)
        return when { l<=.15f -> true;l>=.65f -> false;else -> null }
    }
    private fun surfaceTone(v:View):Boolean? {
        val drawable=v.background ?: return null
        val color=v.backgroundTintList?.let { it.getColorForState(v.drawableState,it.defaultColor) }
            ?: when(drawable) {
                is android.graphics.drawable.ColorDrawable -> drawable.color
                is GradientDrawable -> drawable.color?.let { it.getColorForState(v.drawableState,it.defaultColor) }
                else -> null
            }
        if(drawable.alpha<230 || v.alpha<.9f)return null
        return color?.let(::neutralTone)
    }
    fun resolve(a:Activity,navigation:View?=null):Decision {
        val nav=navigation
            ?.takeIf { it.isAttachedToWindow && it.isShown && it.width>0 && it.height>0 }
        if(nav!=null) {
            // A tab bar can be transparent while its native frame owns the
            // background. Do not inspect full-screen ancestors or video views.
            var node:View?=nav
            repeat(3) {
                val v=node ?: return@repeat
                if(v.height>nav.height*2 || v.width<nav.width*.9f)node=null
                else {
                    surfaceTone(v)?.let { return Decision(it,"native-navigation-surface") }
                    node=v.parent as? View
                }
            }
            if(nav is ViewGroup) {
                val tones=NativeNavigationIndex.visibleLabels(nav).mapNotNull { (view,label)->
                    val text=view as? TextView ?: return@mapNotNull null
                    if(text.alpha<.9f)return@mapNotNull null
                    neutralTone(text.currentTextColor)?.let { label to !it }
                }.distinctBy { it.first }.map { it.second }
                if(tones.size>=2 && tones.all { it==tones.first() })
                    return Decision(tones.first(),"native-navigation-labels")
            }
        }
        val mask=Configuration.UI_MODE_NIGHT_MASK
        val local=a.resources.configuration.uiMode and mask
        val app=a.applicationContext.resources.configuration.uiMode and mask
        val system=android.content.res.Resources.getSystem().configuration.uiMode and mask
        fun defined(mode:Int)=mode==Configuration.UI_MODE_NIGHT_YES || mode==Configuration.UI_MODE_NIGHT_NO
        if(defined(local) && local!=app)
            return Decision(local==Configuration.UI_MODE_NIGHT_YES,"activity-override")
        // When the native navigation is absent, only use the content root's
        // own solid neutral background, never arbitrary descendants.
        a.findViewById<View>(android.R.id.content)?.let { root->
            surfaceTone(root)?.let { return Decision(it,"native-content-surface") }
        }
        if(defined(local))return Decision(local==Configuration.UI_MODE_NIGHT_YES,"activity-configuration")
        if(defined(app))return Decision(app==Configuration.UI_MODE_NIGHT_YES,"application-configuration")
        if(defined(system))return Decision(system==Configuration.UI_MODE_NIGHT_YES,"system-configuration")
        val flag=TypedValue()
        val light=runCatching {
            if(a.theme.resolveAttribute(android.R.attr.isLightTheme,flag,true) &&
                flag.type==TypedValue.TYPE_INT_BOOLEAN)flag.data!=0 else null
        }.getOrNull()
        return Decision(light==false,"theme-attribute-fallback")
    }
}
