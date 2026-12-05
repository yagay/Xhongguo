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

/** Keeps card and body identities stable; only the previous and next header/body change. */
internal class SettingsExpansionRenderer {
    private data class Slot(val parent:LinearLayout,val body:LinearLayout,val header:(Boolean)->View,var expanded:Boolean,var view:View)
    private val slots=linkedMapOf<String,Slot>()
    fun clear(){slots.clear()}
    fun register(id:String,parent:LinearLayout,body:LinearLayout,expanded:Boolean,header:(Boolean)->View) {
        val view=header(expanded)
        parent.addView(view,0,LinearLayout.LayoutParams(-1,-2))
        body.visibility=if(expanded)View.VISIBLE else View.GONE
        slots[id]=Slot(parent,body,header,expanded,view)
    }
    fun show(id:String?) {
        val changed=SettingsModel.expansionChanges(slots.filterValues { it.expanded }.keys,id)
        for(key in changed) {
            val slot=slots[key] ?: continue
            val next=key==id
            slot.expanded=next
            slot.parent.removeView(slot.view)
            slot.view=slot.header(next)
            slot.parent.addView(slot.view,0,LinearLayout.LayoutParams(-1,-2))
            slot.body.visibility=if(next)View.VISIBLE else View.GONE
        }
    }
}
