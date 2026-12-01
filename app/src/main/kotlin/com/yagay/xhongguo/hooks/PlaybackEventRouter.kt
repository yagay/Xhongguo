package com.yagay.xhongguo.hooks

/** Ordered synchronous feature ports. A changed playback identity supersedes the remaining
 * nonterminal effects of the older event.
 * Terminal cleanup still reaches retired engines, unless the same engine has
 * already been committed to a newer record. */
internal class PlaybackEventRouter<E>(private val isCurrent:(E)->Boolean,
    private val terminal:(E)->Boolean,private val isolate:(String,()->Unit)->Unit) {
    data class Port<E>(val id:String,val accept:(E)->Boolean={true},val apply:(E)->Unit)
    fun dispatch(event:E,ports:List<Port<E>>,terminalCurrent:(E)->Boolean={true}) {
        val isTerminal=terminal(event)
        fun allowed()=if(isTerminal)terminalCurrent(event) else isCurrent(event)
        for(port in ports) {
            if(!allowed())break
            isolate(port.id) {
                if(port.accept(event) && allowed())port.apply(event)
            }
        }
    }
}
