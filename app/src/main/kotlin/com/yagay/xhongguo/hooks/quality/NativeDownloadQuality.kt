package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** The two official KMP submission constructors accept a list of download
 * candidates BEFORE the native preflight. Use the original selected object
 * to establish episode identity; choose only another object from that same
 * native candidate list. Keep official permission/space checks and downloader.
 *
 * Field contracts independently inspected in 7.4.7.67 classes7/classes4.
 * Other versions are accepted only if the complete typed contract is present
 * and runtime identity is unambiguous. Otherwise leave native behavior intact.
 */
internal object NativeDownloadQuality {
    private const val ROUTE="native-download-quality"
    private const val PANEL="com.dragon.read.kmp.component.download.impl.video.panel"
    private const val SELECTION="com.dragon.read.kmp.download.selection"
    private data class Port(val owner:String,val selectionType:Class<*>)
    const val SELECTION_ROUTE="native-kmp-download-selection"
    data class SelectionMatch(val owner:String) {
        fun encode()=owner
        companion object {
            fun decode(raw:String)=raw.takeIf { it.startsWith(SELECTION+".KmpDownloadSelectionViewModel"+"$") &&
                it.length<=512 && '|' !in it }?.let(::SelectionMatch)
        }
    }
    private data class SelectionBinding(val coroutine:Class<*>)
    private val selectionSlot=NativeContractRegistry.Key(SELECTION_ROUTE,SelectionBinding::class.java)
    fun acceptSelection(loader:ClassLoader,match:SelectionMatch):Boolean=runCatching {
        val vm=Class.forName(SELECTION+".KmpDownloadSelectionViewModel",false,loader)
        val coroutine=Class.forName(match.owner,false,loader)
        val detail=coroutine.getDeclaredField("\$detail").type
        val continuation=Class.forName("kotlin.coroutines.Continuation",false,loader)
        require(continuation.isAssignableFrom(coroutine))
        field(coroutine,"this\$0",vm)
        field(coroutine,"\$videos",List::class.java)
        field(coroutine,"\$selectedVids",Set::class.java)
        coroutine.getDeclaredConstructor(vm,detail,List::class.java,Set::class.java,continuation)
        NativeContractRegistry.accept(loader,selectionSlot,SelectionBinding(coroutine))
    }.getOrDefault(false)
    private val ports=listOf(
        Port(PANEL+".KmpVideoDownloadPanelViewModel",List::class.java),
        Port(SELECTION+".KmpDownloadSelectionViewModel",Set::class.java)
    )
    private fun field(owner:Class<*>,name:String,type:Class<*>):Field=owner.getDeclaredField(name).apply {
        require(!Modifier.isStatic(modifiers) && this.type==type)
        isAccessible=true
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean) {
        NativeSeriesDownloadQuality.install(loader,registrar,enabled)
        installPort(loader,registrar,enabled,0)
        installDiscoveredSelection(loader,registrar,enabled)
    }
    fun installDiscoveredSelection(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean) {
        if(NativeContractRegistry.get(loader,selectionSlot)==null)return
        installPort(loader,registrar,enabled,1)
    }
    private fun installPort(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean,index:Int) {
        val p=ports[index]
        run {

            try {
                fun load(name:String)=Class.forName(name,false,loader)
                val vm=load(p.owner)
                val coroutine=if(index==0)load(p.owner+"\$startDownload\$1")
                    else NativeContractRegistry.get(loader,selectionSlot)?.coroutine ?:return
                val continuation=load("kotlin.coroutines.Continuation")
                val detail=coroutine.getDeclaredField("\$detail").type
                val layout=DownloadSelectionLayout.resolve(vm) ?: error("Unverified native selection layout")
                require(!detail.isPrimitive)
                field(coroutine,"\$videos",List::class.java)
                field(coroutine,"this\$0",vm)
                field(coroutine,"\$detail",detail)
                val constructor=coroutine.getDeclaredConstructor(vm,detail,List::class.java,p.selectionType,continuation)
                val registered=registrar.exact(constructor,if(index==1)SELECTION_ROUTE else ROUTE,"xh_download_quality_$index") { chain->
                    val replacement=FeatureFaultGuard.prepare(ROUTE) {
                        if(!enabled())return@prepare null
                        val owner=chain.getArg(0)?.takeIf { vm.isInstance(it) } ?:return@prepare null
                        val original=chain.getArg(2) as? List<*> ?:return@prepare null
                        if(original.isEmpty() || original.size>5000)return@prepare null
                        val candidate=original.firstOrNull()?.javaClass ?:return@prepare null
                        if(original.any { it==null || it.javaClass!=candidate })return@prepare null
                        val label=DownloadSelectionLayout.labelReader(candidate) ?:return@prepare null
                        val groups=layout.groups(owner,candidate) ?:return@prepare null
                        var changed=0
                        val result=original.filterNotNull().map { value->
                            val best=DownloadQualityPolicy.choose(value,groups,label)
                            if(best!==value) {
                                changed++
                                LogUtil.info("下载画质: native candidate rank "+DownloadQualityPolicy.rank(label(value))+
                                    " -> "+DownloadQualityPolicy.rank(label(best)))
                            }
                            best
                        }
                        if(changed==0) {
                            FeatureTrace.route(ROUTE,FeatureTrace.Stage.OBSERVED,"no higher verified candidate")
                            return@prepare null
                        }
                        FeatureTrace.route(ROUTE,FeatureTrace.Stage.TRIGGERED,"native submission selected="+original.size+" upgraded="+changed)
                        chain.args.toTypedArray().also { it[2]=result }
                    }
                    NativeHookRegistrar.proceed(chain,replacement)
                }
                if(registered)LogUtil.info("下载画质: native KMP submission registered port="+index)
                else FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"registration port="+index)
            }catch(error:Exception) {
                FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"port="+index+" "+error.javaClass.simpleName)
            }catch(error:LinkageError) {
                FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"port="+index+" "+error.javaClass.simpleName)
            }
        }
    }
}
