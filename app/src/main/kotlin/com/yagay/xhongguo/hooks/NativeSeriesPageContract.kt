package com.yagay.xhongguo.hooks

import android.app.Activity
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Both audited onBackPress bodies read presenter -> ViewPager -> adapter
 * index-to-key, then compare page_series_detail / page_series. Retain the
 * audited family gate for native mutation. Read-only discovery rejects
 * ambiguous shapes and checks the actual pager's attached adapter. */
internal object NativeSeriesPageContract {
    data class Binding(val presenter:Field,val pager:Field,val adapter:Field,val key:Method)
    private val slot=NativeContractRegistry.Key("series-outer-page",Binding::class.java)
    @Synchronized fun resolve(loader:ClassLoader):Binding? {
        NativeContractRegistry.get(loader,slot)?.let { return it }
        val found=runCatching {
            val activity=Class.forName(NativeHookContract.SERIES,false,loader)
            val pagerType=Class.forName("androidx.viewpager.widget.ViewPager",false,loader)
            val adapterType=Class.forName("androidx.viewpager.widget.PagerAdapter",false,loader)
            val fragment=Class.forName("androidx.fragment.app.Fragment",false,loader)
            fun instance(type:Class<*>)=ClassMemberIndex.fields(type).filterNot {
                Modifier.isStatic(it.modifiers) || it.isSynthetic
            }
            fun method(type:Class<*>,result:Class<*>,arg:Class<*>)=
                ClassMemberIndex.declaredMethods(type).filter {
                    it.returnType==result && it.parameterTypes.toList()==listOf(arg) &&
                        !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) &&
                        !it.isBridge && !it.isSynthetic
                }.singleOrNull()
            val candidates=instance(activity).mapNotNull { f->
                val t=f.type
                if(ContractResolver.method(t,"onBackPress","boolean")==null)return@mapNotNull null
                val p=instance(t).singleOrNull { pagerType.isAssignableFrom(it.type) } ?: return@mapNotNull null
                val a=instance(t).singleOrNull { adapterType.isAssignableFrom(it.type) } ?: return@mapNotNull null
                val k=method(a.type,String::class.java,Integer.TYPE) ?: return@mapNotNull null
                if(method(a.type,Integer.TYPE,String::class.java)==null ||
                    method(a.type,fragment,String::class.java)==null)return@mapNotNull null
                Binding(f.apply { isAccessible=true },p.apply { isAccessible=true },
                    a.apply { isAccessible=true },k.apply { isAccessible=true })
            }
            candidates.single()
        }.getOrNull() ?: audited(loader) ?: return null
        return NativeContractRegistry.put(loader,slot,found)
    }
    private fun audited(loader:ClassLoader):Binding?=runCatching {
        val modern=NativeRuntimeProfile.modern(loader)
        require(modern || NativeRuntimeProfile.reference(loader))
        fun load(n:String)=Class.forName(n,false,loader)
        val presenter=load(requireNotNull(NativeFamilyContract.resolve(loader)).page.presenter)
        val adapter=load(requireNotNull(NativeFamilyContract.resolve(loader)).page.adapter)
        fun field(type:Class<*>,name:String,value:Class<*>)=type.getDeclaredField(name).apply {
            require(this.type==value && !Modifier.isStatic(modifiers));isAccessible=true
        }
        Binding(field(load(NativeHookContract.SERIES),"a",presenter),
            field(presenter,"h",load(requireNotNull(NativeFamilyContract.resolve(loader)).page.pager)),field(presenter,"i",adapter),
            adapter.getDeclaredMethod("c",Integer.TYPE).apply {
                require(returnType==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true
            })
    }.getOrNull()
    fun selected(binding:Binding,presenter:Any,index:Int?=null):String?=runCatching {
        val pager=binding.pager.get(presenter) ?: return@runCatching null
        val adapter=binding.adapter.get(presenter) ?: return@runCatching null
        if(NativeMetadataAccess.call(pager,"getAdapter")!==adapter)return@runCatching null
        val pos=index ?: (NativeMetadataAccess.call(pager,"getCurrentItem") as? Int) ?: return@runCatching null
        val count=NativeMetadataAccess.call(adapter,"getCount") as? Int ?: return@runCatching null
        if(pos !in 0 until count)return@runCatching null
        (binding.key.invoke(adapter,pos) as? String)?.takeIf { it in setOf("page_series","page_series_detail") }
    }.getOrNull()
    fun selected(owner:Activity):String?=runCatching {
        val loader=owner.javaClass.classLoader ?: return@runCatching null
        if(NativeRuntimeProfile.family(loader)==NativeRuntimeProfile.Family.UNKNOWN)return@runCatching null
        val binding=resolve(loader) ?: return@runCatching null
        val presenter=binding.presenter.get(owner) ?: return@runCatching null
        selected(binding,presenter)
    }.getOrNull()
}
