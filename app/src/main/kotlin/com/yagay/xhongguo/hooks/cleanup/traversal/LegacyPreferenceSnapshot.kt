package com.yagay.xhongguo.hooks

import android.util.Xml
import java.io.File
import java.io.FileInputStream
import org.xmlpull.v1.XmlPullParser

/** Read-only cross-process compatibility mirror. One parse per stable file
 * version; never substitute an old snapshot when the file is missing. */
internal object LegacyPreferenceSnapshot {
    private data class Stamp(val path:String,val modified:Long,val size:Long)
    private var cachedStamp:Stamp?=null
    private var cached:Map<String,Any> = emptyMap()
    private var lastRead=0L
    @Synchronized fun read(file:File):Map<String,Any> {
        val stamp=Stamp(file.absolutePath,file.lastModified(),file.length())
        if(stamp.modified==0L || stamp.size<=0L || stamp.size>2_000_000L) {
            cachedStamp=null;cached=emptyMap();return cached
        }
        val now=android.os.SystemClock.uptimeMillis()
        if(stamp==cachedStamp && now-lastRead<1000L)return cached
        val values=runCatching {
            val result=linkedMapOf<String,Any>()
            FileInputStream(file).use { input->
                val parser=Xml.newPullParser()
                parser.setInput(input,"UTF-8")
                var event=parser.eventType
                while(event!=XmlPullParser.END_DOCUMENT) {
                    if(event==XmlPullParser.START_TAG && parser.depth==2) {
                        val key=parser.getAttributeValue(null,"name")
                        val raw=parser.getAttributeValue(null,"value")
                        val value:Any?=when(parser.name) {
                            "boolean"->raw?.toBooleanStrictOrNull()
                            "int"->raw?.toIntOrNull()
                            "long"->raw?.toLongOrNull()
                            else->null
                        }
                        if(key!=null && value!=null)result[key]=value
                    }
                    event=parser.next()
                }
            }
            result.toMap()
        }.getOrNull() ?: return emptyMap()
        cachedStamp=stamp;cached=values;lastRead=now
        return values
    }
}
