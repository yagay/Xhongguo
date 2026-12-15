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
    private data class Port(val owner:String,val state:String,val row:String,val getter:String,val rows:String,val group:String,val selection:String,val selectionType:Class<*>)
    private val ports=listOf(
        Port(PANEL+".KmpVideoDownloadPanelViewModel",PANEL+".b1",PANEL+".u","b","b","e","h",List::class.java),
        Port(SELECTION+".KmpDownloadSelectionViewModel",SELECTION+".w0",SELECTION+".t","d","a","d","g",Set::class.java)
    )
    private fun field(owner:Class<*>,name:String,type:Class<*>):Field=owner.getDeclaredField(name).apply {
        require(!Modifier.isStatic(modifiers) && this.type==type)
        isAccessible=true
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean) {
        NativeSeriesDownloadQuality.install(loader,registrar,enabled)
        for((index,p) in ports.withIndex()) {
            try {
                fun load(name:String)=Class.forName(name,false,loader)
                val vm=load(p.owner);val state=load(p.state);val row=load(p.row)
                val coroutine=load(p.owner+"\$startDownload\$1")
                val continuation=load("kotlin.coroutines.Continuation")
                val detail=coroutine.getDeclaredField("\$detail").type
                val group=row.getDeclaredField(p.group).type
                require(!group.isPrimitive && !detail.isPrimitive)
                // Both official captures keep their semantic fields. Resolve
                // model identities from the verified field/candidate chain.
                val getter=vm.getDeclaredMethod(p.getter).apply {
                    require(!Modifier.isStatic(modifiers) && returnType==state && !isBridge)
                    isAccessible=true
                }
                val rows=field(state,p.rows,List::class.java)
                val selected=field(row,p.selection,java.lang.Boolean.TYPE)
                val rowGroup=field(row,p.group,group)
                val candidates=field(group,"b",List::class.java)
                field(coroutine,"\$videos",List::class.java)
                field(coroutine,"this\$0",vm)
                field(coroutine,"\$detail",detail)
                val constructor=coroutine.getDeclaredConstructor(vm,detail,List::class.java,p.selectionType,continuation)
                val registered=registrar.exact(constructor,ROUTE,"xh_download_quality_$index") { chain->
                    val replacement=FeatureFaultGuard.prepare(ROUTE) {
                        if(!enabled())return@prepare null
                        val owner=chain.getArg(0)?.takeIf { vm.isInstance(it) } ?:return@prepare null
                        val original=chain.getArg(2) as? List<*> ?:return@prepare null
                        if(original.isEmpty() || original.size>5000)return@prepare null
                        val candidate=original.firstOrNull()?.javaClass ?:return@prepare null
                        if(original.any { it==null || it.javaClass!=candidate })return@prepare null
                        val candidateSource=candidate.getDeclaredField("a")
                        val source=candidateSource.type
                        val quality=field(source,"b",String::class.java)
                        require(!Modifier.isStatic(candidateSource.modifiers) &&
                            !source.isPrimitive && candidate.declaredFields.count {
                                !Modifier.isStatic(it.modifiers) && it.type==source
                            }==1)
                        candidateSource.isAccessible=true
                        candidate.getDeclaredConstructor(source,java.lang.Long.TYPE)
                        group.getDeclaredConstructor(String::class.java,List::class.java)
                        require(source.declaredFields.count {
                            !Modifier.isStatic(it.modifiers) && it.type==String::class.java
                        }==1)
                        val payload=source.declaredFields.single {
                            !Modifier.isStatic(it.modifiers) && it.type!=String::class.java && it.type!=Map::class.java
                        }
                        source.getDeclaredConstructor(payload.type,String::class.java,Map::class.java)
                        val snapshot=getter.invoke(owner) ?:return@prepare null
                        val episodes=rows.get(snapshot) as? List<*> ?:return@prepare null
                        if(episodes.size>5000)return@prepare null
                        val groups=ArrayList<List<Any>>()
                        for(item in episodes) {
                            if(item==null || item.javaClass!=row || !selected.getBoolean(item))continue
                            val nativeGroup=rowGroup.get(item) ?:continue
                            val list=candidates.get(nativeGroup) as? List<*> ?:continue
                            if(list.size>64 || list.any { it==null || it.javaClass!=candidate })continue
                            groups.add(list.filterNotNull())
                        }
                        fun label(value:Any):String? {
                            val model=candidateSource.get(value) ?:return null
                            return quality.get(model) as? String
                        }
                        var changed=0
                        val result=original.filterNotNull().map { value->
                            val best=DownloadQualityPolicy.choose(value,groups,::label)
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
                        FeatureTrace.route(ROUTE,FeatureTrace.Stage.APPLIED,"native submission selected="+original.size+" upgraded="+changed)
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
