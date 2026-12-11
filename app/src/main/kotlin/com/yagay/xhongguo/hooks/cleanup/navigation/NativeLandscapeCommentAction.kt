package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Dialog
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native fullscreen comments have a separate bottom control, not the
 * portrait RightViewAgency. Reuse the exact static click action installed
 * by that control, with its original child View and selected video model.
 * Reference 74767 classes18: LandscapeBottomCommentView -> click lambda ->
 * native series comment launch -> SERIES_COMMENT adapted dialog.
 * Never show a hidden control, synthesize touch, construct launch arguments,
 * or guess a preloaded/current engine. */
internal object NativeLandscapeCommentAction {
    const val ROUTE="native-landscape-comment"
    private const val HELPER="com.dragon.read.component.shortvideo.impl.rightview.comment.CommentDialogHelper"
    private const val API="com.dragon.read.component.shortvideo.impl.rightview.comment.ICommentDialogHelperApi"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    data class Match(val owner:String,val click:String) {
        fun encode()=owner+"|"+click
        companion object {
            fun decode(raw:String):Match? {
                val parts=raw.split('|')
                return if(parts.size==2 && parts.all { it.isNotBlank() && it.length<=512 })Match(parts[0],parts[1]) else null
            }
        }
    }
    private data class SelectionContract(val selected:Method,val activity:Field,val right:Field,
        val selectedVid:Field,val vid:Field,val dialog:Field)
    private data class Binding(val owner:Class<*>,val click:Method,val data:Method,val helper:Method,val child:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    private data class Selected(val control:WeakReference<View>,val helper:WeakReference<Any>,val vid:String)
    private val selections=WeakIdentityStore<Activity,Selected>()
    @Volatile private var selectionContract:SelectionContract?=null
    private fun field(type:Class<*>,name:String,result:Class<*>)=type.getDeclaredField(name).apply {
        require(this.type==result && !Modifier.isStatic(modifiers));isAccessible=true
    }
    private fun concrete(m:Method)=!Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
    private fun instance(m:Method)=concrete(m) && !Modifier.isStatic(m.modifiers)
    private fun selectionContract(loader:ClassLoader):SelectionContract {
        val helper=Class.forName(HELPER,false,loader)
        val api=Class.forName(API,false,loader)
        val data=Class.forName(DATA,false,loader)
        require(api.isAssignableFrom(helper))
        val selected=helper.declaredMethods.single { instance(it) && it.name=="onHolderSelected" &&
            it.returnType==Void.TYPE && it.parameterCount==2 && it.parameterTypes[0].isInterface &&
            it.parameterTypes[1]==data }.apply { isAccessible=true }
        return SelectionContract(selected,field(helper,"activity",Activity::class.java),
            field(helper,"curRightView",selected.parameterTypes[0]),
            field(helper,"curHolderSelectEnterCommentVid",String::class.java),
            data.getField("vid").apply { require(type==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true },
            field(helper,"commentDialog",Dialog::class.java))
    }
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(Match.decode(match.encode())==match)
        val owner=Class.forName(match.owner,false,loader)
        val data=Class.forName(DATA,false,loader)
        val api=Class.forName(API,false,loader)
        val selection=selectionContract(loader)
        require(FrameLayout::class.java.isAssignableFrom(owner) && selection.right.type.isAssignableFrom(owner))
        val getter=owner.getDeclaredMethod("getVideoData").apply {
            require(instance(this) && returnType==data);isAccessible=true
        }
        val helper=owner.getDeclaredMethod("getCommentDialogHelper").apply {
            require(instance(this) && returnType==api);isAccessible=true
        }
        val child=owner.declaredMethods.single { instance(it) && it.parameterCount==0 &&
            (it.name=="getCommentView" || it.name.startsWith("getCommentView\$")) &&
            View::class.java.isAssignableFrom(it.returnType) }.apply { isAccessible=true }
        val click=owner.getDeclaredMethod(match.click,owner,View::class.java).apply {
            require(Modifier.isStatic(modifiers) && concrete(this) && returnType==Void.TYPE);isAccessible=true
        }
        NativeContractRegistry.accept(loader,key,Binding(owner,click,getter,helper,child))
    }.getOrDefault(false)

    fun installSelectionObserver(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val contract=selectionContract(loader)
            if(registrar.exact(contract.selected,ROUTE,"xh_landscape_comment_selected") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run(ROUTE) {
                    if(Looper.myLooper()!=Looper.getMainLooper())return@run
                    val helper=chain.thisObject ?:return@run
                    val activity=contract.activity.get(helper) as? Activity ?:return@run
                    val view=chain.getArg(0) as? View
                    val model=chain.getArg(1)
                    val vid=model?.let { contract.vid.get(it) as? String }
                    // Original helper publishes its selected control and VID.
                    // Clear on any contradictory or non-view selection.
                    if(view==null || vid.isNullOrBlank() || contract.right.get(helper)!==view ||
                        contract.selectedVid.get(helper)!=vid ||
                        MessagePageBoundary.activity(view.context)!==activity) {
                        selections.remove(activity);VideoDoubleTapDispatch.commentSelectionChanged(activity,null);return@run
                    }
                    VideoDoubleTapDispatch.commentSelectionChanged(activity,vid)
                    if(!NativeBusinessResolver.isLandscapePage(activity.javaClass))return@run
                    selections[activity]=Selected(WeakReference(view),WeakReference(helper),vid)
                    selections.trimOldest(8)
                    FeatureTrace.route(ROUTE,FeatureTrace.Stage.OBSERVED,"native landscape holder selected")
                }
                result
            }) {
                selectionContract=contract
                LogUtil.info("横屏评论: native selected-holder observer registered")
            }
        }.onFailure { LogUtil.warn("横屏评论: selection contract "+it.javaClass.simpleName) }
    }
    private fun missing(reason:String):NativeCommentAction.Result {
        LogUtil.info("横屏评论: "+reason)
        return NativeCommentAction.Result.MISSING
    }
    fun open(activity:Activity,beforeDispatch:(String)->Unit):NativeCommentAction.Result {
        if(Looper.myLooper()!=Looper.getMainLooper() || !LandscapePlaybackControls.isLandscape(activity) ||
            !activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed ||
            activity.isInPictureInPictureMode || MessagePageBoundary.protected(activity))return missing("inactive landscape window")
        val contract=selectionContract ?:return missing("selected-holder observer unavailable")
        val loader=activity.javaClass.classLoader ?:return missing("class loader unavailable")
        val binding=NativeContractRegistry.get(loader,key) ?:return missing("DEX native click contract unavailable")
        val record=selections[activity] ?:return missing("native holder selection unavailable")
        val view=record.control.get() ?:return missing("selected control retired")
        val helper=record.helper.get() ?:return missing("selected helper retired")
        val decor=activity.window.peekDecorView() ?:return missing("window unavailable")
        return try {
            if(!binding.owner.isInstance(view) || !view.isAttachedToWindow ||
                view.rootView!==decor.rootView || view.windowToken==null || view.windowToken!==decor.windowToken)
                return missing("selected control belongs to another window")
            if(contract.activity.get(helper)!==activity || contract.right.get(helper)!==view ||
                contract.selectedVid.get(helper)!=record.vid || binding.helper.invoke(view)!==helper)
                return missing("native helper selection changed")
            val model=binding.data.invoke(view) ?:return missing("selected video model unavailable")
            if(contract.vid.get(model)!=record.vid)return missing("selected video changed")
            if((contract.dialog.get(helper) as? Dialog)?.isShowing==true)return missing("comment dialog already showing")
            val child=binding.child.invoke(view) as? View ?:return missing("native comment button unavailable")
            if(!child.isAttachedToWindow || child.rootView!==decor.rootView ||
                !UiTraversalEngine.contains(view,child) || !child.hasOnClickListeners() || !child.isEnabled)
                return missing("official comment click not bound or disabled")
            // The original click action ignores cosmetic visibility, but its
            // host still owns all argument generation and display conditions.
            if(!activity.hasWindowFocus() || contract.right.get(helper)!==view ||
                contract.vid.get(binding.data.invoke(view))!=record.vid)return missing("selection changed before dispatch")
            beforeDispatch(record.vid)
            binding.click.invoke(null,view,child)
            LogUtil.info("横屏评论: native click sent selectedVid=true officialChild=true")
            NativeCommentAction.Result.SENT
        } catch(e:Throwable) {
            LogUtil.warn("横屏评论: native click failed "+(e.cause ?: e).javaClass.simpleName)
            NativeCommentAction.Result.FAILED
        }
    }
}
