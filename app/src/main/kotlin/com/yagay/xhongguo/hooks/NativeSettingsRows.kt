package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The native settings list producer and clickable row are declared in separate DEX files. */
internal object NativeSettingsRows {
    const val ACTIVITY="com.dragon.read.component.biz.impl.mine.settings.SettingsActivity"
    const val ADAPTER="com.dragon.read.recyler.c"
    data class ListRole(val holder:String,val builders:List<String>)
    data class RowRole(val holder:String,val item:String,val action:String,val click:String)
    data class Match(val lists:ListRole,val row:RowRole) {
        fun encode()=(listOf(row.holder,row.item,row.action,row.click)+lists.builders).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size !in 5..8 || p.any { it.isBlank() || it.length>512 })return null
                val builders=p.drop(4)
                if(builders.distinct().size!=builders.size)return null
                return Match(ListRole(p[0],builders),RowRole(p[0],p[1],p[2],p[3]))
            }
        }
    }
    fun join(lists:Collection<ListRole>,rows:Collection<RowRole>):List<Match> =
        lists.flatMap { list->rows.filter { it.holder==list.holder }.map { Match(list,it) } }.distinct()

    data class Binding(val builders:List<Method>,val row:Constructor<*>,val action:Class<*>,val click:Method)
    private val key=NativeContractRegistry.Key("native-settings-row",Binding::class.java)
    fun get(loader:ClassLoader)=NativeContractRegistry.get(loader,key)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            require(match.lists.holder==match.row.holder)
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(ACTIVITY)
            val adapter=load(ADAPTER)
            val holder=load(match.row.holder)
            val holderBase=load("com.dragon.read.recyler.AbsRecyclerViewHolder")
            require(Activity::class.java.isAssignableFrom(owner) && holderBase.isAssignableFrom(holder))
            val item=load(match.row.item)
            val action=load(match.row.action)
            require(!Modifier.isAbstract(item.modifiers) && action.isInterface)
            val click=NativeMethodRole.interfaceDispatch(action,match.row.click,Void.TYPE,View::class.java,item,Integer.TYPE)
            require(action.methods.filter { Modifier.isAbstract(it.modifiers) }==listOf(click))
            val constructor=item.getDeclaredConstructor(CharSequence::class.java,action).apply { isAccessible=true }
            val builders=match.lists.builders.map { NativeMethodRole.concrete(owner,it,List::class.java,adapter) }
            require(builders.isNotEmpty())
            Binding(builders,constructor,action,click)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding) { old,new->
            old.row==new.row && old.action==new.action && old.click==new.click && old.builders.toSet()==new.builders.toSet()
        }
    }
}
