package com.yagay.xhongguo.hooks

/** One source-selection policy for native metadata and UI fallbacks. This
 * layer neither reads views nor publishes a platform MediaSession. */
internal object MetadataSelectionCore {
    data class Candidate(val title:String?=null,val episode:String?=null,val artwork:String?=null,
        val seriesId:String?=null,val source:String="none")
    fun episode(primary:String?,other:String?):String? {
        if(primary==null)return other
        fun current(s:String)=s.trim().startsWith("第") || s.trim().startsWith("EP",ignoreCase=true)
        if(current(primary))return primary
        val alternative=other?.trim()
        if(alternative!=null && current(alternative))
            return if(primary.startsWith("全") && !alternative.contains("全"))alternative+" · "+primary else alternative
        return primary
    }
    fun select(series:Boolean,full:Candidate,home:Candidate,observed:Candidate,play:Candidate,ui:Candidate):Candidate {
        val id=full.seriesId ?: home.seriesId ?: observed.seriesId
        fun compatible(c:Candidate)=if(id!=null && c.seriesId!=null && id!=c.seriesId)Candidate() else c
        val f=compatible(full);val h=compatible(home);val o=compatible(observed)
        val p=compatible(play);val u=compatible(ui)
        val title=if(series)f.title ?: o.title ?: u.title ?: p.title else h.title ?: o.title ?: p.title ?: u.title
        val ep=episode(f.episode ?: h.episode ?: o.episode,p.episode ?: u.episode)
        val artwork=f.artwork ?: h.artwork ?: o.artwork ?: p.artwork
        val source=when {
            f.title!=null || f.episode!=null || f.artwork!=null->f.source
            h.title!=null || h.artwork!=null->h.source
            o.title!=null || o.artwork!=null->o.source
            p.title!=null || p.episode!=null || p.artwork!=null->p.source
            else->u.source
        }
        return Candidate(title,ep,artwork,id,source)
    }
}
