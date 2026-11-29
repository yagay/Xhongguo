package com.yagay.xhongguo.hooks

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class DexMenuLayoutTest {
    /** Minimal synthetic DEX metadata fixture, not an installable APK.
     * The constructor writes list parameters in a nonalphabetic field order. */
    private fun fixture(duplicate:Boolean=false,branch:Boolean=false):ByteArray {
        val data=ByteArray(1024)
        val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        fun word(at:Int,value:Int) { b.putShort(at,value.toShort()) }
        fun int(at:Int,value:Int) { b.putInt(at,value) }
        val strings=listOf("Lsample/RenamedMenu;","Ljava/lang/Object;","Ljava/util/List;",
            "Lsample/Metadata;","V","<init>","q","m","z","b","r","x")
        val stringsAt=112;val typesAt=stringsAt+strings.size*4
        val protosAt=typesAt+5*4;val fieldsAt=protosAt+12
        val methodsAt=fieldsAt+6*8;val classesAt=methodsAt+8
        val argsAt=classesAt+32;val classDataAt=argsAt+16;val codeAt=classDataAt+32
        val writes=listOf(3,0,4,2,1,5)
        val stringStart=codeAt+16+26
        var cursor=stringStart
        for((i,value) in strings.withIndex()) {
            int(stringsAt+4*i,cursor)
            val bytes=value.toByteArray(Charsets.US_ASCII)
            data[cursor++]=bytes.size.toByte()
            bytes.copyInto(data,cursor);cursor+=bytes.size
            data[cursor++]=0
        }
        byteArrayOf(100,101,120,10,48,51,53,0).copyInto(data)
        int(32,cursor);int(36,112);int(40,0x12345678)
        int(56,strings.size);int(60,stringsAt);int(64,5);int(68,typesAt)
        int(72,1);int(76,protosAt);int(80,6);int(84,fieldsAt)
        int(88,1);int(92,methodsAt);int(96,1);int(100,classesAt)
        for(i in 0..4)int(typesAt+4*i,i)
        int(protosAt+4,4);int(protosAt+8,argsAt)
        int(argsAt,6);for(i in 0..5)word(argsAt+4+i*2,if(i==5)3 else 2)
        for(i in 0..5) {
            word(fieldsAt+8*i,0);word(fieldsAt+8*i+2,if(i==5)3 else 2)
            int(fieldsAt+8*i+4,6+i)
        }
        word(methodsAt,0);word(methodsAt+2,0);int(methodsAt+4,5)
        int(classesAt,0);int(classesAt+4,1);int(classesAt+8,1);int(classesAt+24,classDataAt)
        var at=classDataAt
        fun leb(value:Int) {
            var v=value
            do {
                val next=v and 127;v=v ushr 7
                data[at++]=(if(v!=0)next or 128 else next).toByte()
            }while(v!=0)
        }
        leb(0);leb(6);leb(1);leb(0)
        for(i in 0..5) { leb(if(i==0)0 else 1);leb(1) }
        leb(0);leb(1);leb(codeAt)
        word(codeAt,7);word(codeAt+2,7);int(codeAt+12,13)
        for(i in 0..5) {
            word(codeAt+16+i*4,if(branch && i==0)0x0128 else ((i+1) shl 8) or 0x5b)
            word(codeAt+18+i*4,if(duplicate && i==1)writes[0] else writes[i])
        }
        word(codeAt+40,0x0e)
        return data.copyOf(cursor)
    }
    private fun parse(data:ByteArray)=DexSignatureIndex.inventory(data,"sample.RenamedMenu",
        setOf("menu-layout")).menuFields
    @Test fun mapsActualConstructorArgumentOrder() {
        assertEquals(listOf("b","q","r","z","m","x"),parse(fixture()))
    }
    @Test fun refusesAmbiguousAndBranchedWrites() {
        assertTrue(parse(fixture(duplicate=true)).isEmpty())
        assertTrue(parse(fixture(branch=true)).isEmpty())
    }
}
