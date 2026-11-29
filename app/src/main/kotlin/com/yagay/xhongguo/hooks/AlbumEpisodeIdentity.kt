package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup

/** Only the actually displayed UGC model with matching engine video ID.
 * A post's title may encode an episode; do not treat a zero-based feed index
 * as an episode number. If the positive native index and title disagree, reject. */
internal object AlbumEpisodeIdentity {
    private const val HEADER="com.dragon.read.component.shortvideo.impl.infoheader.ShortSeriesInfoHeaderView"
    private const val POST="com.dragon.read.component.shortvideo.data.ugc.SaaSUgcPostData"
    private val prefix=Regex("^\\s*第\\s*([0-9]{1,4})\\s*集(?=\\s|[|｜·・•:：]|$)")
    fun read(root:View,videoId:String,detail:String):String? {
        val found=linkedSetOf<Int>()
        fun scan(v:View,depth:Int) {
            if(depth>30 || !v.isShown || v.alpha<=.05f || !v.isAttachedToWindow)return
            if(NativeMetadataAccess.extendsType(v.javaClass,HEADER))runCatching {
                val type=Class.forName(POST,false,v.javaClass.classLoader)
                val model=ContractResolver.typedField(v.javaClass,type)?.get(v) ?: return@runCatching
                fun field(name:String):Any? {
                    var cls:Class<*>?=model.javaClass
                    while(cls!=null) {
                        val f=runCatching { cls!!.getDeclaredField(name) }.getOrNull()
                        if(f!=null)return f.apply { isAccessible=true }.get(model)
                        cls=cls.superclass
                    }
                    return null
                }
                if(field("vid")!=videoId || ((field("relatedAlbumId") as? Number)?.toLong() ?: 0)<=0)return@runCatching
                val numbers=listOf("title","videoDesc","subTitle").mapNotNull { key->
                    prefix.find((field(key) as? String).orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                }.distinct()
                if(numbers.size!=1)return@runCatching
                val number=numbers.single()
                val native=(field("vidIndex") as? Number)?.toInt()
                if(native!=null && native>0 && native!=number)return@runCatching
                if(SeriesEpisodeLabelPolicy.current("第"+number+"集",detail)!=null)found.add(number)
            }
            if(v is ViewGroup)for(i in 0 until v.childCount)scan(v.getChildAt(i),depth+1)
        }
        scan(root,0)
        return found.singleOrNull()?.let { "第"+it+"集" }
    }
}
