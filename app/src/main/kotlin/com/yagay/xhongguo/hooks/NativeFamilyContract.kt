package com.yagay.xhongguo.hooks

/** Audited compatibility mappings for mutation contracts only. Structural
 * read-only discovery remains independent. Unknown families must not borrow
 * a mapping simply because class names or method arity look similar. */
internal object NativeFamilyContract {
    data class Host(val wrapper:String,val iface:String,val holder:String,val bind:String)
    data class Page(val presenter:String,val adapter:String,val pager:String,val outer:String)
    data class Series(val manager:String,val radio:String,val noSurface:String,val adapter:String,val queue:String,val prepare:String,val context:String,val contextOwner:String,val contextResult:String,val bundleOwner:String,val extras:String,val exit:String,val canExit:String,val previous:String?)
    data class Entry(val open:String,val pause:String,val cache:String)
    data class Render(val surface:String,val texture:String,val helper:String,val oldMode:String,val newMode:String,val config:String,val listener:String)
    data class Mapping(val host:Host,val page:Page,val series:Series,val entry:Entry,val render:Render)
    val reference=Mapping(
        Host("l65.x","l65.f","q65.a","z"),
        Page("nt4.a1","s15.c","y75.d","nt4.b1"),
        Series("n65.b","I1","W","Ah","j","vh","i95.n","i95.b","nq4.t","g95.a","S3","ph","Eh",null),
        Entry("J2","q","Z2"),
        Render("q65.p","q65.s","q65.v","q65.u","q65.x","m65.q","m65.i"))
    val modern=Mapping(
        Host("sc5.y","sc5.f","xc5.a","e"),
        Page("yy4.b1","m75.c","ge5.d","yy4.c1"),
        Series("uc5.e","setRadioMode","Z","Bi","n","zi","sf5.r","sf5.b","qv4.x","of5.a","e4","ti","Ji","A0"),
        Entry("I2","n","a3"),
        Render("xc5.q","xc5.t","xc5.w","xc5.v","xc5.y","tc5.q","tc5.i"))
    fun resolve(loader:ClassLoader):Mapping?=when(NativeRuntimeProfile.family(loader)) {
        NativeRuntimeProfile.Family.REFERENCE->reference
        NativeRuntimeProfile.Family.MODERN->modern
        NativeRuntimeProfile.Family.UNKNOWN->null
    }
}
