package com.yagay.xhongguo.hooks

/** Bounded read-only DEX metadata search. Does not load candidate classes,
 * execute instructions, or enumerate ART internals. Standard DEX only. */
internal object DexSignatureIndex {
    data class Shape(val name:String,val parent:String,val fields:List<String>)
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
        private fun stringStart(i:Int):Int {
            require(i in 0 until strings)
            val c=Cursor(u32(stringOff+4*i));leb(c);return c.at
        }
        private fun equalString(i:Int,value:String):Boolean {
            val start=stringStart(i)
            if(start.toLong()+value.length>=bytes.size)return false
            return value.indices.all { u8(start+it)==value[it].code } && u8(start+value.length)==0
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
            return ascii(u32(typeOff+4*i))
        }
        private fun javaName(desc:String)=desc.removePrefix("L").removeSuffix(";").replace('/','.')
        fun search(method:String,result:String,params:List<String>,limit:Int):List<Shape> {
            val name=(0 until strings).firstOrNull { equalString(it,method) } ?: return emptyList()
            val ret=(0 until types).firstOrNull { equalString(u32(typeOff+4*it),result) } ?: return emptyList()
            val args=params.map { expected->
                (0 until types).firstOrNull { equalString(u32(typeOff+4*it),expected) } ?: return emptyList()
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
            val owners=BooleanArray(types)
            for(i in 0 until methods) {
                val off=methodOff+8*i
                val proto=u16(off+2);val owner=u16(off)
                if(u32(off+4)==name && proto in matching.indices && matching[proto] && owner in owners.indices) {
                    hits[i]=true;owners[owner]=true
                }
            }
            val found=ArrayList<Shape>()
            for(i in 0 until classes) {
                val off=classOff+32*i;val owner=u32(off)
                if(owner !in owners.indices || !owners[owner])continue
                val data=u32(off+24)
                if(data==0)continue
                val c=Cursor(data)
                val counts=IntArray(4) { leb(c) }
                require(counts.all { it in 0..65535 })
                val instanceFields=ArrayList<String>()
                for(k in 0..1) {
                    var index=0
                    repeat(counts[k]) {
                        index+=leb(c);leb(c)
                        require(index in 0 until fields)
                        if(k==1)instanceFields.add(javaName(descriptor(u16(fieldOff+8*index+2))))
                    }
                }
                var concrete=false
                for(k in 2..3) {
                    var index=0
                    repeat(counts[k]) {
                        index+=leb(c);val access=leb(c);val code=leb(c)
                        require(index in hits.indices)
                        if(hits[index] && code>0 && access and (0x8 or 0x400 or 0x1000 or 0x40)==0)concrete=true
                    }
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
    fun search(bytes:ByteArray,method:String,result:String,params:List<String>,limit:Int=512):List<Shape> {
        require(bytes.size in 112..(32*1024*1024))
        return Reader(bytes).search(method,result,params,limit)
    }
}
