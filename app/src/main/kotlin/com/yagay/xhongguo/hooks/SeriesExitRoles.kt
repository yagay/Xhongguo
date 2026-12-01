package com.yagay.xhongguo.hooks

/** Joined evidence from the series fragment, native manager and Activity.
 * Class names are symbolic descriptors, never inferred from declaration order. */
internal object SeriesExitRoles {
    data class Manager(val owner:String,val singleton:String,val wrapper:String,val model:String,val queue:String,val player:String)
    data class Context(val field:String,val type:String,val accessorOwner:String,val accessor:String,val result:String,val bundleOwner:String,val bundleField:String)
    data class Transfer(val manager:Manager,val getter:String,val current:String,val bind:String,val radio:String,
        val noSurface:String,val exit:String,val exitResult:String,val canExit:String,val prepare:String,val adapter:String,val context:Context,val position:String)
    data class ManagerEvidence(val owner:String,val wrapper:String,val model:String,val queue:String,val player:String,val previous:String?,val position:String)
    data class Evidence(val transfers:List<Transfer>,val managers:List<ManagerEvidence>,val extras:List<String>)
    data class Match(val transfer:Transfer,val extras:String,val previous:String?) {
        fun encode():String {
            val t=transfer;val m=t.manager;val c=t.context
            return listOf(m.owner,m.singleton,m.wrapper,m.model,m.queue,m.player,t.getter,t.current,t.bind,t.radio,t.noSurface,
                t.exit,t.exitResult,t.canExit,t.prepare,t.adapter,c.field,c.type,c.accessorOwner,c.accessor,c.result,c.bundleOwner,
                c.bundleField,extras,t.position,previous.orEmpty()).joinToString("|")
        }
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=26 || p.dropLast(1).any { it.isBlank() || it.length>512 } ||
                    p.last().length>512 || p[12] !in setOf("V","Z"))return null
                if(listOf(0,5,17,18,20,21).any { !p[it].startsWith("L") || !p[it].endsWith(";") })return null
                val m=Manager(p[0],p[1],p[2],p[3],p[4],p[5])
                val c=Context(p[16],p[17],p[18],p[19],p[20],p[21],p[22])
                return Match(Transfer(m,p[6],p[7],p[8],p[9],p[10],p[11],p[12],p[13],p[14],p[15],c,p[24]),p[23],p[25].ifEmpty { null })
            }
        }
    }
    fun join(transfers:Collection<Transfer>,managers:Collection<ManagerEvidence>,extras:Collection<String>):List<Match> {
        val ex=extras.distinct()
        if(ex.size!=1)return emptyList()
        return transfers.flatMap { t->val m=t.manager
            managers.filter { it.owner==m.owner && it.wrapper==m.wrapper && it.model==m.model &&
                it.queue==m.queue && it.player==m.player && it.position==t.position }.map { Match(t,ex.single(),it.previous) }
        }.distinct()
    }
}
