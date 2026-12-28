package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** Bounded read-only DEX metadata search. Does not load candidate classes,
 * execute instructions, or enumerate ART internals. Standard DEX only. */
internal object DexSignatureIndex {
    data class Shape(val name:String,val parent:String,val fields:List<String>)
    data class Popup(val owner:String,val show:String,val alternate:String,val clicked:String,val provider:String) {
        fun encode()=listOf(owner,show,alternate,clicked,provider).joinToString("|")
        companion object {
            fun decode(value:String):Popup? {
                val p=value.split('|')
                if(p.size!=5 || p.any { it.isBlank() || it.length>512 })return null
                return Popup(p[0],p[1],p[2],p[3],p[4])
            }
        }
    }
    data class QualitySelector(val owner:String,val play:String,val preload:String) {
        fun encode()=listOf(owner,play,preload).joinToString("|")
        companion object {
            fun decode(value:String):QualitySelector? {
                val p=value.split('|')
                return if(p.size==3 && p.all { it.isNotBlank() && it.length<=512 })QualitySelector(p[0],p[1],p[2]) else null
            }
        }
    }
    data class PreparePath(val method:String,val parameters:List<String>) {
        fun encode()=method+"="+parameters.joinToString(",")
        companion object {
            fun decode(s:String):PreparePath? {
                val p=s.split('=');if(p.size!=2 || p.any { it.isBlank() || it.length>2048 })return null
                val args=p[1].split(',');if(args.size !in 1..12)return null
                return PreparePath(p[0],args)
            }
        }
    }
    data class QualityController(val owner:String,val field:String,val model:String,val paths:List<PreparePath>,
        val selectorOwner:String,val selector:String) {
        fun encode()=listOf(owner,field,model,paths.joinToString("~") { it.encode() },selectorOwner,selector).joinToString("|")
        companion object {
            fun decode(value:String):QualityController? {
                val p=value.split('|')
                if(p.size!=6 || p.any { it.isBlank() || it.length>8192 })return null
                val raw=p[3].split('~')
                val paths=raw.mapNotNull(PreparePath::decode)
                if(paths.size!=raw.size || paths.size !in 1..4 || paths.distinct().size!=paths.size)return null
                return QualityController(p[0],p[1],p[2],paths,p[4],p[5])
            }
        }
    }
    private class Reader(private val bytes:ByteArray) {
        private fun u8(o:Int):Int=bytes[o].toInt() and 255
        private fun u16(o:Int):Int=u8(o) or (u8(o+1) shl 8)
        private fun u32(o:Int):Int=u16(o) or (u16(o+2) shl 16)
        private fun range(offset:Int,count:Int,width:Int) {
            require(offset>=0 && count>=0 && offset.toLong()+count.toLong()*width<=bytes.size)
        }
        private val strings=u32(56);private val stringOff=u32(60)
        private val types=u32(64);private val typeOff=u32(68)
        private val protos=u32(72);private val protoOff=u32(76)
        private val fields=u32(80);private val fieldOff=u32(84)
        private val methods=u32(88);private val methodOff=u32(92)
        private val classes=u32(96);private val classOff=u32(100)
        init {
            require(bytes.size>=112 && u8(0)==100 && u8(1)==101 && u8(2)==120 && u8(3)==10)
            require(u32(32)==bytes.size && u32(36)==112 && u32(40)==0x12345678)
            range(stringOff,strings,4);range(typeOff,types,4);range(protoOff,protos,12)
            range(fieldOff,fields,8);range(methodOff,methods,8);range(classOff,classes,32)
        }
        private class Cursor(var at:Int)
        private fun leb(c:Cursor):Int {
            var value=0
            repeat(5) { i->
                val b=u8(c.at++)
                if(i==4)require(b and 0xF0==0)
                value=value or ((b and 127) shl (7*i))
                if(b and 128==0)return value
            }
            error("invalid uleb128")
        }
        // Each DEX has one reader. Cache offsets lazily; cap object caches
        // to avoid retaining a decoded copy of large string tables.
        private val offsets=IntArray(strings) { -1 }
        private val descriptors=HashMap<Int,String>()
        private val prototypes=HashMap<Int,Pair<String,List<String>>>()
        private fun stringStart(i:Int):Int {
            require(i in 0 until strings)
            if(offsets[i]>=0)return offsets[i]
            val c=Cursor(u32(stringOff+4*i));leb(c)
            offsets[i]=c.at
            return c.at
        }
        private fun equalString(i:Int,value:String):Boolean {
            val start=stringStart(i)
            var at=start
            for(c in value) {
                val n=c.code
                when {
                    n in 1..127->if(at>=bytes.size || u8(at++)!=n)return false
                    n<=0x7ff-> {
                        if(at.toLong()+2>bytes.size || u8(at++)!=(0xc0 or (n shr 6)) ||
                            u8(at++)!=(0x80 or (n and 63)))return false
                    }
                    else-> {
                        if(at.toLong()+3>bytes.size || u8(at++)!=(0xe0 or (n shr 12)) ||
                            u8(at++)!=(0x80 or ((n shr 6) and 63)) || u8(at++)!=(0x80 or (n and 63)))return false
                    }
                }
            }
            return at<bytes.size && u8(at)==0
        }
        private val stringMatches=HashMap<String,Int?>()
        private val typeMatches=HashMap<String,Int?>()
        private fun findStrings(values:List<String>):List<Int> {
            val missing=values.distinct().filterNot { stringMatches.containsKey(it) }.toMutableSet()
            if(missing.isNotEmpty()) {
                val byFirst=missing.groupBy {
                    val n=it.firstOrNull()?.code
                    when { n==null->0;n in 1..127->n;n<=0x7ff->0xc0 or (n shr 6);else->0xe0 or (n shr 12) }
                }
                for(i in 0 until strings) {
                    if(missing.isEmpty())break
                    val first=u8(stringStart(i))
                    for(value in byFirst[first].orEmpty()) {
                        if(value in missing && equalString(i,value)) {
                            stringMatches[value]=i
                            missing.remove(value)
                        }
                    }
                }
                for(value in missing)stringMatches[value]=null
            }
            return values.mapNotNull { stringMatches[it] }
        }
        private fun findString(value:String):Int?=findStrings(listOf(value)).singleOrNull()
        private fun findType(value:String):Int? {
            if(typeMatches.containsKey(value))return typeMatches[value]
            return (0 until types).firstOrNull { equalString(u32(typeOff+4*it),value) }
                .also { typeMatches[value]=it }
        }
        // One compact index per Reader, shared by the inventory queries.
        // Do not retain decoded copies of the entire DEX method table.
        private class MethodIndex(val heads:IntArray,val next:IntArray,val names:Map<Int,List<Int>>)
        private val methodIndex by lazy {
            val heads=IntArray(protos) { -1 }
            val next=IntArray(methods) { -1 }
            val watched=findStrings(listOf("onDoubleTap","onDoubleTapEvent","setPlaySpeed","selectVideoInfoToPlay")).toSet()
            val names=HashMap<Int,MutableList<Int>>()
            for(i in methods-1 downTo 0) {
                val off=methodOff+8*i
                val p=u16(off+2)
                require(p in heads.indices)
                next[i]=heads[p];heads[p]=i
                val n=u32(off+4)
                if(n in watched)names.getOrPut(n) { ArrayList() }.add(i)
            }
            MethodIndex(heads,next,names.mapValues { it.value.asReversed() })
        }
        private fun methodsForProtos(ids:Collection<Int>):Sequence<Int> = sequence {
            val idx=methodIndex
            for(p in ids) {
                require(p in idx.heads.indices)
                var i=idx.heads[p]
                while(i>=0) { yield(i);i=idx.next[i] }
            }
        }
        private fun methodsNamed(id:Int):Sequence<Int> {
            val known=methodIndex.names[id]
            return known?.asSequence() ?: (0 until methods).asSequence().filter { u32(methodOff+8*it+4)==id }
        }
        private val classOffsets by lazy {
            IntArray(types) { -1 }.also { offsets->
                for(i in 0 until classes) {
                    val off=classOff+32*i;val owner=u32(off)
                    require(owner in offsets.indices && offsets[owner]==-1)
                    offsets[owner]=off
                }
            }
        }
        private fun classesFor(owners:Collection<Int>):List<Int> =
            owners.mapNotNull { classOffsets.getOrNull(it)?.takeIf { off->off>=0 } }.sorted()
        private data class Declaration(val index:Int,val access:Int,val code:Int)
        private data class Members(val instanceFields:List<Int>,val declarations:List<Declaration>)
        private val memberCache=object:LinkedHashMap<Int,Members>(32,.75f,true) {
            override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Int,Members>)=size>64
        }
        /** The same class_data_item may be used by several semantic queries.
         * Keep only small, bounded decoded declarations for this DEX reader. */
        private fun classMembers(data:Int):Members {
            memberCache[data]?.let { return it }
            val c=Cursor(data)
            val counts=IntArray(4) { leb(c) }
            require(counts.all { it in 0..65535 })
            val instance=ArrayList<Int>(counts[1])
            for(k in 0..1) {
                var index=0
                repeat(counts[k]) {
                    index+=leb(c);leb(c);require(index in 0 until fields)
                    if(k==1)instance.add(index)
                }
            }
            val declared=ArrayList<Declaration>(counts[2]+counts[3])
            for(k in 2..3) {
                var index=0
                repeat(counts[k]) {
                    index+=leb(c);val access=leb(c);val code=leb(c)
                    require(index in 0 until methods)
                    declared.add(Declaration(index,access,code))
                }
            }
            return Members(instance,declared).also {
                if(instance.size+declared.size<=512)memberCache[data]=it
            }
        }
        private fun ascii(i:Int):String {
            val start=stringStart(i)
            var end=start
            while(end<bytes.size && end-start<=2048 && u8(end)!=0)end++
            require(end<bytes.size && end-start<=2048)
            return String(bytes,start,end-start,Charsets.UTF_8)
        }
        private fun descriptor(i:Int):String {
            require(i in 0 until types)
            descriptors[i]?.let { return it }
            val value=ascii(u32(typeOff+4*i))
            if(descriptors.size<8192)descriptors[i]=value
            return value
        }
        /** Find direct and inherited interface implementers without loading host classes. */
        // Match native request preparation and ordered cursor readers by call flow, not symbol names.
        fun feedPorts():List<String> {
            val agency="Lcom/dragon/read/component/shortvideo/impl/feedtab/FeedTabDataStrategyAgency;"
            val list="Ljava/util/List;"
            val str="Ljava/lang/String;"
            val out=mutableListOf<String>()
            fun calls(d:Declaration):List<Call> {
                val found=mutableListOf<Call>()
                if(!walkCode(d.code) { at,_,op -> invokeOperand(at,op)?.let { found.add(it) } })return emptyList()
                return found
            }
            val off=findType(agency)?.let { classesFor(listOf(it)).singleOrNull() }
            if(off!=null) {
                val seq=linkedSetOf<String>()
                val sizes=linkedSetOf<String>()
                val finish=linkedSetOf<String>()
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.code<=0 || d.access and 8!=0)continue
                    val method=call(d.index)
                    if(method.result=="I" && method.args.isEmpty() && calls(d).any {
                        it.name=="getDataListSize" && it.args.isEmpty() && it.result=="I"
                    })sizes.add(method.name)
                    if(method.result!="V")continue
                    if(method.args==LiveFeedRoutes.roles.single { it.id=="liveRefreshData" }.descriptors) {
                        calls(d).filter { it.owner==agency && it.args==listOf("Z") && it.result=="V" }
                            .mapTo(finish) { it.name }
                    }
                    if(method.args!=listOf("I"))continue
                    for(w in calls(d).windowed(5)) {
                        if(w[0].owner!=agency || w[0].result!="V" || w[0].args.isNotEmpty())continue
                        if(!w.subList(1,4).all { it.owner==agency && it.args.isEmpty() && it.result==str })continue
                        if(w.last().result!="V" || w.last().args!=listOf(str,str,str))continue
                        if(w.subList(1,4).map { it.name }.distinct().size==3)seq.add(w.joinToString("|") { it.name })
                    }
                }
                if(seq.size==1 && sizes.size==1 && finish.size==1)
                    out.add("refill|"+seq.single()+"|"+sizes.single()+"|"+finish.single())
            }
            if(findString("dispatchDataUpdate")!=null && findString("supportData")!=null) {
                for(i in 0 until classes) {
                    val at=classOff+32*i
                    val owner=descriptor(u32(at))
                    if(!owner.startsWith("Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/"))continue
                    for(d in declaredMembers(at)?.declarations.orEmpty()) {
                        if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)continue
                        val m=call(d.index)
                        if(m.result!="V")continue
                        val kind=when(m.args) {
                            listOf(list)->"append"
                            listOf("I",list,"Z")->"indexed"
                            listOf("I",list)->"replace"
                            else->continue
                        }
                        val uses=calls(d)
                        val dispatch=uses.any { it.name=="dispatchDataUpdate" && it.result=="V" && it.args==listOf(list,"Z","Z","Z") }
                        val support=uses.any { it.name=="supportData" && it.result=="Z" && it.args==listOf("Ljava/lang/Class;") }
                        if(dispatch || (kind=="indexed" && support))
                            out.add("adapter|"+javaName(owner)+"|"+(if(!dispatch)"support" else kind)+"|"+m.name)
                    }
                }
            }
            return out
        }
        fun promotionStates():List<String> {
            val status="Lcom/dragon/community/base/sdk/load/KmpCSSLoadStatus;"
            val bar="Lcom/dragon/read/saas/ugc/model/UgcScrollBarV2;"
            if(findType(status)==null || findType(bar)==null)return emptyList()
            val result=linkedSetOf<String>()
            for(i in 0 until classes) {
                val off=classOff+32*i
                val owner=descriptor(u32(off))
                if(!owner.startsWith("Lcom/dragon/community/kmp_video_comment/"))continue
                val data=u32(off+24)
                if(data==0)continue
                for(d in classMembers(data).declarations) {
                    if(d.code<=0 || d.access and 0x10000==0)continue
                    val c=call(d.index)
                    if(c.name=="<init>" && c.args.size in setOf(12,14) &&
                        c.args.take(3)==listOf(status,status,"Z") && c.args[4]==bar &&
                        (c.args.size==12 || c.args[6]==bar))result.add(javaName(owner))
                }
            }
            return result.toList()
        }
        fun implementationsOf(interfaceDescriptor:String):List<String> {
            val api=findType(interfaceDescriptor) ?: return emptyList()
            val edges=HashMap<Int,Int>()
            val direct=HashSet<Int>()
            for(i in 0 until classes) {
                val off=classOff+32*i
                val owner=u32(off)
                val parent=u32(off+8)
                edges[owner]=parent
                val listOff=u32(off+12)
                if(listOff==0)continue
                range(listOff,1,4)
                val count=u32(listOff)
                require(count in 0..1024)
                range(listOff+4,count,2)
                if((0 until count).any { u16(listOff+4+it*2)==api })direct.add(owner)
            }
            val found=linkedSetOf<String>()
            for(owner in edges.keys) {
                var current=owner
                val visited=HashSet<Int>()
                var depth=0
                while(depth++<24 && visited.add(current)) {
                    if(current in direct) {
                        val name=javaName(descriptor(owner))
                        if(name.length in 3..256)found.add(name)
                        break
                    }
                    current=edges[current] ?: break
                }
                if(found.size>=128)break
            }
            return found.toList()
        }
        private fun javaName(desc:String)=desc.removePrefix("L").removeSuffix(";").replace('/','.')
        private fun proto(index:Int):Pair<String,List<String>> {
            require(index in 0 until protos)
            prototypes[index]?.let { return it }
            val off=protoOff+12*index
            val at=u32(off+8)
            val args=if(at==0)emptyList() else {
                range(at,1,4);val n=u32(at);require(n in 0..255)
                range(at+4,n,2);List(n) { descriptor(u16(at+4+2*it)) }
            }
            val result=descriptor(u32(off+4)) to args
            if(prototypes.size<8192)prototypes[index]=result
            return result
        }
        private data class Call(val owner:String,val name:String,val result:String,val args:List<String>)
        private fun call(index:Int):Call {
            require(index in 0 until methods)
            val o=methodOff+index*8
            val (ret,args)=proto(u16(o+2))
            return Call(descriptor(u16(o)),ascii(u32(o+4)),ret,args)
        }
        // One validated instruction decoder for all three evidence collectors.
        private val opcodeWidths=IntArray(256) { op->
            when {
                op==0x18->5
                op in 0xfa..0xfb->4
                op in setOf(3,6,9,0x14,0x17,0x1b,0x24,0x25,0x26,0x2a,0x2b,0x2c,0xfc,0xfd) ||
                    op in 0x6e..0x72 || op in 0x74..0x78->3
                op in setOf(2,5,8,0x13,0x15,0x16,0x19,0x1a,0x1c,0x1f,0x20,0x22,0x23,0x29,0xfe,0xff) ||
                    op in 0x2d..0x3d || op in 0x44..0x6d || op in 0x90..0xaf || op in 0xd0..0xe2->2
                op in 0x3e..0x43 || op==0x73 || op in 0x79..0x7a || op in 0xe3..0xf9->0
                else->1
            }
        }
        private fun instructionWidth(word:Int,at:Int,size:Int,end:Int):Int? {
            val width=when(word) {
                0x100->{require(at.toLong()+4<=end);4+2*u16(at+2)}
                0x200->{require(at.toLong()+4<=end);2+4*u16(at+2)}
                0x300->{
                    require(at.toLong()+8<=end)
                    val n=u16(at+2).toLong()*u32(at+4)
                    require(n in 0..(2L*size));4+((n+1)/2).toInt()
                }
                else->opcodeWidths[word and 255].takeIf { it!=0 } ?: return null
            }
            require(width>0 && at.toLong()+width*2L<=end)
            return width
        }
        /** All semantic collectors share one bounded code-item walker.
         * The visitor may reject a candidate; malformed instructions never
         * become positive evidence. No instruction objects are allocated. */
        private inline fun walkCode(code:Int,maxUnits:Int=65536,visit:(Int,Int,Int)->Unit):Boolean {
            range(code,1,16)
            val size=u32(code+12);require(size in 1..maxUnits)
            range(code+16,size,2)
            val end=code+16+size*2
            var at=code+16
            while(at<end) {
                val word=u16(at)
                val width=instructionWidth(word,at,size,end) ?: return false
                visit(at,word,word and 255)
                at+=width*2
            }
            return at==end
        }
        private fun stringOperand(at:Int,op:Int):Int?=when(op) {
            0x1a->u16(at+2)
            0x1b->u32(at+2)
            else->null
        }
        private fun invokeOperand(at:Int,op:Int):Call? =
            if(op in 0x6e..0x72 || op in 0x74..0x78)call(u16(at+2)) else null
        private data class FieldUse(val owner:String,val type:String,val name:String,val op:Int)
        private fun fieldUse(index:Int,op:Int):FieldUse {
            require(index in 0 until fields)
            val off=fieldOff+8*index
            return FieldUse(descriptor(u16(off)),descriptor(u16(off+2)),ascii(u32(off+4)),op)
        }
        /** Resolve the native play-icon lookup, not its localized description.
         * Require the player holder lookup, sibling VIDEO_VIEW_TAG branch, and
         * a constant ID passed directly to findViewById in the play_icon branch. */
        fun pauseIcons():List<Int> {
            val play=findString("play_icon") ?:return emptyList()
            val video=findString("video_view") ?:return emptyList()
            val tag=findString("VIDEO_VIEW_TAG") ?:return emptyList()
            val owners=listOf("SeriesBookMallTabFragment","ShortSeriesSingleFragment")
            val found=linkedSetOf<Int>()
            for(owner in owners) {
                val off=declaredAt("Lcom/dragon/read/component/shortvideo/impl/v2/"+owner+";") ?:continue
                val candidates=linkedSetOf<Int>()
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.code<=0 || d.access and (0x8 or 0x400 or 0x1000 or 0x40)!=0)continue
                    val m=call(d.index)
                    if(m.result!="Ljava/lang/Object;" || m.args!=listOf("Ljava/lang/String;"))continue
                    var branch=false
                    var equality=false
                    var holder=false
                    var constAt=-1
                    var constReg=-1
                    var constant=0
                    var videoMarker=false
                    var tagMarker=false
                    var tagLookup=false
                    val ids=linkedSetOf<Int>()
                    val ok=walkCode(d.code,8192) { at,word,op->
                        stringOperand(at,op)?.let { index->
                            if(index==video)videoMarker=true
                            if(index==tag)tagMarker=true
                            branch=index==play
                            equality=false;holder=false
                        }
                        if(branch && op==0x54) {
                            val f=fieldUse(u16(at+2),op)
                            if(f.owner=="Landroidx/recyclerview/widget/RecyclerView\$ViewHolder;" &&
                                f.name=="itemView" && f.type=="Landroid/view/View;")holder=true
                        }
                        if(branch && op==0x14) { constAt=at;constReg=word ushr 8;constant=u32(at+2) }
                        invokeOperand(at,op)?.let { invoke->
                            if(invoke.owner=="Landroid/view/View;" && invoke.name=="findViewWithTag" &&
                                invoke.args==listOf("Ljava/lang/Object;") && tagMarker)tagLookup=true
                            if(branch && invoke.owner=="Ljava/lang/String;" && invoke.name=="equals" &&
                                invoke.args==listOf("Ljava/lang/Object;"))equality=true
                            if(branch && equality && holder && at==constAt+6 && constant>0 &&
                                invoke.owner=="Landroid/view/View;" && invoke.name=="findViewById" &&
                                invoke.args==listOf("I") && invoke.result=="Landroid/view/View;") {
                                val arg=when(op) {
                                    0x6e->if(word ushr 12==2)(u16(at+4) ushr 4) and 15 else -1
                                    0x74->if(word ushr 8==2)u16(at+4)+1 else -1
                                    else->-1
                                }
                                if(arg==constReg)ids.add(constant)
                            }
                        }
                    }
                    if(ok && videoMarker && tagMarker && tagLookup)ids.singleOrNull()?.let(candidates::add)
                }
                if(candidates.size>1)return emptyList()
                found.addAll(candidates)
            }
            return found.toList()
        }
        /** Find the Compose catalogue render function by its Kotlin trace marker,
         * exact render signature and the model constructor parameter-to-field stores.
         * No field names or resource numbers are pinned to an APK version. */
        /** Two native View catalogue binders coexist with Compose in 74732.
         * Resolve the actual heading receiver from its DEX write, not text. */
        fun nativeTextCatalog(handler:Boolean):List<NativeTextCatalogEpisode.Match> {
            val detail="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoDetailModel;"
            val album="Lcom/dragon/read/component/shortvideo/data/ugc/AlbumDetailModel;"
            val text="Landroid/widget/TextView;"
            val setText=Call(text,"setText","V",listOf("Ljava/lang/CharSequence;"))
            val protos=(0 until this.protos).filter { i->
                val (ret,args)=proto(i)
                ret=="V" && if(handler)args.size==3 && args[0]=="I" && args[1].startsWith("L") && args[2]=="Z"
                else args.size==1 && args[0].startsWith("L")
            }
            // Provider interface is identified by its native album/detail API.
            // Restrict scanning to DEX methods calling the provider getters.
            val providers=linkedSetOf<String>()
            val albumProtos=(0 until this.protos).filter { proto(it)==(album to emptyList<String>()) }
            val detailProtos=(0 until this.protos).filter { proto(it)==(detail to emptyList<String>()) }
            val albumOwners=methodsForProtos(albumProtos).map { call(it).owner }.toSet()
            providers.addAll(methodsForProtos(detailProtos).map { call(it).owner }.filter { it in albumOwners })
            if(providers.isEmpty())return emptyList()
            val out=linkedSetOf<NativeTextCatalogEpisode.Match>()
            for(index in methodsForProtos(protos)) {
                val m=call(index)
                val provider=m.args[if(handler)1 else 0]
                if(provider !in providers)continue
                val off=declaredAt(m.owner) ?:continue
                if(!handler && !declaresParent(off,"Landroid/widget/FrameLayout;"))continue
                val method=declaredMembers(off)?.declarations?.singleOrNull {
                    it.index==index && it.code>0 && it.access and (8 or 0x400 or 0x1000 or 0x40)==0
                } ?:continue
                if(u32(method.code+12) !in 1..2500)continue
                val body=swipeCode(method.code) ?:continue
                val ag=body.calls.filter { it.owner==provider && it.args.isEmpty() && it.result==album }.distinct().singleOrNull() ?:continue
                val dg=body.calls.filter { it.owner==provider && it.args.isEmpty() && it.result==detail }.distinct().singleOrNull() ?:continue
                if(setText !in body.calls || body.fields.none { it.owner==album && it.name=="episodeEntranceText" } ||
                    !body.fields.any { it.owner==detail && it.name=="episodesStatus" } ||
                    !body.fields.any { it.owner==detail && it.name=="episodeCnt" })continue
                val reads=body.fields.filter { it.op==0x54 && it.type==text }.distinct()
                if(reads.size!=2 || reads.map { it.owner }.distinct().size!=1)continue
                val headingOwner=reads.first().owner
                val titles=linkedSetOf<FieldUse>()
                var seenDetail=false
                var titleDone=false
                var titleHelper:Call?=null
                var titleField:FieldUse?=null
                var titleReg=-1
                var resultReg=-1
                var phase=0
                if(!handler) {
                    titleHelper=body.calls.filter { it.owner==m.owner && it.result=="Ljava/lang/String;" && it.args==listOf(detail) }.distinct().singleOrNull() ?:continue
                    if(headingOwner!=m.owner)continue
                }
                if(!walkCode(method.code,2500) { at,word,op->
                    val invoke=invokeOperand(at,op)
                    if(handler) {
                        if(invoke==dg)seenDetail=true
                        if(seenDetail && !titleDone) {
                            if(op==0x54) {
                                val f=fieldUse(u16(at+2),op)
                                if(f.owner==headingOwner && f.type==text) {
                                    titleField=f;titleReg=(word ushr 8) and 15
                                }
                            }
                            if(invoke==setText) {
                                if(op==0x6e && titleReg==(u16(at+4) and 15))titleField?.let(titles::add)
                                titleDone=true
                            }
                        }
                    } else {
                        // iget TextView -> invoke native title helper ->
                        // move-result-object -> setText on precisely that receiver.
                        if(op==0x54) {
                            val f=fieldUse(u16(at+2),op)
                            if(f.owner==headingOwner && f.type==text) {
                                titleField=f;titleReg=(word ushr 8) and 15;phase=1
                            } else phase=0
                        } else if(phase==1 && invoke==titleHelper)phase=2
                        else if(phase==2 && op==0x0c) { resultReg=word ushr 8;phase=3 }
                        else if(phase==3 && invoke==setText && op==0x6e &&
                            (u16(at+4) and 15)==titleReg && ((u16(at+4) ushr 4) and 15)==resultReg) {
                            titleField?.let(titles::add);phase=0
                        } else phase=0
                    }
                })continue
                val title=titles.singleOrNull() ?:continue
                val detailField=reads.single { it.name!=title.name }
                if(!handler) {
                    val providerField=body.fields.filter { it.owner==m.owner && it.type==provider && it.op==0x5b }.distinct().singleOrNull() ?:continue
                    out.add(NativeTextCatalogEpisode.Match(false,javaName(m.owner),m.name,javaName(provider),ag.name,dg.name,
                        "-", "-", "-",javaName(headingOwner),title.name,detailField.name,providerField.name))
                } else {
                    val nested=body.fields.filter { it.type==headingOwner && it.op==0x54 }.distinct().singleOrNull() ?:continue
                    val holder=body.calls.filter { it.owner==m.owner && it.args.isEmpty() && it.result==nested.owner }.distinct().singleOrNull() ?:continue
                    val providerField=body.fields.filter { it.owner==nested.owner && it.type==provider && it.op==0x5b }.distinct().singleOrNull() ?:continue
                    // The holder accessor must be backed by the host View, not a new object.
                    val holderMethod=declaredMembers(off)?.declarations?.singleOrNull { call(it.index)==holder && it.code>0 } ?:continue
                    val holderBody=swipeCode(holderMethod.code) ?:continue
                    if(holderBody.fields.none { it.type=="Landroid/view/View;" && it.op==0x54 })continue
                    out.add(NativeTextCatalogEpisode.Match(true,javaName(m.owner),m.name,javaName(provider),ag.name,dg.name,
                        holder.name,javaName(nested.owner),nested.name,javaName(headingOwner),title.name,detailField.name,providerField.name))
                }
                require(out.size<=8)
            }
            return out.toList()
        }
        fun nativeCatalogEpisode():List<NativeCatalogEpisode.Match> {
            val owner="L"+NativeCatalogEpisode.OWNER.replace('.','/')+";"
            val album="Lcom/dragon/read/component/shortvideo/data/ugc/AlbumDetailModel;"
            val detail="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoDetailModel;"
            val data="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val off=declaredAt(owner) ?:return emptyList()
            val methods=declaredMembers(off)?.declarations.orEmpty().filter { it.code>0 && it.access and (8 or 0x400 or 0x1000 or 0x40)==0 }
                .mapNotNull { m->swipeCode(m.code)?.let { call(m.index) to it } }
            fun getter(c:Call)=ComposeRuntimeRoles.runtimeDescriptor(c.owner) && c.name=="getValue" &&
                c.result=="Ljava/lang/Object;" && c.args.isEmpty()
            fun setter(c:Call)=ComposeRuntimeRoles.runtimeDescriptor(c.owner) && c.name=="setValue" &&
                c.result=="V" && c.args==listOf("Ljava/lang/Object;")
            val composer=methods.map { it.first }.filter { it.result=="V" && it.args.size==2 &&
                ComposeRuntimeRoles.runtimeDescriptor(it.args[0]) && it.args[1]=="I" }.map { it.args[0] }.distinct().singleOrNull()
                ?:return emptyList()
            val suffix=listOf("Lkotlin/jvm/functions/Function0;","Landroidx/compose/ui/Modifier;",composer,"I","I")
            val full=listOf("Z","Z","Z","Z","Z","Ljava/lang/String;","Ljava/lang/String;","I","I","Z","Z")
            val default=listOf("Z","Z","Z","Z","Ljava/lang/String;","Ljava/lang/String;","I","I","Z","Z")
            val output=linkedSetOf<NativeCatalogEpisode.Match>()
            for((bind,body) in methods) {
                if(bind.result!="V" || bind.args.size!=1 || !bind.args[0].startsWith("L") || body.calls.none(::setter))continue
                val provider=bind.args.single()
                val providerField=body.fields.filter { it.owner==owner && it.type==provider && it.op==0x5b }.distinct().singleOrNull() ?:continue
                val stateField=body.fields.filter { it.owner==owner && ComposeRuntimeRoles.runtimeDescriptor(it.type) && it.op==0x54 }.distinct().singleOrNull() ?:continue
                val albumGetter=body.calls.filter { it.owner==provider && it.result==album && it.args.isEmpty() }.distinct().singleOrNull() ?:continue
                val detailGetter=body.calls.filter { it.owner==provider && it.result==detail && it.args.isEmpty() }.distinct().singleOrNull() ?:continue
                val sourceGetter=body.calls.filter { it.owner==provider && it.name=="getDataProvider" && it.args.isEmpty() && it.result.startsWith("L") }.distinct().singleOrNull() ?:continue
                val videoGetter=body.calls.filter { it.owner==sourceGetter.result && it.result==data && it.args.isEmpty() }.distinct().singleOrNull() ?:continue
                val models=body.calls.filter { ctor->ctor.name=="<init>" && ctor.result=="V" && ctor.args.size==12 &&
                    (ctor.args.take(11)==full || (ctor.args.take(10)==default && ctor.args.last()=="I")) }.map { it.owner }.distinct()
                val model=models.singleOrNull() ?:continue
                // The exact same state feeds the independently verified
                // Compose catalogue renderer; never guess by field order.
                if(methods.none { (m,code)->m.result=="V" && m.args==listOf(composer,"I") &&
                    stateField in code.fields && code.calls.any(::getter) && code.calls.any { it.result=="V" && it.args==listOf(model)+suffix } })continue
                output.add(NativeCatalogEpisode.Match(bind.name,javaName(provider),providerField.name,stateField.name,
                    javaName(model),albumGetter.name,detailGetter.name,sourceGetter.name,javaName(sourceGetter.result),videoGetter.name))
            }
            return output.toList()
        }
        fun composeCatalogs():List<NativeComposeCatalog.Match> {
            val marker="com.dragon.read.kmp.playerui.bottomview.KmpShortSeriesCatalogScreen ("
            val markers=(0 until strings).filter { i->
                val start=stringStart(i)
                start.toLong()+marker.length<bytes.size && marker.indices.all { u8(start+it)==marker[it].code }
            }.toSet()
            val ids=(0 until protos).filter { i->
                val (ret,args)=proto(i)
                ret=="V" && args.size==6 && args[1]=="Lkotlin/jvm/functions/Function0;" &&
                    args[2]=="Landroidx/compose/ui/Modifier;" && ComposeRuntimeRoles.runtimeDescriptor(args[3]) &&
                    args.takeLast(2)==listOf("I","I")
            }
            val result=linkedSetOf<NativeComposeCatalog.Match>()
            for(index in methodsForProtos(ids)) {
                val m=call(index)
                val owner=declaredAt(m.owner) ?:continue
                val d=declaredMembers(owner)?.declarations?.singleOrNull { it.index==index && it.code>0 && it.access and 8!=0 } ?:continue
                var trace=false;var compose=false
                if(!walkCode(d.code,8192) { at,_,op->
                    if(stringOperand(at,op) in markers)trace=true
                    invokeOperand(at,op)?.let {
                        if(it.owner==m.args[3] && it.args==listOf("I") &&
                            ComposeRuntimeRoles.runtimeDescriptor(it.result))compose=true
                    }
                } || !compose)continue
                // For stripped Compose tracing, the separate native catalogue
                // bind evidence must prove this exact render model before publication.
                val model=m.args[0]
                val modelOff=declaredAt(model) ?:continue
                val members=declaredMembers(modelOff) ?:continue
                val args=listOf("Z","Z","Z","Z","Z","Ljava/lang/String;","Ljava/lang/String;","I","I","Z","Z")
                val ctor=members.declarations.singleOrNull { item->
                    val sig=call(item.index)
                    sig.name=="<init>" && sig.result=="V" && sig.args.size==12 && sig.args.take(11)==args && item.code>0
                } ?:continue
                val ctorArgs=call(ctor.index).args
                val first=u16(ctor.code)-u16(ctor.code+2)
                if(first<0 || first+12>15)continue
                val fields= arrayOfNulls<String>(12)
                val valid=walkCode(ctor.code,1024) { at,word,op->
                    if(op in setOf(0x59,0x5b,0x5c)) {
                        val dest=(word ushr 12) and 15
                        val src=(word ushr 8) and 15
                        val pos=src-first-1
                        val field=fieldUse(u16(at+2),op)
                        if(dest==first && pos in fields.indices && field.owner==model && field.type==ctorArgs[pos])
                            fields[pos]=field.name
                    }
                }
                if(!valid || fields.any { it==null } || fields.filterNotNull().distinct().size!=12 || members.instanceFields.size!=12)continue
                result.add(NativeComposeCatalog.Match(javaName(m.owner),m.name,javaName(model),fields.filterNotNull()))
                require(result.size<=8)
            }
            return result.toList()
        }
        /** Legacy receivers directly compare the native event literal.
         * The new stable delegate is resolved separately by its typed API. */
        // Presentation-only aggregate, as used by the related native app.
        // Require all internal DEX markers and the exact host owner.
        /** Native tab factory candidate: exact stable parameter types and native
         * main-page owner. The live return object must also prove its role. */
        fun landscapeCapabilities():List<NativeLandscapeCapability.Match> {
            val model="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val setterName=findString("setFullScreenButtonVisible") ?:return emptyList()
            val getterName=findString("getEnterEpisodeButton") ?:return emptyList()
            val markers=findStrings(listOf("LandVideoUtil","isSupportShowLandIcon isShowLandBtn close")).toSet()
            if(markers.size!=2)return emptyList()
            val setters=methodsNamed(setterName).map(::call).filter { it.args==listOf("Z") && it.result=="V" }.map { it.owner }.toSet()
            val getters=methodsNamed(getterName).map(::call).filter { it.args.isEmpty() && it.result=="Landroid/widget/TextView;" }.map { it.owner }.toSet()
            val out=linkedSetOf<NativeLandscapeCapability.Match>()
            for(owner in setters intersect getters) {
                val off=declaredAt(owner) ?:continue
                if(!declaresParent(off,"Landroid/widget/LinearLayout;"))continue
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)continue
                    val m=call(d.index)
                    if(m.result!="V" || m.args!=listOf(model) || u32(d.code+12) !in 1..12000)continue
                    val read=linkedSetOf<String>();val seen=linkedSetOf<Int>();var decisions=0
                    val ok=walkCode(d.code,12000) { at,_,op->
                        stringOperand(at,op)?.let { if(it in markers)seen.add(it) }
                        invokeOperand(at,op)?.let { c->
                            if(c.owner==owner && c.name=="setFullScreenButtonVisible" && c.args==listOf("Z") && c.result=="V")decisions++
                        }
                        if(op in 0x52..0x58) {
                            val f=fieldUse(u16(at+2),op)
                            if(f.owner==model && ((f.name in setOf("vertical","isRelatedMaterialId") && f.type=="Z") ||
                                (f.name=="isVideoDetailModelVertical" && f.type=="Ljava/lang/Boolean;")))read.add(f.name)
                        }
                    }
                    if(ok && seen==markers && decisions in 1..2 &&
                        read==setOf("vertical","isRelatedMaterialId","isVideoDetailModelVertical"))
                        out.add(NativeLandscapeCapability.Match(javaName(owner),m.name))
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        fun bottomTabFactories():List<NativeBottomTabFactory.Match> {
            val args=listOf("Landroid/view/ViewGroup;","Lcom/dragon/read/rpc/model/BottomTabBarItemType;")
            val protos=(0 until this.protos).filter { i->val (ret,p)=proto(i);ret.startsWith("L") && p==args }
            val out=linkedSetOf<NativeBottomTabFactory.Match>()
            for(index in methodsForProtos(protos)) {
                val m=call(index)
                if(!m.owner.startsWith("Lcom/dragon/read/pages/main/"))continue
                val off=declaredAt(m.owner) ?:continue
                val d=declaredMembers(off)?.declarations?.singleOrNull { it.index==index && it.code>0 &&
                    it.access and (0x400 or 0x1000 or 0x40)==0 } ?:continue
                if(u32(d.code+12) !in 1..12000)continue
                var creates=false
                if(walkCode(d.code,12000) { _,_,op->if(op==0x22)creates=true } && creates) {
                    out.add(NativeBottomTabFactory.Match(javaName(m.owner),m.name,javaName(m.result)))
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        fun mineBadgePorts(kind:NativeMineBadgePorts.Kind):List<NativeMineBadgePorts.Match> {
            val markers=when(kind) {
                NativeMineBadgePorts.Kind.DOT->listOf("red_point")
                NativeMineBadgePorts.Kind.TEXT->listOf("开宝箱","赚钱","签到")
                NativeMineBadgePorts.Kind.GATE->listOf("命中新用户保护策略，不展示红点","命中老用户保护策略，不展示红点")
                NativeMineBadgePorts.Kind.SIDEBAR->emptyList()
            }
            val wanted=findStrings(markers).toSet()
            if(wanted.size!=markers.size)return emptyList()
            val (ret,args)=when(kind) {
                NativeMineBadgePorts.Kind.DOT->"V" to listOf("Z")
                NativeMineBadgePorts.Kind.TEXT->"V" to listOf("I","Ljava/lang/String;")
                NativeMineBadgePorts.Kind.GATE->"Z" to listOf("Z")
                NativeMineBadgePorts.Kind.SIDEBAR->"Ljava/util/List;" to listOf("Ljava/util/List;")
            }
            val protos=(0 until this.protos).filter { proto(it)==(ret to args) }
            val out=linkedSetOf<NativeMineBadgePorts.Match>()
            for(index in methodsForProtos(protos)) {
                val m=call(index)
                if(kind==NativeMineBadgePorts.Kind.GATE && m.owner!="Lcom/dragon/read/kmp/mine/reddot/KmpMineRedDotManager;")continue
                if(kind==NativeMineBadgePorts.Kind.SIDEBAR && m.owner!="Lcom/dragon/read/component/biz/impl/mine/sidebar/SidebarPageDataManager;")continue
                val off=declaredAt(m.owner) ?:continue
                val d=declaredMembers(off)?.declarations?.singleOrNull { it.index==index && it.code>0 && it.access and (0x400 or 0x1000 or 0x40)==0 } ?:continue
                if((d.access and 8!=0)!=kind.static)continue
                if(u32(d.code+12) !in 1..12000)continue
                val seen=linkedSetOf<Int>()
                val fieldsRead=linkedSetOf<String>()
                val dotFields=linkedSetOf<String>()
                val delegates=linkedSetOf<Call>()
                var reportDot=false
                var fieldWrite=false;var visibility=false;var text=false
                if(!walkCode(d.code,12000) { at,_,op->
                    stringOperand(at,op)?.let { if(it in wanted)seen.add(it) }
                    invokeOperand(at,op)?.let { c->
                        if(kind==NativeMineBadgePorts.Kind.DOT) {
                            if(c.owner=="Lcom/dragon/read/report/ReportUtils;" && c.name=="reportMainTabRedPointShow")reportDot=true
                            if(c.owner==m.owner && c.args==args && c.result=="V" && c!=m)delegates.add(c)
                        }
                        if(c.owner=="Lcom/dragon/read/util/UiUtils;" && c.name=="setVisibility" && c.args==listOf("Landroid/view/View;","I"))visibility=true
                        if(c.owner=="Landroid/widget/TextView;" && c.name=="setText" && c.args==listOf("Ljava/lang/CharSequence;"))text=true
                    }
                    if(op in 0x52..0x5f) {
                        val field=fieldUse(u16(at+2),op)
                        if(op==0x54 && field.owner==m.owner && field.type=="Landroid/view/View;")dotFields.add(field.name)
                        if(field.owner=="Lcom/dragon/read/rpc/model/MsgGroup;") {
                            if(op in 0x59..0x5f)fieldWrite=true
                            else if((field.name=="unreadCount" && field.type=="I") || (field.name=="showUnreadCount" && field.type=="Z"))fieldsRead.add(field.name)
                        }
                    }
                })continue
                // Newer builds move visibility and the Compose state update
                // into a boolean helper. Follow only one edge to the same view.
                val dot=dotFields.singleOrNull()
                var display=m
                if(kind==NativeMineBadgePorts.Kind.DOT && !visibility && seen==wanted && reportDot && dot!=null) {
                    val verified=delegates.filter { target->
                        val body=declaredMembers(off)?.declarations?.singleOrNull {
                            it.code>0 && it.access and 8==0 && call(it.index)==target
                        } ?:return@filter false
                        if(u32(body.code+12) !in 1..2048)return@filter false
                        val reads=linkedSetOf<String>()
                        var writesVisibility=false
                        val walked=walkCode(body.code,2048) { at,_,op->
                            if(op==0x54) {
                                val f=fieldUse(u16(at+2),op)
                                if(f.owner==m.owner && f.type=="Landroid/view/View;")reads.add(f.name)
                            }
                            invokeOperand(at,op)?.let { c->
                                if(c.owner=="Lcom/dragon/read/util/UiUtils;" && c.name=="setVisibility" &&
                                    c.args==listOf("Landroid/view/View;","I") && c.result=="V")writesVisibility=true
                            }
                        }
                        walked && writesVisibility && reads.singleOrNull()==dot
                    }.singleOrNull()
                    if(verified!=null) { visibility=true;display=verified }
                }
                val valid=when(kind) {
                    NativeMineBadgePorts.Kind.DOT->visibility && seen==wanted && dot!=null
                    NativeMineBadgePorts.Kind.TEXT->visibility && text && seen==wanted
                    NativeMineBadgePorts.Kind.GATE->seen==wanted
                    NativeMineBadgePorts.Kind.SIDEBAR->!fieldWrite && fieldsRead==setOf("unreadCount","showUnreadCount")
                }
                if(valid)out.add(NativeMineBadgePorts.Match(kind,javaName(m.owner),display.name,
                    if(kind==NativeMineBadgePorts.Kind.DOT)dot else null))
                require(out.size<=8)
            }
            return out.toList()
        }
        fun homePagerResponses():List<NativeHomePagerFilter.ResponseMatch> {
            val owner="Lcom/dragon/read/component/biz/impl/seriesmall/SeriesMallFragment;"
            val response="Lcom/dragon/read/model/BookMallDefaultTabData;"
            val source="Lcom/dragon/read/component/biz/impl/seriesmall/pagecomponent/action/SeriesMallTopTabCommitSource;"
            val off=declaredAt(owner) ?:return emptyList()
            val required=setOf("bookMallTabDataList","selectIndex","defaultTabType","defaultTabDataList")
            return declaredMembers(off)?.declarations.orEmpty().mapNotNull { d->
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)return@mapNotNull null
                val method=call(d.index)
                if(method.result!="V" || method.args!=listOf(response))return@mapNotNull null
                val fieldsSeen=linkedSetOf<String>()
                var commits=false
                val ok=walkCode(d.code) { at,_,op->
                    if(op in 0x52..0x58)fieldUse(u16(at+2),op).let { f->
                        if(f.owner==response)fieldsSeen.add(f.name)
                    }
                    invokeOperand(at,op)?.let { c->
                        if(c.owner==owner && c.result=="V" && c.args.take(3)==listOf(source,"Ljava/util/List;","I") &&
                            c.args.size in 6..7 && c.args.subList(3,6).all { it=="Ljava/lang/String;" } &&
                            (c.args.size==6 || c.args.last()==response))commits=true
                    }
                }
                if(ok && commits && fieldsSeen.containsAll(required))NativeHomePagerFilter.ResponseMatch(method.name) else null
            }.distinct()
        }
        fun downloadSelections():List<NativeDownloadQuality.SelectionMatch> {
            val vm="Lcom/dragon/read/kmp/download/selection/KmpDownloadSelectionViewModel;"
            val list="Ljava/util/List;";val set="Ljava/util/Set;"
            if(findType(vm)==null)return emptyList()
            val result=linkedSetOf<NativeDownloadQuality.SelectionMatch>()
            for(i in 0 until classes) {
                val off=classOff+32*i
                val owner=descriptor(u32(off))
                if(!owner.startsWith(vm.removeSuffix(";")+"$"))continue
                val members=declaredMembers(off) ?:continue
                val captures=members.instanceFields.map { fieldUse(it,0) }
                val detail=captures.singleOrNull { it.name=="\$detail" }?.type ?:continue
                if(captures.none { it.name=="this\$0" && it.type==vm } ||
                    captures.none { it.name=="\$videos" && it.type==list } ||
                    captures.none { it.name=="\$selectedVids" && it.type==set })continue
                if(members.declarations.any { d->
                    val c=call(d.index)
                    c.name=="<init>" && c.result=="V" && c.args==listOf(vm,detail,list,set,"Lkotlin/coroutines/Continuation;")
                })result.add(NativeDownloadQuality.SelectionMatch(javaName(owner)))
            }
            return result.toList()
        }
        fun mineBadgeActions():List<NativeMineBadgeAction.Match> {
            val literals=listOf("MINE_RED_DOT_FILTER","TAB_MINE showpic","TAB_MINE showBubbleText")
            val wanted=findStrings(literals).toSet()
            if(wanted.size!=literals.size)return emptyList()
            val owner="Lcom/dragon/read/pages/main/MainFragmentActivity;"
            val off=declaredAt(owner) ?:return emptyList()
            val out=linkedSetOf<NativeMineBadgeAction.Match>()
            for(d in declaredMembers(off)?.declarations.orEmpty()) {
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)continue
                val m=call(d.index)
                val (ret,args)=proto(u16(methodOff+8*d.index+2))
                if(ret!="V" || args.size!=1 || !args[0].startsWith("L"))continue
                val seen=linkedSetOf<Int>()
                if(walkCode(d.code,12000) { at,_,op->
                    stringOperand(at,op)?.let { if(it in wanted)seen.add(it) }
                } && seen==wanted)out.add(NativeMineBadgeAction.Match(javaName(owner),m.name,javaName(args[0])))
                require(out.size<=8)
            }
            return out.toList()
        }
        /** Exact landscape comment click contract: constructor business tag,
         * native video/helper access, official click listener setup and
         * SERIES_COMMENT dialog adaptation. No visible labels or resource IDs. */
        fun landscapeCommentActions():List<NativeLandscapeCommentAction.Match> {
            val marker=findString("LandscapeBottomCommentView") ?:return emptyList()
            val helper="Lcom/dragon/read/component/shortvideo/impl/rightview/comment/ICommentDialogHelperApi;"
            val model="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val helperName=findString("getCommentDialogHelper") ?:return emptyList()
            val owners=methodsNamed(helperName).map(::call).filter { it.args.isEmpty() && it.result==helper }.map { it.owner }.toSet()
            val out=linkedSetOf<NativeLandscapeCommentAction.Match>()
            for(owner in owners) {
                val off=declaredAt(owner) ?:continue
                val members=declaredMembers(off)?.declarations.orEmpty()
                if(!declaresParent(off,"Landroid/widget/FrameLayout;"))continue
                val ctor=members.any { d->
                    d.code>0 && call(d.index).name=="<init>" && u32(d.code+12) in 1..12000 &&
                        run { var tag=false; val ok=walkCode(d.code,12000) { at,_,op->if(stringOperand(at,op)==marker)tag=true };ok && tag }
                }
                if(!ctor)continue
                if(members.none { d-> val m=call(d.index);m.name=="getVideoData" && m.args.isEmpty() && m.result==model })continue
                var listener=false;var selected=false
                for(d in members) {
                    if(d.code<=0 || u32(d.code+12) !in 1..12000)continue
                    walkCode(d.code,12000) { at,_,op->
                        invokeOperand(at,op)?.let { c->
                            if(c.owner=="Lcom/dragon/read/util/kotlin/UIKt;" && c.name=="setClickListener" &&
                                c.args==listOf("Landroid/view/View;","Landroid/view/View\$OnClickListener;"))listener=true
                            if(c.owner==helper && c.name=="onHolderSelected" && c.args.size==2 && c.args[1]==model)selected=true
                        }
                    }
                }
                if(!listener || !selected)continue
                for(d in members) {
                    if(d.code<=0 || d.access and 8==0 || d.access and (0x400 or 0x40)!=0)continue
                    val m=call(d.index)
                    if(m.result!="V" || m.args!=listOf(owner,"Landroid/view/View;") || u32(d.code+12) !in 1..12000)continue
                    var data=false;var dialogHelper=false;var launch=false;var series=false;var adapted=false
                    val ok=walkCode(d.code,12000) { at,_,op->
                        invokeOperand(at,op)?.let { c->
                            if(c.owner==owner && c.name=="getVideoData" && c.result==model)data=true
                            if(c.owner==owner && c.name=="getCommentDialogHelper" && c.result==helper)dialogHelper=true
                            if(c.owner.startsWith("Lcom/dragon/read/component/shortvideo/impl/rightview/comment/") &&
                                helper in c.args && model in c.args && "Landroid/app/Activity;" in c.args)launch=true
                            if(c.owner=="Lcom/dragon/read/widget/dialog/AdaptedToDialogInfo;" && c.name=="<init>")adapted=true
                        }
                        if(op==0x62) {
                            val field=fieldUse(u16(at+2),op)
                            if(field.owner=="Lcom/dragon/read/widget/dialog/AdaptedToDialogInfo\$DialogType;" &&
                                field.name=="SERIES_COMMENT")series=true
                        }
                    }
                    if(ok && data && dialogHelper && launch && series && adapted)
                        out.add(NativeLandscapeCommentAction.Match(javaName(owner),m.name))
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        fun commentActions():List<NativeCommentAction.Match> {
            val event=findString("show_comment_dialog") ?:return emptyList()
            val signature=listOf("Landroid/os/Bundle;","Ljava/lang/String;")
            val protos=(0 until this.protos).filter { i->val (ret,args)=proto(i);ret=="V" && args==signature }
            val out=linkedSetOf<NativeCommentAction.Match>()
            for(index in methodsForProtos(protos)) {
                val m=call(index)
                if(!m.owner.startsWith("Lcom/dragon/read/component/shortvideo/impl/inject/view/"))continue
                val off=declaredAt(m.owner) ?:continue
                val d=declaredMembers(off)?.declarations?.singleOrNull { it.index==index && it.code>0 &&
                    it.access and (8 or 0x400 or 0x1000 or 0x40)==0 } ?:continue
                var literal=false;var comparison=false
                if(walkCode(d.code,12000) { at,_,op->
                    if(stringOperand(at,op)==event)literal=true
                    invokeOperand(at,op)?.let { if(it.name in setOf("equals","areEqual"))comparison=true }
                } && literal && comparison) {
                    out.add(NativeCommentAction.Match(javaName(m.owner),m.name))
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        private data class SwipeCode(val calls:List<Call>,val fields:List<FieldUse>)
        private fun swipeCode(code:Int):SwipeCode? {
            if(code<=0 || code.toLong()+16>bytes.size || u32(code+12) !in 1..8192)return null
            val calls=ArrayList<Call>()
            val refs=ArrayList<FieldUse>()
            if(!walkCode(code,8192) { at,_,op->
                invokeOperand(at,op)?.let { calls.add(it) }
                if(op in 0x52..0x6d) {
                    refs.add(fieldUse(u16(at+2),op))
                }
            })return null
            return SwipeCode(calls,refs)
        }
        /** Exact null-guarded boolean propagation: iput-boolean argument
         * into wrapper, iget-object holder, if-eqz holder, iput-boolean the
         * SAME argument into holder, return-void. No arbitrary setter guess. */
        fun surfaceFlag(owner:String):List<SurfaceFlagRoles.Match> {
            val desc="L"+owner.replace('.','/')+";"
            val type=findType(desc) ?: return emptyList()
            val off=classesFor(listOf(type)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val found=ArrayList<SurfaceFlagRoles.Match>()
            for(d in classMembers(data).declarations) {
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)continue
                val m=call(d.index)
                if(m.result!="V" || m.args!=listOf("Z"))continue
                range(d.code,1,16)
                if(u32(d.code+12)!=9 || u16(d.code+6)!=0)continue
                range(d.code+16,9,2)
                val words=IntArray(9) { u16(d.code+16+it*2) }
                if(!SurfaceFlagRoles.exactBody(u16(d.code),u16(d.code+2),words))continue
                val b=swipeCode(d.code) ?: continue
                if(b.calls.isNotEmpty() || b.fields.size!=3)continue
                val (flag,holder,child)=b.fields
                if(flag.owner!=desc || flag.type!="Z" || holder.owner!=desc ||
                    !holder.type.startsWith("L") || child.owner!=holder.type || child.type!="Z")continue
                found.add(SurfaceFlagRoles.Match(owner,m.name,flag.name,holder.name,holder.type,child.name))
                require(found.size<=8)
            }
            return found.distinct()
        }

        fun radioMode(owner:String):List<NativeRadioModeContract.Match> {
            val desc="L"+owner.replace('.','/')+";"
            val off=declaredAt(desc) ?: return emptyList()
            val engine="Lcom/ss/ttvideoengine/TTVideoEngine;"
            return declaredMembers(off)?.declarations.orEmpty().mapNotNull { d->
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)return@mapNotNull null
                val method=call(d.index)
                if(method.result!="V" || method.args!=listOf("Z"))return@mapNotNull null
                range(d.code,1,16)
                if(u32(d.code+12)!=10 || u16(d.code+6)!=0)return@mapNotNull null
                range(d.code+16,10,2)
                val words=IntArray(10) { u16(d.code+16+it*2) }
                if(!NativeRadioModeContract.exactBody(u16(d.code),u16(d.code+2),words))return@mapNotNull null
                val field=fieldUse(words[1],0x54)
                if(field.owner!=desc || field.type!=engine || call(words[7])!=Call(engine,"setIntOption","V",listOf("I","I")))
                    return@mapNotNull null
                NativeRadioModeContract.Match(owner,method.name,field.name)
            }
        }

        fun mainDrawer():List<MainDrawerContract.Match> {
            val opened=findString("onDrawerOpened") ?: return emptyList()
            val closeLog=findString("resumePlay") ?: return emptyList()
            val pauseLog=findString("pausePlay pauseCurrentPlayer") ?: return emptyList()
            val activity="Landroid/app/Activity;"
            val view="Landroid/view/View;"
            val log="Lcom/dragon/read/base/util/LogHelper;"
            val owners=methodsNamed(opened).filter { c->call(c).let { it.result=="V" && it.args==listOf(view) } }
                .map { u16(methodOff+8*it) }.distinct().take(65).toList()
            require(owners.size<=64)
            fun marker(d:Declaration,id:Int):Boolean {
                if(d.code<=0 || u32(d.code+12) !in 1..4096)return false
                var found=false
                return walkCode(d.code,4096) { at,_,op->if(stringOperand(at,op)==id)found=true } && found
            }
            val matches=ArrayList<MainDrawerContract.Match>()
            for(off in classesFor(owners)) {
                val owner=descriptor(u32(off))
                val methods=declaredMembers(off)?.declarations.orEmpty().filter {
                    it.code>0 && it.access and (8 or 0x400 or 0x1000 or 0x40)==0
                }
                val open=methods.singleOrNull { call(it.index)==Call(owner,"onDrawerOpened","V",listOf(view)) } ?: continue
                val close=methods.singleOrNull { call(it.index)==Call(owner,"onDrawerClosed","V",listOf(view)) } ?: continue
                if(!marker(open,opened) || !marker(close,closeLog))continue
                val openBody=swipeCode(open.code) ?: continue
                val closeBody=swipeCode(close.code) ?: continue
                val openDelegates=openBody.calls.filter { it.owner==owner && it.result=="V" && it.args.isEmpty() }.distinct()
                val pause=methods.singleOrNull { call(it.index) in openDelegates && marker(it,pauseLog) } ?: continue
                val pauseBody=swipeCode(pause.code) ?: continue
                val field=openBody.fields.filter { it.owner==owner && it.type==activity && it.op==0x54 }
                    .distinct().singleOrNull { it in closeBody.fields } ?: continue
                val flag=pauseBody.fields.filter { it.owner==owner && it.type=="Z" && it.op==0x5c }.distinct().singleOrNull {
                    it in closeBody.fields && it.copy(op=0x55) in closeBody.fields
                } ?: continue
                if(listOf(openBody,closeBody,pauseBody).any { body->body.calls.none { it.owner==log } })continue
                val pauseRoutes=pauseBody.calls.filter { it.owner!=owner && it.result=="V" && it.args.isEmpty() }
                val resumeRoutes=closeBody.calls.filter { it.result=="V" && it.args.isEmpty() }
                if(pauseRoutes.none { p->resumeRoutes.any { it.owner==p.owner && it.name!=p.name } })continue
                matches.add(MainDrawerContract.Match(javaName(owner),field.name,flag.name))
            }
            return matches.distinct()
        }

        fun feedContinuity():List<FeedContinuityContract.Match> {
            val owner="L"+LiveFeedRoutes.OWNER.replace('.','/')+";"
            val off=declaredAt(owner) ?: return emptyList()
            val markers=findStrings(listOf("onInvisible","onVisible ","feed_tab_drawer"))
            if(markers.size!=3)return emptyList()
            data class Evidence(val method:String,val markers:Set<Int>,val writes:Set<Pair<String,Boolean>>,val calls:Set<Call>)
            val candidates=declaredMembers(off)?.declarations.orEmpty().mapNotNull { d->
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0 ||
                    u32(d.code+12) !in 1..4096)return@mapNotNull null
                val c=call(d.index)
                if(c.result!="V" || c.args.isNotEmpty() || c.name=="<init>")return@mapNotNull null
                val self=u16(d.code)-u16(d.code+2)
                if(self !in 0..15)return@mapNotNull null
                val literals=HashMap<Int,Boolean>()
                val seen=linkedSetOf<Int>();val writes=linkedSetOf<Pair<String,Boolean>>();val calls=linkedSetOf<Call>()
                val scanned=walkCode(d.code,4096) { at,word,op->
                    stringOperand(at,op)?.takeIf { it in markers }?.let(seen::add)
                    invokeOperand(at,op)?.let(calls::add)
                    when(op) {
                        0x12->{
                            val dst=(word ushr 8) and 15
                            val value=word.toShort().toInt() shr 12
                            if(value==0 || value==1)literals[dst]=value==1 else literals.remove(dst)
                        }
                        // The new compiler keeps the boolean in one register
                        // while reading a different receiver field. Invalidate
                        // only the actual destination; still clear at branches.
                        0x23,in 0x52..0x58->literals.remove((word ushr 8) and 15)
                        0x1a,0x1b,in 0x0a..0x0d->literals.remove(word ushr 8)
                        0x5c->{
                            val flag=fieldUse(u16(at+2),op)
                            if(flag.owner==owner && flag.type=="Z" && word ushr 12==self)
                                literals[(word ushr 8) and 15]?.let { writes.add(flag.name to it) }
                        }
                        in 0x6e..0x72,in 0x74..0x78->Unit
                        else->literals.clear()
                    }
                }
                if(!scanned || seen.isEmpty() || writes.isEmpty())null else Evidence(c.name,seen,writes,calls)
            }
            val log="Lcom/dragon/read/base/util/LogHelper;"
            val hidden=candidates.singleOrNull { markers[0] in it.markers && it.calls.any { c->c.owner==log } } ?: return emptyList()
            val visible=candidates.singleOrNull { markers[1] in it.markers && it.calls.any { c->c.owner==log } } ?: return emptyList()
            val state=hidden.writes.filterNot { it.second }.singleOrNull { (it.first to true) in visible.writes }?.first ?: return emptyList()
            val drawers=candidates.filter { markers[2] in it.markers && it.method!=hidden.method && it.method!=visible.method }
            return drawers.flatMap { open->drawers.mapNotNull { close ->
                if(open.method==close.method || (open.calls intersect close.calls).count {
                        it.name!="<init>" && it.result=="V" && it.args==listOf("Z") }!=1)
                    return@mapNotNull null
                val flag=open.writes.singleOrNull { it.second && it.first!=state && (it.first to false) in close.writes }
                    ?: return@mapNotNull null
                if((flag.first to false) in open.writes || (flag.first to true) in close.writes)null
                else FeedContinuityContract.Match(hidden.method,visible.method,open.method,close.method)
            } }.distinct()
        }
        /** Both native attach paths use the same holder factory and mode setter.
         * The ordinary path also writes the saved display mode. */
        fun renderAttach(owner:String):List<NativeRenderAttachContract.Match> {
            val desc="L"+owner.replace('.','/')+";"
            val type=findType(desc) ?: return emptyList()
            val off=classesFor(listOf(type)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val frame="Landroid/widget/FrameLayout;"
            val video="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val declarations=classMembers(data).declarations
            val bodies=declarations.mapNotNull { d->
                if(d.code==0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)return@mapNotNull null
                val m=call(d.index)
                if(m.result!="V" || !(m.args==listOf(frame,"I",video) ||
                    (m.args.size==6 && m.args.first()==frame && m.args.drop(2)==listOf("Z","Z","Z","Ljava/lang/Integer;"))))return@mapNotNull null
                swipeCode(d.code)?.let { m to it }
            }
            // 74232 and 74767 both call the factory with the original receiver
            // and target FrameLayout before examining the optional old holder.
            // Require register-level evidence, not just equal method signatures.
            fun declaration(role:Call)=declarations.singleOrNull { it.code>0 && call(it.index)==role }
            fun sharedHolder(bind:Call,factory:Call):String? {
                val d=declaration(bind) ?: return null
                val self=u16(d.code)-u16(d.code+2)
                if(u16(d.code+2)!=7 || self !in 0..9)return null
                val start=d.code+16
                if(u32(d.code+12)<10)return null
                // Exact prefix of both audited bind implementations: const/4,
                // null-check of target, invoke-virtual factory(this,target),
                // move-result-object. A new holder must be stored on this.
                if(u16(start) and 255!=0x12 || u16(start+2)!=0x2071 ||
                    u16(start+8)!=0x206e || call(u16(start+10))!=factory ||
                    u16(start+12)!=(self or ((self+1) shl 4)))return null
                val resultWord=u16(start+14)
                if(resultWord and 255!=0x0c)return null
                val reg=resultWord ushr 8
                val fields=linkedSetOf<String>()
                val valid=walkCode(d.code,8192) { at,word,op->
                    if(op==0x5b && word ushr 12==self && (word ushr 8 and 15)==reg) {
                        val f=fieldUse(u16(at+2),op)
                        if(f.owner==desc && f.type==factory.result)fields.add(f.name)
                    }
                }
                return fields.singleOrNull().takeIf { valid }
            }
            fun factoryHost(factory:Call):String? {
                val d=declaration(factory) ?: return null
                val self=u16(d.code)-u16(d.code+2)
                if(u16(d.code+2)!=2 || self !in 0..14)return null
                val writes=linkedSetOf<String>()
                var attach=false
                val valid=walkCode(d.code,8192) { at,word,op->
                    if(op==0x5b && word ushr 12==self && (word ushr 8 and 15)==self+1) {
                        val f=fieldUse(u16(at+2),op)
                        if(f.owner==desc && f.type==frame)writes.add(f.name)
                    }
                    if(op==0x72 && word ushr 12==2) {
                        val c=call(u16(at+2));val regs=u16(at+4)
                        if(c.owner==factory.result && c.args==listOf(frame) && c.result=="V" &&
                            (regs ushr 4 and 15)==self+1)attach=true
                    }
                }
                return writes.singleOrNull().takeIf { valid && attach }
            }
            val result=ArrayList<NativeRenderAttachContract.Match>()
            for((bind,b) in bodies) {
                if(bind.args.size!=6)continue
                val holder=bind.args[1]
                for((attach,a) in bodies) {
                    if(attach.args!=listOf(frame,"I",video))continue
                    val shared=a.calls.toSet().intersect(b.calls.toSet())
                    val factory=shared.singleOrNull { it.owner==desc && it.result==holder && it.args==listOf(frame) } ?: continue
                    val setter=shared.singleOrNull { it.owner==holder && it.result=="V" && it.args==listOf("I") } ?: continue
                    val mode=a.fields.filter { it.op==0x59 && it.owner==desc && it.type=="I" }.map { it.name }.distinct().singleOrNull() ?: continue
                    val holderField=sharedHolder(bind,factory) ?: continue
                    val hostField=factoryHost(factory) ?: continue
                    result.add(NativeRenderAttachContract.Match(owner,bind.name,attach.name,mode,factory.name,setter.name,hostField,holderField))
                }
            }
            return result.distinct()
        }

        /** Follow the native measure consumer and constructor writes rather than a mode setter. */
        fun rendererGeometry():List<NativeRendererGeometry.Match> {
            val role="Landroid/util/Size;"
            val parents=setOf("Landroid/view/SurfaceView;","Landroid/view/TextureView;")
            fun members(off:Int)=declaredMembers(off)?.declarations.orEmpty()
            data class Renderer(val type:String,val parent:String,val field:FieldUse,
                val geometry:Call,val placement:String,val helpers:List<String>)
            val found=ArrayList<Renderer>()
            val measureName=findString("onMeasure") ?:return emptyList()
            val owners=methodsNamed(measureName).map(::call).filter {
                it.args==listOf("I","I") && it.result=="V"
            }.map { it.owner }.distinct()
            for(owner in owners) {
                val off=declaredAt(owner) ?:continue
                val parentIndex=u32(off+8)
                if(parentIndex<0)continue
                val parent=descriptor(parentIndex)
                if(parent !in parents)continue
                val type=descriptor(u32(off))
                val methods=members(off)
                val measure=methods.singleOrNull { d->
                    val c=call(d.index);c.name=="onMeasure" && c.args==listOf("I","I") && c.result=="V"
                }?.let { swipeCode(it.code) } ?: continue
                if(measure.calls.none { it.name=="setMeasuredDimension" && it.args==listOf("I","I") && it.result=="V" })continue
                val candidate=measure.calls.distinct().filter { c->
                    c.args.isEmpty() && c.result.startsWith("L") &&
                        measure.fields.any { it.op==0x54 && it.owner==type && it.type==c.owner } &&
                        measure.fields.filter { it.op==0x52 && it.owner==c.result && it.type=="I" }.distinct().size==3
                }.singleOrNull() ?: continue
                val field=measure.fields.filter { it.op==0x54 && it.owner==type && it.type==candidate.owner }.distinct().singleOrNull() ?: continue
                val resultOff=declaredAt(candidate.result) ?: continue
                val ctor=members(resultOff).singleOrNull { d->
                    val c=call(d.index);c.name=="<init>" && c.args==listOf("I","I","I") && c.result=="V"
                } ?: continue
                if(ctor.code<=0 || u16(ctor.code+2)!=4)continue
                val self=u16(ctor.code)-4
                if(self !in 0..12)continue
                val written=linkedMapOf<Int,String>()
                if(!walkCode(ctor.code,256) { at,word,op->
                    if(op==0x59 && word ushr 12==self) {
                        val f=fieldUse(u16(at+2),op)
                        if(f.owner==candidate.result && f.type=="I")written[(word ushr 8) and 15]=f.name
                    }
                })continue
                val state=measure.fields.filter { it.op==0x52 && it.owner==candidate.result && it.type=="I" }.map { it.name }.distinct()
                if(state!=listOf(written[self+1],written[self+2],written[self+3]))continue
                val constructors=methods.filter { call(it.index).name=="<init>" }
                    .mapNotNull { swipeCode(it.code) }
                val implementations=constructors.flatMap { it.calls }
                    .filter { it.name=="<init>" && it.args==listOf("Landroid/view/View;") }.map { it.owner }.distinct()
                    .filter { impl->
                        val entry=declaredAt(impl) ?:return@filter false
                        if(!declaresParent(entry,candidate.owner))return@filter false
                        val native=members(entry).filter { it.code>0 }.map { call(it.index) }
                        native.any { it.name==candidate.name && it.args.isEmpty() && it.result==candidate.result } &&
                            native.any { it.name=="getVideoSize" && it.args.isEmpty() && it.result==role }
                    }.sorted()
                val helpers=if(implementations.isNotEmpty())implementations else {
                    // Older renderers own one concrete calculator. Prove the same
                    // field is constructed, used in measure and read for source Size.
                    val entry=declaredAt(candidate.owner) ?:continue
                    if(u32(entry+4) and 0x10==0 || u32(entry+4) and 0x200!=0)continue
                    val ctor=Call(candidate.owner,"<init>","V",listOf("Landroid/view/View;"))
                    if(constructors.none { ctor in it.calls && field.copy(op=0x5b) in it.fields })continue
                    if(measure.calls.none { it.owner==candidate.owner && it.result=="V" &&
                        it.args==listOf("I","I","I","I") })continue
                    val resultMethod=members(entry).singleOrNull { it.code>0 && call(it.index)==candidate } ?:continue
                    val geometryBody=swipeCode(resultMethod.code) ?:continue
                    if(Call(candidate.result,"<init>","V",listOf("I","I","I")) !in geometryBody.calls)continue
                    val sourceMethod=methods.singleOrNull { it.code>0 &&
                        call(it.index)==Call(type,"getVideoSize",role,emptyList()) } ?:continue
                    val sourceBody=swipeCode(sourceMethod.code) ?:continue
                    if(field !in sourceBody.fields ||
                        sourceBody.fields.filter { it.op==0x52 && it.owner==candidate.owner && it.type=="I" }.distinct().size!=2 ||
                        Call(role,"<init>","V",listOf("I","I")) !in sourceBody.calls)continue
                    listOf(candidate.owner)
                }
                found.add(Renderer(type,parent,field,candidate,written.getValue(self+3),helpers))
                require(found.size<=12)
            }
            return found.filter { it.parent=="Landroid/view/SurfaceView;" }.flatMap { a->
                found.filter { b->b.parent=="Landroid/view/TextureView;" && a.geometry==b.geometry &&
                    a.helpers==b.helpers && a.placement==b.placement }.map { b->
                    NativeRendererGeometry.Match(a.type,a.field.name,b.type,b.field.name,a.geometry.owner,
                        a.geometry.name,a.geometry.result,a.placement,a.helpers)
                }
            }.distinct()
        }

        fun rendererModes(owner:String):List<NativeRendererModes.Match> {
            val wrapper="L"+owner.replace('.','/')+";"
            val wrapperOff=declaredAt(wrapper) ?: return emptyList()
            val context="Landroid/content/Context;"
            val view="Landroid/view/View;"
            fun declarations(off:Int)=declaredMembers(off)?.declarations.orEmpty().filter { it.code>0 }
            fun body(off:Int,name:String,args:List<String>)=declarations(off).singleOrNull {
                val c=call(it.index);c.name==name && c.args==args && c.result=="V"
            }
            val attach=renderAttach(owner).singleOrNull() ?: return emptyList()
            val holder=declarations(wrapperOff).map { call(it.index) }.singleOrNull { c->
                c.name==attach.bind && c.args.size==6 && c.args.drop(2)==listOf("Z","Z","Z","Ljava/lang/Integer;")
            }?.args?.get(1) ?: return emptyList()
            val prefix=holder.substringBeforeLast('/')+"/"
            val types=(0 until classes).map { classOff+32*it }.filter { descriptor(u32(it)).startsWith(prefix) }
            require(types.size<=192)
            data class Renderer(val type:String,val field:FieldUse,val implementations:Set<String>)
            fun renderers(parent:String):List<Renderer> = types.mapNotNull { off->
                if(!declaresParent(off,parent))return@mapNotNull null
                val ctor=body(off,"<init>",listOf(context)) ?: return@mapNotNull null
                val code=swipeCode(ctor.code) ?: return@mapNotNull null
                val type=descriptor(u32(off))
                val fields=code.fields.filter { it.op==0x5b && it.owner==type && it.type.startsWith(prefix) }.distinct()
                val candidates=fields.mapNotNull { f->
                    val implementations=code.calls.filter { it.name=="<init>" && it.args==listOf(view) &&
                        declaredAt(it.owner)?.let { child->declaresParent(child,f.type) }==true }.map { it.owner }.toSet()
                    if(implementations.size==2)Renderer(type,f,implementations) else null
                }
                candidates.singleOrNull()
            }
            data class Configuration(val field:FieldUse,val members:List<FieldUse>)
            fun configMembers(type:String):List<FieldUse>? {
                val off=declaredAt(type) ?: return null
                val ctor=body(off,"<init>",NativeRendererModes.configArgs) ?: return null
                val incoming=u16(ctor.code+2);val self=u16(ctor.code)-incoming
                if(incoming!=4 || self !in 0..12)return null
                val fields=ArrayList<FieldUse>()
                val exact=walkCode(ctor.code,512) { at,word,op->
                    if(op==0x59 || op==0x5b) {
                        val f=fieldUse(u16(at+2),op)
                        if(f.owner==type && word ushr 12==self && ((word ushr 8) and 15)==self+1+fields.size)fields.add(f)
                    }
                }
                return fields.takeIf { exact && it.map(FieldUse::type)==NativeRendererModes.configArgs && it.distinct().size==3 }
            }
            fun modeWrites(d:Declaration,type:String):Pair<FieldUse?,Configuration?> {
                val incoming=u16(d.code+2);val self=u16(d.code)-incoming
                if(incoming!=2 || self !in 0..14)return null to null
                val old=linkedSetOf<FieldUse>();val modern=linkedSetOf<Configuration>()
                var constructed:Pair<Int,String>?=null
                val valid=walkCode(d.code,1024) { at,word,op->
                    val recent=constructed
                    constructed=null
                    if(op==0x70 && word ushr 12==4) {
                        val call=call(u16(at+2));val regs=u16(at+4)
                        if(call.name=="<init>" && call.args==NativeRendererModes.configArgs &&
                            ((regs ushr 4) and 15)==self+1)constructed=(regs and 15) to call.owner
                    } else if(op==0x59 || op==0x5b) {
                        val field=fieldUse(u16(at+2),op)
                        val value=(word ushr 8) and 15
                        if(field.owner==type && word ushr 12==self) {
                            if(field.type=="I" && op==0x59 && value==self+1)old.add(field)
                            if(op==0x5b && recent!=null && recent.first==value && recent.second==field.type)
                                configMembers(field.type)?.let { modern.add(Configuration(field,it)) }
                        }
                    }
                }
                return if(valid)old.singleOrNull() to modern.singleOrNull() else null to null
            }
            // The third renderer in both APKs is a TTPlayerView subclass.
            // Its mode setter stores the incoming integer on the view itself.
            val custom=types.mapNotNull { off->
                if(!declaresParent(off,"Lcom/ss/ttm/player/TTPlayerView;"))return@mapNotNull null
                val own=descriptor(u32(off))
                val members=declaredMembers(off)?.declarations.orEmpty().map { call(it.index) }
                if(Call(own,"getSurfaceHolder",holder,emptyList()) !in members ||
                    Call(own,"getRenderView",view,emptyList()) !in members)return@mapNotNull null
                val d=body(off,"setDisplayMode",listOf("I")) ?: return@mapNotNull null
                val self=u16(d.code)-u16(d.code+2)
                if(u16(d.code+2)!=2 || self !in 0..14)return@mapNotNull null
                val writes=linkedSetOf<FieldUse>()
                val valid=walkCode(d.code,512) { at,word,op->
                    if(op==0x59 && word ushr 12==self && (word ushr 8 and 15)==self+1) {
                        val f=fieldUse(u16(at+2),op)
                        if(f.owner==own && f.type=="I")writes.add(f)
                    }
                }
                writes.singleOrNull()?.takeIf { valid }?.let { own to it.name }
            }.singleOrNull() ?: return emptyList()
            fun delegates(renderer:Renderer,setter:Call):Boolean {
                val off=declaredAt(renderer.type) ?: return false
                val d=body(off,"setDisplayMode",listOf("I")) ?: return false
                if(u16(d.code)!=3 || u16(d.code+2)!=2 || u32(d.code+12)!=6)return false
                val at=d.code+16
                return u16(at)==0x1054 && fieldUse(u16(at+2),0x5b)==renderer.field &&
                    u16(at+4)==0x2072 && call(u16(at+6))==setter && u16(at+8)==0x0020 && u16(at+10)==0x000e
            }
            val output=linkedSetOf<NativeRendererModes.Match>()
            for(surface in renderers("Landroid/view/SurfaceView;"))for(texture in renderers("Landroid/view/TextureView;")) {
                val helper=surface.field.type
                if(texture.field.type!=helper || surface.implementations!=texture.implementations)continue
                val iface=declaredAt(helper) ?: continue
                val methods=declaredMembers(iface)?.declarations.orEmpty().map { call(it.index) }
                for(setter in methods.filter { it.result=="V" && it.args==listOf("I") }) {
                    if(!delegates(surface,setter) || !delegates(texture,setter))continue
                    val pairs=surface.implementations.mapNotNull { type->
                        val off=declaredAt(type) ?: return@mapNotNull null
                        body(off,setter.name,listOf("I"))?.let { modeWrites(it,type) }
                    }
                    val old=pairs.mapNotNull { it.first }.singleOrNull() ?: continue
                    val modern=pairs.mapNotNull { it.second }.singleOrNull() ?: continue
                    if(old.owner==modern.field.owner)continue
                    val (mode,extra,ratio)=modern.members
                    output.add(NativeRendererModes.Match(holder,surface.type,surface.field.name,texture.type,texture.field.name,helper,
                        old.owner,old.name,modern.field.owner,modern.field.name,modern.field.type,mode.name,extra.name,ratio.name,custom.first,custom.second))
                }
            }
            return output.toList()
        }
        fun nativeEpisodeQueue():List<NativeEpisodeQueue.Match> {
            val owner="L"+NativeEpisodeQueue.OWNER.replace('.','/')+";"
            val video="L"+NativeMetadataAccess.VIDEO.replace('.','/')+";"
            val pager="Landroidx/viewpager2/widget/ViewPager2;"
            val list="Ljava/util/List;"
            val string="Ljava/lang/String;"
            val methods=declaredAt(owner)?.let(::declaredMembers)?.declarations.orEmpty()
            val projection=methods.singleOrNull { it.code>0 && call(it.index)==Call(owner,"getDataList",list,emptyList()) }
                ?: return emptyList()
            val data=swipeCode(projection.code) ?: return emptyList()
            val raw=data.fields.filter { it.op==0x54 && it.type==list && it.owner!=owner }.distinct().singleOrNull()
                ?: return emptyList()
            val adapter=data.calls.filter { it.owner==owner && it.args.isEmpty() && it.result.startsWith("L") }
                .distinct().singleOrNull() ?: return emptyList()
            val switch=Call(pager,"setCurrentItem","V",listOf("I","Z"))
            return methods.mapNotNull { method->
                val signature=call(method.index)
                if(method.code<=0 || signature.result!="V" || signature.args!=listOf(string))return@mapNotNull null
                val body=swipeCode(method.code) ?: return@mapNotNull null
                val start=body.calls.indexOf(adapter)
                val end=body.calls.indexOf(switch)
                if(start<0 || end<=start || body.calls.count { it==switch }!=1)return@mapNotNull null
                val index=body.calls.subList(start+1,end).singleOrNull { it.result=="I" && it.args==listOf(string) }
                    ?: return@mapNotNull null
                val pagerField=body.fields.filter { it.owner==owner && it.type==pager && it.op==0x54 }
                    .distinct().singleOrNull() ?: return@mapNotNull null
                val declared=declaredAt(index.owner)?.let(::declaredMembers)?.declarations.orEmpty()
                    .singleOrNull { it.code>0 && call(it.index)==index } ?: return@mapNotNull null
                val lookup=swipeCode(declared.code) ?: return@mapNotNull null
                val row=lookup.calls.filter { it.name=="getVideoData" && it.result==video && it.args.isEmpty() }
                    .distinct().singleOrNull() ?: return@mapNotNull null
                if(raw !in lookup.fields || lookup.fields.none { it.owner==video && it.name=="vid" && it.type==string && it.op==0x54 } ||
                    lookup.calls.none { it.name=="get" && it.args==listOf("I") && it.result=="Ljava/lang/Object;" })return@mapNotNull null
                NativeEpisodeQueue.Match(pagerField.name,javaName(adapter.result),javaName(raw.owner),raw.name,
                    javaName(index.owner),index.name,javaName(row.owner))
            }
        }

        /** Locate the accepted selection between the native hide and commit operations. */
        fun nativeTabSwitch():List<NativeTabSwitchContract.Match> {
            val owner="L"+NativeTabSwitchContract.OWNER.replace('.','/')+";"
            val tab="L"+NativeTabSwitchContract.TAB.replace('.','/')+";"
            val string="Ljava/lang/String;"
            val methods=declaredAt(owner)?.let(::declaredMembers)?.declarations.orEmpty()
            val constructor=methods.singleOrNull { it.code>0 && call(it.index)==Call(owner,"<init>","V",emptyList()) }
                ?: return emptyList()
            val selected=swipeCode(constructor.code)?.fields?.filter { it.owner==owner && it.type==tab && it.op==0x5b }
                ?.map { it.name }?.distinct()?.singleOrNull() ?: return emptyList()
            val previousTab=findString("previous_tab_name") ?: return emptyList()
            val transaction="Landroidx/fragment/app/FragmentTransaction;"
            val fragment=listOf("Landroidx/fragment/app/Fragment;")
            val hide=Call(transaction,"hide",transaction,fragment)
            val show=Call(transaction,"show",transaction,fragment)
            val commit=Call(transaction,"commitAllowingStateLoss","I",emptyList())
            val bottomBar="Lcom/dragon/read/widget/BottomTabBarLayout;"
            return methods.mapNotNull { method->
                val signature=call(method.index)
                if(method.code<=0 || signature.result!="V" || signature.args!=listOf(tab,"Z","Z",string,"Z","Z"))return@mapNotNull null
                val body=swipeCode(method.code) ?: return@mapNotNull null
                if(body.fields.none { it.owner==owner && it.type==tab && it.name==selected && it.op==0x5b })return@mapNotNull null
                val callbacks=body.calls.withIndex().filter { (_,c)->c.owner==owner && c.result=="V" && c.args==listOf(tab,tab,string) }
                val (index,callback)=callbacks.singleOrNull() ?: return@mapNotNull null
                if(body.calls.take(index).none { it==hide })return@mapNotNull null
                val later=body.calls.drop(index+1)
                val showAt=later.indexOf(show)
                if(showAt<0 || later.drop(showAt+1).none { it==commit })return@mapNotNull null
                val lookup=later.take(showAt).zipWithNext().singleOrNull { (read,update)->
                    read.owner==owner && read.args==listOf(tab) && read.result.startsWith("L") &&
                        update.owner==bottomBar && update.result=="V" && update.args==listOf(read.result,"Z","Z")
                }?.first ?: return@mapNotNull null
                val lookupBody=methods.singleOrNull { it.code>0 && call(it.index)==lookup }?.let { swipeCode(it.code) }
                    ?: return@mapNotNull null
                if(lookupBody.fields.count { it.owner==owner && it.type==lookup.result && it.op==0x54 }<2 ||
                    lookupBody.fields.any { it.op in 0x59..0x5f || it.op in 0x67..0x6d })return@mapNotNull null
                val observed=methods.singleOrNull { it.code>0 && call(it.index)==callback } ?: return@mapNotNull null
                val report=swipeCode(observed.code) ?: return@mapNotNull null
                if(report.calls.count { it==Call(tab,"getValue","I",emptyList()) }<2 ||
                    report.calls.none { it.owner=="Lcom/dragon/read/report/ReportUtils;" && it.name=="reportStayTab" })return@mapNotNull null
                var marker=false
                if(!walkCode(observed.code,8192) { at,_,op-> if(stringOperand(at,op)==previousTab)marker=true } || !marker)return@mapNotNull null
                NativeTabSwitchContract.Match(callback.name,selected,lookup.name,javaName(lookup.result))
            }
        }

        /** The same native track-length field is measured, drawn and exposed to clients. */
        fun nativeTimeline():List<NativeTimelineContract.Match> {
            val trackName=findString("getProgressLength") ?: return emptyList()
            val framework="Landroid/view/View;"
            val canvas="Landroid/graphics/Canvas;"
            val motion="Landroid/view/MotionEvent;"
            val owners=methodsNamed(trackName).map { call(it).owner }.distinct().toList()
            return owners.mapNotNull { owner->
                val off=declaredAt(owner) ?: return@mapNotNull null
                val methods=declaredMembers(off)?.declarations.orEmpty()
                fun body(name:String,result:String,args:List<String>):SwipeCode? =
                    methods.singleOrNull { it.code>0 && call(it.index)==Call(owner,name,result,args) }?.let { swipeCode(it.code) }
                val trackMethod=methods.singleOrNull { it.code>0 && call(it.index)==Call(owner,"getProgressLength","F",emptyList()) }
                    ?: return@mapNotNull null
                if(u32(trackMethod.code+12)!=3)return@mapNotNull null
                val track=swipeCode(trackMethod.code) ?: return@mapNotNull null
                val field=track.fields.singleOrNull()?.takeIf { it.owner==owner && it.type=="F" && it.op==0x52 }
                    ?: return@mapNotNull null
                val read=u16(trackMethod.code+16)
                val ret=u16(trackMethod.code+20)
                if(ret!=(0x0f or ((read shr 8 and 0xf) shl 8)))return@mapNotNull null
                val draw=body("onDraw","V",listOf(canvas)) ?: return@mapNotNull null
                if(field !in draw.fields || draw.calls.none { it.owner==canvas && it.name.startsWith("draw") })return@mapNotNull null
                val sizeArgs=listOf("I","I")
                val measure=body("onMeasure","V",sizeArgs) ?: return@mapNotNull null
                if(field.copy(op=0x59) !in measure.fields ||
                    Call(framework,"setMeasuredDimension","V",sizeArgs) !in measure.calls ||
                    Call(framework,"getMeasuredWidth","I",emptyList()) !in measure.calls)return@mapNotNull null
                val touch=body("onTouchEvent","Z",listOf(motion)) ?: return@mapNotNull null
                if(Call(motion,"getActionMasked","I",emptyList()) !in touch.calls ||
                    Call(motion,"getX","F",emptyList()) !in touch.calls)return@mapNotNull null
                NativeTimelineContract.Match(javaName(owner),field.name)
            }
        }

        fun nativeOledActions():List<NativeOledActions.Match> {
            val marker=findString("ApplyBrightnessAction:%s,%s") ?: return emptyList()
            val toString=findString("toString") ?: return emptyList()
            val string="Ljava/lang/String;"
            val candidates=methodsNamed(toString).map { call(it).owner }.distinct().mapNotNull { action->
                val owner=declaredAt(action) ?: return@mapNotNull null
                val methods=declaredMembers(owner)?.declarations.orEmpty()
                val description=methods.singleOrNull { it.code>0 && call(it.index)==Call(action,"toString",string,emptyList()) }
                    ?: return@mapNotNull null
                var found=false
                if(!walkCode(description.code,128) { at,_,op-> if(stringOperand(at,op)==marker)found=true } || !found)return@mapNotNull null
                val ctor=methods.singleOrNull { it.code>0 && call(it.index)==Call(action,"<init>","V",listOf(string,"I")) }
                    ?: return@mapNotNull null
                val fields=swipeCode(ctor.code)?.fields.orEmpty()
                val name=fields.singleOrNull { it.owner==action && it.type==string && it.op==0x5b } ?: return@mapNotNull null
                val value=fields.singleOrNull { it.owner==action && it.type=="I" && it.op==0x59 } ?: return@mapNotNull null
                Triple(action,name.name,value.name)
            }.toList()
            val (action,name,value)=candidates.singleOrNull() ?: return emptyList()
            val actionType=findType(action) ?: return emptyList()
            val params="Landroid/view/WindowManager\$LayoutParams;"
            val window="Landroid/view/Window;"
            val args=listOf("Ljava/util/List;")
            val result=mutableListOf<NativeOledActions.Match>()
            for(i in 0 until classes) {
                val members=declaredMembers(classOff+32*i)?.declarations.orEmpty()
                for(method in members) {
                    if(method.code<=0 || method.access and (0x8 or 0x1000 or 0x40)!=0)continue
                    val signature=call(method.index)
                    if(signature.result!="V" || signature.args!=args)continue
                    var test=-1
                    var branchEnd=-1
                    var register=-1
                    var readsWindow=false
                    var writesBrightness=false
                    var submitsWindow=false
                    if(!walkCode(method.code,4096) { at,word,op->
                        if(op==0x20 && u16(at+2)==actionType && test<0) {
                            test=at
                            register=word shr 8 and 0xf
                        } else if(test>=0 && at==test+4 && op==0x38 && word shr 8==register) {
                            branchEnd=at+2*u16(at+2).toShort()
                        } else if(at<branchEnd) {
                            val invoked=invokeOperand(at,op)
                            if(invoked==Call(window,"getAttributes",params,emptyList()))readsWindow=true
                            if(readsWindow && op==0x59 && fieldUse(u16(at+2),op)==FieldUse(params,"F","screenBrightness",op))writesBrightness=true
                            if(writesBrightness && invoked==Call(window,"setAttributes","V",listOf(params)))submitsWindow=true
                        }
                    } || !submitsWindow)continue
                    result.add(NativeOledActions.Match(javaName(action),name,value,javaName(signature.owner),signature.name))
                    require(result.size<=8)
                }
            }
            return result
        }

        /** Both native touch paths fall through to their superclass when manual admission is false. */
        /** Locate the KMP settings page's ordered visible-item list and the
         * native business key/title fields used by its Compose switch renderer.
         * The row models are in another DEX; live reflection validates them. */
        fun nativeSettingsRows():List<NativeSettingsRows.Match> {
            val owner="L"+NativeSettingsRows.PAGE.replace('.','/')+";"
            val list="Ljava/util/List;"
            val string="Ljava/lang/String;"
            fun runtime(type:String)=ComposeRuntimeRoles.runtimeDescriptor(type)
            fun getter(c:Call)=runtime(c.owner) && c.name=="getValue" && c.result=="Ljava/lang/Object;" && c.args.isEmpty()
            fun composition(m:Call)=m.args.any(::runtime)
            val root=findString("settings_root") ?:return emptyList()
            val off=declaredAt(owner) ?:return emptyList()
            val methods=declaredMembers(off)?.declarations.orEmpty().filter { it.code>0 && it.access and 8!=0 }
            val bodies=methods.mapNotNull { m->swipeCode(m.code)?.let { Triple(m,call(m.index),it) } }
            val results=linkedSetOf<NativeSettingsRows.Match>()
            for((method,ordered,body) in bodies) {
                if(ordered.result!=list || ordered.args.size!=2 || ordered.args.any { !it.startsWith("L") })continue
                var marker=false
                if(!walkCode(method.code,8192) { at,_,op->if(stringOperand(at,op)==root)marker=true } || !marker)continue
                val page=ordered.args[1]
                val pageId=body.calls.filter { it.owner==page && it.result==string && it.args.isEmpty() }.distinct().singleOrNull() ?:continue
                val pageItems=body.calls.filter { it.owner==page && it.result==list && it.args.isEmpty() }.distinct().singleOrNull() ?:continue
                if(body.calls.none { it.owner=="Lkotlin/collections/CollectionsKt;" && it.name=="sortedWith" && it.result==list } ||
                    body.calls.none(::getter))continue
                // Require the returned list to be used by the real Compose page.
                if(bodies.none { (_,m,code)->m.result=="V" && composition(m) &&
                    ordered in code.calls && code.calls.any { runtime(it.owner) && runtime(it.result) } })continue
                val model=body.fields.filter { it.op==0x54 && runtime(it.type) }.map { it.owner }.distinct().singleOrNull() ?:continue
                val renderers=bodies.filter { (_,m,code)->m.result=="V" && composition(m) &&
                    Call(model,"getType","I",emptyList()) in code.calls &&
                    code.fields.any { it.op==0x54 && it.owner==model && runtime(it.type) } &&
                    code.fields.any { it.op==0x54 && it.owner==model && it.type==string } }
                for((_,_,render) in renderers) {
                    val key=render.fields.filter { it.op==0x54 && it.owner==model && it.type==string }.distinct().singleOrNull() ?:continue
                    val title=render.fields.firstOrNull { it.op==0x54 && it.owner==model && runtime(it.type) } ?:continue
                    // Title state is also the first base-model state read by
                    // the ordinary action-row renderers. It is metadata only.
                    val actionRenderers=bodies.filter { (_,m,code)->m.result=="V" && composition(m) &&
                        code.fields.firstOrNull { it.op==0x54 && it.owner==model && runtime(it.type) }==title }
                    if(actionRenderers.size<2)continue
                    results.add(NativeSettingsRows.Match(ordered.name,javaName(ordered.args[0]),javaName(page),
                        pageId.name,pageItems.name,javaName(model),key.name,title.name))
                }
            }
            return results.toList()
        }
        fun nativeFeedRefresh():List<NativeFeedRefresh.Match> {
            val owner="L"+NativeFeedRefresh.LAYOUT.replace('.','/')+";"
            val motion="Landroid/view/MotionEvent;"
            val methods=declaredAt(owner)?.let(::declaredMembers)?.declarations.orEmpty()
            fun admission(name:String):Call? {
                val args=listOf(motion)
                val event=methods.singleOrNull { it.code>0 && call(it.index)==Call(owner,name,"Z",args) } ?: return null
                val hits=linkedSetOf<Call>()
                var candidate:Call?=null
                var result:Int?=null
                var expectedSuper=0
                if(!walkCode(event.code,8192) { at,word,op->
                    val c=invokeOperand(at,op)
                    when {
                        candidate!=null && at==expectedSuper && op==0x6f &&
                            c==Call("Landroid/widget/FrameLayout;",name,"Z",args) -> {
                            hits.add(requireNotNull(candidate))
                            candidate=null
                        }
                        candidate!=null && result!=null && op==0x39 && word ushr 8==result -> {
                            expectedSuper=at+4
                            result=null
                        }
                        candidate!=null && result==null && expectedSuper==0 && op==0x0a ->
                            result=word ushr 8
                        else -> {
                            result=null
                            expectedSuper=0
                            candidate=c?.takeIf { op==0x6e && it.owner==owner && it.result=="Z" && it.args.isEmpty() }
                        }
                    }
                })return null
                return hits.singleOrNull()
            }
            val intercept=admission("onInterceptTouchEvent") ?: return emptyList()
            if(admission("onTouchEvent")!=intercept)return emptyList()
            val gate=methods.singleOrNull { it.code>0 && call(it.index)==intercept } ?: return emptyList()
            val body=swipeCode(gate.code) ?: return emptyList()
            val dependency=body.fields.filter { it.owner==owner && it.op==0x54 }.map { it.type }.distinct().singleOrNull()
                ?: return emptyList()
            if(body.fields.none { it.owner==owner && it.op==0x55 && it.type=="Z" } ||
                body.fields.any { it.op in 0x59..0x5f || it.op in 0x67..0x6d } ||
                body.calls.any { it.owner!=dependency || it.args.isNotEmpty() } ||
                body.calls.map { it.result }.toSet()!=setOf("I","Z"))return emptyList()
            return listOf(NativeFeedRefresh.Match(intercept.name))
        }
        /** Locate the boolean decision whose false branch records the native ad-off reason. */
        fun pauseAdRequest():List<PauseAdRequestContract.Match> {
            val owner="L"+PauseAdRequestContract.OWNER.replace('.','/')+";"
            val adReason=findString("disablePlayletAd") ?: return emptyList()
            val placement=findString("series_pause_ad") ?: return emptyList()
            val tracker="Lcom/dragon/read/ad/monitor/AdBeforeReqTracker;"
            val off=declaredAt(owner) ?: return emptyList()
            val methods=declaredMembers(off)?.declarations.orEmpty()
            val results=linkedSetOf<PauseAdRequestContract.Match>()
            for(d in methods) {
                if(d.code<=0 || d.access and (8 or 0x40 or 0x400 or 0x1000)!=0)continue
                val request=call(d.index)
                if(request.name!="requestAd" || request.result!="V" || request.args.size!=2 ||
                    request.args.any { !it.startsWith("L") })continue
                val body=swipeCode(d.code) ?: continue
                var seesPlacement=false
                val instructions=ArrayList<Int>()
                if(!walkCode(d.code,8192) { at,_,op->
                    instructions.add(at)
                    if(stringOperand(at,op)==placement)seesPlacement=true
                } || !seesPlacement)continue
                for((i,at) in instructions.withIndex()) {
                    val op=u16(at) and 255
                    if(op!=0x71 || i+2>=instructions.size || u16(at) ushr 12!=0)continue
                    val gate=invokeOperand(at,op)?.takeIf { it.result=="Z" && it.args.isEmpty() } ?: continue
                    if(body.calls.count { it==gate }!=1)continue
                    val move=u16(instructions[i+1])
                    val branch=instructions[i+2]
                    val word=u16(branch)
                    if(move and 255!=0x0a || word and 255!=0x39 || move ushr 8!=word ushr 8)continue
                    val target=branch+u16(branch+2).toShort().toInt()*2
                    if(target<=branch || instructions.binarySearch(target)<0 || target-branch>96)continue
                    var reasonRegister=-1
                    var reasonReported=false
                    var exitsBranch=false
                    for(j in (i+3) until instructions.size) {
                        val current=instructions[j]
                        if(current>=target)break
                        val codeWord=u16(current)
                        val opcode=codeWord and 255
                        if(stringOperand(current,opcode)==adReason)reasonRegister=codeWord ushr 8
                        val report=invokeOperand(current,opcode)
                        if(reasonRegister>=0 && report!=null && report.owner==tracker && report.result=="V" &&
                            report.args==listOf("Ljava/lang/String;") && opcode==0x6e &&
                            codeWord ushr 12==2 && ((u16(current+4) ushr 4) and 15)==reasonRegister)reasonReported=true
                        if(reasonReported && when(opcode) {
                            0x0e -> true
                            0x28 -> current+(codeWord ushr 8).toByte().toInt()*2>target
                            0x29 -> current+u16(current+2).toShort().toInt()*2>target
                            0x2a -> current+u32(current+2)*2>target
                            else -> false
                        })exitsBranch=true
                    }
                    if(exitsBranch)results.add(PauseAdRequestContract.Match(javaName(request.args[0]),
                        javaName(request.args[1]),javaName(gate.owner),gate.name))
                    require(results.size<=8)
                }
            }
            return results.toList()
        }
        fun bottomCommercePromos():List<BottomCommercePromoContract.Match> {
            val contract=BottomCommercePromoContract
            val bubble="L"+contract.BUBBLE.replace('.','/')+";"
            val string="Ljava/lang/String;"
            val marker=findString(contract.MARKER) ?: return emptyList()
            val keyMarker=findString(contract.POPUP_TASK_METADATA) ?: return emptyList()
            if(findType(bubble)==null || findType(contract.TIPS_TYPE)==null)return emptyList()
            val indexes=methodsForProtos((0 until protos).filter {
                val p=proto(it)
                p.first=="Z" && p.second.size==2 && p.second[1]==bubble &&
                    p.second[0].startsWith("L") && p.second[0]!=bubble
            }).toSet()
            val matches=linkedSetOf<BottomCommercePromoContract.Match>()
            for(off in classesFor(indexes.map { u16(methodOff+8*it) }.toSet())) {
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.index !in indexes || d.code<=0 || d.code.toLong()+16>bytes.size || u32(d.code+12) !in 1..2048 || d.access and 8!=0 ||
                        d.access and (0x40 or 0x100 or 0x400 or 0x1000)!=0)continue
                    var admission=false
                    var taskKey=false
                    if(!walkCode(d.code,2048) { at,_,opcode->
                        when(stringOperand(at,opcode)) {
                            marker->admission=true
                            keyMarker->taskKey=true
                        }
                    } || !admission || !taskKey)continue
                    val body=swipeCode(d.code) ?: continue
                    val method=call(d.index)
                    val payload=body.calls.filter {
                        it.name=="<init>" && it.result=="V" && it.owner!=method.owner &&
                            it.args==listOf(string,string,contract.TIPS_TYPE)
                    }.distinct().singleOrNull()
                    val fields=setOf("text","iconUrl","taskKey").all {
                        FieldUse(bubble,string,it,0x54) in body.fields
                    }
                    val queues=body.calls.filter {
                        payload!=null && it.name!="<init>" && it.owner!=payload.owner && it.owner!=method.owner &&
                            it.result=="V" && it.args==listOf(payload.owner)
                    }.distinct()
                    if(BottomCommercePromoContract.Evidence(admission,taskKey,fields,payload!=null,queues.size==1).matches()) {
                        val popup=payload?.let { call -> findBottomCommercePopupQueue(call.owner,queues.single(),body) }
                        val match=BottomCommercePromoContract.Match(javaName(method.owner),method.name,javaName(method.args[0]),
                            popupQueue=popup)
                        if(BottomCommercePromoContract.Match.decode(match.encode())==match)matches.add(match)
                        require(matches.size<=8)
                    }
                }
            }
            return matches.toList()
        }
        /** Follow the verified commerce payload into the same manager's queue
         * submission, after immediate/delayed dispatch converges and before any
         * popup ticket is created. Require the model's unique JSON metadata. */
        private fun findBottomCommercePopupQueue(payload:String,dispatch:Call,producer:SwipeCode):BottomCommercePromoContract.PopupQueue? {
            val contract=BottomCommercePromoContract
            val json="Lorg/json/JSONObject;"
            val extra=producer.fields.filter { it.owner==payload && it.type==json && it.op==0x54 }
                .distinct().singleOrNull() ?: return null
            if(Call(json,"put",json,listOf("Ljava/lang/String;","Ljava/lang/Object;")) !in producer.calls)return null
            val owner=findType(dispatch.owner) ?: return null
            val declarations=classesFor(listOf(owner)).singleOrNull()?.let(::declaredMembers)?.declarations.orEmpty()
            val marker=findString(contract.POPUP_ENQUEUE_MARKER) ?: return null
            val dispatchBody=declarations.singleOrNull { it.code>0 && call(it.index)==dispatch }
                ?.let { swipeCode(it.code) } ?: return null
            val queue=declarations.filter { d->
                d.code>0 && d.access and 8!=0 && d.access and (0x40 or 0x100 or 0x400 or 0x1000)==0 &&
                    call(d.index).let { it!=dispatch && it.result=="V" && it.args==listOf(payload) && it in dispatchBody.calls } &&
                    u32(d.code+12) in 1..2048
            }.mapNotNull { d->
                var marked=false
                if(!walkCode(d.code,2048) { at,_,op->if(stringOperand(at,op)==marker)marked=true } || !marked)return@mapNotNull null
                val queueCode=swipeCode(d.code) ?: return@mapNotNull null
                if(queueCode.calls.none { it.owner=="Lcom/dragon/read/pop/PopProxy;" && it.name=="enqueue" &&
                    it.result=="V" && it.args==listOf("Landroid/app/Activity;","Lcom/dragon/read/pop/IProperties;",
                        "Lcom/dragon/read/pop/IPopProxy\$IRunnable;","Lcom/dragon/read/pop/IPopProxy\$IListener;",
                        "Ljava/lang/String;") })return@mapNotNull null
                call(d.index)
            }.distinct().singleOrNull() ?: return null
            return BottomCommercePromoContract.PopupQueue(javaName(queue.owner),queue.name,javaName(payload),extra.name)
        }

        /** The dedicated coupon branch may bypass the common ecommerce adapter.
         * Its mixed badge dispatcher is safe only with an exact runtime task guard. */
        fun bottomCommerceCoupons():List<BottomCommercePromoContract.Match> {
            val contract=BottomCommercePromoContract
            val bubble="L"+contract.BUBBLE.replace('.','/')+";"
            val activity="Landroid/app/Activity;"
            val string="Ljava/lang/String;"
            val coupon=findString(contract.COUPON_TASK) ?: return emptyList()
            val marker=findString("tryShowCommerceBadge，taskKey = ") ?: return emptyList()
            if(findType(bubble)==null || findType(activity)==null)return emptyList()
            val indexes=methodsForProtos((0 until protos).filter {
                val (result,args)=proto(it)
                result=="Z" && args.size==3 && args[0]==activity && args[2]==bubble &&
                    args[1].startsWith("L") && args[1]!=activity && args[1]!=bubble
            }).toSet()
            val out=linkedSetOf<BottomCommercePromoContract.Match>()
            for(off in classesFor(indexes.map { u16(methodOff+8*it) }.toSet())) {
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.index !in indexes || d.code<=0 || d.code.toLong()+16>bytes.size ||
                        u32(d.code+12) !in 1..2048 || d.access and (8 or 0x40 or 0x100 or 0x400 or 0x1000)!=0)continue
                    var task=false
                    var identified=false
                    if(!walkCode(d.code,2048) { at,_,op->
                        when(stringOperand(at,op)) {
                            coupon->task=true
                            marker->identified=true
                        }
                    } || !task || !identified)continue
                    val body=swipeCode(d.code) ?: continue
                    if(FieldUse(bubble,string,"taskKey",0x54) !in body.fields ||
                        FieldUse(bubble,"I","displayStyle",0x52) !in body.fields ||
                        body.calls.none { it==Call("Lkotlin/jvm/internal/Intrinsics;","areEqual","Z",
                            listOf("Ljava/lang/Object;","Ljava/lang/Object;")) } ||
                        body.calls.none { it==Call("Lcom/dragon/read/component/biz/api/NsUgDepend;","isInLuckyCatTab","Z",listOf(activity)) })continue
                    val method=call(d.index)
                    val carrier=method.args[1]
                    val schedule=body.calls.filter { candidate->
                        candidate.owner==carrier && candidate.result=="V" && candidate.args.size==2 &&
                            candidate.args[0]==bubble && candidate.args[1].startsWith("L") &&
                            body.calls.any { it.owner==candidate.args[1] && it.name=="<init>" && bubble in it.args }
                    }.distinct().singleOrNull() ?: continue
                    if(schedule.name=="<init>")continue
                    val match=BottomCommercePromoContract.Match(javaName(method.owner),method.name,javaName(carrier))
                    if(BottomCommercePromoContract.Match.decode(match.encode())==match)out.add(match)
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        /** Final presentation ports, after admission and before native/KMP state publication. */
        fun bottomCommerceRender(kmp:Boolean):List<BottomCommercePromoContract.Match> {
            val contract=BottomCommercePromoContract
            val string="Ljava/lang/String;"
            val bubble="L"+contract.BUBBLE.replace('.','/')+";"
            val vm="L"+contract.KMP_VIEW_MODEL.replace('.','/')+";"
            val marker=findString(if(kmp)contract.KMP_RENDER_MARKER else contract.NATIVE_RENDER_MARKER) ?: return emptyList()
            val indexes=methodsForProtos((0 until protos).filter {
                val (ret,args)=proto(it)
                ret=="V" && args.size==(if(kmp)4 else 5) &&
                    args.take(3)==listOf(string,"I",string) &&
                    args.last().startsWith("L") && (kmp || args[3]==bubble)
            }).filter { !kmp || descriptor(u16(methodOff+8*it))==vm }.toSet()
            val out=linkedSetOf<BottomCommercePromoContract.Match>()
            for(off in classesFor(indexes.map { u16(methodOff+8*it) }.toSet())) {
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.index !in indexes || d.code<=0 || d.code.toLong()+16>bytes.size ||
                        u32(d.code+12) !in 1..2048 || d.access and (8 or 0x40 or 0x100 or 0x400 or 0x1000)!=0)continue
                    var marked=false
                    if(!walkCode(d.code,2048) { at,_,op-> if(stringOperand(at,op)==marker)marked=true } || !marked)continue
                    val body=swipeCode(d.code) ?: continue
                    val method=call(d.index)
                    val evidence=if(kmp)body.calls.any {
                        it.owner=="Lkotlinx/coroutines/flow/MutableStateFlow;" && it.name=="setValue" &&
                            it.result=="V" && it.args==listOf("Ljava/lang/Object;")
                    } && body.calls.any {
                        it.name=="<init>" && it.result=="V" && it.args==method.args+"Z"
                    } else body.calls.any {
                        it.owner==vm && it.result=="V" && it.args.size==4 &&
                            it.args.take(3)==method.args.take(3)
                    } && body.calls.any {
                        it.args==listOf(bubble) && it.result.startsWith("L") && it.result!=bubble
                    }
                    if(!evidence)continue
                    // showBubbleText reads the carrier's task identity as its only
                    // carrier String. This is separately copied from the native
                    // TabBubble.taskKey on both audited hosts.
                    val taskField=if(kmp) body.fields.filter {
                        it.owner==method.args.last() && it.type==string && it.op==0x54
                    }.distinct().singleOrNull()?.name else null
                    val match=BottomCommercePromoContract.Match(javaName(method.owner),method.name,javaName(method.args.last()),
                        modelTaskKey=taskField)
                    if(BottomCommercePromoContract.Match.decode(match.encode())==match)out.add(match)
                    require(out.size<=8)
                }
            }
            return out.toList()
        }
        /** Find the typed pendant admission and prove its successor hands off
         * to the dedicated floating-tip service. The business key is not UI text. */
        fun pendantCouponTips():List<DynamicPromoPolicy.Coupon> {
            val policy=DynamicPromoPolicy
            val coupon=findString(policy.COUPON_KIND) ?: return emptyList()
            val floating="Lcom/bytedance/ug/sdk/novel/pendant/api/IPendantFloatTipsService;"
            if(findType(floating)==null)return emptyList()
            val string="Ljava/lang/String;"
            val function="L"+policy.FUNCTION.replace('.','/')+";"
            val prefix="L"+policy.PENDANT_OWNER_PREFIX.replace('.','/')
            val indexes=methodsForProtos((0 until protos).filter {
                val (ret,a)=proto(it)
                ret=="V" && a.size==7 && a.take(5)==listOf(string,"I",string,function,function) &&
                    a[5].startsWith("L") && a[6]==function
            }).filter { descriptor(u16(methodOff+8*it)).startsWith(prefix) }.toSet()
            val out=linkedSetOf<DynamicPromoPolicy.Coupon>()
            for(off in classesFor(indexes.map { u16(methodOff+8*it) }.toSet())) {
                val declarations=declaredMembers(off)?.declarations.orEmpty()
                for(d in declarations) {
                    if(d.index !in indexes || d.code<=0 || u32(d.code+12) !in 1..4096 ||
                        d.access and (8 or 0x40 or 0x100 or 0x400 or 0x1000)!=0)continue
                    var hasCoupon=false
                    if(!walkCode(d.code,4096) { at,_,op->if(stringOperand(at,op)==coupon)hasCoupon=true } || !hasCoupon)continue
                    val entry=call(d.index)
                    val body=swipeCode(d.code) ?: continue
                    if(Call(function,"invoke","Ljava/lang/Object;",emptyList()) !in body.calls)continue
                    val expected=listOf(entry.owner)+entry.args.dropLast(1)+listOf("Z",function,"I")
                    val handoff=body.calls.filter { it.owner==entry.owner && it.result=="V" && it.args==expected }
                        .distinct().singleOrNull() ?: continue
                    val presenter=declarations.singleOrNull { it.code>0 && it.access and 8!=0 && call(it.index)==handoff }
                        ?: continue
                    if(swipeCode(presenter.code)?.calls?.none {
                            (it.owner==floating && it.name=="tryShowFloatTips" && it.result=="V") ||
                            (it.owner.startsWith(floating.removeSuffix(";")+"$") &&
                                it.args.firstOrNull()==floating && it.result=="V" &&
                                it.args.count { arg->arg==function }>=2 && it.args.lastOrNull()=="I")
                        }!=false)continue
                    val match=DynamicPromoPolicy.Coupon(javaName(entry.owner),entry.name,javaName(entry.args[5]))
                    if(DynamicPromoPolicy.Coupon.decode(match.encode())==match)out.add(match)
                    require(out.size<=8)
                }
            }
            return out.toList()
        }

        /** Both cache and refreshed state render through the same dedicated
         * carousel. Recover the typed activity/material fields from the data
         * class formatter, never match displayed banner text or schema URLs. */
        fun mineActivityCarousels():List<DynamicPromoPolicy.Carousel> {
            val policy=DynamicPromoPolicy
            val owner="L"+policy.CAROUSEL.replace('.','/')+";"
            val list="Ljava/util/List;"
            val string="Ljava/lang/String;"
            val root=findType(owner) ?: return emptyList()
            val modelLabel=findString("MineBannerItem(id=") ?: return emptyList()
            val materialLabel=findString(", bannerMaterialId=") ?: return emptyList()
            val activityLabel=findString(", activityId=") ?: return emptyList()
            val render=classesFor(listOf(root)).singleOrNull()?.let(::declaredMembers)?.declarations.orEmpty()
                .mapNotNull { d->
                    if(d.code<=0 || d.access and 8==0 || d.access and (0x40 or 0x100 or 0x400 or 0x1000)!=0)return@mapNotNull null
                    val m=call(d.index)
                    val ix=m.args.indexOfLast(ComposeRuntimeRoles::runtimeDescriptor)
                    val masks=m.args.drop(ix+1)
                    if(m.result!="V" || m.args.firstOrNull()!=list || ix<1 ||
                        masks.size !in 2..3 || masks.any { it!="I" })return@mapNotNull null
                    val composer=m.args[ix]
                    val body=swipeCode(d.code) ?: return@mapNotNull null
                    if(Call(list,"isEmpty","Z",emptyList()) !in body.calls ||
                        body.calls.none { c->c.owner==composer && c.args==listOf("I") &&
                            ComposeRuntimeRoles.runtimeDescriptor(c.result) })return@mapNotNull null
                    val adapter=body.calls.filter { c->c.owner.startsWith(owner.removeSuffix(";")+"$") &&
                        c.name=="<init>" && c.args.size in 2..6 && c.args.all(ComposeRuntimeRoles::runtimeDescriptor) }
                        .distinct().singleOrNull() ?: return@mapNotNull null
                    m to adapter.owner
                }.singleOrNull() ?: return emptyList()
            val adapter=findType(render.second) ?: return emptyList()
            val castOwners=linkedSetOf<Int>()
            for(d in classesFor(listOf(adapter)).singleOrNull()?.let(::declaredMembers)?.declarations.orEmpty()) {
                if(d.code<=0 || u32(d.code+12) !in 1..4096)continue
                if(!walkCode(d.code,4096) { at,_,op->if(op==0x1f)castOwners.add(u16(at+2)) })return emptyList()
            }
            val matches=linkedSetOf<DynamicPromoPolicy.Carousel>()
            val toString=findString("toString") ?: return emptyList()
            val indexes=methodsNamed(toString).filter { u16(methodOff+8*it) in castOwners }.toSet()
            for(off in classesFor(castOwners)) {
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.index !in indexes || d.code<=0 || u32(d.code+12) !in 1..2048)continue
                    val m=call(d.index)
                    if(m.result!=string || m.args.isNotEmpty())continue
                    val found=linkedMapOf<Int,MutableSet<String>>()
                    var isBanner=false
                    var label:Int?=null
                    if(!walkCode(d.code,2048) { at,_,op->
                        val literal=stringOperand(at,op)
                        if(literal!=null) {
                            if(literal==modelLabel)isBanner=true
                            label=literal.takeIf { it==materialLabel || it==activityLabel }
                        }
                        if(op==0x54)label?.let {
                            val f=fieldUse(u16(at+2),op)
                            if(f.owner==m.owner && f.type==string)found.getOrPut(it) { linkedSetOf() }.add(f.name)
                            label=null
                        }
                    } || !isBanner)continue
                    val material=found[materialLabel]?.singleOrNull() ?: continue
                    val activity=found[activityLabel]?.singleOrNull() ?: continue
                    val match=DynamicPromoPolicy.Carousel(render.first.name,javaName(m.owner),material,activity)
                    if(DynamicPromoPolicy.Carousel.decode(match.encode())==match)matches.add(match)
                    require(matches.size<=8)
                }
            }
            return matches.toList()
        }
        /** Locate the ad-only request and cache transfer that share the same queue. */
        fun feedAdQueues():List<FeedAdCleaner.Match> {
            val manager="L"+FeedAdCleaner.MANAGER.replace('.','/')+";"
            val item="L"+FeedAdCleaner.ITEM.replace('.','/')+";"
            val config="Lcom/dragon/read/base/ssconfig/model/VideoFeedAdConfig;"
            val deque="Ljava/util/ArrayDeque;"
            val string="Ljava/lang/String;"
            val requestMarker=findString("开始请求广告，scene: ") ?: return emptyList()
            val transferMarker=findString("offerAdsFromCache() 入队广告数量: ") ?: return emptyList()
            if(findType(manager)==null || findType(item)==null)return emptyList()
            val requestSignature="V" to listOf(string)
            val transferSignature="V" to emptyList<String>()
            val candidates=methodsForProtos((0 until protos).filter {
                val signature=proto(it)
                signature==requestSignature || signature==transferSignature
            }).map { u16(methodOff+8*it) }.toSet()
            fun markedBody(code:Int,marker:Int):SwipeCode? {
                if(u32(code+12) !in 1..8192)return null
                var found=false
                val complete=walkCode(code,8192) { at,_,opcode->
                    if(stringOperand(at,opcode)==marker)found=true
                }
                return if(complete && found)swipeCode(code) else null
            }
            data class Transfer(val method:Call,val queue:FieldUse,val offer:Call)
            data class Request(val method:Call,val queue:FieldUse)
            val matches=linkedSetOf<FeedAdCleaner.Match>()
            for(off in classesFor(candidates)) {
                val requests=mutableListOf<Request>()
                val transfers=mutableListOf<Transfer>()
                for(d in declaredMembers(off)?.declarations.orEmpty()) {
                    if(d.code<=0 || d.access and 8==0 || d.access and (0x40 or 0x400 or 0x1000)!=0)continue
                    val method=call(d.index)
                    if(method.result!="V" || method.args.isNotEmpty() && method.args!=listOf(string))continue
                    val request=method.args.isNotEmpty()
                    val body=markedBody(d.code,if(request)requestMarker else transferMarker) ?: continue
                    val queue=body.fields.filter { it.op==0x62 && it.type==deque }.distinct().singleOrNull() ?: continue
                    if(Call(deque,"isEmpty","Z",emptyList()) !in body.calls)continue
                    if(request) {
                        if(body.fields.none { it==FieldUse(config,"Z","enableFeedDrawAd",0x55) } ||
                            body.calls.none { it==Call("Lio/reactivex/disposables/Disposable;","isDisposed","Z",emptyList()) } ||
                            body.calls.none { it.owner=="Lio/reactivex/Single;" && it.name=="subscribe" &&
                                it.result=="Lio/reactivex/disposables/Disposable;" })continue
                        requests.add(Request(method,queue))
                    } else {
                        if(Call(deque,"removeFirst","Ljava/lang/Object;",emptyList()) !in body.calls ||
                            body.fields.none { it==FieldUse(config,"I","expiredTime",0x52) })continue
                        val offer=body.calls.filter { it.owner==manager && it.name.startsWith("offer") &&
                            it.result=="V" && it.args==listOf(item) }.distinct().singleOrNull() ?: continue
                        transfers.add(Transfer(method,queue,offer))
                    }
                }
                for(request in requests)for(transfer in transfers) {
                    if(request.method.owner==transfer.method.owner && request.queue==transfer.queue)
                        matches.add(FeedAdCleaner.Match(javaName(request.method.owner),request.method.name,
                            transfer.method.name,transfer.offer.name))
                    require(matches.size<=8)
                }
            }
            return matches.toList()
        }
        /** Independent SDK proof for the add/remove/all operation dispatch.
         * Both audited APKs have the same instruction operands apart from
         * DEX-local method and field indexes. This proof lives in another DEX
         * from the business handoff and is joined before publishing its role. */
        fun extraSurfaceSdkEvidence():List<Int> {
            val surface="Landroid/view/Surface;"
            val videoSurface="Lcom/ss/texturerender/VideoSurface;"
            val texture="Lcom/ss/texturerender/VideoSurfaceTexture;"
            val renderer="Lcom/ss/texturerender/VideoTextureRenderer;"
            val message="Landroid/os/Message;"
            fun declared(owner:String,name:String,args:List<String>):Declaration? {
                val off=declaredAt(owner) ?: return null
                return declaredMembers(off)?.declarations?.singleOrNull {
                    it.code>0 && call(it.index)==Call(owner,name,"V",args)
                }
            }
            fun words(d:Declaration,size:Int,registers:Int,ins:Int):((Int)->Int)? {
                range(d.code,1,16)
                if(u16(d.code)!=registers || u16(d.code+2)!=ins || u32(d.code+12)!=size)return null
                range(d.code+16,size,2)
                return { i:Int->u16(d.code+16+2*i) }
            }
            val forward=declared(videoSurface,"setExtraRenderSurface",listOf(surface,"I")) ?: return emptyList()
            val f=words(forward,8,4,3) ?: return emptyList()
            if(f(0)!=0x1054 || f(2)!=0x0038 || f(3)!=5 || f(4)!=0x306e || f(6)!=0x0320 || f(7)!=0x000e ||
                fieldUse(f(1),0x54).let { it.owner!=videoSurface || it.type!=texture || it.name!="mSurfaceTexture" } ||
                call(f(5))!=Call(texture,"setExtraSurface","V",listOf(surface,"I")))return emptyList()
            val option=words(declared(videoSurface,"setIntOption",listOf("I","I")) ?: return emptyList(),89,5,3) ?: return emptyList()
            if(option(15)!=0x2054 || fieldUse(option(16),0x54)!=fieldUse(f(1),0x54) ||
                option(17)!=0x0038 || option(19)!=0x306e || option(21)!=0x0430 ||
                call(option(20))!=Call(texture,"setOption","V",listOf("I","I")) ||
                declared(texture,"setOption",listOf("I","I"))==null)return emptyList()
            // The common option-141 sparse-switch branch writes the actual
            // callback-enable integer, not a guessed facade property.
            val flagSetter=declared(texture,"setOption",listOf("I","I")) ?: return emptyList()
            val flagSize=u32(flagSetter.code+12)
            if(flagSize !in 1200..1400)return emptyList()
            val flagWords=words(flagSetter,flagSize,28,3) ?: return emptyList()
            if(flagWords(0)!=0x0108 || flagWords(1)!=25 || flagWords(2)!=0x0002 || flagWords(3)!=26 ||
                flagWords(4)!=0x0202 || flagWords(5)!=27 || flagWords(118)!=0x002c)return emptyList()
            fun signedWordPair(i:Int)=flagWords(i) or (flagWords(i+1) shl 16)
            val switchAt=118+signedWordPair(119)
            if(switchAt !in 0 until flagSize-1 || flagWords(switchAt)!=0x0200)return emptyList()
            val count=flagWords(switchAt+1)
            if(count !in 1..128 || switchAt.toLong()+2L+4L*count>flagSize)return emptyList()
            val optionIndex=(0 until count).singleOrNull { signedWordPair(switchAt+2+it*2)==141 } ?: return emptyList()
            val flagTarget=118+signedWordPair(switchAt+2+2*count+2*optionIndex)
            if(flagTarget !in 0 until flagSize-1 || flagWords(flagTarget)!=0x1259 ||
                fieldUse(flagWords(flagTarget+1),0x59).let { it.owner!=texture || it.name!="mEnableExtraSurfaceRenderCallback" || it.type!="I" })return emptyList()
            fun primary(owner:String):Declaration? {
                val off=declaredAt(owner) ?: return null
                return declaredMembers(off)?.declarations?.singleOrNull {
                    it.code>0 && call(it.index)==Call(owner,"getRenderSurface",surface,emptyList())
                }
            }
            val primaryForward=words(primary(videoSurface) ?: return emptyList(),11,2,1) ?: return emptyList()
            if(primaryForward(0)!=0x1054 || fieldUse(primaryForward(1),0x54)!=fieldUse(f(1),0x54) ||
                primaryForward(2)!=0x0038 || primaryForward(4)!=0x106e || primaryForward(6)!=0 ||
                call(primaryForward(5))!=Call(texture,"getRenderSurface",surface,emptyList()) || primary(texture)==null)return emptyList()
            val enqueue=declared(texture,"setExtraSurface",listOf(surface,"I")) ?: return emptyList()
            val q=words(enqueue,79,7,3) ?: return emptyList()
            if(q(34)!=0x0113 || q(35)!=25 || q(36)!=0x206e || q(38)!=0x0010 ||
                call(q(37))!=Call("Landroid/os/Handler;","obtainMessage",message,listOf("I")) ||
                q(40)!=0x0659 || fieldUse(q(41),0x59).let { it.owner!=message || it.name!="arg1" || it.type!="I" } ||
                q(62)!=0x206e || call(q(63))!=Call("Landroid/os/Handler;","sendMessage","Z",listOf(message)))return emptyList()
            val dispatch=declared(renderer,"handleGLThreadMessage",listOf(message)) ?: return emptyList()
            val w=words(dispatch,318,8,2) ?: return emptyList()
            val literal=mapOf(2 to 0x7152,8 to 0x0213,9 to 25,14 to 0x1512,15 to 0x2132,16 to 0x00b9,
                216 to 0x7752,218 to 0x5733,219 to 6,220 to 0x206e,222 to 0x0010,224 to 0x2212,
                225 to 0x2733,226 to 6,227 to 0x206e,229 to 0x0010,231 to 0x3112,232 to 0x1733,
                233 to 6,234 to 0x106e,236 to 0)
            if(literal.any { (i,value)->w(i)!=value } ||
                fieldUse(w(3),0x52).let { it.owner!=message || it.name!="what" || it.type!="I" } ||
                fieldUse(w(217),0x52).let { it.owner!=message || it.name!="arg1" || it.type!="I" } ||
                call(w(221))!=Call(texture,"initExtraSurface","V",listOf(surface)) ||
                call(w(228))!=Call(texture,"releaseExtraSurface","V",listOf(surface)) ||
                call(w(235))!=Call(texture,"releaseAllExtraSurface","V",emptyList()))return emptyList()
            // The same physical map is written by add and read/removed by
            // retirement, including the clear-all iterator. The SDK API
            // itself only enqueues a message, so its return is not proof.
            val add=words(declared(texture,"initExtraSurface",listOf(surface)) ?: return emptyList(),105,7,2) ?: return emptyList()
            val remove=words(declared(texture,"releaseExtraSurface",listOf(surface)) ?: return emptyList(),109,7,2) ?: return emptyList()
            val clear=words(declared(texture,"releaseAllExtraSurface",emptyList()) ?: return emptyList(),85,7,1) ?: return emptyList()
            val map=fieldUse(add(59),0x54)
            if(map.owner!=texture || map.name!="mExtraSurfaceMap" || map.type!="Ljava/util/HashMap;" ||
                add(58)!=0x5154 || add(60)!=0x306e ||
                call(add(61))!=Call("Ljava/util/HashMap;","put","Ljava/lang/Object;",listOf("Ljava/lang/Object;","Ljava/lang/Object;")) ||
                remove(43)!=0x5054 || fieldUse(remove(44),0x54)!=map ||
                remove(62)!=0x5154 || fieldUse(remove(63),0x54)!=map || remove(64)!=0x206e ||
                call(remove(65))!=Call("Ljava/util/HashMap;","remove","Ljava/lang/Object;",listOf("Ljava/lang/Object;")) ||
                clear(0)!=0x6054 || fieldUse(clear(1),0x54)!=map || clear(80)!=0x1072 ||
                call(clear(81))!=Call("Ljava/util/Iterator;","remove","V",emptyList()))return emptyList()
            return listOf(1)
        }
        /** Read the option and add operation used together by native handoff. */
        fun extraSurfaceOutputs():List<ExtraSurfaceMiniBackend.OutputRole> {
            val owner="Lcom/dragon/read/component/shortvideo/impl/v2/core/render/TextureRenderSurfaceHandoffSession;"
            val videoSurface="Lcom/ss/texturerender/VideoSurface;"
            val surface="Landroid/view/Surface;"
            val option=Call(videoSurface,"setIntOption","V",listOf("I","I"))
            val output=Call(videoSurface,"setExtraRenderSurface","V",listOf(surface,"I"))
            val getter=Call("Lcom/ss/ttvideoengine/TTVideoEngine;","getTextureSurface",videoSurface,emptyList())
            val off=declaredAt(owner) ?: return emptyList()
            val methods=declaredMembers(off)?.declarations?.filter { it.code>0 }.orEmpty()
            val start=methods.singleOrNull { call(it.index)==Call(owner,"start","V",emptyList()) } ?: return emptyList()
            val body=swipeCode(start.code) ?: return emptyList()
            if(getter !in body.calls || body.calls.count { it==option }!=1 || body.calls.count { it==output }!=1)return emptyList()
            val positions=ArrayDeque<Int>(5)
            val found=linkedSetOf<ExtraSurfaceMiniBackend.OutputRole>()
            fun op(at:Int)=u16(at) and 255
            if(!walkCode(start.code,8192) { at,word,opcode->
                if(opcode==0x6e && word ushr 12==3 && invokeOperand(at,opcode)==output &&
                    positions.size==5 && positions.map(::op)==listOf(0x13,0x12,0x6e,0x5c,0x54)) {
                    val (key,enable,configure,flag,target)=positions.toList()
                    val keyRegister=u16(key) ushr 8
                    val enableRegister=(u16(enable) ushr 8) and 15
                    val configArgs=u16(configure+4)
                    val outputArgs=u16(at+4)
                    val targetField=fieldUse(u16(target+2),0x54)
                    val flagField=fieldUse(u16(flag+2),0x5c)
                    if(u16(enable) ushr 12==1 && u16(configure) ushr 12==3 && invokeOperand(configure,0x6e)==option &&
                        (configArgs and 15)==(outputArgs and 15) && ((configArgs ushr 4) and 15)==keyRegister &&
                        ((configArgs ushr 8) and 15)==enableRegister && ((outputArgs ushr 8) and 15)==enableRegister &&
                        ((u16(target) ushr 8) and 15)==((outputArgs ushr 4) and 15) &&
                        ((u16(flag) ushr 8) and 15)==enableRegister && u16(flag) ushr 12==u16(target) ushr 12 &&
                        targetField.owner==owner && targetField.type==surface && flagField.owner==owner && flagField.type=="Z") {
                        val keyValue=u16(key+2).toShort().toInt()
                        if(keyValue>0)found.add(ExtraSurfaceMiniBackend.OutputRole(keyValue,1))
                    }
                }
                if(positions.size==5)positions.removeFirst()
                positions.addLast(at)
            })return emptyList()
            val role=found.singleOrNull() ?: return emptyList()
            val backendHandler=Call(videoSurface,"getRenderhandler","Landroid/os/Handler;",emptyList())
            val clear=methods.filter { it!=start }.filter { method->
                val code=swipeCode(method.code) ?: return@filter false
                if(backendHandler !in code.calls || code.calls.none { it.owner==videoSurface &&
                        it.name=="setOnExtraSurfaceDrawListener" })return@filter false
                var prior=0
                var clears=false
                walkCode(method.code,8192) { at,_,opcode->
                    if(opcode==0x6e && invokeOperand(at,opcode)==option && prior>0 && op(prior)==0x13 &&
                        u16(prior+2)==role.option && u16(prior) ushr 8==((u16(at+4) ushr 4) and 15))clears=true
                    prior=at
                } && clears
            }
            return if(clear.size==1)listOf(role) else emptyList()
        }
        /** Join the native entrance reducer and its recycle path by the same
         * controller, session and pooled view fields. */
        fun sameProductHotspots():List<SameProductHotspots.Match> {
            val seed="Lcom/dragon/read/component/shortvideo/impl/sameproduct/aiseed/"
            val state=seed+"EntranceStateStore\$a;"
            val header="Lcom/dragon/read/component/shortvideo/impl/infoheader/"
            val context="Landroid/content/Context;"
            val obj="Ljava/lang/Object;"
            val emit=findString("emit") ?: return emptyList()
            val marker=findString("[anchor][emit] key=") ?: return emptyList()
            val releaseMarker=findString("[anchor][recycle] release: containerId=") ?: return emptyList()
            val candidates=methodsNamed(emit).filter {
                val m=call(it)
                m.owner.startsWith(header) && m.args==listOf(obj,"Lkotlin/coroutines/Continuation;") && m.result==obj
            }
            val matches=linkedSetOf<SameProductHotspots.Match>()
            for(id in candidates) {
                val method=call(id)
                val owner=declaredAt(method.owner) ?: continue
                val declaration=declaredMembers(owner)?.declarations?.singleOrNull { it.index==id && it.code>0 } ?: continue
                var emitsState=false
                var logsEntrance=false
                if(!walkCode(declaration.code,8192) { at,_,op->
                    if(op==0x1f && descriptor(u16(at+2))==state)emitsState=true
                    if(stringOperand(at,op)==marker)logsEntrance=true
                } || !emitsState || !logsEntrance)continue
                val e=swipeCode(declaration.code) ?: continue
                val recycleCalls=e.calls.filter { it.owner.startsWith(header) && it.result=="V" && it.args==listOf("Z") }.distinct()
                for(recycle in recycleCalls) {
                    val parent=e.fields.filter { it.owner==method.owner && it.type==recycle.owner && it.op==0x54 }
                        .distinct().singleOrNull() ?: continue
                    val ctx=e.fields.filter { it.owner==recycle.owner && it.type==context && it.op==0x54 }
                        .distinct().singleOrNull() ?: continue
                    val controller=declaredAt(recycle.owner) ?: continue
                    val recycleDecl=declaredMembers(controller)?.declarations?.singleOrNull { it.code>0 && call(it.index)==recycle } ?: continue
                    var logsRecycle=false
                    if(!walkCode(recycleDecl.code,8192) { at,_,op->
                        if(stringOperand(at,op)==releaseMarker)logsRecycle=true
                    } || !logsRecycle)continue
                    val body=swipeCode(recycleDecl.code) ?: continue
                    val slot=body.fields.filter { it.owner==recycle.owner && it.op==0x5b &&
                        it.copy(op=0x54) in body.fields && it in e.fields }.distinct().singleOrNull() ?: continue
                    val view=body.fields.filter { f->f.owner==slot.type && f.op==0x54 && f.type.startsWith(seed) &&
                        body.calls.any { it==Call(f.type,"getContainerId","Ljava/lang/String;",emptyList()) }
                    }.distinct().singleOrNull() ?: continue
                    matches.add(SameProductHotspots.Match(javaName(method.owner),parent.name,ctx.name,slot.name,view.name,recycle.name))
                    require(matches.size<=8)
                }
            }
            return matches.toList()
        }
        /** Native feed-to-series handoff roles. Join the entry's symbolic
         * calls to the adapter cache, pause and restore implementation, rather
         * than inferring a current player from a pair of same-typed fields. */
        fun nativeEntryEvidence():NativeEntryRoles.Evidence {
            val adapter=SwipeReleaseRoles.ADAPTER_DESC
            val handler=SwipeReleaseRoles.HANDLER_DESC
            val feed="Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/e;"
            val string="Ljava/lang/String;"
            val context="Landroid/content/Context;"
            val api="Lcom/dragon/read/component/shortvideo/api/ShortSeriesApi;"
            val launchArgs="Lcom/dragon/read/component/shortvideo/api/model/ShortSeriesLaunchArgs;"
            val video="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val cacheArgs=listOf("I",string,string,"Z","Z")
            val entryArgs=listOf("Z",string,"Landroid/os/Bundle;","Z","Ljava/lang/Integer;","Ljava/lang/Boolean;","Ljava/lang/Boolean;")
            fun declarations(desc:String):List<Declaration> {
                val owner=findType(desc) ?: return emptyList()
                val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
                val data=u32(off+24)
                return if(data==0)emptyList() else classMembers(data).declarations.filter {
                    it.code>0 && it.access and (8 or 0x400 or 0x1000 or 0x40)==0
                }
            }
            fun hasStrings(code:Int,vararg values:String):Boolean {
                val wanted=findStrings(values.toList()).toSet()
                if(wanted.size!=values.size)return false
                val seen=linkedSetOf<Int>()
                return walkCode(code,8192) { at,_,op->stringOperand(at,op)?.takeIf { it in wanted }?.let(seen::add) } && seen==wanted
            }
            fun access(body:SwipeCode,method:String,result:String):NativeEntryRoles.Access? {
                val getter=body.calls.filter { it.owner==adapter && it.result==handler && it.args.isEmpty() }.distinct().singleOrNull() ?: return null
                val player=body.fields.filter { it.owner==handler && it.op==0x54 && body.calls.any { c->
                    c.owner==it.type && c.name==method && c.args.isEmpty() && (result.isEmpty() || c.result==result)
                } }.distinct().singleOrNull() ?: return null
                return NativeEntryRoles.Access(getter.name,player.name,player.type)
            }
            data class Pause(val name:String,val access:NativeEntryRoles.Access)
            data class Cache(val name:String,val access:NativeEntryRoles.Access,val entity:String,val repo:String)
            val pauses=ArrayList<Pause>();val caches=ArrayList<Cache>();val restores=ArrayList<Cache>()
            for(d in declarations(adapter)) {
                val m=call(d.index)
                if(m.result=="V" && m.args.isEmpty()) {
                    val body=swipeCode(d.code) ?: continue
                    val a=access(body,"isPlaying","Z") ?: continue
                    val g=Call(adapter,a.getter,handler,emptyList())
                    if(body.calls.takeLast(4)==listOf(g,Call(a.player,"isPlaying","Z",emptyList()),g,Call(a.player,"pause","V",emptyList())))
                        pauses.add(Pause(m.name,a))
                } else if(m.result=="V" && m.args==cacheArgs && hasStrings(d.code,"cacheSharePlayerAndUnBindCurPlayer from: ")) {
                    val body=swipeCode(d.code) ?: continue
                    val a=access(body,"getSurfaceHolder","") ?: continue
                    val entity=body.calls.filter { it.name=="<init>" && it.result=="V" &&
                        it.args==listOf(a.player,"Z","I","I","Z") }.map { it.owner }.distinct().singleOrNull() ?: continue
                    val repository=body.calls.filter { it.result=="V" && it.args==listOf(string,entity) }
                        .map { it.owner }.distinct().singleOrNull() ?: continue
                    caches.add(Cache(m.name,a,entity,repository))
                } else if(m.result=="Z" && m.args==listOf("Z") && hasStrings(d.code,"resumeSharePlayer:")) {
                    val body=swipeCode(d.code) ?: continue
                    val a=access(body,"isPlaying","Z") ?: continue
                    val entity=body.fields.filter { it.op==0x54 && it.owner!=adapter && it.owner!=handler && it.type==a.player }
                        .map { it.owner }.distinct().filter { owner->
                            body.calls.any { it.result==owner && it.args==listOf(string) }
                        }.singleOrNull() ?: continue
                    val repository=body.calls.filter { it.result==entity && it.args==listOf(string) }
                        .map { it.owner }.distinct().singleOrNull() ?: continue
                    if(body.fields.none { it.owner==handler && it.name==a.current && it.type==a.player && it.op==0x5b } ||
                        body.calls.none { it.owner==repository && it.result=="V" && it.args==listOf(string) } ||
                        listOf("getDuration","getCurrentPlaybackTime").any { Call(a.player,it,"I",emptyList()) !in body.calls })continue
                    restores.add(Cache(m.name,a,entity,repository))
                }
                require(pauses.size<=8 && caches.size<=8 && restores.size<=8)
            }
            val adapterEvidence=ArrayList<NativeEntryRoles.Adapter>()
            for(p in pauses)for(c in caches)for(r in restores) {
                if(p.access==c.access && c.access==r.access && c.entity==r.entity && c.repo==r.repo)
                    adapterEvidence.add(NativeEntryRoles.Adapter(p.name,c.name,r.name,p.access))
                require(adapterEvidence.size<=8)
            }
            val entries=ArrayList<NativeEntryRoles.Entry>()
            for(d in declarations(feed)) {
                val m=call(d.index)
                if(m.result!="V" || m.args!=entryArgs ||
                    !hasStrings(d.code,"share_current_player","[tryShareCurrentPlayer] fail, vid not same!"))continue
                val body=swipeCode(d.code) ?: continue
                val a=access(body,"isPlaying","Z") ?: continue
                if(body.fields.none { it.owner==video && it.name=="vid" && it.type==string && it.op==0x54 })continue
                val ctx=body.fields.filter { it.owner==adapter && it.type==context && it.op==0x54 }.distinct().singleOrNull() ?: continue
                val cache=body.calls.filter { it.owner==adapter && it.result=="V" && it.args==cacheArgs }.distinct().singleOrNull() ?: continue
                val launch=body.calls.indices.filter { body.calls[it]==Call(api,"openShortSeriesActivityForResult","V",listOf(launchArgs)) }.singleOrNull() ?: continue
                for(pause in body.calls.drop(launch+1).filter { it.owner==adapter && it.result=="V" && it.args.isEmpty() }.distinct())
                    entries.add(NativeEntryRoles.Entry(m.name,pause.name,cache.name,a,ctx.name))
                require(entries.size<=8)
            }
            return NativeEntryRoles.Evidence(entries,adapterEvidence)
        }
        /** The native series exit writes a static manager wrapper/model/queue,
         * binds an invisible host, and invokes the original radio/no-surface
         * roles. Join that proof to the manager's real transport bodies. */
        fun seriesExitEvidence():SeriesExitRoles.Evidence {
            val fragment="Lcom/dragon/read/component/shortvideo/impl/v2/ShortSeriesSingleFragment;"
            val base="Lcom/dragon/read/component/shortvideo/impl/AbsSeriesFragment;"
            val activity="Lcom/dragon/read/component/shortvideo/impl/ShortSeriesActivity;"
            val adapter=SwipeReleaseRoles.ADAPTER_DESC
            val seriesAdapter="Lcom/dragon/read/component/shortvideo/impl/v2/view/adapter/f;"
            val handler=SwipeReleaseRoles.HANDLER_DESC
            val video="Lcom/dragon/read/component/shortvideo/data/saas/video/SaasVideoData;"
            val bundle="Landroid/os/Bundle;"
            val string="Ljava/lang/String;"
            val list="Ljava/util/List;"
            val array="Ljava/util/ArrayList;"
            val frame="Landroid/widget/FrameLayout;"
            fun concrete(d:Declaration)=d.code>0 && d.access and (8 or 0x400 or 0x1000 or 0x40)==0
            fun declarations(desc:String):List<Declaration> {
                val owner=findType(desc) ?: return emptyList()
                val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
                val data=u32(off+24)
                return if(data==0)emptyList() else classMembers(data).declarations.filter(::concrete)
            }
            fun hasStrings(code:Int,vararg values:String):Boolean {
                val wanted=findStrings(values.toList()).toSet()
                if(wanted.size!=values.size)return false
                val seen=linkedSetOf<Int>()
                return walkCode(code,8192) { at,_,op->stringOperand(at,op)?.takeIf { it in wanted }?.let(seen::add) } && seen==wanted
            }
            fun field(body:SwipeCode,owner:String,type:String,op:Int)=body.fields.filter {
                it.owner==owner && it.type==type && it.op==op
            }.distinct().singleOrNull()
            fun body(d:Declaration)=swipeCode(d.code)
            val extras=declarations(activity).mapNotNull { d->
                val m=call(d.index)
                if(m.result!=bundle || m.args.isNotEmpty())return@mapNotNull null
                val b=body(d) ?: return@mapNotNull null
                m.name.takeIf { b.calls.size==2 && b.calls[0].name=="getIntent" &&
                    b.calls[0].result=="Landroid/content/Intent;" && b.calls[0].args.isEmpty() &&
                    b.calls[1]==Call("Landroid/content/Intent;","getExtras",bundle,emptyList()) }
            }.distinct()
            require(extras.size<=8)
            val transfers=ArrayList<SeriesExitRoles.Transfer>()
            val fragmentMethods=declarations(fragment).filter { call(it.index).args.isEmpty() }
            for(d in fragmentMethods) {
                val m=call(d.index)
                if(m.result !in setOf("V","Z") || !hasStrings(d.code,"back_from_inner_page","play vid = ",", sharePlayerWrapper = "))continue
                val b=body(d) ?: continue
                val current=b.fields.filter { it.owner==handler && it.op==0x54 &&
                    Call(it.type,"isPlaying","Z",emptyList()) in b.calls }.distinct().singleOrNull() ?: continue
                val player=current.type
                val getter=b.calls.filter { it.owner==adapter && it.result==handler && it.args.isEmpty() }.distinct().singleOrNull() ?: continue
                val manager=b.fields.filter { it.type==player && it.op==0x69 && field(b,it.owner,it.owner,0x62)!=null }
                    .map { it.owner }.distinct().singleOrNull() ?: continue
                val singleton=field(b,manager,manager,0x62) ?: continue
                val wrapper=field(b,manager,player,0x69) ?: continue
                val model=field(b,manager,video,0x69) ?: continue
                val queue=field(b,manager,list,0x62) ?: continue
                if(Call(array,"clear","V",emptyList()) !in b.calls ||
                    Call(array,"addAll","Z",listOf("Ljava/util/Collection;")) !in b.calls ||
                    field(b,video,string,0x54)?.name!="vid")continue
                val bind=b.calls.filter { it.owner==player && it.result=="V" && it.args.size==6 &&
                    it.args[0]==frame && it.args.drop(2)==listOf("Z","Z","Z","Ljava/lang/Integer;") }.distinct().singleOrNull() ?: continue
                val flags=b.calls.drop(b.calls.indexOf(bind)+1).filter { it.owner==player && it.result=="V" && it.args==listOf("Z") }
                if(flags.size!=2 || flags[0]==flags[1])continue
                val mg=SeriesExitRoles.Manager(manager,singleton.name,wrapper.name,model.name,queue.name,player)
                // The exit writes more than one integer. Join the actual queue
                // cursor with the independent manager transport body below.
                val positions=b.fields.filter { it.owner==manager && it.type=="I" && it.op==0x67 }.map { it.name }.distinct()
                if(positions.isEmpty() || positions.size>8)continue
                for(e in fragmentMethods) {
                    val em=call(e.index)
                    if(em.result!="Z" || em !in b.calls || !hasStrings(e.code,"key_exit_with_audio_player"))continue
                    val eb=body(e) ?: continue
                    val context=eb.fields.filter { it.owner==base && it.op==0x54 }.distinct().singleOrNull() ?: continue
                    val bf=eb.fields.filter { it.type==bundle && it.op==0x54 }.distinct().singleOrNull() ?: continue
                    val cm=eb.calls.filter { it.args.isEmpty() && it.result.startsWith("L") }.distinct().singleOrNull() ?: continue
                    if(Call(bundle,"getBoolean","Z",listOf(string,"Z")) !in eb.calls)continue
                    for(pr in fragmentMethods) {
                        val pm=call(pr.index)
                        if(pm.result!="V" || !hasStrings(pr.code,"key_enable_share_player_when_exit"))continue
                        val pb=body(pr) ?: continue
                        if(context !in pb.fields || bf !in pb.fields || cm !in pb.calls || em !in pb.calls)continue
                        val ad=pb.calls.filter { it.owner==fragment && it.args.isEmpty() && it.result==seriesAdapter }.distinct().singleOrNull() ?: continue
                        if(ad !in b.calls)continue
                        // Verify the getter is a direct adapter-field read or
                        // a single delegation to that exact read.
                        fun readOnly(call:Call,depth:Int):Boolean {
                            if(depth>3 || call.args.isNotEmpty())return false
                            // Newer APKs delegate via an inherited, typed
                            // adapter accessor in a different DEX file.
                            if(call.owner==base && call.result==adapter) {
                                val decl=declarations(base).singleOrNull { this.call(it.index)==call }
                                if(decl==null)return true // verified by the live base-class contract
                                val code=body(decl) ?:return false
                                return code.fields.any { it.owner==base && it.type==adapter && it.op==0x54 } &&
                                    code.fields.all { it.op==0x54 } &&
                                    code.calls.all { it.owner=="Lkotlin/jvm/internal/Intrinsics;" }
                            }
                            val decl=fragmentMethods.singleOrNull { this.call(it.index)==call } ?: return false
                            val code=body(decl) ?: return false
                            if(code.fields.any { it.owner==base && it.type==adapter && it.op==0x54 } &&
                                code.fields.all { it.op==0x54 } &&
                                code.calls.all { it.owner=="Lkotlin/jvm/internal/Intrinsics;" })return true
                            val delegate=code.calls.filterNot { it.owner=="Lkotlin/jvm/internal/Intrinsics;" }
                                .singleOrNull() ?: return false
                            return code.fields.isEmpty() && delegate.owner in setOf(fragment,base) &&
                                delegate.args.isEmpty() && delegate.result in setOf(seriesAdapter,adapter) &&
                                readOnly(delegate,depth+1)
                        }
                        if(!readOnly(ad,0))continue
                        val ctx=SeriesExitRoles.Context(context.name,context.type,cm.owner,cm.name,cm.result,bf.owner,bf.name)
                        for(position in positions)transfers.add(SeriesExitRoles.Transfer(mg,getter.name,current.name,bind.name,flags[0].name,flags[1].name,
                            m.name,m.result,em.name,pm.name,ad.name,ctx,position))
                        require(transfers.size<=8)
                    }
                }
            }
            val managers=ArrayList<SeriesExitRoles.ManagerEvidence>()
            val nextName=findString("playNext")
            if(nextName!=null) {
                val owners=methodsNamed(nextName).filter { call(it).args.isEmpty() && call(it).result=="V" }
                    .map { u16(methodOff+8*it) }.distinct().take(129).toList()
                require(owners.size<=128)
                for(off in classesFor(owners)) {
                    val owner=descriptor(u32(off));val data=u32(off+24)
                    if(data==0)continue
                    val methods=classMembers(data).declarations.filter { concrete(it) && call(it.index).args.isEmpty() && call(it.index).result=="V" }
                    fun named(name:String)=methods.singleOrNull { call(it.index).name==name }
                    val nd=named("playNext") ?: continue
                    if(!hasStrings(nd.code,"playNext, nextPosition = "))continue
                    val nb=body(nd) ?: continue
                    // Both audited implementations start by reading the static
                    // cursor and adding one. The old APK uses add-int/lit8,
                    // the newer one uses const/4 + add-int/2addr.
                    fun position(d:Declaration,delta:Int):FieldUse? {
                        range(d.code,1,16)
                        if(u32(d.code+12)<4)return null
                        range(d.code+16,4,2)
                        val at=d.code+16
                        if(u16(at)!=0x0060)return null
                        val literal=if(delta==1)0x0100 else 0xff00
                        val direct=u16(at+4)==0x00d8 && u16(at+6)==literal
                        val plus=delta==1 && u16(at+4)==0x1112 && u16(at+6)==0x10b0
                        if(!direct && !plus)return null
                        return fieldUse(u16(at+2),0x60).takeIf { it.owner==owner && it.type=="I" }
                    }
                    val cursor=position(nd,1) ?: continue
                    val rd=named("release") ?: continue
                    val rb=body(rd) ?: continue
                    val pause=body(named("pause") ?: continue) ?: continue
                    val resume=body(named("resume") ?: continue) ?: continue
                    val wrapper=rb.fields.filter { it.owner==owner && it.op==0x69 &&
                        Call(it.type,"release","V",emptyList()) in rb.calls }.distinct().singleOrNull() ?: continue
                    val player=wrapper.type
                    val model=field(rb,owner,video,0x69) ?: continue
                    val queue=field(rb,owner,list,0x62) ?: continue
                    fun transport(code:SwipeCode,method:String)=field(code,owner,player,0x62)?.name==wrapper.name &&
                        Call(player,method,"V",emptyList()) in code.calls
                    fun episode(code:SwipeCode)=wrapper in code.fields && model in code.fields && queue in code.fields &&
                        cursor in code.fields && cursor.copy(op=0x67) in code.fields &&
                        Call(array,"get","Ljava/lang/Object;",listOf("I")) in code.calls &&
                        Call(player,"release","V",emptyList()) in code.calls
                    if(!transport(pause,"pause") || !transport(resume,"resume") ||
                        cursor.copy(op=0x67) !in rb.fields || Call(array,"clear","V",emptyList()) !in rb.calls || !episode(nb))continue
                    val previous=methods.filter { hasStrings(it.code,"playPre, nextPosition = ") }
                        .filter { position(it,-1)==cursor && body(it)?.let(::episode)==true }.map { call(it.index).name }.distinct()
                    if(previous.size>1)continue
                    managers.add(SeriesExitRoles.ManagerEvidence(owner,wrapper.name,model.name,queue.name,player,previous.singleOrNull(),cursor.name))
                    require(managers.size<=8)
                }
            }
            return SeriesExitRoles.Evidence(transfers,managers,extras)
        }
        /** The exact Activity back entry and presenter body may be in
         * different DEX files. Export symbolic role evidence separately. */
        fun seriesPageEvidence():SeriesPageRoles.Evidence {
            val activity="Lcom/dragon/read/component/shortvideo/impl/ShortSeriesActivity;"
            val pager="Landroidx/viewpager/widget/ViewPager;"
            val string="Ljava/lang/String;"
            val fragment="Landroidx/fragment/app/Fragment;"
            fun concrete(d:Declaration)=d.code>0 && d.access and (8 or 0x400 or 0x1000 or 0x40)==0
            fun declarations(type:Int):List<Declaration> {
                val off=classesFor(listOf(type)).singleOrNull() ?: return emptyList()
                val data=u32(off+24)
                return if(data==0)emptyList() else classMembers(data).declarations
            }
            val activityEvidence=ArrayList<SeriesPageRoles.ActivityEvidence>()
            findType(activity)?.let { type->
                val back=declarations(type).filter { concrete(it) && call(it.index)==Call(activity,"onBackPressed","V",emptyList()) }.singleOrNull()
                if(back!=null) {
                    val body=swipeCode(back.code)
                    val presenter=body?.calls?.filter { it.name=="onBackPress" && it.result=="Z" && it.args.isEmpty() }?.distinct()?.singleOrNull()
                    val field=body?.fields?.filter { it.owner==activity && it.type==presenter?.owner && it.op==0x54 }?.distinct()?.singleOrNull()
                    if(body!=null && presenter!=null && field!=null && body.calls.size==1)
                        activityEvidence.add(SeriesPageRoles.ActivityEvidence(field.name,javaName(presenter.owner)))
                }
            }
            val presenters=ArrayList<SeriesPageRoles.PresenterEvidence>()
            val markers=findStrings(listOf("page_series","page_series_detail")).toSet()
            if(markers.size!=2)return SeriesPageRoles.Evidence(activityEvidence,presenters)
            fun containsPageMarkers(code:Int):Boolean {
                val seen=linkedSetOf<Int>()
                return walkCode(code,8192) { at,_,op->
                    stringOperand(at,op)?.takeIf { it in markers }?.let(seen::add)
                } && seen==markers
            }
            // The final adapter lookup in the settled callback retrieves the fragment
            // that leaves the foreground. Its checked interface dispatch is distinct
            // from the earlier resume dispatch on that same interface.
            fun detailPause(code:Int,item:Call):SeriesPageRoles.DetailPause? {
                if(!containsPageMarkers(code))return null
                val fragmentRoles=linkedSetOf<Call>()
                val departing=linkedSetOf<Call>()
                var foundItem=false
                var cast:String?=null
                if(!walkCode(code,8192) { at,_,op->
                    val call=invokeOperand(at,op)
                    when {
                        call==item -> {
                            foundItem=true
                            cast=null
                            departing.clear()
                        }
                        foundItem && op==0x1f -> cast=descriptor(u16(at+2))
                        foundItem && call!=null -> {
                            if(op in setOf(0x72,0x78) && call.owner==cast && call.result=="V" && call.args.isEmpty()) {
                                fragmentRoles.add(call)
                                departing.add(call)
                            }
                            cast=null
                        }
                    }
                })return null
                val last=departing.singleOrNull() ?: return null
                if(fragmentRoles.count { it.owner==last.owner }!=2)return null
                return SeriesPageRoles.DetailPause(javaName(last.owner),last.name)
            }
            val listeners=ArrayList<SeriesPageRoles.ListenerEvidence>()
            val listenersComplete=runCatching { findString("onPageSelected")?.let { selectedName->
                val owners=methodsNamed(selectedName).filter { call(it).let { m->m.result=="V" && m.args==listOf("I") } }
                    .map { u16(methodOff+8*it) }.distinct()
                for(type in owners) {
                    val owner=descriptor(type)
                    val methods=declarations(type)
                    val selected=methods.singleOrNull {
                        concrete(it) && call(it.index)==Call(owner,"onPageSelected","V",listOf("I"))
                    } ?: continue
                    if(!containsPageMarkers(selected.code))continue
                    val body=swipeCode(selected.code) ?: continue
                    val presenter=body.fields.filter { it.owner==owner && it.op==0x54 }.distinct().singleOrNull() ?: continue
                    val adapter=body.fields.filter { field->
                        field.owner==presenter.type && field.op==0x54 && body.calls.any {
                            it.owner==field.type && it.result==string && it.args==listOf("I")
                        }
                    }.distinct().singleOrNull() ?: continue
                    val key=body.calls.filter { it.owner==adapter.type && it.result==string && it.args==listOf("I") }
                        .distinct().singleOrNull() ?: continue
                    val item=body.calls.filter { it.owner==adapter.type && it.result==fragment && it.args==listOf(string) }
                        .distinct().singleOrNull() ?: continue
                    val pageKey=body.fields.filter { it.owner==presenter.type && it.type==string && it.op==0x5b }
                        .distinct().singleOrNull() ?: continue
                    if(body.fields.none { it==pageKey.copy(op=0x54) } || body.calls.indexOf(key)>=body.calls.indexOf(item))continue
                    val idle=methods.singleOrNull {
                        concrete(it) && call(it.index)==Call(owner,"onPageScrollStateChanged","V",listOf("I"))
                    }
                    listeners.add(SeriesPageRoles.ListenerEvidence(javaName(owner),presenter.name,javaName(presenter.type),
                        adapter.name,javaName(adapter.type),key.name,item.name,idle?.let { detailPause(it.code,item) }))
                    require(listeners.size<=8)
                }
            } }.isSuccess
            val evidence={ SeriesPageRoles.Evidence(activityEvidence,presenters,listeners,listenersComplete) }
            val name=findString("onBackPress") ?: return evidence()
            val owners=linkedSetOf<Int>()
            for(index in methodsNamed(name)) {
                val m=call(index)
                if(m.result=="Z" && m.args.isEmpty())owners.add(u16(methodOff+8*index))
            }
            for(type in owners) {
                val owner=descriptor(type)
                val declaration=declarations(type).filter { concrete(it) && call(it.index)==Call(owner,"onBackPress","Z",emptyList()) }.singleOrNull() ?: continue
                val body=swipeCode(declaration.code) ?: continue
                if(!containsPageMarkers(declaration.code))continue
                val get=body.calls.indexOfFirst { it.owner==pager && it.name=="getCurrentItem" && it.result=="I" && it.args.isEmpty() }
                val set=body.calls.indexOfFirst { it.owner==pager && it.name=="setCurrentItem" && it.result=="V" && it.args==listOf("I","Z") }
                val compare=body.calls.indexOfFirst { it.owner=="Lkotlin/jvm/internal/Intrinsics;" && it.name=="areEqual" &&
                    it.result=="Z" && it.args==listOf("Ljava/lang/Object;","Ljava/lang/Object;") }
                if(get<0 || compare<=get || set<=compare)continue
                val fields=body.fields.filter { it.owner==owner && it.op==0x54 }.distinct()
                val key=body.calls.filter { it.owner!=owner && it.result==string && it.args==listOf("I") &&
                    fields.any { field->field.type==it.owner } }.distinct().singleOrNull() ?: continue
                val reverse=body.calls.filter { it.owner==key.owner && it.result=="I" && it.args==listOf(string) }.distinct().singleOrNull() ?: continue
                val item=body.calls.filter { it.owner==key.owner && it.result==fragment && it.args==listOf(string) }.distinct().singleOrNull() ?: continue
                if(body.calls.indexOf(key) !in (get+1) until compare ||
                    body.calls.indexOf(reverse) !in (compare+1) until set || body.calls.indexOf(item)<=set)continue
                val adapterField=fields.singleOrNull { it.type==key.owner } ?: continue
                val pagerField=fields.singleOrNull { it.type!=key.owner && it.type.startsWith("L") } ?: continue
                presenters.add(SeriesPageRoles.PresenterEvidence(javaName(owner),pagerField.name,javaName(pagerField.type),
                    adapterField.name,javaName(key.owner),key.name,reverse.name,item.name))
                require(presenters.size<=8)
            }
            return evidence()
        }
        /** Verified role chain from both APKs: reset reads one release config,
         * calls the handler switch, releases old pending player, then cancels
         * and posts native Runnable. No name-only mutation discovery. */
        fun swipeReleaseEvidence():SwipeReleaseRoles.Evidence {
            val adapter=SwipeReleaseRoles.ADAPTER_DESC
            val handler=SwipeReleaseRoles.HANDLER_DESC
            val mode=SwipeReleaseRoles.MODE_DESC
            val config=SwipeReleaseRoles.CONFIG_DESC
            fun declarations(type:String):List<Declaration> {
                val owner=findType(type) ?: return emptyList()
                val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
                val data=u32(off+24)
                return if(data==0)emptyList() else classMembers(data).declarations
            }
            fun concrete(d:Declaration)=d.code>0 && d.access and (8 or 0x400 or 0x1000 or 0x40)==0
            val adapterMethods=declarations(adapter)
            val handlerMethods=declarations(handler)
            val resets=ArrayList<SwipeReleaseRoles.Reset>()
            val switches=ArrayList<SwipeReleaseRoles.Switch>()
            for(reset in adapterMethods.filter { concrete(it) }) {
                val rc=call(reset.index)
                if(rc.args!=listOf("Z") || rc.result!="V")continue
                val body=swipeCode(reset.code) ?: continue
                if(body.calls.count { it.owner=="Lkotlin/Lazy;" && it.name=="getValue" && it.args.isEmpty() }!=2 ||
                    !body.fields.any { it.owner==config && it.name=="enable" && it.type=="Z" && it.op==0x55 } ||
                    !body.fields.any { it.owner==config && it.name=="timeoutMs" && it.type=="J" && it.op==0x53 } ||
                    !body.fields.any { it.owner==mode && it.name=="IMMEDIATE" } ||
                    !body.fields.any { it.owner==mode && it.name=="CUSTOM_DELAY" } ||
                    !body.calls.any { it.owner=="Landroid/os/Handler;" && it.name=="removeCallbacks" && it.args==listOf("Ljava/lang/Runnable;") } ||
                    !body.calls.any { it.owner=="Landroid/os/Handler;" && it.name=="postDelayed" && it.args==listOf("Ljava/lang/Runnable;","J") })continue
                val lazyConfig=body.fields.filter { it.owner==config && it.type=="Lkotlin/Lazy;" && it.op==0x62 }.map { it.name }.distinct().singleOrNull() ?: continue
                val sw=body.calls.filter { it.owner==handler && it.args==listOf("I","Ljava/lang/String;",mode) && it.result.startsWith("L") }.distinct().singleOrNull() ?: continue
                val player=sw.result
                if(!body.calls.any { it.owner==player && it.name=="release" && it.args.isEmpty() && it.result=="V" })continue
                val getter=body.calls.filter { it.owner==adapter && it.args.isEmpty() && it.result==handler }.distinct().singleOrNull() ?: continue
                val getDecl=adapterMethods.singleOrNull { concrete(it) && call(it.index)==getter } ?: continue
                val getBody=swipeCode(getDecl.code) ?: continue
                if(getBody.calls.size!=1 || getBody.calls.single().owner!="Lkotlin/Lazy;" || getBody.calls.single().name!="getValue")continue
                val handlerLazy=getBody.fields.singleOrNull { it.owner==adapter && it.type=="Lkotlin/Lazy;" && it.op==0x54 }?.name ?: continue
                val pending=body.fields.filter { it.owner==adapter && it.type==player && it.op==0x5b }
                    .map { it.name }.distinct().singleOrNull() ?: continue
                if(!body.fields.any { it.owner==adapter && it.name==pending && it.op==0x54 })continue
                // Callback must be the same field read and written near the
                // native Handler calls. Its Runnable type is verified live.
                val callback=body.fields.filter { it.owner==adapter && it.op==0x5b && it.name!=pending &&
                    body.fields.any { read->read.owner==adapter && read.name==it.name && read.op==0x54 } }
                    .map { it.name }.distinct().singleOrNull() ?: continue
                resets.add(SwipeReleaseRoles.Reset(rc.name,sw.name,player,getter.name,handlerLazy,
                    pending,callback,lazyConfig))
                require(resets.size<=8)
            }
            for(swDecl in handlerMethods.filter { concrete(it) }) {
                val sw=call(swDecl.index)
                if(sw.args!=listOf("I","Ljava/lang/String;",mode) || !sw.result.startsWith("L"))continue
                val player=sw.result
                val swBody=swipeCode(swDecl.code) ?: continue
                if(!swBody.calls.any { it.owner==player && it.name=="release" && it.args.isEmpty() } ||
                    !swBody.fields.any { it.owner==mode && it.name=="IMMEDIATE" } ||
                    !swBody.fields.any { it.owner==mode && it.name=="CUSTOM_DELAY" })continue
                val wrappers=swBody.fields.filter { it.owner==handler && it.type==player }
                val current=wrappers.firstOrNull { it.op==0x54 }?.name ?: continue
                val next=wrappers.map { it.name }.distinct().filter { it!=current }.singleOrNull() ?: continue
                if(listOf(current,next).any { name->wrappers.none { it.name==name && it.op==0x54 } ||
                    wrappers.none { it.name==name && it.op==0x5b } })continue
                val lookup=swBody.calls.filter { it.owner!=handler && it.result==player &&
                    it.args==listOf("Ljava/lang/String;","Z") }.distinct().singleOrNull() ?: continue
                val create=swBody.calls.filter { it.owner==handler && it.args.isEmpty() &&
                    it.result.startsWith("L") && it.result!=player }.distinct().singleOrNull() ?: continue
                if(handlerMethods.none { concrete(it) && call(it.index)==create })continue
                switches.add(SwipeReleaseRoles.Switch(sw.name,player,current,next,javaName(lookup.owner),lookup.name,create.name))
                require(switches.size<=8)
            }
            return SwipeReleaseRoles.Evidence(resets,switches)
        }
        /** Read-only geometry route: select the cache method actually called
         * by the concrete holder bind, not an arbitrary identical signature.
         * The argument registers of the size setter define width and height. */
        fun swipeGeometry():List<SwipeGeometryRoles.Match> {
            val adapter=findType(SwipeReleaseRoles.ADAPTER_DESC) ?: return emptyList()
            val off=classesFor(listOf(adapter)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val bind=classMembers(data).declarations.filter { d->
                val m=call(d.index)
                d.code>0 && d.access and (8 or 0x400 or 0x1000 or 0x40)==0 &&
                    m.name=="onBindViewHolder" && m.result=="V" &&
                    m.args==listOf("Lcom/dragon/read/recyler/AbsRecyclerViewHolder;","I")
            }.singleOrNull() ?: return emptyList()
            val body=swipeCode(bind.code) ?: return emptyList()
            val cache=body.calls.filter { it.owner==SwipeGeometryRoles.REPO_DESC &&
                it.args==listOf("Ljava/lang/String;","Z") && it.result.startsWith("L") }.distinct().singleOrNull()
                ?: return emptyList()
            data class Dimension(val field:String,val destination:Int,val source:Int)
            var first:Dimension?=null
            var second:Dimension?=null
            val sizes=linkedSetOf<Pair<String,String>>()
            if(!walkCode(bind.code,8192) { at,word,op->
                if(op==0x52) {
                    val field=fieldUse(u16(at+2),op)
                    first=second
                    second=if(field.owner==cache.result && field.type=="I")
                        Dimension(field.name,(word ushr 8) and 15,word ushr 12) else null
                } else {
                    val a=first
                    val b=second
                    if(a!=null && b!=null && a.source==b.source && a.destination!=a.source &&
                        a.destination!=b.destination && a.field!=b.field) {
                        val setter=invokeOperand(at,op)
                        if(setter?.name=="setVideoSize" && setter.result=="V" && setter.args==listOf("I","I")) {
                            val regs=u16(at+4)
                            val arguments=when {
                                op in 0x6e..0x72 && word ushr 12==3 -> listOf((regs ushr 4) and 15,(regs ushr 8) and 15)
                                op in 0x74..0x78 && word ushr 8==3 -> listOf(regs+1,regs+2)
                                else -> emptyList()
                            }
                            if(arguments==listOf(a.destination,b.destination))sizes.add(a.field to b.field)
                            if(arguments==listOf(b.destination,a.destination))sizes.add(b.field to a.field)
                        }
                    }
                    first=null
                    second=null
                }
            })return emptyList()
            val (width,height)=sizes.singleOrNull() ?: return emptyList()
            return listOf(SwipeGeometryRoles.Match(javaName(cache.result),cache.name,width,height))
        }
        private data class PopupHit(val method:Call,val states:Set<String>,val providers:Set<String>)
        // DEX instruction boundaries matter: payload words are not opcodes.
        private fun popupCode(code:Int,tag:Int,marker:Int):Pair<Set<String>,Set<String>>? {
            var hasTag=false;var hasMarker=false
            val states=linkedSetOf<String>();val providers=linkedSetOf<String>()
            val core="Lcom/dragon/community/kmp_video_danmaku/core/"
            val interaction="Lcom/dragon/community/kmp_video_danmaku/engine/interaction/"
            if(!walkCode(code) { at,_,op->
                stringOperand(at,op)?.let { index->
                    if(index==tag)hasTag=true
                    if(index==marker)hasMarker=true
                }
                invokeOperand(at,op)?.let { c->
                    if(c.owner.startsWith(interaction) && c.name=="<init>" && c.result=="V" &&
                        c.args.size==4 && c.args[0].startsWith(core) &&
                        c.args.drop(1)==listOf("Ljava/util/List;","I","Z"))states.add(c.owner)
                    if(op in setOf(0x72,0x78) && c.owner.startsWith(core) && c.result=="Z" &&
                        c.args.size==1 && c.args[0].startsWith(core))providers.add(c.owner)
                }
            })return null
            return if(hasTag && hasMarker && states.size==1) states to providers else null
        }
        fun popup():List<Popup> {
            val markers=findStrings(listOf("ActionPanelBiz","show skipped, pause slot held by others","showHover, id="))
            if(markers.size!=3)return emptyList()
            val (tag,showMarker,hoverMarker)=markers
            val core="Lcom/dragon/community/kmp_video_danmaku/core/"
            val matching=HashMap<Int,Int>()
            for(i in 0 until protos) {
                val (ret,args)=proto(i)
                if(ret=="V" && args.firstOrNull()?.startsWith(core)==true) {
                    if(args.size==2 && args[1]=="Ljava/util/List;")matching[i]=1
                    else if(args.size==1)matching[i]=2
                }
            }
            val candidates=HashMap<Int,Int>()
            val owners=HashSet<Int>()
            for(i in methodsForProtos(matching.keys)) {
                val off=methodOff+i*8;val role=matching[u16(off+2)] ?: continue
                candidates[i]=role;owners.add(u16(off))
            }
            val output=ArrayList<Popup>()
            for(off in classesFor(owners)) {
                val data=u32(off+24);if(data==0)continue
                val members=classMembers(data)
                val shows=ArrayList<PopupHit>();val hovers=ArrayList<PopupHit>()
                for((index,access,code) in members.declarations) {
                        val role=candidates[index]
                        if(role!=null && code>0 && access and (8 or 0x400 or 0x1000 or 0x40)==0) {
                            val evidence=popupCode(code,tag,if(role==1)showMarker else hoverMarker)
                            if(evidence!=null) {
                                val hit=PopupHit(call(index),evidence.first,evidence.second)
                                if(role==1)shows.add(hit) else hovers.add(hit)
                            }
                        }
                }
                val show=shows.singleOrNull() ?: continue
                val hover=hovers.singleOrNull() ?: continue
                val provider=show.providers.singleOrNull() ?: continue
                if(show.states!=hover.states || show.method.args[0]!=hover.method.args[0])continue
                output.add(Popup(javaName(show.method.owner),show.method.name,hover.method.name,
                    javaName(show.method.args[0]),javaName(provider)))
                require(output.size<=8)
            }
            return output
        }
        // Same typed signature plus distinct original method log markers.
        // Inspect only code belonging to matching method declarations.
        private fun selectorMarkers(code:Int,play:Set<Int>,preload:Set<Int>):Int {
            var result=0
            if(!walkCode(code) { at,_,op->
                stringOperand(at,op)?.let { index->
                    if(index in play)result=result or 1
                    if(index in preload)result=result or 2
                }
            })return 0
            return result
        }
        fun qualitySelectors():List<QualitySelector> {
            val r="Lcom/ss/ttvideoengine/Resolution;"
            val wanted=listOf("Lcom/ss/ttvideoengine/model/VideoModel;","["+r,"Ljava/lang/String;","I")
            val protosMatching=(0 until protos).filter { i-> val p=proto(i);p.first==r && p.second==wanted }.toSet()
            if(protosMatching.isEmpty())return emptyList()
            fun ids(values:List<String>)=findStrings(values).toSet()
            val play=ids(listOf("getAvailableResolution ret = ","getAvailableResolution, support is empty, return "))
            val preload=ids(listOf("getPreloadResolution 720P","getPreloadResolution default 720P","getPreloadResolution resolution:"))
            if(play.isEmpty() || preload.isEmpty())return emptyList()
            val candidates=HashSet<Int>();val owners=HashSet<Int>()
            for(i in methodsForProtos(protosMatching)) {
                candidates.add(i);owners.add(u16(methodOff+i*8))
            }
            val output=ArrayList<QualitySelector>()
            for(off in classesFor(owners)) {
                val data=u32(off+24);if(data==0)continue
                val members=classMembers(data)
                val plays=ArrayList<Call>();val preloads=ArrayList<Call>()
                for((index,access,code) in members.declarations) {
                        if(index in candidates && code>0 && access and 8!=0 && access and (0x400 or 0x1000 or 0x40)==0) {
                            when(selectorMarkers(code,play,preload)) {
                                1->plays.add(call(index))
                                2->preloads.add(call(index))
                            }
                        }
                }
                val a=plays.singleOrNull() ?: continue
                val b=preloads.singleOrNull() ?: continue
                output.add(QualitySelector(javaName(a.owner),a.name,b.name))
                require(output.size<=8)
            }
            return output
        }
        private data class Evidence(val calls:List<Call>,val engineFields:Set<String>,val logs:Set<Int>)
        private fun controllerCode(code:Int,owner:Int,engineType:Int,markers:Set<Int>):Evidence? {
            val calls=ArrayList<Call>();val engineFields=linkedSetOf<String>();val logs=linkedSetOf<Int>()
            if(!walkCode(code) { at,_,op->
                invokeOperand(at,op)?.let(calls::add)
                if(op==0x54) {
                    val f=u16(at+2);require(f in 0 until fields)
                    val off=fieldOff+f*8
                    if(u16(off)==owner && u16(off+2)==engineType)engineFields.add(ascii(u32(off+4)))
                }
                stringOperand(at,op)?.takeIf { it in markers }?.let(logs::add)
            })return null
            return Evidence(calls,engineFields,logs)
        }
        /** Upstream-style field and invoke evidence, narrowed to an actual
         * pre-prepare transaction. Never select a manual setResolution path. */
        fun qualityControllers():List<QualityController> {
            val engine="Lcom/ss/ttvideoengine/TTVideoEngine;"
            val model="Lcom/ss/ttvideoengine/model/VideoModel;"
            val res="Lcom/ss/ttvideoengine/Resolution;"
            val iface="Lcom/ss/ttvideoengine/model/IVideoModel;"
            val engineType=findType(engine) ?: return emptyList()
            val speed=findString("setPlaySpeed") ?: return emptyList()
            val markers=findStrings(listOf("configResolutionBeforePlay not needConfig, config:",
                "configResolutionBeforePlay old = ","******* configResolutionBeforePlay resolution = ",
                "configResolutionBeforePlay resolution :")).toSet()
            if(markers.isEmpty())return emptyList()
            val owners=linkedSetOf<Int>()
            for(i in methodsNamed(speed))owners.add(u16(methodOff+i*8))
            val roles=HashMap<Int,Int>()
            for(i in 0 until protos) {
                val (ret,args)=proto(i)
                if(ret=="V" && args.firstOrNull()==model && args.size<=12)
                    roles[i]=if(args.size==1)1 else 2
            }
            val output=ArrayList<QualityController>()
            for(off in classesFor(owners)) {
                val owner=u32(off)
                if(u32(off+4) and (0x200 or 0x400)!=0)continue
                val data=u32(off+24);if(data==0)continue
                val members=classMembers(data)
                val engineFields=linkedSetOf<String>()
                for(index in members.instanceFields) {
                    val f=fieldOff+8*index
                    if(u16(f+2)==engineType)engineFields.add(ascii(u32(f+4)))
                }
                if(engineFields.isEmpty())continue
                val candidates=ArrayList<Pair<Call,Evidence>>()
                val prepares=ArrayList<Pair<Call,Evidence>>()
                for((index,access,code) in members.declarations) {
                        require(index in 0 until methods)
                        val role=roles[u16(methodOff+8*index+2)]
                        if(role!=null && code>0 && access and (8 or 0x400 or 0x1000 or 0x40)==0) {
                            val ev=controllerCode(code,owner,engineType,markers)
                            if(ev!=null) {
                                if(role==1 && ev.logs.isNotEmpty() &&
                                    ev.calls.any { it.owner==model && it.name=="getSupportResolutions" && it.args.isEmpty() && it.result=="["+res } &&
                                    ev.calls.any { it.owner==engine && it.name=="configResolution" && it.args==listOf(res) && it.result=="V" })
                                    candidates.add(call(index) to ev)
                                if(role==2)prepares.add(call(index) to ev)
                            }
                        }
                }
                val (m,ev)=candidates.singleOrNull() ?: continue
                val field=ev.engineFields.intersect(engineFields).singleOrNull() ?: continue
                val selector=ev.calls.filter { it.result==res && it.args==listOf(model,"["+res,"Ljava/lang/String;","I") }.distinct().singleOrNull() ?: continue
                val matching=prepares.filter { (_,e)->
                    val first=e.calls.indexOf(m)
                    val bind=e.calls.indexOfFirst { it.owner==engine && it.name=="setVideoModel" && it.result=="V" && (it.args==listOf(model)||it.args==listOf(iface)) }
                    val prepare=e.calls.indexOfFirst { it.owner==engine && it.name=="prepare" && it.result=="V" && it.args.isEmpty() }
                    val resolution=e.calls.indexOfFirst { it.owner==engine && it.name=="getCurrentResolution" && it.args.isEmpty() && it.result==res }
                    val info=e.calls.indexOfFirst { it.owner=="Lcom/ss/ttvideoengine/model/VideoRef;" && it.name=="getVideoInfo" &&
                        it.args==listOf(res,"Ljava/util/Map;") && it.result=="Lcom/ss/ttvideoengine/model/VideoInfo;" }
                    val surface=e.calls.indexOfFirst { it.owner=="Landroid/view/SurfaceHolder;" && it.name=="setFixedSize" && it.args==listOf("I","I") && it.result=="V" }
                    first>=0 && field in e.engineFields &&
                        (bind>first && prepare>bind || resolution>first && info>resolution && surface>info)
                }
                if(matching.isEmpty() || matching.size>4)continue
                val paths=matching.map { PreparePath(it.first.name,it.first.args) }.distinct()
                output.add(QualityController(javaName(m.owner),field,m.name,paths,javaName(selector.owner),selector.name))
                require(output.size<=8)
            }
            return output
        }
        /** Only concrete short-series VideoInfo selectors that call the
         * verified business preload API and read the exact model's list. */
        fun preparedVideoInfoOwners():List<String> {
            val model="Lcom/ss/ttvideoengine/model/VideoModel;"
            val info="Lcom/ss/ttvideoengine/model/VideoInfo;"
            val res="Lcom/ss/ttvideoengine/Resolution;"
            val api="Lcom/dragon/read/component/shortvideo/api/ShortSeriesApi;"
            val name=findString("selectVideoInfoToPlay") ?: return emptyList()
            val matching=(0 until protos).filter { proto(it)==(info to listOf(model)) }.toSet()
            val targets=HashSet<Int>();val owners=HashSet<Int>()
            for(i in methodsNamed(name)) {
                val off=methodOff+i*8
                if(u16(off+2) in matching) { targets.add(i);owners.add(u16(off)) }
            }
            val out=ArrayList<String>()
            for(off in classesFor(owners)) {
                val owner=u32(off)
                if(u32(off+4) and (0x200 or 0x400)!=0)continue
                val ownerName=descriptor(owner)
                if(!ownerName.startsWith("Lcom/dragon/read/component/shortvideo/impl/"))continue
                val data=u32(off+24);if(data==0)continue
                val members=classMembers(data)
                for((index,access,code) in members.declarations) {
                        if(index in targets && code>0 && access and (8 or 0x400 or 0x1000 or 0x40)==0) {
                            val ev=controllerCode(code,-1,-1,emptySet()) ?: continue
                            val preload=ev.calls.indexOfFirst { it.owner==api && it.name=="getPreloadResolution" &&
                                it.args==listOf(model,"["+res,"Ljava/lang/String;","I") && it.result==res }
                            val list=ev.calls.indexOfFirst { it.owner==model && it.name=="getVideoInfoList" && it.args.isEmpty() && it.result=="Ljava/util/List;" }
                            val resolution=ev.calls.indexOfFirst { it.owner==info && it.name=="getResolution" && it.args.isEmpty() && it.result==res }
                            if(preload>=0 && list>preload && resolution>list)out.add(javaName(ownerName))
                        }
                }
            }
            return out.distinct()
        }
        /** Constructor argument order comes from direct iput-object writes,
         * not reflection field order. Reject branches, aliases and overwritten
         * input registers instead of guessing a layout. */
        /** Resolve serialized field roles from stable descriptor names and
         * exact per-element encode arguments. The obfuscated serializer and
         * model owner names are outputs. Unsupported bytecode is rejected. */
        fun nativeModelBindings(ownerName:String):List<NativeModelBinding.Match> {
            val owner=findType("L"+ownerName.replace('.','/')+";") ?: return emptyList()
            val marker=findString("bindVideoData: ") ?: return emptyList()
            val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val members=classMembers(data)
            val model="L"+NativeHookContract.VIDEO.replace('.','/')+";"
            val field=members.instanceFields.singleOrNull { descriptor(u16(fieldOff+8*it+2))==model }
                ?: return emptyList()
            val output=ArrayList<NativeModelBinding.Match>()
            for(d in members.declarations) {
                val c=call(d.index)
                if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0 ||
                    c.result!="V" || c.args!=listOf(model))continue
                val code=d.code;range(code,1,16)
                val registers=u16(code);val incoming=u16(code+2);val size=u32(code+12)
                if(incoming!=2 || registers !in 2..16 || size !in 1..2048)continue
                val self=registers-incoming
                var exactWrites=0;var otherWrite=false;var hasMarker=false;var hasLog=false
                val valid=walkCode(code,2048) { at,word,op->
                    if(op==0x5b && u16(at+2)==field) {
                        val src=(word ushr 8) and 15;val dst=(word ushr 12) and 15
                        if(src==self+1 && dst==self)exactWrites++ else otherWrite=true
                    }
                    if(stringOperand(at,op)==marker)hasMarker=true
                    if(invokeOperand(at,op)?.owner=="Lcom/dragon/read/base/util/LogHelper;")hasLog=true
                }
                if(valid && hasMarker && hasLog && exactWrites==1 && !otherWrite)
                    output.add(NativeModelBinding.Match(ownerName,c.name,ascii(u32(fieldOff+8*field+4))))
            }
            return output
        }
        /** Current download configuration: ordered serializer keys, exact indexed
         * integer fields, presence-mask constructor and the key-specific factory. */
        fun downloadConfigs():List<NativeDownloadConfig.Match> {
            val markers=NativeDownloadConfig.elements.map { findString(it) ?: return emptyList() }
            val key=findString(NativeDownloadConfig.CONFIG_KEY) ?: return emptyList()
            val serialize=findString("serialize") ?: return emptyList()
            val serializerOwners=methodsNamed(serialize).map { u16(methodOff+8*it) }.distinct().toList()
            val found=ArrayList<NativeDownloadConfig.Match>()
            for(off in classesFor(serializerOwners)) {
                val declarations=declaredMembers(off)?.declarations ?: continue
                val init=declarations.singleOrNull { it.code>0 && call(it.index).name=="<clinit>" } ?: continue
                if(u32(init.code+12) !in 1..512)continue
                val strings=ArrayList<Int>();var added=0
                if(!walkCode(init.code,512) { at,_,op->
                    stringOperand(at,op)?.takeIf { it in markers }?.let(strings::add)
                    invokeOperand(at,op)?.let { c->if(c.owner=="Lkotlinx/serialization/internal/PluginGeneratedSerialDescriptor;" &&
                        c.name=="addElement" && c.args==listOf("Ljava/lang/String;","Z"))added++ }
                } || strings!=markers || added!=3)continue
                val writer=declarations.singleOrNull { d->val c=call(d.index)
                    d.code>0 && c.name=="serialize" && c.result=="V" &&
                    c.args==listOf("Lkotlinx/serialization/encoding/Encoder;","Ljava/lang/Object;") } ?: continue
                if(u32(writer.code+12) !in 1..2048)continue
                val constants=HashMap<Int,Int>();val fieldsByIndex=linkedMapOf<Int,FieldUse>()
                var lastRead:Pair<Int,FieldUse>?=null;var valid=true
                if(!walkCode(writer.code,2048) { at,word,op->
                    if(!valid)return@walkCode
                    var nextRead:Pair<Int,FieldUse>?=null
                    when(op) {
                        0x12->constants[(word ushr 8) and 15]=word.toShort().toInt() shr 12
                        0x13->constants[word ushr 8]=u16(at+2).toShort().toInt()
                        0x14->constants[word ushr 8]=u32(at+2)
                        0x0a,0x0b,0x0c,0x1f,0x62->constants.remove(word ushr 8)
                        0x52->{ val dest=(word ushr 8) and 15;constants.remove(dest);nextRead=dest to fieldUse(u16(at+2),op) }
                        0x72->{
                            val c=call(u16(at+2))
                            if(c.owner=="Lkotlinx/serialization/encoding/CompositeEncoder;" && c.name=="encodeIntElement" &&
                                c.args==listOf("Lkotlinx/serialization/descriptors/SerialDescriptor;","I","I") && c.result=="V") {
                                val regs=u16(at+4);val idx=constants[(regs ushr 8) and 15]
                                val read=lastRead
                                if((word ushr 12)!=4 || idx==null || idx !in 0..2 || read==null ||
                                    read.first!=((regs ushr 12) and 15) || read.second.type!="I" || fieldsByIndex.put(idx,read.second)!=null)valid=false
                            }
                        }
                    }
                    lastRead=nextRead
                } || !valid || fieldsByIndex.keys!=setOf(0,1,2))continue
                val ordered=(0..2).map { fieldsByIndex.getValue(it) }
                val model=ordered.map { it.owner }.distinct().singleOrNull() ?: continue
                if(ordered.map { it.name }.distinct().size!=3)continue
                val modelOffset=declaredAt(model) ?: continue
                val modelMembers=declaredMembers(modelOffset) ?: continue
                if(modelMembers.instanceFields.map { fieldUse(it,0).name }.toSet()!=ordered.map { it.name }.toSet())continue
                val ctor=modelMembers.declarations.singleOrNull { d->val c=call(d.index)
                    d.code>0 && c.name=="<init>" && c.args==listOf("I","I","I","I") } ?: continue
                val decoder=declarations.singleOrNull { d->val c=call(d.index)
                    d.code>0 && c.name=="deserialize" && c.args==listOf("Lkotlinx/serialization/encoding/Decoder;") && c.result=="Ljava/lang/Object;" } ?: continue
                if(swipeCode(decoder.code)?.calls?.none { it==call(ctor.index) }!=false)continue
                val factoryProtos=(0 until protos).filter { proto(it)==(model to emptyList<String>()) }
                val factoryOwners=methodsForProtos(factoryProtos).map { u16(methodOff+8*it) }.distinct().toList()
                for(factoryOff in classesFor(factoryOwners)) {
                    for(d in declaredMembers(factoryOff)?.declarations.orEmpty()) {
                        val factory=call(d.index)
                        if(d.code<=0 || d.access and 8==0 || factory.result!=model || factory.args.isNotEmpty() || u32(d.code+12) !in 1..8192)continue
                        var keyRead=false;var kmpRead=false;var serializerRead=false
                        if(!walkCode(d.code,8192) { at,_,op->
                            if(stringOperand(at,op)==key)keyRead=true
                            invokeOperand(at,op)?.let { c->
                                if(c.owner.startsWith("Lcom/dragon/read/kmp/service/") && c.result=="Ljava/lang/String;" &&
                                    c.args==listOf("Ljava/lang/String;","Ljava/lang/String;","Z","Z"))kmpRead=true
                                if(c.name=="serializer" && c.result=="Lkotlinx/serialization/KSerializer;" && c.owner==factory.owner)serializerRead=true
                            }
                        } || !keyRead || !kmpRead || !serializerRead)continue
                        found.add(NativeDownloadConfig.Match(javaName(factory.owner),factory.name,javaName(model),ordered.map { it.name }))
                        require(found.size<=8)
                    }
                }
            }
            return found.distinct()
        }

        /** The home drawer iterates SidebarSectionType in the Compose body.
         * Require the actual enum cast and ordinal dispatch, not just a List. */
        fun homeDrawerSections():List<String> {
            val page="L"+HomeDrawerGame.PAGE.replace('.','/')+";"
            val section="L"+HomeDrawerGame.SECTION.replace('.','/')+";"
            val off=declaredAt(page) ?:return emptyList()
            val type=findType(section) ?:return emptyList()
            return declaredMembers(off)?.declarations.orEmpty().mapNotNull { d->
                val m=call(d.index)
                if(d.code<=0 || m.result!="V" || m.args.size!=5 ||
                    m.args.take(3)!=listOf("Z","Ljava/util/List;","Lkotlin/jvm/functions/Function2;") ||
                    !m.args[3].startsWith("Landroidx/compose/runtime/") || m.args[4]!="I")return@mapNotNull null
                var cast=false
                var ordinal=false
                val ok=walkCode(d.code) { at,_,op->
                    if(op==0x1f && u16(at+2)==type)cast=true
                    invokeOperand(at,op)?.let { c->
                        if(c.owner=="Ljava/lang/Enum;" && c.name=="ordinal" && c.result=="I" && c.args.isEmpty())ordinal=true
                    }
                }
                m.name.takeIf { ok && cast && ordinal }
            }
        }
        fun sidebarModels():List<SidebarModelContract.Match> {
            val expected=listOf(SidebarModelContract.SERIAL_NAME)+SidebarModelContract.elements
            val markerIds=expected.map { findString(it) ?: return emptyList() }
            val markerSet=markerIds.toSet()
            val serialize=findString("serialize") ?: return emptyList()
            val prefix="L"+SidebarModelContract.PREFIX.replace('.','/')
            val owners=methodsNamed(serialize).map { u16(methodOff+8*it) }
                .distinct().filter { descriptor(it).startsWith(prefix) }.toList()
            val output=ArrayList<SidebarModelContract.Match>()
            for(off in classesFor(owners)) {
                val data=u32(off+24);if(data==0)continue
                val declarations=classMembers(data).declarations
                val init=declarations.singleOrNull { d->call(d.index).name=="<clinit>" && d.code>0 } ?: continue
                fun descriptorMatches():Boolean {
                    val code=init.code;range(code,1,16)
                    val size=u32(code+12);if(size !in 1..512)return false
                    val found=ArrayList<Int>()
                    var elements=0
                    if(!walkCode(code,512) { at,_,op->
                        stringOperand(at,op)?.takeIf { it in markerSet }?.let(found::add)
                        invokeOperand(at,op)?.let { c->
                            if(c.owner=="Lkotlinx/serialization/internal/PluginGeneratedSerialDescriptor;" &&
                                c.name=="addElement" && c.args==listOf("Ljava/lang/String;","Z"))elements++
                        }
                    })return false
                    return found==markerIds && elements==6
                }
                if(!descriptorMatches())continue
                val writer=declarations.singleOrNull { d->
                    val c=call(d.index)
                    d.code>0 && c.name=="serialize" && c.result=="V" &&
                        c.args==listOf("Lkotlinx/serialization/encoding/Encoder;","Ljava/lang/Object;")
                } ?: continue
                val code=writer.code;range(code,1,16);val size=u32(code+12)
                if(size !in 1..2048)continue
                val constants=HashMap<Int,Int>()
                val reads=ArrayList<Pair<Int,Int>>()
                var previous:Pair<Int,Int>?=null
                var valid=true
                val decoded=walkCode(code,2048) { at,word,op->
                    if(!valid)return@walkCode
                    var next:Pair<Int,Int>?=null
                    when(op) {
                        0x12->constants[(word ushr 8) and 15]=(word.toShort().toInt() shr 12)
                        0x13->constants[word ushr 8]=u16(at+2).toShort().toInt()
                        0x14->constants[word ushr 8]=u32(at+2)
                        0x0a,0x0b,0x0c,0x1f,0x62->constants.remove(word ushr 8)
                        0x54->{
                            val dst=(word ushr 8) and 15
                            constants.remove(dst);next=dst to u16(at+2)
                        }
                        0x72->{
                            val c=call(u16(at+2))
                            if(c.owner=="Lkotlinx/serialization/encoding/CompositeEncoder;" &&
                                c.name=="encodeNullableSerializableElement" && c.result=="V" &&
                                c.args==listOf("Lkotlinx/serialization/descriptors/SerialDescriptor;","I",
                                    "Lkotlinx/serialization/SerializationStrategy;","Ljava/lang/Object;")) {
                                val registers=u16(at+4)
                                val indexRegister=(registers ushr 8) and 15
                                val valueRegister=(word ushr 8) and 15
                                val prior=previous
                                if(word ushr 12!=5 || constants[indexRegister]!=reads.size ||
                                    prior==null || prior.first!=valueRegister || prior.second !in 0 until fields)valid=false
                                else reads.add(prior)
                            }
                        }
                        0x0e,0x28,0x38,0x39,0x71->Unit
                        else->valid=false
                    }
                    previous=next
                }
                if(!decoded || !valid || reads.size!=6)continue
                val indices=reads.map { it.second }
                if(indices.distinct().size!=6)continue
                val ownerIds=indices.map { u16(fieldOff+8*it) }.distinct()
                val modelOwner=ownerIds.singleOrNull() ?: continue
                if(!descriptor(modelOwner).startsWith(prefix))continue
                if(indices.map { descriptor(u16(fieldOff+8*it+2)) }!=SidebarModelContract.types)continue
                output.add(SidebarModelContract.Match(javaName(descriptor(modelOwner)),
                    indices.map { ascii(u32(fieldOff+8*it+4)) }))
                require(output.size<=8)
            }
            return output
        }

        fun mineShortcuts():List<MineShortcutRoles.Match> {
            val roles=MineShortcutRoles
            if(findType(roles.ITEM_ID)==null || findType(roles.PROMPT_REASON)==null)return emptyList()
            fun def(desc:String):Int?=findType(desc)?.let { classOffsets[it].takeIf { off->off>=0 } }
            fun members(off:Int):Members?=u32(off+24).takeIf { it>0 }?.let(::classMembers)
            fun instanceFields(off:Int)=members(off)?.instanceFields.orEmpty().map { fieldUse(it,0) }
            fun constructors(off:Int)=members(off)?.declarations.orEmpty().filter { it.code>0 && call(it.index).name=="<init>" }
            fun writeFields(off:Int,ctor:Declaration):List<FieldUse> {
                val owner=descriptor(u32(off))
                return swipeCode(ctor.code)?.fields.orEmpty().filter { it.owner==owner && it.op in 0x59..0x5f }
            }
            fun interfaces(off:Int):List<String> {
                val at=u32(off+12)
                if(at==0)return emptyList()
                range(at,1,4)
                val size=u32(at);range(at+4,size,2)
                return List(size) { descriptor(u16(at+4+2*it)) }
            }
            val pageOwners=(0 until classes).map { classOff+32*it }.filter { descriptor(u32(it)).startsWith(roles.UI) }
            require(pageOwners.size<=2048)
            // Shortcut banner items are a different model from ordinary buttons.
            // Require both the Mine pager renderer's cast and the model's own
            // generated identity; never classify by title, asset URL, or size.
            val bannerIdentity=findString("MineBannerItem(id=")
            val shortcutBannerModel=if(bannerIdentity==null)null else pageOwners.flatMap { off->
                members(off)?.declarations.orEmpty().mapNotNull { d->
                    if(d.code<=0 || u32(d.code+12) !in 1..8192)return@mapNotNull null
                    var pager=false
                    val casts=linkedSetOf<String>()
                    if(!walkCode(d.code,8192) { at,_,op->
                        if(op==0x1f)casts.add(descriptor(u16(at+2)))
                        stringOperand(at,op)?.let { idx->
                            val marker=runCatching { ascii(idx) }.getOrNull().orEmpty()
                            if(marker.startsWith("com.dragon.read.kmp.mine.page.ui.MineBannerItemContent.") &&
                                ".PageContent (KmpMineBannerItem.kt:" in marker)pager=true
                        }
                    } || !pager)null else casts
                }.flatten()
            }.distinct().filter { candidate->
                val off=def(candidate) ?:return@filter false
                members(off)?.declarations.orEmpty().any { d->
                    val method=call(d.index)
                    if(d.code<=0 || method.name!="toString" || method.args.isNotEmpty() ||
                        method.result!=roles.STRING || u32(d.code+12) !in 1..256)return@any false
                    var identity=false
                    walkCode(d.code,256) { at,_,op->
                        if(stringOperand(at,op)==bannerIdentity)identity=true
                    } && identity
                }
            }.singleOrNull()
            data class Render(val owner:String,val fields:List<FieldUse>,val branches:Set<String>)
            val renders=ArrayList<Render>()
            for(off in pageOwners)for(d in members(off)?.declarations.orEmpty()) {
                if(d.code<=0 || call(d.index).name!="invoke" || u32(d.code+12) !in 1..8192)continue
                val branches=linkedSetOf<String>();val reads=ArrayList<FieldUse>()
                if(walkCode(d.code,8192) { at,_,op->
                    if(op==0x20)branches.add(descriptor(u16(at+2)))
                    if(op==0x54)reads.add(fieldUse(u16(at+2),op))
                })renders.add(Render(descriptor(u32(off)),reads,branches))
            }
            // The shared header lambda must consume the exact shortcut composer and
            // also construct an independent UI child with the same presentation.
            // This excludes the composer's own recomposition bridge.
            fun upstream(capture:Call,presentation:String):Call? {
                val parents=pageOwners.flatMap { off->members(off)?.declarations.orEmpty() }
                    .filter { d->d.code>0 && d.access and 8!=0 && call(d.index).let {
                        it.result=="V" && it.args.count { a->a==presentation }==1
                    } }.mapNotNull { d->call(d.index).takeIf { swipeCode(d.code)?.calls?.contains(capture)==true } }
                    .toSet()
                if(parents.size!=1)return null
                val parent=parents.single()
                return pageOwners.flatMap { off->
                    val candidates=constructors(off).map { call(it.index) }.filter {
                        it.owner!=capture.owner && it.args.count { arg->arg==presentation }==1 &&
                            it.args.size in 2..48
                    }
                    if(candidates.size!=1 || instanceFields(off).count { it.type==presentation }!=1)emptyList()
                    else {
                        val calls=members(off)?.declarations.orEmpty().filter {
                            it.code>0 && call(it.index).name=="invoke"
                        }.mapNotNull { swipeCode(it.code) }
                        if(calls.any { evidence->parent in evidence.calls &&
                            evidence.fields.any { it.owner==candidates.single().owner && it.type==presentation && it.op==0x54 } &&
                            evidence.calls.any { it.name=="<init>" && it.owner.startsWith(roles.UI) &&
                                it.owner!=capture.owner && it.owner!=candidates.single().owner &&
                                it.args.count { a->a==presentation }==1 } })candidates else emptyList()
                    }
                }.distinct().singleOrNull()
            }
            val output=linkedSetOf<MineShortcutRoles.Match>()
            for(off in pageOwners)for(c in constructors(off)) {
                val capture=call(c.index)
                if(!roles.captureParameters(capture.args))continue
                val presentation=capture.args[0]
                val presentOff=def(presentation) ?: continue
                val captureField=writeFields(off,c).singleOrNull { it.type==presentation } ?: continue
                val modelFields=instanceFields(presentOff)
                val list=modelFields.singleOrNull { it.type==roles.LIST } ?: continue
                val variants=constructors(presentOff).filter { ctor->
                    val args=call(ctor.index).args
                    args.size in setOf(2,4) && args[0]==roles.LIST && args.drop(2).all { it=="Z" } &&
                        def(args[1])?.let { prompt->instanceFields(prompt).map { it.type }.sorted()==listOf("J","J",roles.PROMPT_REASON) }==true
                }
                val copy=variants.singleOrNull() ?: continue
                val copyTypes=call(copy.index).args
                val copied=writeFields(presentOff,copy)
                if(copied.map { it.type }!=copyTypes || copied.firstOrNull()?.name!=list.name ||
                    copied.map { it.name }.toSet()!=modelFields.map { it.name }.toSet())continue
                val renderer=renders.singleOrNull { r->r.owner==capture.owner &&
                    r.fields.any { it.owner==capture.owner && it.name==captureField.name } &&
                    r.fields.any { it.owner==presentation && it.name==list.name } } ?: continue
                val outer=upstream(capture,presentation)
                for(dispatch in renders) {
                    val reused=dispatch.branches intersect renderer.branches
                    if(reused.size<2)continue
                    val grouped=dispatch.branches.mapNotNull { name->def(name)?.let { name to it } }
                        .flatMap { (name,wrapper)->interfaces(wrapper).map { it to name } }.groupBy({it.first},{it.second})
                    for(family in grouped.values) {
                        if(family.size!=3 || family.count { it in reused }<2)continue
                        val group=family.singleOrNull { name->def(name)?.let { wrapper->
                            constructors(wrapper).any { call(it.index).args==listOf(roles.LIST) } &&
                                instanceFields(wrapper).count { it.type==roles.LIST }==1 }==true } ?: continue
                        val single=family.filterNot { it==group }.singleOrNull { name->def(name)?.let { wrapper->
                            constructors(wrapper).any { ctor->call(ctor.index).args.singleOrNull()?.let(::def)?.let { model->
                                instanceFields(model).count { it.type==roles.ITEM_ID }==1 }==true } }==true } ?: continue
                        val more=family.single { it!=group && it!=single }
                        if(def(more)?.let { constructors(it).any { c->call(c.index).args.isEmpty() } &&
                                instanceFields(it).map { f->f.type }==listOf(roles.STRING,roles.STRING) }!=true)continue
                        val singleOff=def(single) ?: continue
                        val modelField=instanceFields(singleOff).singleOrNull { f->
                            def(f.type)?.let { instanceFields(it).count { field->field.type==roles.ITEM_ID }==1 }==true } ?: continue
                        val modelOff=def(modelField.type) ?: continue
                        val itemCtor=constructors(modelOff).singleOrNull { ctor->
                            val args=call(ctor.index).args
                            args.take(3)==listOf(roles.ITEM_ID,roles.STRING,roles.STRING) &&
                                writeFields(modelOff,ctor).take(3).map { it.type }==args.take(3) } ?: continue
                        val named=writeFields(modelOff,itemCtor)
                        val groupList=instanceFields(def(group) ?: continue).single { it.type==roles.LIST }
                        output.add(MineShortcutRoles.Match(capture.owner,capture.args,captureField.name,copyTypes[1],
                            copied.map { it.name },group,groupList.name,single,modelField.name,more,modelField.type,named[0].name,named[1].name,outer?.owner,outer?.args.orEmpty(),
                            bannerModel=shortcutBannerModel))
                        require(output.size<=8)
                    }
                }
            }
            return output.toList()
        }
        fun liveFeedRoutes():List<LiveFeedRoutes.Match> {
            val owner=findType("L"+LiveFeedRoutes.OWNER.replace('.','/')+";") ?: return emptyList()
            val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val result=ArrayList<LiveFeedRoutes.Match>()
            for(role in LiveFeedRoutes.roles) {
                val marker=findString(role.marker) ?: continue
                for(d in classMembers(data).declarations) {
                    if(d.code<=0 || d.access and (8 or 0x400 or 0x1000 or 0x40)!=0)continue
                    val c=call(d.index)
                    if(c.result!="V" || c.args!=role.descriptors)continue
                    val evidence=controllerCode(d.code,-1,-1,setOf(marker)) ?: continue
                    if(marker in evidence.logs && evidence.calls.any {
                            it.owner=="Lcom/dragon/read/base/util/LogHelper;" } &&
                        evidence.calls.any { it.owner=="Lcom/dragon/read/component/shortvideo/impl/feedtab/FeedTabDataStrategyAgency;" })
                        result.add(LiveFeedRoutes.Match(role.id,c.name))
                }
            }
            return result
        }

        fun liveRawConverters():List<LiveFeedRoutes.Match> {
            val raw=LiveFeedRoutes.RAW_MODEL
            val display=LiveFeedRoutes.DISPLAY_MODEL
            val rawType=findType(raw) ?: return emptyList()
            val displayType=findType(display) ?: return emptyList()
            val prefix="L"+LiveFeedRoutes.RAW_OWNER_PREFIX.replace('.','/')
            val list="Ljava/util/List;"
            val owners=(0 until classes).map { classOff+32*it }
                .filter { descriptor(u32(it)).startsWith(prefix) }
            require(owners.size<=128)
            fun invokeArgs(at:Int,word:Int,op:Int):List<Int> {
                if(op in 0x74..0x78)return List(word ushr 8) { u16(at+4)+it }
                val registers=u16(at+4)
                val count=word ushr 12
                if(count>5)return emptyList()
                return List(count) { i->if(i==4)(word ushr 8) and 15 else (registers ushr (i*4)) and 15 }
            }
            val output=ArrayList<LiveFeedRoutes.Match>()
            for(off in owners) {
                val data=u32(off+24);if(data==0)continue
                for(d in classMembers(data).declarations) {
                    if(d.code<=0 || d.access and 8==0 || d.access and (0x400 or 0x1000 or 0x40)!=0)continue
                    val method=call(d.index)
                    if(method.result!=list || method.args!=listOf(list) || u32(d.code+12) !in 1..4096)continue
                    val branches=ArrayList<Int>();val models=ArrayList<LiveFeedRoutes.Register>()
                    val rooms=ArrayList<LiveFeedRoutes.Read>();val research=ArrayList<LiveFeedRoutes.Read>()
                    val copies=ArrayList<LiveFeedRoutes.Invocation>();val adds=ArrayList<LiveFeedRoutes.Invocation>()
                    var iterates=false
                    val valid=walkCode(d.code,4096) { at,word,op->
                        val offset=(at-d.code-16)/2
                        when(op) {
                            0x20->if(u16(at+2)==rawType)branches.add(offset)
                            0x22->if(u16(at+2)==displayType)models.add(LiveFeedRoutes.Register(offset,word ushr 8))
                            0x54->{
                                val field=fieldUse(u16(at+2),op)
                                if(field.owner==raw) {
                                    val read=LiveFeedRoutes.Read(offset,(word ushr 8) and 15,word ushr 12)
                                    if(field.name=="roomData" && field.type==LiveFeedRoutes.ROOM)rooms.add(read)
                                    if(field.name=="userResearch" && field.type==LiveFeedRoutes.RESEARCH)research.add(read)
                                }
                            }
                        }
                        val call=invokeOperand(at,op) ?: return@walkCode
                        if(call.owner==list && call.name=="iterator" && call.args.isEmpty() && call.result=="Ljava/util/Iterator;")iterates=true
                        if(call.owner==display && call.name=="<init>" && call.result=="V" &&
                            call.args==listOf(LiveFeedRoutes.ROOM,LiveFeedRoutes.RESEARCH)) {
                            val args=invokeArgs(at,word,op)
                            if(args.size==3)copies.add(LiveFeedRoutes.Invocation(offset,args))
                        }
                        if(call.owner in listOf(list,"Ljava/util/ArrayList;") && call.name=="add" &&
                            call.args==listOf("Ljava/lang/Object;") && call.result=="Z") {
                            val args=invokeArgs(at,word,op)
                            if(args.size==2)adds.add(LiveFeedRoutes.Invocation(offset,args))
                        }
                    }
                    if(valid && iterates && LiveFeedRoutes.hasRawConversion(branches,models,rooms,research,copies,adds))
                        output.add(LiveFeedRoutes.Match(LiveFeedRoutes.RAW_ROUTE,method.name,javaName(method.owner)))
                }
            }
            return output.distinct()
        }
        fun menuConstructorFields(ownerName:String):List<String> {
            val owner=findType("L"+ownerName.replace('.','/')+";") ?: return emptyList()
            val off=classesFor(listOf(owner)).singleOrNull() ?: return emptyList()
            val data=u32(off+24);if(data==0)return emptyList()
            val members=classMembers(data)
            val listType="Ljava/util/List;"
            val ctor=members.declarations.filter { d->
                val c=call(d.index)
                c.name=="<init>" && c.result=="V" && c.args.size==6 &&
                    c.args.take(5).all { it==listType } && c.args.last().startsWith("L") && d.code>0
            }.singleOrNull() ?: return emptyList()
            val code=ctor.code
            range(code,1,16)
            val registers=u16(code);val incoming=u16(code+2);val tries=u16(code+6)
            val size=u32(code+12)
            if(incoming!=7 || registers<incoming || registers>16 || tries!=0 || size !in 13..256)return emptyList()
            val self=registers-incoming
            val names=arrayOfNulls<String>(6)
            val assigned=HashSet<Int>()
            val end=code+16+2*size
            var returned=false
            val args=call(ctor.index).args
            if(!walkCode(code,256) { at,word,op->
                when(op) {
                    0x5b->{
                        val value=(word ushr 8) and 15;val receiver=(word ushr 12) and 15
                        val arg=value-self-1
                        if(receiver!=self || arg !in names.indices || names[arg]!=null)return emptyList()
                        val index=u16(at+2)
                        if(index !in members.instanceFields || !assigned.add(index))return emptyList()
                        val field=fieldOff+8*index
                        if(u16(field)!=owner || descriptor(u16(field+2))!=args[arg])return emptyList()
                        names[arg]=ascii(u32(field+4))
                    }
                    // Both APKs use CheckNpeV2 then Object.<init>. Do not
                    // authorize arbitrary constructor-side effects as a copy.
                    0x70,0x71,0x76,0x77->{
                        if(assigned.isNotEmpty())return emptyList()
                        val target=invokeOperand(at,op) ?: return emptyList()
                        val parent=target.owner=="Ljava/lang/Object;" && target.name=="<init>" &&
                            target.result=="V" && target.args.isEmpty() && op in setOf(0x70,0x76)
                        val check=target.owner=="Lcom/ss/android/ugc/bytex/kt_intermediate/lib/CheckNpeV2;" &&
                            target.result=="V" && target.args.size in 1..6 &&
                            target.args.all { it=="Ljava/lang/Object;" } && op in setOf(0x71,0x77)
                        if(!parent && !check)return emptyList()
                    }
                    0x0e->{ if(at+2!=end)return emptyList();returned=true }
                    else->return emptyList()
                }
            })return emptyList()
            return if(returned && names.all { it!=null })names.filterNotNull() else emptyList()
        }

        private fun declaredAt(type:String):Int?=findType(type)?.let { classOffsets[it].takeIf { off->off>=0 } }
        private fun declaredMembers(off:Int):Members?=u32(off+24).takeIf { it>0 }?.let(::classMembers)
        private fun declaresParent(off:Int,type:String):Boolean {
            val parent=u32(off+8)
            if(parent>=0 && descriptor(parent)==type)return true
            val at=u32(off+12)
            if(at==0)return false
            range(at,1,4);val count=u32(at);range(at+4,count,2)
            return (0 until count).any { descriptor(u16(at+4+2*it))==type }
        }

        fun videoShopEngineRead():List<VideoShopEngineRead.Match> {
            val context="Lcom/ss/android/videoshop/context/VideoContext;"
            val patch="Lcom/ss/android/videoshop/mediaview/VideoPatchLayout;"
            val layer="Lcom/ss/android/videoshop/mediaview/LayerHostMediaLayout;"
            val engine="Lcom/ss/ttvideoengine/TTVideoEngine;"
            val contextOff=declaredAt(context) ?: return emptyList()
            val patchOff=declaredAt(patch) ?: return emptyList()
            val layerOff=declaredAt(layer) ?: return emptyList()
            if(!declaresParent(layerOff,patch))return emptyList()
            fun getter(off:Int):Declaration?=declaredMembers(off)?.declarations.orEmpty().singleOrNull { d->
                val m=call(d.index)
                m.name=="getVideoEngine" && m.result==engine && m.args.isEmpty() &&
                    d.code>0 && d.access and (0x8 or 0x400 or 0x1000 or 0x40)==0
            }
            fun words(d:Declaration,size:Int):List<Int>? {
                val code=d.code
                range(code,1,16)
                if(u16(code)!=2 || u16(code+2)!=1 || u16(code+6)!=0 || u32(code+12)!=size)return null
                range(code+16,size,2)
                return List(size) { u16(code+16+2*it) }
            }
            fun instance(off:Int,index:Int)=declaredMembers(off)?.instanceFields?.contains(index)==true
            val cw=getter(contextOff)?.let { words(it,11) } ?: return emptyList()
            val pw=getter(patchOff)?.let { words(it,11) } ?: return emptyList()
            if(!VideoShopEngineReadShape.delegated(cw,false) || !VideoShopEngineReadShape.delegated(pw,true))return emptyList()
            val cf=fieldUse(cw[1],0x54);val pf=fieldUse(pw[1],0x54)
            if(cf.owner!=context || cf.type!=layer || !instance(contextOff,cw[1]) ||
                pf.owner!=patch || !instance(patchOff,pw[1]))return emptyList()
            if(call(cw[5])!=Call(patch,"getVideoEngine",engine,emptyList()) ||
                call(pw[5])!=Call(pf.type,"getVideoEngine",engine,emptyList()))return emptyList()
            val ifaceOff=declaredAt(pf.type) ?: return emptyList()
            if(u32(ifaceOff+4) and 0x200==0)return emptyList()
            val ifaceGetter=declaredMembers(ifaceOff)?.declarations.orEmpty().singleOrNull { d->
                call(d.index)==Call(pf.type,"getVideoEngine",engine,emptyList()) &&
                    d.access and 0x400!=0 && d.access and 0x8==0
            } ?: return emptyList()
            if(ifaceGetter.code!=0)return emptyList()
            val result=ArrayList<VideoShopEngineRead.Match>()
            // Candidate owners come from the method-name index, not all DEX classes.
            val name=findString("getVideoEngine") ?: return emptyList()
            val owners=methodsNamed(name).filter { i->
                val m=call(i);m.result==engine && m.args.isEmpty()
            }.map { u16(methodOff+8*it) }.toSet()
            for(off in classesFor(owners)) {
                if(!declaresParent(off,pf.type))continue
                val w=getter(off)?.let { words(it,5) } ?: continue
                if(!VideoShopEngineReadShape.directPair(w))continue
                val first=fieldUse(w[1],0x54);val second=fieldUse(w[3],0x54)
                if(first.owner!=descriptor(u32(off)) || !instance(off,w[1]) ||
                    first.type!=second.owner || second.type!=engine)continue
                val holderOff=declaredAt(first.type) ?: continue
                if(!instance(holderOff,w[3]))continue
                result.add(VideoShopEngineRead.Match(cf.name,pf.name,javaName(pf.type),javaName(first.owner),
                    first.name,javaName(first.type),second.name))
                require(result.size<=8)
            }
            return result
        }

        private fun menuExceptionTargets(code: Int): Set<Int> {
            val tries = u16(code + 6)
            if (tries == 0) return emptySet()
            val units = u32(code + 12)
            val start = code + 16
            val table = start + (units + (units and 1)) * 2
            require(tries <= 128)
            range(table, tries, 8)
            val cursor = Cursor(table + tries * 8)
            val handlers = leb(cursor)
            require(handlers in 1..128)
            val targets = HashSet<Int>()
            fun target() {
                val offset = leb(cursor)
                require(offset in 0 until units)
                targets.add(start + 2 * offset)
            }
            repeat(handlers) {
                val sizeStart = cursor.at
                val bits = leb(cursor)
                val width = cursor.at - sizeStart
                require(width in 1..2)
                val size = if (u8(cursor.at - 1) and 0x40 != 0) bits - (1 shl (width * 7)) else bits
                require(size in -64..64)
                repeat(kotlin.math.abs(size)) { leb(cursor); target() }
                if (size <= 0) target()
            }
            return targets
        }

        /** When the official external-item builder explicitly supplies a null
         * reference, that is stronger evidence than mixed native rows. */
        private fun moreMenuExternalNullDefault(model: String, itemCtor: Call, sourceCtor: Call): Boolean {
            if (itemCtor.args.size != 12) return false
            val protoIds = (0 until protos).filter { proto(it).first == model }
            val producerIds = methodsForProtos(protoIds).filter { it0 ->
                call(it0).owner.startsWith(MoreMenuEntryRoles.PANEL)
            }.toSet()
            if (producerIds.size !in 1..32) return false
            var proven = 0
            for (id in producerIds) {
                val declaration = declaredAt(call(id).owner)?.let(::declaredMembers)
                    ?.declarations?.singleOrNull { it.index == id } ?: continue
                val code = declaration.code
                if (code <= 0 || u32(code + 12) !in 1..8192) continue
                val targets = menuExceptionTargets(code).toMutableSet()
                val suffix = ArrayDeque<MoreMenuDefaultProof.Write>()
                var sourceCalls = 0
                var itemCalls = 0
                var proof: Pair<Int, Int>? = null
                val valid = walkCode(code, 8192) { at, word, op ->
                    when (op) {
                        0x28 -> targets.add(at + (word ushr 8).toByte().toInt() * 2)
                        0x29, in 0x32..0x3d -> targets.add(at + u16(at + 2).toShort().toInt() * 2)
                        0x2a -> targets.add(at + u32(at + 2) * 2)
                        0x2b, 0x2c -> {
                            val payload = at + u32(at + 2) * 2
                            range(payload, 1, 4)
                            require(u16(payload) == if (op == 0x2b) 0x100 else 0x200)
                            val count = u16(payload + 2)
                            val table = payload + if (op == 0x2b) 8 else 4 + count * 4
                            range(table, count, 4)
                            repeat(count) { targets.add(at + u32(table + it * 4) * 2) }
                        }
                    }
                    if (op == 0x70 || op == 0x76) when (invokeOperand(at, op)) {
                        sourceCtor -> sourceCalls++
                        itemCtor -> {
                            itemCalls++
                            if (op == 0x76 && word ushr 8 == itemCtor.args.size + 1) {
                                val last = u16(at + 4) + itemCtor.args.size
                                MoreMenuDefaultProof.zeroOrigin(suffix, last)?.let { proof = it to at }
                            }
                        }
                    }
                    val write = when {
                        op == 0x12 && word ushr 12 == 0 -> MoreMenuDefaultProof.Write(at, (word ushr 8) and 15)
                        op == 0x13 && u16(at + 2) == 0 -> MoreMenuDefaultProof.Write(at, word ushr 8)
                        op == 0x14 && u32(at + 2) == 0 -> MoreMenuDefaultProof.Write(at, word ushr 8)
                        op == 0x07 -> MoreMenuDefaultProof.Write(at, (word ushr 8) and 15, word ushr 12)
                        op == 0x08 -> MoreMenuDefaultProof.Write(at, word ushr 8, u16(at + 2))
                        op == 0x09 -> MoreMenuDefaultProof.Write(at, u16(at + 2), u16(at + 4))
                        else -> null
                    }
                    if (write == null) suffix.clear() else {
                        if (suffix.size == 16) suffix.removeFirst()
                        suffix.addLast(write)
                    }
                }
                if (valid && sourceCalls == 1 && itemCalls == 1 &&
                    proof?.let { MoreMenuDefaultProof.uninterrupted(it.first, it.second, targets) } == true) proven++
            }
            return proven == 1
        }

        fun moreMenuEntries(ownerName:String):List<MoreMenuEntryRoles.Model> {
            val model="L"+ownerName.replace('.','/')+";"
            if(declaredAt(model)==null)return emptyList()
            val roles=MoreMenuEntryRoles
            fun owner(off:Int)=descriptor(u32(off))
            fun calls(off:Int)=declaredMembers(off)?.declarations.orEmpty().map { call(it.index) }
            fun constructor(off:Int,args:List<String>)=declaredMembers(off)?.declarations.orEmpty().singleOrNull { d->
                val c=call(d.index);d.code>0 && c.name=="<init>" && c.args==args
            }
            fun named(off:Int,name:String,result:String)=calls(off).singleOrNull { it.name==name && it.result==result && it.args.isEmpty() }
            fun fields(off:Int)=declaredMembers(off)?.instanceFields.orEmpty().map { fieldUse(it,0) }
            fun inPackage(prefix:String)=(0 until classes).map { classOff+32*it }.filter { owner(it).startsWith(prefix) }
            val neighbors=inPackage(model.substringBeforeLast('/')+"/")
            require(neighbors.size<=128)
            val output=linkedSetOf<MoreMenuEntryRoles.Model>()
            val stages=IntArray(9)
            for(itemOff in neighbors) {
                val item=owner(itemOff)
                stages[0]++
                val itemCtors=calls(itemOff).filter { it.name=="<init>" && it.args.size in 11..15 && it.args.drop(1).take(10)==roles.itemTail && it.args.drop(11).all { extra -> extra.startsWith("L") && extra.endsWith(";") } }
                val itemCtor=itemCtors.distinctBy { it.args }.singleOrNull() ?: continue
                stages[1]++
                if(calls(itemOff).count { it.result==roles.KEY && it.args.isEmpty() }!=1)continue
                val sourceType=itemCtor.args[0]
                val getter=calls(itemOff).singleOrNull { method->
                    method.args.isEmpty() && declaredAt(method.result)?.let { named(it,"getId",roles.STRING)!=null }==true
                } ?: continue
                val external=getter.result
                val externalOff=declaredAt(external) ?: continue
                stages[2]++
                val visual=calls(externalOff).singleOrNull { it.args.isEmpty() && it.result!=roles.STRING &&
                    declaredAt(it.result)?.let { off->calls(off).any { c->c.name=="<init>" && c.args.size==4 &&
                        c.args[0]==roles.STRING && c.args[1].startsWith(roles.COMPOSE_IMAGE) && c.args[2]==roles.TONE && c.args[3]=="I" } }==true
                }?.result ?: continue
                val visualOff=declaredAt(visual) ?: continue
                stages[3]++
                val visualArgs=calls(visualOff).singleOrNull { it.name=="<init>" && it.args.size==4 &&
                    it.args[0]==roles.STRING && it.args[1].startsWith(roles.COMPOSE_IMAGE) && it.args[2]==roles.TONE && it.args[3]=="I" }?.args ?: continue
                val image=visualArgs[1]
                val visualCtor=constructor(visualOff,visualArgs) ?: continue
                val stored=swipeCode(visualCtor.code)?.fields.orEmpty().filter { it.owner==visual && it.op==0x5b }
                if(stored.map { it.type }!=listOf(roles.STRING,roles.STRING,image,roles.TONE) ||
                    stored.map { it.name }.toSet().size!=4)continue
                stages[4]++
                val extensions=inPackage(external.substringBeforeLast('/')+"/")
                require(extensions.size<=128)
                val action=extensions.singleOrNull { off->declaresParent(off,external) &&
                    constructor(off,listOf(roles.STRING,roles.SLOT,"I",visual,"Z"))!=null } ?: continue
                stages[5]++
                val source=neighbors.singleOrNull { off->declaresParent(off,sourceType) && constructor(off,listOf(external))!=null } ?: continue
                stages[6]++
                val event=neighbors.singleOrNull { off->
                    val field=fields(off).singleOrNull() ?: return@singleOrNull false
                    field.type.startsWith(external.substringBeforeLast('/')+"/") &&
                        declaredAt(field.type)?.let { named(it,"getItemId",roles.STRING)!=null }==true &&
                        constructor(off,listOf(field.type))!=null
                } ?: continue
                val eventField=fields(event).single()
                val actionEvent=extensions.singleOrNull { off->declaresParent(off,eventField.type) &&
                    named(off,"getItemId",roles.STRING)!=null && constructor(off,listOf(roles.STRING))!=null } ?: continue
                stages[7]++
                val rows=methodsForProtos((0 until protos).filter {
                    val (result,args)=proto(it)
                    result=="V" && roles.rowComposer(args,item,image)!=null
                }).map(::call)
                    .distinct().filter { c->declaredAt(c.owner)?.let { off->declaredMembers(off)?.declarations.orEmpty().any { d->
                        d.code>0 && d.access and 8!=0 && d.access and (0x1000 or 0x40)==0 && call(d.index)==c } }==true }
                    .take(16).toList()
                val nullDefault = rows.isNotEmpty() && itemCtor.args.size == 12 &&
                    runCatching { moreMenuExternalNullDefault(model, itemCtor,
                        Call(owner(source), "<init>", "V", listOf(external))) }.getOrDefault(false)
                for(row in rows) output.add(MoreMenuEntryRoles.Model(item,sourceType,owner(source),external,getter.name,owner(action),visual,
                    image,stored[0].name,stored[1].name,stored[2].name,eventField.type,owner(event),eventField.name,owner(actionEvent),
                    row.owner,row.name,requireNotNull(roles.rowComposer(row.args,item,image)),itemCtor.args.getOrNull(11).orEmpty(),nullDefault))
                if(rows.any())stages[8]++
                require(output.size<=32)
            }
            LogUtil.warn("menu-entry DEX stages="+stages.joinToString(",")+" matches="+output.size)
            return output.toList()
        }

        fun moreMenuImages():List<MoreMenuEntryRoles.Image> {
            val roles=MoreMenuEntryRoles
            if(findType(roles.BITMAP)==null)return emptyList()
            val result=ArrayList<MoreMenuEntryRoles.Image>()
            for(i in 0 until classes) {
                val off=classOff+32*i;val owner=descriptor(u32(off))
                if(!owner.startsWith(roles.COMPOSE_IMAGE))continue
                val members=declaredMembers(off) ?: continue
                if(members.instanceFields.count { fieldUse(it,0).type==roles.BITMAP }!=1 ||
                    members.declarations.none { d->d.code>0 && call(d.index).let { c->c.name=="<init>" && c.args==listOf(roles.BITMAP) } })continue
                val at=u32(off+12)
                if(at==0)continue
                range(at,1,4);val count=u32(at);range(at+4,count,2)
                for(j in 0 until count) {
                    val type=descriptor(u16(at+4+2*j))
                    if(type.startsWith(roles.COMPOSE_IMAGE))result.add(MoreMenuEntryRoles.Image(type,owner))
                }
                require(result.size<=16)
            }
            return result
        }
        fun search(method:String,result:String,params:List<String>,limit:Int):List<Shape> {
            val name=findString(method) ?: return emptyList()
            val ret=findType(result) ?: return emptyList()
            val args=params.map { expected->
                findType(expected) ?: return emptyList()
            }
            val matching=BooleanArray(protos)
            for(i in 0 until protos) {
                val off=protoOff+12*i
                if(u32(off+4)!=ret)continue
                val at=u32(off+8)
                if(at==0) { matching[i]=args.isEmpty();continue }
                range(at,1,4)
                val count=u32(at)
                if(count!=args.size)continue
                range(at+4,count,2)
                matching[i]=args.indices.all { u16(at+4+2*it)==args[it] }
            }
            val hits=BooleanArray(methods)
            val owners=HashSet<Int>()
            for(i in methodsNamed(name)) {
                val off=methodOff+8*i
                val proto=u16(off+2);val owner=u16(off)
                if(proto in matching.indices && matching[proto] && owner in 0 until types) {
                    hits[i]=true;owners.add(owner)
                }
            }
            val found=ArrayList<Shape>()
            for(off in classesFor(owners)) {
                val owner=u32(off)
                val data=u32(off+24)
                if(data==0)continue
                val members=classMembers(data)
                val instanceFields=members.instanceFields.map { javaName(descriptor(u16(fieldOff+8*it+2))) }
                val concrete=members.declarations.any { (index,access,code)->
                    hits[index] && code>0 && access and (0x8 or 0x400 or 0x1000 or 0x40)==0
                }
                if(concrete) {
                    val parent=u32(off+8)
                    found.add(Shape(javaName(descriptor(owner)),if(parent<0)"" else javaName(descriptor(parent)),instanceFields))
                    require(found.size<=limit)
                }
            }
            return found
        }
    }
    data class Inventory(val gestures:List<Shape>,val popups:List<Popup>,val selectors:List<QualitySelector>,
        val controllers:List<QualityController>,val prepared:List<String>,val failed:Set<String>,
        val menuFields:List<String> = emptyList(),val liveRoutes:List<LiveFeedRoutes.Match> = emptyList(),
        val homeDrawerSections:List<String> = emptyList(),
        val sidebarModels:List<SidebarModelContract.Match> = emptyList(),
        val modelBindings:List<NativeModelBinding.Match> = emptyList(),
        val swipeReleases:List<SwipeReleaseRoles.Match> = emptyList(),
        val swipeGeometry:List<SwipeGeometryRoles.Match> = emptyList(),
        val swipeEvidence:SwipeReleaseRoles.Evidence=SwipeReleaseRoles.Evidence(emptyList(),emptyList()),
        val seriesPageEvidence:SeriesPageRoles.Evidence=SeriesPageRoles.Evidence(emptyList(),emptyList()),
        val nativeEntryEvidence:NativeEntryRoles.Evidence=NativeEntryRoles.Evidence(emptyList(),emptyList()),
        val seriesExitEvidence:SeriesExitRoles.Evidence=SeriesExitRoles.Evidence(emptyList(),emptyList(),emptyList()),
        val renderAttach:List<NativeRenderAttachContract.Match> = emptyList(),
        val surfaceFlags:List<SurfaceFlagRoles.Match> = emptyList(),
        val mineShortcuts:List<MineShortcutRoles.Match> = emptyList(),
        val liveRawConverters:List<LiveFeedRoutes.Match> = emptyList(),
        val moreMenuEntries:List<MoreMenuEntryRoles.Model> = emptyList(),
        val moreMenuImages:List<MoreMenuEntryRoles.Image> = emptyList(),
        val rendererModes:List<NativeRendererModes.Match> = emptyList(),
        val radioModes:List<NativeRadioModeContract.Match> = emptyList(),
        val mainDrawers:List<MainDrawerContract.Match> = emptyList(),
        val feedContinuity:List<FeedContinuityContract.Match> = emptyList(),
        val sameProductHotspots:List<SameProductHotspots.Match> = emptyList(),
        val extraSurfaceOutputs:List<ExtraSurfaceMiniBackend.OutputRole> = emptyList(),
        val feedAdQueues:List<FeedAdCleaner.Match> = emptyList(),
        val pauseAdRequests:List<PauseAdRequestContract.Match> = emptyList(),
        val nativeSettingsRows:List<NativeSettingsRows.Match> = emptyList(),
        val nativeFeedRefresh:List<NativeFeedRefresh.Match> = emptyList(),
        val extraSurfaceSdk:List<Int> = emptyList(),
        val videoShopEngineReads:List<VideoShopEngineRead.Match> = emptyList(),
        val downloadConfigs:List<NativeDownloadConfig.Match> = emptyList(),
        val nativeTabSwitches:List<NativeTabSwitchContract.Match> = emptyList(),
        val nativeTimelines:List<NativeTimelineContract.Match> = emptyList(),
        val nativeOledActions:List<NativeOledActions.Match> = emptyList(),
        val nativeEpisodeQueues:List<NativeEpisodeQueue.Match> = emptyList(),val pauseIcons:List<Int> = emptyList(),val composeCatalogs:List<NativeComposeCatalog.Match> = emptyList(),val nativeCatalogEpisodes:List<NativeCatalogEpisode.Match> = emptyList(),val textCatalogFrames:List<NativeTextCatalogEpisode.Match> = emptyList(),val textCatalogHandlers:List<NativeTextCatalogEpisode.Match> = emptyList(),val commentActions:List<NativeCommentAction.Match> = emptyList(),val mineBadgeActions:List<NativeMineBadgeAction.Match> = emptyList(),val mineBadgeDot:List<NativeMineBadgePorts.Match> = emptyList(),val mineBadgeText:List<NativeMineBadgePorts.Match> = emptyList(),val mineBadgeGate:List<NativeMineBadgePorts.Match> = emptyList(),val mineBadgeSidebar:List<NativeMineBadgePorts.Match> = emptyList(),val bottomTabFactories:List<NativeBottomTabFactory.Match> = emptyList(),val landscapeCapabilities:List<NativeLandscapeCapability.Match> = emptyList(),val landscapeCommentActions:List<NativeLandscapeCommentAction.Match> = emptyList(),
        val rendererGeometry:List<NativeRendererGeometry.Match> = emptyList(),val roleNanos:Map<String,Long> = emptyMap(),
        val bottomCommercePromos:List<BottomCommercePromoContract.Match> = emptyList(),
        val bottomCommerceCoupons:List<BottomCommercePromoContract.Match> = emptyList(),
        val bottomCommerceNativeRender:List<BottomCommercePromoContract.Match> = emptyList(),
        val bottomCommerceKmpRender:List<BottomCommercePromoContract.Match> = emptyList(),
        val pendantCouponTips:List<DynamicPromoPolicy.Coupon> = emptyList(),
        val mineActivityCarousels:List<DynamicPromoPolicy.Carousel> = emptyList(),
        val homePagerResponses:List<NativeHomePagerFilter.ResponseMatch> = emptyList(),
        val downloadSelections:List<NativeDownloadQuality.SelectionMatch> = emptyList())
    fun inventory(bytes:ByteArray,menuOwner:String?=null,requested:Set<String> = DexRoleCache.roles,
                  hostOwner:String?=null):Inventory {
        val reader=Reader(bytes)
        val failed=linkedSetOf<String>()
        val roleNanos=linkedMapOf<String,Long>()
        fun <T> query(id:String,block:()->List<T>):List<T> {
            if(id !in requested)return emptyList()
            val started=System.nanoTime()
            return try { block() } catch(e:Exception) {
                failed.add(id);emptyList()
            } finally { roleNanos[id]=(roleNanos[id] ?: 0L)+(System.nanoTime()-started) }
        }
        val swipeEvidence=query("swipe-release") { listOf(reader.swipeReleaseEvidence()) }
            .singleOrNull() ?: SwipeReleaseRoles.Evidence(emptyList(),emptyList())
        return Inventory(query("gesture") { (reader.search("onDoubleTap","Z",listOf("Landroid/view/MotionEvent;"),512)+reader.search("onDoubleTapEvent","Z",listOf("Landroid/view/MotionEvent;"),512)).distinctBy { it.name } },
            query("popup") { reader.popup() },query("selector") { reader.qualitySelectors() },
            query("controller") { reader.qualityControllers() },query("prepared") { reader.preparedVideoInfoOwners() },failed,
            if(menuOwner==null)emptyList() else query("menu-layout") { reader.menuConstructorFields(menuOwner) },
            query("live-feed") { reader.liveFeedRoutes() },query(HomeDrawerGame.ROUTE) { reader.homeDrawerSections() },query("sidebar") { reader.sidebarModels() },
            if(hostOwner==null)emptyList() else query("model-binding") { reader.nativeModelBindings(hostOwner) },
            SwipeReleaseRoles.join(swipeEvidence.resets,swipeEvidence.switches),
            query("swipe-geometry") { reader.swipeGeometry() },swipeEvidence,
            query("series-page") { listOf(reader.seriesPageEvidence()) }.singleOrNull()
                ?: SeriesPageRoles.Evidence(emptyList(),emptyList()),
            query("native-entry") { listOf(reader.nativeEntryEvidence()) }.singleOrNull()
                ?: NativeEntryRoles.Evidence(emptyList(),emptyList()),
            query("series-exit") { listOf(reader.seriesExitEvidence()) }.singleOrNull()
                ?: SeriesExitRoles.Evidence(emptyList(),emptyList(),emptyList()),
            if(hostOwner==null)emptyList() else query("render-attach") { reader.renderAttach(hostOwner) },
            if(hostOwner==null)emptyList() else query("surface-flag") { reader.surfaceFlag(hostOwner) },
            query("mine-shortcuts") { reader.mineShortcuts() },
            query("live-raw") { reader.liveRawConverters() },
            if(menuOwner==null)emptyList() else query("menu-entry") { reader.moreMenuEntries(menuOwner) },
            if(menuOwner==null)emptyList() else query("menu-entry") { reader.moreMenuImages() },
            if(hostOwner==null)emptyList() else query("renderer-modes") { reader.rendererModes(hostOwner) },
            if(hostOwner==null)emptyList() else query("radio-mode") { reader.radioMode(hostOwner) },
            query("main-drawer") { reader.mainDrawer() },query("feed-continuity") { reader.feedContinuity() },
            query("same-product-hotspots") { reader.sameProductHotspots() },
            query("extra-surface-output") { reader.extraSurfaceOutputs() },
            query("feed-ad") { reader.feedAdQueues() },
            query("pause-ad-request") { reader.pauseAdRequest() },
            query(NativeSettingsRows.ROUTE) { reader.nativeSettingsRows() },
            query("native-feed-manual-refresh") { reader.nativeFeedRefresh() },
            query("extra-surface-output") { reader.extraSurfaceSdkEvidence() },
            query(VideoShopEngineRead.ROUTE) { reader.videoShopEngineRead() },
            query(NativeDownloadConfig.ROUTE) { reader.downloadConfigs() },
            query(NativeTabSwitchContract.ROUTE) { reader.nativeTabSwitch() },
            query(NativeTimelineContract.ROUTE) { reader.nativeTimeline() },
            query(NativeOledActions.ROUTE) { reader.nativeOledActions() },
            query(NativeEpisodeQueue.ROUTE) { reader.nativeEpisodeQueue() },query(NativePauseIcon.ROUTE) { reader.pauseIcons() },query(NativeComposeCatalog.ROUTE) { reader.composeCatalogs() },query(NativeCatalogEpisode.ROUTE) { reader.nativeCatalogEpisode() },query(NativeTextCatalogEpisode.FRAME) { reader.nativeTextCatalog(false) },query(NativeTextCatalogEpisode.HANDLER) { reader.nativeTextCatalog(true) },query(NativeCommentAction.ROUTE) { reader.commentActions() },query(NativeMineBadgeAction.ROUTE) { reader.mineBadgeActions() },query(NativeMineBadgePorts.Kind.DOT.route) { reader.mineBadgePorts(NativeMineBadgePorts.Kind.DOT) },query(NativeMineBadgePorts.Kind.TEXT.route) { reader.mineBadgePorts(NativeMineBadgePorts.Kind.TEXT) },query(NativeMineBadgePorts.Kind.GATE.route) { reader.mineBadgePorts(NativeMineBadgePorts.Kind.GATE) },query(NativeMineBadgePorts.Kind.SIDEBAR.route) { reader.mineBadgePorts(NativeMineBadgePorts.Kind.SIDEBAR) },query(NativeBottomTabFactory.ROUTE) { reader.bottomTabFactories() },query(NativeLandscapeCapability.ROUTE) { reader.landscapeCapabilities() },query(NativeLandscapeCommentAction.ROUTE) { reader.landscapeCommentActions() },
            query(NativeRendererGeometry.ROUTE) { reader.rendererGeometry() },roleNanos.toMap(),
            query(BottomCommercePromoContract.ROUTE) { reader.bottomCommercePromos() },
            query(BottomCommercePromoContract.COUPON_ROUTE) { reader.bottomCommerceCoupons() },
            query(BottomCommercePromoContract.NATIVE_RENDER_ROUTE) { reader.bottomCommerceRender(false) },
            query(BottomCommercePromoContract.KMP_RENDER_ROUTE) { reader.bottomCommerceRender(true) },
            query(DynamicPromoPolicy.COUPON_ROUTE) { reader.pendantCouponTips() },
            query(DynamicPromoPolicy.MINE_ROUTE) { reader.mineActivityCarousels() },
            query(NativeHomePagerFilter.RESPONSE_ROUTE) { reader.homePagerResponses() },
            query(NativeDownloadQuality.SELECTION_ROUTE) { reader.downloadSelections() })
    }
    fun feedPorts(bytes:ByteArray)=Reader(bytes).feedPorts()
    fun promotionStates(bytes:ByteArray)=Reader(bytes).promotionStates()
    fun implementationsOf(bytes:ByteArray, interfaceDescriptor:String):List<String> =
        Reader(bytes).implementationsOf(interfaceDescriptor)
    fun preparedVideoInfoOwners(bytes:ByteArray):List<String> = runCatching { Reader(bytes).preparedVideoInfoOwners() }.getOrDefault(emptyList())
    fun qualityControllers(bytes:ByteArray):List<QualityController> = runCatching { Reader(bytes).qualityControllers() }.getOrDefault(emptyList())
    fun qualitySelectors(bytes:ByteArray):List<QualitySelector> = runCatching { Reader(bytes).qualitySelectors() }.getOrDefault(emptyList())
    fun popup(bytes:ByteArray):List<Popup> {
        require(bytes.size in 112..(32*1024*1024));return Reader(bytes).popup()
    }
    fun search(bytes:ByteArray,method:String,result:String,params:List<String>,limit:Int=512):List<Shape> {
        require(bytes.size in 112..(32*1024*1024))
        return Reader(bytes).search(method,result,params,limit)
    }
}
