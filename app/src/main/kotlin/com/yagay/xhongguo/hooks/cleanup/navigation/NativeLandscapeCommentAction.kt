package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Dialog
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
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
    private data class Binding(val owner:Class<*>,val click:Method,val data:Method,val helper:Method,val child:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    private fun concrete(m:Method)=!Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic
    private fun instance(m:Method)=concrete(m) && !Modifier.isStatic(m.modifiers)
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(Match.decode(match.encode())==match)
        val owner=Class.forName(match.owner,false,loader)
        val data=Class.forName(DATA,false,loader)
        val api=Class.forName(API,false,loader)
        val selection=NativeCommentSelection.resolve(loader)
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

    fun installSelectionObserver(loader:ClassLoader,registrar:NativeHookRegistrar) =
        NativeCommentSelection.install(loader,registrar)

    private fun missing(reason:String):NativeCommentAction.Result {
        LogUtil.info("横屏评论: "+reason)
        return NativeCommentAction.Result.MISSING
    }
    fun open(activity:Activity,beforeDispatch:(String)->Unit):NativeCommentAction.Result {
        if(Looper.myLooper()!=Looper.getMainLooper() || !LandscapePlaybackControls.isLandscape(activity) ||
            !activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed ||
            activity.isInPictureInPictureMode || MessagePageBoundary.protected(activity))return missing("inactive landscape window")
        val contract=runCatching { NativeCommentSelection.resolve(activity.javaClass.classLoader ?:return missing("class loader unavailable")) }.getOrNull()
            ?:return missing("selected-holder contract unavailable")
        val loader=activity.javaClass.classLoader ?:return missing("class loader unavailable")
        val binding=NativeContractRegistry.get(loader,key) ?:return missing("DEX native click contract unavailable")
        val record=NativeCommentSelection.current(activity) ?:return missing("native holder selection unavailable")
        val view=record.right as? View ?:return missing("selected control is not a landscape view")
        val helper=record.helper
        val decor=activity.window.peekDecorView() ?:return missing("window unavailable")
        return try {
            if(!binding.owner.isInstance(view) || !view.isAttachedToWindow ||
                view.rootView!==decor.rootView || view.windowToken==null || view.windowToken!==decor.windowToken)
                return missing("selected control belongs to another window")
            if(contract.activity.get(helper)!==activity || contract.right.get(helper)!==view ||
                binding.helper.invoke(view)!==helper)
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
            if(!NativeCommentSelection.stillCurrent(activity,record) ||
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
