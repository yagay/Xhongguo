package com.yagay.xhongguo.hooks

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ImageView
import kotlin.math.floor
import kotlin.math.ceil

/** Read-only view-tree inspection; stable native class hierarchy, not resource IDs. */
internal object NativeProgressResolver {
    data class Anchor(val view:View,val bounds:Rect)
    data class Search(val anchor:Anchor?,val evidence:String)
    data class Obstacle(val bounds:Rect,val type:String)
    fun within(v:View,ancestor:View):Boolean {
        var p:View?=v
        while(p!=null) { if(p===ancestor)return true;p=p.parent as? View }
        return false
    }
    fun bounds(v:View,root:View):Rect? {
        if(!v.isAttachedToWindow || !v.isShown || v.width<=0 || v.height<=0 ||
            v.windowVisibility!=View.VISIBLE || !within(v,root))return null
        var p:View?=v
        while(p!=null) {
            if(p.alpha<=.05f || p.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return null
            p=p.parent as? View
        }
        val r=Rect()
        if(!v.getLocalVisibleRect(r))return null
        val a=IntArray(2);val b=IntArray(2);v.getLocationOnScreen(a);root.getLocationOnScreen(b)
        r.offset(a[0]-b[0],a[1]-b[1])
        return r.takeIf { it.intersect(0,0,root.width,root.height) }
    }
    private fun walk(root:View,action:(View)->Unit) {
        val q=java.util.ArrayDeque<View>();q.add(root)
        var count=0
        while(q.isNotEmpty() && count++<5000) {
            val v=q.removeFirst()
            if(!v.isShown || v.alpha<=.05f || v.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")continue
            action(v)
            if(v is ViewGroup)for(i in 0 until v.childCount)q.add(v.getChildAt(i))
        }
    }
    fun find(root:View):Search {
        val list=ArrayList<Anchor>()
        val d=root.resources.displayMetrics.density
        walk(root) { v->
            if(!NativeUiContract.isVideoSeekBar(v))return@walk
            val r=bounds(v,root) ?: return@walk
            // No portrait-only Y threshold: windowed and landscape layouts
            // may put the native progress anywhere.
            if(r.width()>=maxOf(root.width*.35f,120*d) && r.height()<=80*d && r.width()>=v.width*.75f)
                list.add(Anchor(v,r))
        }
        val leaves=list.filter { a->list.none { b->b!==a && within(b.view,a.view) } }
        return Search(leaves.singleOrNull(),"candidates="+leaves.size+" "+leaves.take(5).joinToString { it.view.javaClass.name+":"+it.bounds })
    }
    /** The bottom selector may share a parent with the progress view.
     * Reserve its complete visual text row, not just the occupied glyphs.
     * Stable visible selector words are used only as an exclusion zone. */
    fun selectorObstacles(root:View,anchor:Anchor,region:Rect):List<Obstacle> {
        val result=ArrayList<Obstacle>()
        val d=root.resources.displayMetrics.density
        walk(root) { v->
            if(v !is TextView || within(v,anchor.view))return@walk
            val s=v.text?.toString()?.trim().orEmpty()
            if(!s.startsWith("观看完整短剧") && !s.startsWith("选集") && !s.startsWith("合集") &&
                !(s.matches(Regex("^第[0-9]{1,5}集.*(全[0-9]+集|更新至|已完结).*"))))return@walk
            val r=bounds(v,root) ?: return@walk
            if(!Rect.intersects(r,region))return@walk
            var row=Rect(r)
            var parent=v.parent as? View
            repeat(5) {
                val p=parent ?: return@repeat
                parent=p.parent as? View
                if(within(anchor.view,p))return@repeat
                val pr=bounds(p,root) ?: return@repeat
                if(pr.height()<=96*d && pr.width()>=r.width() && pr.width()<=root.width)row=Rect(pr)
            }
            // A shared selector/progress parent must not block the actual
            // native seek band. Block the selector text strip horizontally.
            val top=maxOf(region.top,row.top)
            val bottom=minOf(region.bottom,row.bottom,anchor.bounds.top)
            if(top<bottom)result.add(Obstacle(Rect(region.left,top,region.right,bottom),"native-selector-row"))
        }
        return result
    }
    fun obstacles(root:View,anchor:Anchor,region:Rect):List<Obstacle> {
        val result=ArrayList<Obstacle>()
        val d=root.resources.displayMetrics.density
        walk(root) { v->
            if(within(v,anchor.view) || within(anchor.view,v))return@walk
            val r=bounds(v,root) ?: return@walk
            if(!Rect.intersects(r,region))return@walk
            fun add(box:Rect) {
                if(box.intersect(r) && Rect.intersects(box,region))result.add(Obstacle(box,v.javaClass.name))
            }
            if(v is TextView) {
                if(v.text.isNullOrBlank())return@walk
                val l=v.layout
                if(l==null) { add(Rect(r));return@walk }
                val loc=IntArray(2);val origin=IntArray(2)
                v.getLocationOnScreen(loc);root.getLocationOnScreen(origin)
                val x=loc[0]-origin[0]+v.compoundPaddingLeft-v.scrollX
                val y=loc[1]-origin[1]+v.totalPaddingTop-v.scrollY
                for(i in 0 until minOf(l.lineCount,64)) {
                    val left=x+floor(l.getLineLeft(i)).toInt();val right=x+ceil(l.getLineRight(i)).toInt()
                    if(right>left)add(Rect(left,y+l.getLineTop(i),right,y+l.getLineBottom(i)))
                }
                return@walk
            }
            if(v is ImageView) {
                if(v.drawable==null && v.contentDescription.isNullOrBlank())return@walk
                if(!v.isClickable && !v.hasOnClickListeners() && v.contentDescription.isNullOrBlank() &&
                    r.width()>=root.width*.65f && r.height()>=root.height*.35f)return@walk
                add(Rect(r));return@walk
            }
            val compact=r.height()<=100*d || r.width()<=100*d
            if(v is ViewGroup && v.childCount>0) {
                // A compact clickable row is a control, not empty space
                // between its text and arrow. Exclude the seekbar's own
                // ancestors above; never treat the entire video as a button.
                if(compact && r.height()<=100*d && (v.isClickable || v.hasOnClickListeners()))
                    add(Rect(r))
                return@walk
            }
            if((compact && (v.isClickable || v.hasOnClickListeners() || !v.contentDescription.isNullOrBlank())) ||
                (compact && v.javaClass.name.contains("AndroidComposeView")))add(Rect(r))
        }
        return result
    }
}
