package com.yagay.xhongguo.hooks

import android.content.Context
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Native long-press download is distinct from the KMP panel. In reference
 * classes19.dex w65.p0/r1 invoke the two-argument VideoModelResolutionData
 * constructor BEFORE calling IVideoDownloadService.checkBeforeDownload.
 * Replace only the resolution argument of that new record, before the host
 * calculates storage size, task identity and offline metadata. No mutations
 * to the model, existing task, playback, quota, or authorization.
 */
internal object NativeSeriesDownloadQuality {
    private const val ROUTE="native-download-quality"
    private const val VIDEO="com.ss.ttvideoengine."
    private const val DIALOG="com.dragon.read.component.shortvideo.impl.moredialog.download."
    private const val SERVICE="com.dragon.read.component.download.impl.video."
    private const val DETAIL="seriessdk.com.dragon.read.saas.rpc.model.SaaSVideoDetailData"

    private fun uniqueField(owner:Class<*>,type:Class<*>):Field =
        owner.declaredFields.single { !Modifier.isStatic(it.modifiers) && !it.isSynthetic && it.type==type }
            .apply { isAccessible=true }

    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean) {
        fun load(name:String)=Class.forName(name,false,loader)
        try {
            val resolution=load(VIDEO+"Resolution")
            require(resolution.isEnum)
            val model=load(VIDEO+"model.VideoModel")
            val info=load(VIDEO+"model.VideoInfo")
            // Derive the resolution record from the native task factory.
            // The fixed factory owner is still present in both inspected APKs;
            // its obfuscated method and input types are not fixed.
            val taskFactory=load("com.dragon.read.component.seriessdk.download.impl.a0\$a")
            val taskType=load(taskFactory.name.substringBeforeLast('
            val detailType=load("com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel")
            val records=taskFactory.declaredMethods.filter { m->
                val p=m.parameterTypes
                p.size==4 && p[0]==detailType && p[2]==String::class.java &&
                    p[3]==java.lang.Long.TYPE && m.returnType==taskType
            }.map { it.parameterTypes[1] }.distinct().mapNotNull { candidate->
                runCatching {
                    val fields=candidate.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
                    require(fields.size==3)
                    val wrapper=fields.single { it.type!=resolution && it.type!=Map::class.java }.type
                    uniqueField(candidate,resolution)
                    uniqueField(candidate,Map::class.java)
                    uniqueField(wrapper,model)
                    candidate.getDeclaredConstructor(wrapper,resolution)
                    candidate.getDeclaredConstructor(wrapper,resolution,Map::class.java)
                    candidate to wrapper
                }.getOrNull()
            }
            val (record,wrapper)=records.single()
            val sourceField=uniqueField(record,wrapper)
            val resolutionField=uniqueField(record,resolution)
            uniqueField(record,Map::class.java)
            val modelField=uniqueField(wrapper,model)
            val ctor=record.getDeclaredConstructor(wrapper,resolution)
            record.getDeclaredConstructor(wrapper,resolution,Map::class.java)
            val getInfos=model.getMethod("getVideoInfoList").apply { require(returnType==List::class.java) }
            val getResolution=info.getMethod("getResolution").apply { require(returnType==resolution) }
            val size=info.getField("mSize").apply { require(type==java.lang.Long.TYPE) }
            val getValue=info.getMethod("getValueInt",Integer.TYPE).apply { require(returnType==Integer.TYPE) }
            val getInfo=model.getMethod("getVideoInfo",resolution).apply { require(returnType==info) }
            val preflightArgs=arrayOf(Context::class.java,String::class.java,load(DETAIL),List::class.java,
                load("kotlin.jvm.functions.Function1"),load("kotlin.jvm.functions.Function2"))
            val preflight=load(SERVICE+"NativeVideoDownloadServiceImpl").getDeclaredMethod("checkBeforeDownload",*preflightArgs)
            require(preflight.returnType==Void.TYPE && !Modifier.isStatic(preflight.modifiers))
            // Validate that the record feeds the native download task factory.
            require(taskFactory.declaredMethods.count { m->
                m.parameterTypes.size==4 && m.parameterTypes[1]==record &&
                    m.returnType==taskType
            }==1)
            val callers=ConcurrentHashMap<String,Boolean>()
            fun dialogCaller():Boolean {
                // Resolve caller by the native dialog instance field and invoke
                // signature, not by the obfuscated lambda class name alone.
                for(frame in Thread.currentThread().stackTrace.take(64)) {
                    if(frame.methodName!="invoke")continue
                    val name=frame.className
                    // Native dialog lambdas can move between obfuscated packages.
                    // Require the actual captured dialog type and Function0 shape.
                    if(!name.startsWith(DIALOG) && !name.matches(Regex("[a-z][a-z0-9]*\\.[A-Za-z0-9_$]+")))continue
                    val matched=callers[name] ?: runCatching {
                        val c=load(name)
                        load("kotlin.jvm.functions.Function0").isAssignableFrom(c) && c.declaredFields.count { field->
                            !Modifier.isStatic(field.modifiers) && field.type.name.startsWith(DIALOG)
                        }==1 && c.declaredMethods.any { method->
                            method.name=="invoke" && method.parameterCount==0 &&
                                method.returnType==Any::class.java && !Modifier.isStatic(method.modifiers)
                        }
                    }.getOrDefault(false).also { if(callers.size<64)callers.putIfAbsent(name,it) }
                    if(matched)return true
                }
                return false
            }
            fun name(value:Any?)=(value as? Enum<*>)?.name ?: "unknown"
            fun dimensions(value:Any):String =
                (getValue.invoke(value,1) as Int).toString()+"x"+(getValue.invoke(value,2) as Int)
            val registered=registrar.exact(ctor,ROUTE,"xh_download_quality_native_record") { chain->
                val replacement=FeatureFaultGuard.prepare(ROUTE) {
                    if(!dialogCaller())return@prepare null
                    val nativeSource=chain.getArg(0) ?:return@prepare null
                    val original=chain.getArg(1) ?:return@prepare null
                    if(!wrapper.isInstance(nativeSource) || !resolution.isInstance(original))return@prepare null
                    val nativeModel=modelField.get(nativeSource) ?:return@prepare null
                    val list=getInfos.invoke(nativeModel) as? List<*> ?:return@prepare null
                    if(list.isEmpty() || list.size>128)return@prepare null
                    val available=list.filterNotNull().filter { info.isInstance(it) && size.getLong(it)>0L }
                    val choices=available.mapNotNull { getResolution.invoke(it)?.takeIf(resolution::isInstance) }.distinct()
                    val chosen=NativeDownloadSelection.highest(original,choices) { name(it) }
                    val effective=if(enabled())chosen else original
                    val verified=getInfo.invoke(nativeModel,effective)
                    val safe=verified!=null && info.isInstance(verified) &&
                        getResolution.invoke(verified)===effective && size.getLong(verified)>0L &&
                        available.any { getResolution.invoke(it)===effective }
                    LogUtil.info("下载画质: native-dialog requested="+name(original)+" available="+
                        choices.joinToString(",") { name(it) }+" enabled="+enabled()+
                        " selected="+name(if(safe)effective else original)+
                        " verified="+safe+" dimensions="+(if(safe)dimensions(requireNotNull(verified)) else "unknown"))
                    if(!safe || effective===original) {
                        FeatureTrace.route(ROUTE,FeatureTrace.Stage.OBSERVED,"native dialog original retained")
                        return@prepare null
                    }
                    FeatureTrace.route(ROUTE,FeatureTrace.Stage.APPLIED,"native dialog "+name(original)+" -> "+name(effective))
                    arrayOf<Any?>(nativeSource,effective)
                }
                NativeHookRegistrar.proceed(chain,replacement)
            }
            if(registered)LogUtil.info("下载画质: native long-press record constructor registered")
            // Read-only evidence from all implementations, including KMP and
            // paths that do not use the reference constructor.
            for((index,owner) in listOf("VideoDownloadServiceImpl","NativeVideoDownloadServiceImpl",
                "AndroidKmpVideoDownloadServiceImpl").withIndex()) {
                runCatching {
                    val method=load(SERVICE+owner).getDeclaredMethod("checkBeforeDownload",*preflightArgs)
                    require(method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers))
                    registrar.exact(method,ROUTE,"xh_download_quality_preflight_$index") { chain->
                        FeatureFaultGuard.run("download-quality-preflight") {
                            val list=chain.getArg(3) as? List<*> ?:return@run
                            val ranks=list.take(128).mapNotNull { item->
                                if(item==null || item.javaClass!=record)return@mapNotNull null
                                val nativeSource=sourceField.get(item) ?:return@mapNotNull null
                                val nativeModel=modelField.get(nativeSource) ?:return@mapNotNull null
                                val selected=resolutionField.get(item) ?:return@mapNotNull null
                                val candidateInfos=getInfos.invoke(nativeModel) as? List<*> ?:return@mapNotNull null
                                val labels=candidateInfos.take(128).filterNotNull().filter(info::isInstance)
                                    .map { name(getResolution.invoke(it)) }.distinct()
                                name(selected)+":"+labels.joinToString("/")
                            }.groupingBy { it }.eachCount()
                            LogUtil.info("下载画质: preflight="+owner+" tasks="+list.size+" candidates="+ranks)
                        }
                        chain.proceed()
                    }
                }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"preflight "+owner+" "+it.javaClass.simpleName) }
            }
        } catch(e:Exception) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native long-press contract "+e.javaClass.simpleName)
        } catch(e:LinkageError) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native long-press contract "+e.javaClass.simpleName)
        }

        // SDK observation is independent: even when a host contract drifts
        // the actual requested stream remains visible. Never change SDK tasks.
        runCatching {
            val task=load(VIDEO+"download.DownloadVidTask")
            val base=load(VIDEO+"download.DownloadTask")
            val info=load(VIDEO+"model.VideoInfo")
            val resolution=load(VIDEO+"Resolution")
            val requested=task.getMethod("getResolution").apply { require(returnType==resolution) }
            val current=task.getMethod("getCurrentResolution").apply { require(returnType==resolution) }
            val infoRes=info.getMethod("getResolution").apply { require(returnType==resolution) }
            val getValue=info.getMethod("getValueInt",Integer.TYPE).apply { require(returnType==Integer.TYPE) }
            val stream=task.getDeclaredMethod("_downloadUrlInfo",info).apply { require(returnType==java.lang.Boolean.TYPE) }
            fun name(value:Any?)=(value as? Enum<*>)?.name ?: "unknown"
            registrar.exact(stream,ROUTE,"xh_download_quality_sdk_stream") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run("download-quality-sdk-observe") {
                    val owner=chain.thisObject ?:return@run
                    val selected=chain.getArg(0) ?:return@run
                    LogUtil.info("下载画质: sdk stream task="+System.identityHashCode(owner)+
                        " requested="+name(requested.invoke(owner))+" selected="+name(infoRes.invoke(selected))+
                        " dimensions="+getValue.invoke(selected,1)+"x"+getValue.invoke(selected,2)+" accepted="+(result==true))
                }
                result
            }
            val end=base.getDeclaredMethod("downloadEnd").apply { require(returnType==Void.TYPE) }
            val state=base.getMethod("getState").apply { require(returnType==Integer.TYPE) }
            registrar.exact(end,ROUTE,"xh_download_quality_sdk_end") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run("download-quality-sdk-end") {
                    val owner=chain.thisObject?.takeIf(task::isInstance) ?:return@run
                    LogUtil.info("下载画质: sdk end task="+System.identityHashCode(owner)+
                        " requested="+name(requested.invoke(owner))+" current="+name(current.invoke(owner))+
                        " state="+state.invoke(owner))
                }
                result
            }
        }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"SDK download observation "+it.javaClass.simpleName) }
    }
}

