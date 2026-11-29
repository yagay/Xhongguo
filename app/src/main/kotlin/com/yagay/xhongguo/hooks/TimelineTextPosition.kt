package com.yagay.xhongguo.hooks

/** Orientation-independent geometry. Only the time label may move. */
internal object TimelineTextPosition {
    data class Box(val left:Int,val top:Int,val right:Int,val bottom:Int) {
        val width get()=right-left
        val height get()=bottom-top
        fun overlaps(o:Box)=left<o.right && right>o.left && top<o.bottom && bottom>o.top
        fun contains(o:Box)=o.left>=left && o.right<=right && o.top>=top && o.bottom<=bottom
    }
    data class Placement(val box:Box,val side:String)
    fun resolve(area:Box,track:Box,width:Int,height:Int,gap:Int,reach:Int,preferred:Int,
                blocked:List<Box>,previous:Placement?=null):Placement? {
        if(width<=0 || height<=0 || area.width<width || area.height<height)return null
        val left=area.left;val right=area.right-width
        val desired=left+((right-left).toLong()*preferred.coerceIn(0,100)/100).toInt()
        fun free(b:Box)=area.contains(b) && !b.overlaps(track) && blocked.none { b.overlaps(it) }
        fun solve(min:Int,max:Int,near:Int,side:String):Placement? {
            if(min>max)return null
            val ys=(listOf(near.coerceIn(min,max),min,max)+blocked.flatMap { listOf(it.top-height,it.bottom) })
                .filter { it in min..max }.distinct().sortedBy { kotlin.math.abs(it-near) }
            for(y in ys) {
                val old=previous?.takeIf { it.side==side && it.box.top==y && it.box.width==width &&
                    it.box.height==height && free(it.box) }
                if(old!=null)return old
                val collisions=blocked.filter { it.top<y+height && it.bottom>y }
                val xs=(listOf(desired,left,right)+collisions.flatMap { listOf(it.left-width,it.right) }).distinct()
                val x=xs.filter { it in left..right && free(Box(it,y,it+width,y+height)) }
                    .minByOrNull { kotlin.math.abs(it-desired) }
                if(x!=null)return Placement(Box(x,y,x+width,y+height),side)
            }
            return null
        }
        val above=track.top-gap-height;val below=track.bottom+gap
        return solve(maxOf(area.top,above-reach),minOf(area.bottom-height,above),above,"above")
            ?:solve(maxOf(area.top,below),minOf(area.bottom-height,below+reach),below,"below")
    }
    data class Reserve(val placement:Placement,val left:Int,val right:Int)
    fun inline(area:Box,bar:Box,width:Int,height:Int,margin:Int,gap:Int,preferred:Int,minimumTrack:Int,
               blocked:List<Box>):Reserve? {
        val amount=width+margin+gap
        if(width<=0 || height<=0 || bar.width-amount<minimumTrack)return null
        val y=(bar.top+bar.bottom-height)/2
        val order=if(preferred<50)listOf("left","right") else listOf("right","left")
        for(side in order) {
            val x=if(side=="left")bar.left+margin else bar.right-margin-width
            val box=Box(x,y,x+width,y+height)
            if(area.contains(box) && bar.contains(box) && blocked.none { box.overlaps(it) })
                return Reserve(Placement(box,"inline-"+side),if(side=="left")amount else 0,if(side=="right")amount else 0)
        }
        return null
    }
}
