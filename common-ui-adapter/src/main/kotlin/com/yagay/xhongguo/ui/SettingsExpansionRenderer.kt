package com.yagay.xhongguo.ui
import android.view.View
import android.widget.LinearLayout
import com.yagay.common.CommonExpansion

/** Keeps the original renderer API, delegates selection and transitions to the common coordinator. */
internal class SettingsExpansionRenderer {
    private val core=CommonExpansion()
    fun clear()=core.clear()
    fun register(id:String,parent:LinearLayout,body:LinearLayout,expanded:Boolean,header:(Boolean)->View){
        var view=header(expanded)
        parent.addView(view,0,LinearLayout.LayoutParams(-1,-2))
        body.visibility=if(expanded)View.VISIBLE else View.GONE
        core.register(id,expanded){next->
            parent.removeView(view);view=header(next)
            parent.addView(view,0,LinearLayout.LayoutParams(-1,-2))
            body.visibility=if(next)View.VISIBLE else View.GONE
        }
    }
    fun show(id:String?)=core.show(id)
}
