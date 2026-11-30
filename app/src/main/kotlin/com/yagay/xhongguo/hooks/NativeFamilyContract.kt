package com.yagay.xhongguo.hooks

/** Audited compatibility mappings for mutation contracts only. Structural
 * read-only discovery remains independent. Unknown families must not borrow
 * a mapping simply because class names or method arity look similar. */
internal object NativeFamilyContract {
    data class Host(val wrapper:String,val iface:String,val holder:String,val bind:String)
    data class Page(val presenter:String,val adapter:String,val pager:String,val outer:String)
    data class Series(val manager:String,val radio:String,val noSurface:String,val adapter:String,val queue:String,val prepare:String,val context:String,val contextOwner:String,val contextResult:String,val bundleOwner:String,val extras:String,val exit:String,val canExit:String,val previous:String?)
    data class Entry(val open:String,val pause:String,val cache:String,val restore:String)
    data class Render(val surface:String,val texture:String,val helper:String,val oldMode:String,val newMode:String,val config:String)
    data class Mapping(val host:Host)
    val referencePage=Page("nt4.a1","s15.c","y75.d","nt4.b1")
    val referenceEntry=Entry("J2","q","Z2","Y4")
    val referenceSeries=Series("n65.b","I1","W","Ah","j","vh","i95.n","i95.b","nq4.t","g95.a","S3","ph","Eh",null)
    val referenceRender=Render("q65.p","q65.s","q65.v","q65.u","q65.x","m65.q")
    val reference=Mapping(
        Host("l65.x","l65.f","q65.a","z"))
}