/** Preserve native selection unless it is an exact member of the same model. */
internal object NativeDownloadSelection {
    fun <T:Any> highest(original:T,available:List<T>,name:(T)->String):T {
        if(available.none { it===original })return original
        var best=original
        var rank=DownloadQualityPolicy.rank(name(original))
        if(rank<=0)return original
        for(candidate in available) {
            val r=DownloadQualityPolicy.rank(name(candidate))
            if(r>rank) { best=candidate;rank=r }
        }
        return best
    }
}
))
            val detailType=load("com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel")
            val records=taskFactory.declaredMethods.filter { m->
                val p=m.parameterTypes
                p.size==4 && p[0]==detailType && p[2]==String::class.java &&
                    p[3]==java.lang.Long.TYPE && m.returnType==taskType
            }.map { it.parameterTypes[1] }.distinct().mapNotNull { candidate->
                runCatching {
                    val fields=candidate.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
                    require(fields.size==3)
                    val wrapper=fields.single { it.type!=resolution && it.type!=Map::class.java }.type
                    uniqueField(candidate,resolution)
                    uniqueField(candidate,Map::class.java)
                    uniqueField(wrapper,model)
                    candidate.getDeclaredConstructor(wrapper,resolution)
                    candidate.getDeclaredConstructor(wrapper,resolution,Map::class.java)
                    candidate to wrapper
                }.getOrNull()
            }
            val (record,wrapper)=records.single()
            val sourceField=uniqueField(record,wrapper)
            val resolutionField=uniqueField(record,resolution)
            uniqueField(record,Map::class.java)
            val modelField=uniqueField(wrapper,model)
            val ctor=record.getDeclaredConstructor(wrapper,resolution)
            record.getDeclaredConstructor(wrapper,resolution,Map::class.java)
            val getInfos=model.getMethod("getVideoInfoList").apply { require(returnType==List::class.java) }
            val getResolution=info.getMethod("getResolution").apply { require(returnType==resolution) }
            val size=info.getField("mSize").apply { require(type==java.lang.Long.TYPE) }
            val getValue=info.getMethod("getValueInt",Integer.TYPE).apply { require(returnType==Integer.TYPE) }
            val getInfo=model.getMethod("getVideoInfo",resolution).apply { require(returnType==info) }
            val preflightArgs=arrayOf(Context::class.java,String::class.java,load(DETAIL),List::class.java,
                load("kotlin.jvm.functions.Function1"),load("kotlin.jvm.functions.Function2"))
            val preflight=load(SERVICE+"NativeVideoDownloadServiceImpl").getDeclaredMethod("checkBeforeDownload",*preflightArgs)
            require(preflight.returnType==Void.TYPE && !Modifier.isStatic(preflight.modifiers))
            // Validate that the record feeds the native download task factory.
            require(taskFactory.declaredMethods.count { m->
                m.parameterTypes.size==4 && m.parameterTypes[1]==record &&
                    m.returnType==taskType
            }==1)
            val callers=ConcurrentHashMap<String,Boolean>()
            fun dialogCaller():Boolean {
                // Resolve caller by the native dialog instance field and invoke
                // signature, not by the obfuscated lambda class name alone.
                for(frame in Thread.currentThread().stackTrace.take(64)) {
                    if(frame.methodName!="invoke")continue
                    val name=frame.className
                    // Native dialog lambdas can move between obfuscated packages.
                    // Require the actual captured dialog type and Function0 shape.
                    if(!name.startsWith(DIALOG) && !name.matches(Regex("[a-z][a-z0-9]*\\.[A-Za-z0-9_$]+")))continue
                    val matched=callers[name] ?: runCatching {
                        val c=load(name)
                        load("kotlin.jvm.functions.Function0").isAssignableFrom(c) && c.declaredFields.count { field->
                            !Modifier.isStatic(field.modifiers) && field.type.name.startsWith(DIALOG)
                        }==1 && c.declaredMethods.any { method->
                            method.name=="invoke" && method.parameterCount==0 &&
                                method.returnType==Any::class.java && !Modifier.isStatic(method.modifiers)
                        }
                    }.getOrDefault(false).also { if(callers.size<64)callers.putIfAbsent(name,it) }
                    if(matched)return true
                }
                return false
            }
            fun name(value:Any?)=(value as? Enum<*>)?.name ?: "unknown"
            fun dimensions(value:Any):String =
                (getValue.invoke(value,1) as Int).toString()+"x"+(getValue.invoke(value,2) as Int)
            val registered=registrar.exact(ctor,ROUTE,"xh_download_quality_native_record") { chain->
                val replacement=FeatureFaultGuard.prepare(ROUTE) {
                    if(!dialogCaller())return@prepare null
                    val nativeSource=chain.getArg(0) ?:return@prepare null
                    val original=chain.getArg(1) ?:return@prepare null
                    if(!wrapper.isInstance(nativeSource) || !resolution.isInstance(original))return@prepare null
                    val nativeModel=modelField.get(nativeSource) ?:return@prepare null
                    val list=getInfos.invoke(nativeModel) as? List<*> ?:return@prepare null
                    if(list.isEmpty() || list.size>128)return@prepare null
                    val available=list.filterNotNull().filter { info.isInstance(it) && size.getLong(it)>0L }
                    val choices=available.mapNotNull { getResolution.invoke(it)?.takeIf(resolution::isInstance) }.distinct()
                    val chosen=NativeDownloadSelection.highest(original,choices) { name(it) }
                    val effective=if(enabled())chosen else original
                    val verified=getInfo.invoke(nativeModel,effective)
                    val safe=verified!=null && info.isInstance(verified) &&
                        getResolution.invoke(verified)===effective && size.getLong(verified)>0L &&
                        available.any { getResolution.invoke(it)===effective }
                    LogUtil.info("下载画质: native-dialog requested="+name(original)+" available="+
                        choices.joinToString(",") { name(it) }+" enabled="+enabled()+
                        " selected="+name(if(safe)effective else original)+
                        " verified="+safe+" dimensions="+(if(safe)dimensions(requireNotNull(verified)) else "unknown"))
                    if(!safe || effective===original) {
                        FeatureTrace.route(ROUTE,FeatureTrace.Stage.OBSERVED,"native dialog original retained")
                        return@prepare null
                    }
                    FeatureTrace.route(ROUTE,FeatureTrace.Stage.APPLIED,"native dialog "+name(original)+" -> "+name(effective))
                    arrayOf<Any?>(nativeSource,effective)
                }
                NativeHookRegistrar.proceed(chain,replacement)
            }
            if(registered)LogUtil.info("下载画质: native long-press record constructor registered")
            // Read-only evidence from all implementations, including KMP and
            // paths that do not use the reference constructor.
            for((index,owner) in listOf("VideoDownloadServiceImpl","NativeVideoDownloadServiceImpl",
                "AndroidKmpVideoDownloadServiceImpl").withIndex()) {
                runCatching {
                    val method=load(SERVICE+owner).getDeclaredMethod("checkBeforeDownload",*preflightArgs)
                    require(method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers))
                    registrar.exact(method,ROUTE,"xh_download_quality_preflight_$index") { chain->
                        FeatureFaultGuard.run("download-quality-preflight") {
                            val list=chain.getArg(3) as? List<*> ?:return@run
                            val ranks=list.take(128).mapNotNull { item->
                                if(item==null || item.javaClass!=record)return@mapNotNull null
                                val nativeSource=sourceField.get(item) ?:return@mapNotNull null
                                val nativeModel=modelField.get(nativeSource) ?:return@mapNotNull null
                                val selected=resolutionField.get(item) ?:return@mapNotNull null
                                val candidateInfos=getInfos.invoke(nativeModel) as? List<*> ?:return@mapNotNull null
                                val labels=candidateInfos.take(128).filterNotNull().filter(info::isInstance)
                                    .map { name(getResolution.invoke(it)) }.distinct()
                                name(selected)+":"+labels.joinToString("/")
                            }.groupingBy { it }.eachCount()
                            LogUtil.info("下载画质: preflight="+owner+" tasks="+list.size+" candidates="+ranks)
                        }
                        chain.proceed()
                    }
                }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"preflight "+owner+" "+it.javaClass.simpleName) }
            }
        } catch(e:Exception) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native long-press contract "+e.javaClass.simpleName)
        } catch(e:LinkageError) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native long-press contract "+e.javaClass.simpleName)
        }

        // SDK observation is independent: even when a host contract drifts
        // the actual requested stream remains visible. Never change SDK tasks.
        runCatching {
            val task=load(VIDEO+"download.DownloadVidTask")
            val base=load(VIDEO+"download.DownloadTask")
            val info=load(VIDEO+"model.VideoInfo")
            val resolution=load(VIDEO+"Resolution")
            val requested=task.getMethod("getResolution").apply { require(returnType==resolution) }
            val current=task.getMethod("getCurrentResolution").apply { require(returnType==resolution) }
            val infoRes=info.getMethod("getResolution").apply { require(returnType==resolution) }
            val getValue=info.getMethod("getValueInt",Integer.TYPE).apply { require(returnType==Integer.TYPE) }
            val stream=task.getDeclaredMethod("_downloadUrlInfo",info).apply { require(returnType==java.lang.Boolean.TYPE) }
            fun name(value:Any?)=(value as? Enum<*>)?.name ?: "unknown"
            registrar.exact(stream,ROUTE,"xh_download_quality_sdk_stream") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run("download-quality-sdk-observe") {
                    val owner=chain.thisObject ?:return@run
                    val selected=chain.getArg(0) ?:return@run
                    LogUtil.info("下载画质: sdk stream task="+System.identityHashCode(owner)+
                        " requested="+name(requested.invoke(owner))+" selected="+name(infoRes.invoke(selected))+
                        " dimensions="+getValue.invoke(selected,1)+"x"+getValue.invoke(selected,2)+" accepted="+(result==true))
                }
                result
            }
            val end=base.getDeclaredMethod("downloadEnd").apply { require(returnType==Void.TYPE) }
            val state=base.getMethod("getState").apply { require(returnType==Integer.TYPE) }
            registrar.exact(end,ROUTE,"xh_download_quality_sdk_end") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run("download-quality-sdk-end") {
                    val owner=chain.thisObject?.takeIf(task::isInstance) ?:return@run
                    LogUtil.info("下载画质: sdk end task="+System.identityHashCode(owner)+
                        " requested="+name(requested.invoke(owner))+" current="+name(current.invoke(owner))+
                        " state="+state.invoke(owner))
                }
                result
            }
        }.onFailure { FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"SDK download observation "+it.javaClass.simpleName) }
    }
}

/** Preserve native selection unless it is an exact member of the same model. */
internal object NativeDownloadSelection {
    fun <T:Any> highest(original:T,available:List<T>,name:(T)->String):T {
        if(available.none { it===original })return original
        var best=original
        var rank=DownloadQualityPolicy.rank(name(original))
        if(rank<=0)return original
        for(candidate in available) {
            val r=DownloadQualityPolicy.rank(name(candidate))
            if(r>rank) { best=candidate;rank=r }
        }
        return best
    }
}
