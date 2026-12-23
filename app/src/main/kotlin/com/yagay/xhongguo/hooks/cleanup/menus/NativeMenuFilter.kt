package com.yagay.xhongguo.hooks

/** Preserve source identity, ordering and unknown native items. Filtering
 * never edits the host list in place. The adapters own role verification. */
internal object NativeMenuFilter {
    data class Result<T>(val items:List<T>,val removed:List<String>)
    enum class Mode { HIDE_SELECTED, SHOW_SELECTED }

    /** In allow-list mode unknown IDs are hidden; the caller must scope this to a verified menu model. */
    fun shouldHide(id:String?, selected:Set<String>, mode:Mode):Boolean = when(mode) {
        Mode.HIDE_SELECTED -> id != null && id in selected
        Mode.SHOW_SELECTED -> id == null || id !in selected
    }

    fun <T> filterByMode(source:List<T>, identify:(T)->String?, selected:Set<String>, mode:Mode,
                         observed:(T,String)->Unit={_,_->}, protected:(T,String?)->Boolean={_,_->false}):Result<T> {
        val removed=ArrayList<String>()
        val kept=ArrayList<T>(source.size)
        for(item in source) {
            val id=identify(item)
            if(id!=null) observed(item,id)
            if(!protected(item,id) && shouldHide(id,selected,mode)) removed.add(id ?: "<unknown>") else kept.add(item)
        }
        return Result(if(removed.isEmpty()) source else kept,removed)
    }

    fun <T> filter(source:List<T>,identify:(T)->String?,hide:(String)->Boolean,
                   observed:(T,String)->Unit={_,_->}):Result<T> {
        val removed=ArrayList<String>()
        var kept:MutableList<T>?=null
        for((index,item) in source.withIndex()) {
            val id=identify(item)
            if(id!=null)observed(item,id)
            if(id!=null && hide(id)) {
                if(kept==null)kept=ArrayList<T>(source.size).apply { addAll(source.subList(0,index)) }
                removed.add(id)
            } else kept?.add(item)
        }
        return Result(kept ?: source,removed)
    }
}
