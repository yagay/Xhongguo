package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Read the existing VideoShop decoder, without calling a factory or an
 * obfuscated getter. The concrete controller path comes from DEX operands. */
internal object VideoShopEngineRead {
    const val ROUTE="videoshop-engine-read"
    const val PATCH="com.ss.android.videoshop.mediaview.VideoPatchLayout"
    data class Match(val contextField:String,val patchField:String,val controllerInterface:String,
        val controller:String,val holderField:String,val holderType:String,val engineField:String) {
        fun encode()=listOf(contextField,patchField,controllerInterface,controller,holderField,holderType,engineField).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==7 && p.all { it.isNotBlank() && it.length<=512 })
                    Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6]) else null
            }
        }
    }
    private data class Binding(val context:Field,val patch:Field,val holder:Field,val engine:Field) {
        fun path(candidate:Any):List<Field>?=when {
            context.declaringClass.isInstance(candidate)->listOf(context,patch,holder,engine)
            patch.declaringClass.isInstance(candidate)->listOf(patch,holder,engine)
            holder.declaringClass.isInstance(candidate)->listOf(holder,engine)
            else->null
        }
    }
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val context=load(NativeHookContract.CONTEXT)
            val layer=load(NativeHookContract.LAYER)
            val patch=load(PATCH)
            val engine=load(NativeHookContract.ENGINE)
            val iface=load(match.controllerInterface)
            val controller=load(match.controller)
            val holder=load(match.holderType)
            require(patch.isAssignableFrom(layer) && iface.isInterface && iface.isAssignableFrom(controller))
            NativeMethodRole.concrete(context,"getVideoEngine",engine)
            NativeMethodRole.concrete(patch,"getVideoEngine",engine)
            NativeMethodRole.interfaceDispatch(iface,"getVideoEngine",engine)
            NativeMethodRole.concrete(controller,"getVideoEngine",engine)
            fun field(owner:Class<*>,name:String,type:Class<*>)=owner.getDeclaredField(name).apply {
                require(this.type==type && !Modifier.isStatic(modifiers) && !isSynthetic)
                isAccessible=true
            }
            Binding(field(context,match.contextField,layer),field(patch,match.patchField,iface),
                field(controller,match.holderField,holder),field(holder,match.engineField,engine))
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding)
    }
    fun applies(candidate:Any):Boolean {
        if(NativeMetadataAccess.extendsType(candidate.javaClass,NativeHookContract.CONTEXT) ||
            NativeMetadataAccess.extendsType(candidate.javaClass,PATCH))return true
        val loader=candidate.javaClass.classLoader ?: return false
        return NativeContractRegistry.get(loader,key)?.path(candidate)!=null
    }
    fun layer(context:Any,expectedEngine:Any):Any? {
        val loader=context.javaClass.classLoader ?: return null
        val binding=NativeContractRegistry.get(loader,key) ?: return null
        if(!binding.context.declaringClass.isInstance(context))return null
        return runCatching {
            val layer=binding.context.get(context) ?: return@runCatching null
            layer.takeIf { read(it)===expectedEngine && binding.context.get(context)===it && read(context)===expectedEngine }
        }.getOrNull()
    }
    fun read(candidate:Any):Any? {
        val loader=candidate.javaClass.classLoader ?: return null
        val path=NativeContractRegistry.get(loader,key)?.path(candidate) ?: return null
        return runCatching {
            // Check all physical links again after traversal, including the
            // delegated controller and holder, not just the returned engine.
            val owners=ArrayList<Any>(path.size)
            val values=ArrayList<Any>(path.size)
            var value=candidate
            for(field in path) {
                if(!field.declaringClass.isInstance(value))return@runCatching null
                owners.add(value)
                value=field.get(value) ?: return@runCatching null
                values.add(value)
            }
            if(path.indices.any { path[it].get(owners[it])!==values[it] })return@runCatching null
            value.takeIf(NativePlaybackSession::isEngine)
        }.getOrNull()
    }
}

/** Exact instruction shapes with field/method indices excluded. The DEX
 * reader separately verifies every referenced owner, type and declaration. */
internal object VideoShopEngineReadShape {
    fun delegated(words:List<Int>,interfaceCall:Boolean):Boolean = words.size==11 &&
        words[0]==0x1054 && words[2]==0x0038 && words[3]==0x0007 &&
        words[4]==(if(interfaceCall)0x1072 else 0x106e) && words[6]==0 &&
        words[7]==0x000c && words[8]==0x0228 && words[9]==0x0012 && words[10]==0x0011
    fun directPair(words:List<Int>):Boolean=words.size==5 && words[0]==0x1054 &&
        words[2]==0x0054 && words[4]==0x0011
}
