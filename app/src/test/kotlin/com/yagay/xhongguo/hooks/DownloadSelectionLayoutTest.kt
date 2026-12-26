package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DownloadSelectionLayoutTest {
    class Payload
    class Source(val payload:Payload,val title:String,val hints:Map<String,String>)
    class Candidate(val input:Source,val bytes:Long)
    class Group(val identifier:String,val options:List<Candidate>)
    class Row(val entry:Group)
    class State(val arbitrary:List<Row>)
    class ViewModel(private val snapshot:State) { fun renamed()=snapshot }
    class Ambiguous(private val snapshot:State) {
        fun first()=snapshot
        fun second()=snapshot
    }

    private fun candidate(label:String)=Candidate(Source(Payload(),label,emptyMap()),123)
    @Test fun structuralGraphAndCandidateIdentity() {
        val low=candidate("720p")
        val high=candidate("1080p")
        val unrelated=candidate("4K")
        val vm=ViewModel(State(listOf(Row(Group("one",listOf(low,high))),Row(Group("two",listOf(unrelated))))))
        val binding=requireNotNull(DownloadSelectionLayout.resolve(ViewModel::class.java))
        val groups=requireNotNull(binding.groups(vm,Candidate::class.java))
        val label=requireNotNull(DownloadSelectionLayout.labelReader(Candidate::class.java))
        assertEquals("720p",label(low))
        assertSame(high,DownloadQualityPolicy.choose(low,groups,label))
        assertSame(low,DownloadQualityPolicy.choose(low,groups+listOf(listOf(low)),label))
        assertSame(low,DownloadQualityPolicy.choose(low,listOf(listOf(unrelated)),label))
    }
    @Test fun ambiguousGetterIsRejected() {
        assertNull(DownloadSelectionLayout.resolve(Ambiguous::class.java))
    }
    @Test fun coroutineCacheCannotPointOutsideSelectionOwner() {
        assertNotNull(NativeDownloadQuality.SelectionMatch.decode(
            "com.dragon.read.kmp.download.selection.KmpDownloadSelectionViewModel\$startDownload\$2"))
        assertNull(NativeDownloadQuality.SelectionMatch.decode("other.SomeClass"))
    }
}
