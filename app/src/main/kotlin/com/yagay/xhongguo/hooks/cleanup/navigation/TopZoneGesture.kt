package com.yagay.xhongguo.hooks

/** One Android touch stream. A blocked gesture must cancel the original target once. */
internal class TopZoneGesture {
    enum class Event { DOWN, MOVE, UP, CANCEL, OTHER }
    enum class Decision { PASS, CANCEL_NATIVE, CONSUME }
    private var tracking=false
    private var claimed=false
    private var startY=0f
    fun step(event:Event,y:Float,enabled:Boolean,singlePointer:Boolean,density:Float=1f):Decision {
        if(event==Event.DOWN) {
            tracking=enabled && singlePointer && y in 0f..(250f*density.coerceAtLeast(.1f))
            claimed=false
            startY=y
            return Decision.PASS
        }
        if(claimed) {
            if(event==Event.UP || event==Event.CANCEL) { claimed=false;tracking=false }
            return Decision.CONSUME
        }
        if(!enabled || !singlePointer || event==Event.UP || event==Event.CANCEL)tracking=false
        if(tracking && event==Event.MOVE && y-startY>60f*density.coerceAtLeast(.1f)) {
            claimed=true;tracking=false
            return Decision.CANCEL_NATIVE
        }
        return Decision.PASS
    }
}
