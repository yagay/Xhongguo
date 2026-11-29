package com.yagay.xhongguo.hooks

/** Coordinates are from the live video viewport and native progress host. */
internal object TimelineBandGeometry {
    data class Band(val left:Int,val top:Int,val right:Int,val bottom:Int)
    data class InlineLayout(val lineLeft:Int,val lineRight:Int)
    // Both supported native hosts accept at least 8dp. Use that common floor,
    // not a per-page available-height scale (which changes when switching pages).
    const val COMMON_SAFE_HEIGHT_DP=8f
    data class VisualSize(val fontPx:Float,val strokePx:Float,val thumbPx:Float)
    fun sharedVisualSize(density:Float,requestedFontPx:Float,digitHeightPx:Float,
                         strokeDp:Int,thumbDp:Int):VisualSize {
        val budget=(COMMON_SAFE_HEIGHT_DP-1f)*density
        val font=if(digitHeightPx>budget && digitHeightPx>0f)
            requestedFontPx*budget/digitHeightPx else requestedFontPx
        return VisualSize(font,minOf(strokeDp*density,budget),minOf(thumbDp*density,budget))
    }
    fun inlineBand(videoLeft:Int,videoRight:Int,videoBottom:Int,
                   hostLeft:Int,hostTop:Int,hostRight:Int,hostBottom:Int,density:Float):Band? {
        val safe=resolve(videoLeft,videoRight,videoBottom,hostLeft,hostTop,hostRight,hostBottom,density) ?: return null
        // Use the entire verified in-video height for the single line.
        val bottom=minOf(videoBottom,hostBottom)
        if(bottom-safe.top<density*8f) return null
        return Band(safe.left,safe.top,safe.right,bottom)
    }
    /** Requested height is a ceiling, never a reservation from neighboring views. */
    fun fitNativeRow(left:Int,top:Int,right:Int,bottom:Int,maxHeightDp:Int,density:Float):Band? {
        if(!density.isFinite() || density<=0f || maxHeightDp<=0 || right<=left || bottom<=top)return null
        val h=minOf(bottom-top,(maxHeightDp*density).toInt())
        if(h<density*COMMON_SAFE_HEIGHT_DP)return null
        return Band(left,bottom-h,right,bottom)
    }
    /** Select a full-height free interval within the verified SDK seek view.
     * The touch band can be taller than the drawn track; its bottom is not
     * necessarily the track. Keep the previous interval if still valid. */
    fun directBand(native:Band,height:Int,preferredCenter:Int,blocked:List<Band>,previous:Band?=null):Band? {
        if(height<=0 || native.bottom-native.top<height || native.right<=native.left)return null
        val obstacles=blocked.filter { it.left<native.right && it.right>native.left &&
            it.top<native.bottom && it.bottom>native.top }
        fun free(top:Int)=top>=native.top && top+height<=native.bottom &&
            obstacles.none { it.top<top+height && it.bottom>top }
        if(previous!=null && previous.left==native.left && previous.right==native.right &&
            previous.bottom-previous.top==height && free(previous.top))return previous
        val centerTop=(preferredCenter-height/2).coerceIn(native.top,native.bottom-height)
        val candidates=(listOf(centerTop,native.top,native.bottom-height)+
            obstacles.flatMap { listOf(it.bottom,it.top-height) }).distinct()
        val top=candidates.filter(::free).minByOrNull { kotlin.math.abs(it-centerTop) } ?: return null
        return Band(native.left,top,native.right,top+height)
    }
    fun inlineLayout(left:Int,right:Int,labelWidth:Float,density:Float,gapDp:Float=8f):InlineLayout? {
        if(!labelWidth.isFinite() || labelWidth<0 || !density.isFinite() || density<=0f || !gapDp.isFinite() || gapDp<0f) return null
        val reserve=kotlin.math.ceil(labelWidth+gapDp*density).toInt()
        val l=left+reserve
        val r=right-reserve
        return if(r-l>=density*64 && r-l>=(right-left)*.35f) InlineLayout(l,r) else null
    }
    fun resolve(videoLeft:Int,videoRight:Int,videoBottom:Int,
                hostLeft:Int,hostTop:Int,hostRight:Int,hostBottom:Int,density:Float):Band? {
        if(!density.isFinite() || density<=0f || videoRight<=videoLeft || hostRight<=hostLeft) return null
        val width=videoRight-videoLeft
        if(hostRight-hostLeft<width*.65f) return null
        // Native host straddles the viewport edge on series, and ends at it
        // on feed. Reject unrelated narrow rows and bottom navigation.
        if(kotlin.math.abs(hostBottom-videoBottom)>density*24f ||
           hostTop>=videoBottom || videoBottom-hostTop>density*60f) return null
        val horizontal=(11*density).toInt()
        val left=maxOf(videoLeft,hostLeft)+horizontal
        val right=minOf(videoRight,hostRight)-horizontal
        // The visible progress line sits just above the viewport edge.
        // Keep the text in the host portion above that line.
        val bottom=minOf(videoBottom,hostBottom)-(4*density).toInt()
        val top=maxOf(hostTop,videoBottom-(24*density).toInt())
        if(right-left<width*.5f || bottom-top<density*6f) return null
        return Band(left,top,right,bottom)
    }
}
