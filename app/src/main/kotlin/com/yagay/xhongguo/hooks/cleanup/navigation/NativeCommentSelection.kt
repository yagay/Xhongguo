package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Dialog
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** One native selected-holder record for both orientations. The business VID
 * is supplied by the official callback, never by the SDK decoder. */
internal object NativeCommentSelection {
    const val ROUTE="native-comment-selection"
    private const val HELPER="com.dragon.read.component.shortvideo.impl.rightview.comment.CommentDialogHelper"
    private const val API="com.dragon.read.component.shortvideo.impl.rightview.comment.ICommentDialogHelperApi"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    data class Contract(val selected:Method,val activity:Field,val right:Field,val vid:Field,val dialog:Field)
    private data class Record(val right:WeakReference<Any>,val helper:WeakReference<Any>,val vid:String)
    data class Selection(val right:Any,val root:View,val helper:Any,val vid:String)
    private val selections=WeakIdentityStore<Activity,Record>()
    @Volatile private var contract:Contract?=null
    private fun field(type:Class<*>,name:String,result:Class<*>)=type.getDeclaredField(name).apply {
        require(this.type==result && !Modifier.isStatic(modifiers));isAccessible=true
    }
    fun resolve(loader:ClassLoader):Contract {
        val helper=Class.forName(HELPER,false,loader)
        val api=Class.forName(API,false,loader)
        val data=Class.forName(DATA,false,loader)
        require(api.isAssignableFrom(helper))
        val selected=helper.declaredMethods.single {
            !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic &&
                it.name=="onHolderSelected" && it.returnType==Void.TYPE && it.parameterCount==2 &&
                it.parameterTypes[0].isInterface && it.parameterTypes[1]==data
        }.apply { isAccessible=true }
        return Contract(selected,field(helper,"activity",Activity::class.java),
            field(helper,"curRightView",selected.parameterTypes[0]),
            data.getField("vid").apply { require(type==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true },
            field(helper,"commentDialog",Dialog::class.java))
    }
    private fun root(right:Any):View?=NativeRightControls.rootFor(right) ?: (right as? View)
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val c=resolve(loader)
            if(registrar.exact(c.selected,ROUTE,"xh_native_comment_selected_holder") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run(ROUTE) {
                    if(Looper.myLooper()!=Looper.getMainLooper())return@run
                    val helper=chain.thisObject ?:return@run
                    val owner=c.activity.get(helper) as? Activity ?:return@run
                    val selected=chain.getArg(0)
                    val model=chain.getArg(1)
                    val vid=model?.let { c.vid.get(it) as? String }
                    // A portrait right-view manager need not extend View.
                    // Defer container validation until the actual dispatch.
                    if(selected==null || vid.isNullOrBlank() || c.right.get(helper)!==selected) {
                        selections.remove(owner);VideoDoubleTapDispatch.commentSelectionChanged(owner,null);return@run
                    }
                    VideoDoubleTapDispatch.commentSelectionChanged(owner,vid)
                    selections[owner]=Record(WeakReference(selected),WeakReference(helper),vid)
                    selections.trimOldest(8)
                    FeatureTrace.route(ROUTE,FeatureTrace.Stage.OBSERVED,"native selected-holder recorded")
                }
                result
            }) {
                contract=c
                LogUtil.info("双击评论: 竖屏/横屏共享原生选中回调已注册")
            }
        }.onFailure { LogUtil.warn("双击评论: shared selected-holder contract "+it.javaClass.simpleName+" "+it.message) }
    }
    fun retire(owner:Activity) { selections.remove(owner) }
    fun installedContract():Contract?=contract
    fun current(owner:Activity):Selection? {
        if(Looper.myLooper()!=Looper.getMainLooper() || owner.isDestroyed || owner.isFinishing ||
            !owner.hasWindowFocus() || owner.isInPictureInPictureMode || MessagePageBoundary.protected(owner))return null
        val c=contract ?:return null
        val record=selections[owner] ?:return null
        val right=record.right.get() ?:return null
        val helper=record.helper.get() ?:return null
        return runCatching {
            if(c.activity.get(helper)!==owner || c.right.get(helper)!==right)return@runCatching null
            val view=root(right) ?:return@runCatching null
            val decor=owner.window.peekDecorView() ?:return@runCatching null
            if(!view.isAttachedToWindow || view.rootView!==decor.rootView || view.windowToken==null ||
                view.windowToken!==decor.windowToken || MessagePageBoundary.activity(view.context)!==owner)return@runCatching null
            if((c.dialog.get(helper) as? Dialog)?.isShowing==true)return@runCatching null
            // When exposed, corroborate the selected business model against
            // the official live getter; never interpret the decoder VID.
            val getter=right.javaClass.methods.singleOrNull { it.name=="getVideoData" && it.parameterCount==0 &&
                it.returnType==c.vid.declaringClass && !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }
            if(getter!=null) {
                val model=getter.invoke(right) ?:return@runCatching null
                if(c.vid.get(model)!=record.vid)return@runCatching null
            }
            Selection(right,view,helper,record.vid)
        }.getOrNull()
    }
    fun stillCurrent(owner:Activity,expected:Selection):Boolean {
        val now=current(owner) ?:return false
        return now.right===expected.right && now.root===expected.root &&
            now.helper===expected.helper && now.vid==expected.vid
    }
}

/** Structural evidence, not a preference score. Reject ambiguous or stale
 * agencies even when their video model or window alone looks plausible. */
internal object NativeCommentAgencyPolicy {
    fun accepts(sameRight:Boolean,sameRoot:Boolean,helperKnown:Boolean,sameHelper:Boolean,
                selectedVid:String,agencyVid:String?):Boolean =
        (sameRight || sameRoot) && (!helperKnown || sameHelper) &&
            (agencyVid==null || agencyVid==selectedVid) &&
            (sameRight || helperKnown && sameHelper || agencyVid==selectedVid)
}
