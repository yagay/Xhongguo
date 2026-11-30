package com.yagay.xhongguo.hooks

/** Ordered synchronous feature ports. A changed playback identity supersedes the remaining
 * nonterminal effects of the older event.
 * Terminal cleanup is always delivered; a retiring engine is not the new one. */
internal class PlaybackEventRouter<E>(private val isCurrent:(E)->Boolean,
    private val terminal:(E)->Boolean,private val isolate:(String,()->Unit)->Unit) {
    data class Port<E>(val id:String,val accept:(E)->Boolean={true},val apply:(E)->Unit)
    fun dispatch(event:E,ports:List<Port<E>>) {
        val isTerminal=terminal(event)
        for(port in ports) {
            if(!isTerminal && !isCurrent(event))break
            isolate(port.id) {
                if(port.accept(event) && (isTerminal || isCurrent(event)))port.apply(event)
            }
        }
    }
}
