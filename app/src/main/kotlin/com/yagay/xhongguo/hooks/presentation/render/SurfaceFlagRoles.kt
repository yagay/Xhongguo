package com.yagay.xhongguo.hooks

internal object SurfaceFlagRoles {
    fun reversibleBaseline(wrapper:Boolean,holder:Boolean)=wrapper==holder
    data class Match(val owner:String,val setter:String,val flag:String,val holder:String,val holderType:String,val holderFlag:String) {
        fun encode()=listOf(owner,setter,flag,holder,holderType,holderFlag).joinToString("|")
        companion object {
            fun decode(s:String):Match? {
                val p=s.split('|')
                return if(p.size==6 && p.all { it.isNotBlank() && it.length<=512 } &&
                    p[4].startsWith("L") && p[4].endsWith(";"))Match(p[0],p[1],p[2],p[3],p[4],p[5]) else null
            }
        }
    }
    // Field index operands are independently decoded and type-checked by
    // the DEX reader. Registers and branch target must be exact.
    fun exactBody(registers:Int,ins:Int,words:IntArray):Boolean =
        registers==3 && ins==2 && words.size==9 &&
            words[0]==0x125c && words[2]==0x1054 && words[4]==0x0038 &&
            words[5]==4 && words[6]==0x025c && words[8]==0x000e
}
