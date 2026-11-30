package com.yagay.xhongguo.hooks
internal object SwipeGeometryRoles {
    const val REPO="com.dragon.read.component.shortvideo.impl.v2.data.b"
    const val REPO_DESC="Lcom/dragon/read/component/shortvideo/impl/v2/data/b;"
    data class Match(val info:String,val lookup:String,val width:String,val height:String) {
        fun encode()=listOf(info,lookup,width,height).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=4 || p.any { it.isBlank() || it.length>512 } || p[2]!="b" || p[3]!="c")return null
                return Match(p[0],p[1],p[2],p[3])
            }
        }
    }
}
