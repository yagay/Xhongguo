package com.yagay.xhongguo.hooks

object ConfirmedVideoIdentity {
    fun matches(committed:String?,observed:String?):Boolean=committed==observed
    fun generation(previous:Any?,previousVideo:String?,previousGeneration:Long?,next:Any,nextVideo:String?,serial:Long):Long =
        if(previous===next && nextVideo!=null && previousVideo==nextVideo && previousGeneration!=null)
            previousGeneration else serial
}
