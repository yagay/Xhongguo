package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.WeakHashMap
import java.lang.ref.WeakReference
import java.lang.reflect.Field

/** Both native forms of ShortSeriesRightView: legacy View and 74767 manager.
 * Track its actual initialized FrameLayout; do not discover a root by dimensions. */
internal object NativeRightControls {
    const val TYPE="com.dragon.read.component.shortvideo.impl.rightview.ShortSeriesRightView"
    private val roots=WeakHashMap<View,Boolean>()
    private val managers=WeakHashMap<View,WeakReference<Any>>()
    private const val AVATAR="com.dragon.read.compose.AvatarComposeComponent"
    private data class AvatarContract(val path:List<Field>)
    private var avatarContract:AvatarContract?=null
    /** Actual avatar registered by the native right-view manager. DEX 74767:
     * ShortSeriesRightView.I -> rightview.b.n -> t95.n.j. Resolve by typed
     * fields; the direct View subtree remains the fallback for other versions. */
    data class AuthorBinding(val avatar:View,val delegateViews:List<View>)
    fun authorBinding(root:View):AuthorBinding? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val manager=managers[root]?.get() ?: return null
        val c=avatarContract ?: return null
        return runCatching {
            val delegate=TypedFieldPath.parent(manager,c.path) ?: return@runCatching null
            val avatar=c.path.last().get(delegate) as? View ?: return@runCatching null
            fun belongs(view:View):Boolean {
                var cursor:View?=view
                while(cursor!=null && cursor!==root)cursor=cursor.parent as? View
                return cursor===root && view!==root
            }
            if(!belongs(avatar))return@runCatching null
            // A delegate field is supporting evidence, not by itself permission
            // to hide a View. The author resolver checks its local structure.
            val related=ClassMemberIndex.fields(delegate.javaClass).mapNotNull { f->
                if(java.lang.reflect.Modifier.isStatic(f.modifiers) || !View::class.java.isAssignableFrom(f.type))
                    null
                else runCatching { f.isAccessible=true;f.get(delegate) as? View }.getOrNull()
                    ?.takeIf(::belongs)
            }.distinct()
            AuthorBinding(avatar,related)
        }.getOrNull()
    }
    fun avatarView(root:View):View?=authorBinding(root)?.avatar
    fun isRoot(v:View)=NativeMetadataAccess.extendsType(v.javaClass,TYPE) ||
        (Looper.myLooper()==Looper.getMainLooper() && roots.containsKey(v))
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        runCatching {
            val owner=Class.forName(TYPE,false,loader)
            if(View::class.java.isAssignableFrom(owner))return
            val root=ContractResolver.typedField(owner,FrameLayout::class.java) ?: return
            avatarContract=runCatching {
                val avatar=Class.forName(AVATAR,false,loader)
                require(View::class.java.isAssignableFrom(avatar))
                val path=TypedFieldPath.unique(owner,avatar) { t->
                    t.classLoader===loader && !t.isInterface && !t.isArray && !t.isEnum &&
                        !t.isPrimitive && !View::class.java.isAssignableFrom(t) &&
                        !android.content.Context::class.java.isAssignableFrom(t) &&
                        !t.name.startsWith("java.") && !t.name.startsWith("kotlin.") &&
                        !t.name.startsWith("android.") && !t.name.startsWith("androidx.")
                }
                // Exact audited 74767 fallback only, never a guessed path.
                val verified=path ?: run {
                    val assembly=Class.forName("com.dragon.read.component.shortvideo.impl.rightview.b",false,loader)
                    val delegate=Class.forName("t95.n",false,loader)
                    listOf(ContractResolver.typedField(owner,assembly) ?: error("assembly"),
                        ContractResolver.typedField(assembly,delegate) ?: error("avatar delegate"),
                        ContractResolver.typedField(delegate,avatar) ?: error("avatar view"))
                }
                LogUtil.info("作者控件合同: "+(if(path!=null)"structural" else "audited fallback")+" depth="+verified.size)
                AvatarContract(verified)
            }.getOrNull()
            val constructors=owner.declaredConstructors.filter { c->
                c.parameterTypes.toList()==listOf(android.content.Context::class.java,Boolean::class.javaPrimitiveType)
            }
            val ctor=constructors.singleOrNull() ?: return
            fun observe(value:Any?) {
                if(value==null || !owner.isInstance(value) || Looper.myLooper()!=Looper.getMainLooper())return
                FeatureFaultGuard.run("right-controls-root") {
                    val view=root.get(value) as? FrameLayout ?: return@run
                    managers[view]=WeakReference(value)
                    if(roots.put(view,true)==null)
                        LogUtil.info("播放器右侧: 原生管理器容器已注册 "+view.javaClass.name)
                }
            }
            audit.attempt("right-control-manager",ctor.toGenericString()) {
                module.hook(ctor).setId("xh_right_control_manager")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
            // Native callback covers a reattached or rebuilt container.
            val attach=owner.declaredMethods.singleOrNull { it.name=="onAttachedToWindow" &&
                HookBindingAudit.instanceVoid(it) }
            if(attach!=null)audit.attempt("right-control-manager-attach",attach.toGenericString()) {
                module.hook(attach).setId("xh_right_control_manager_attach")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
        }.onFailure { LogUtil.warn("播放器右侧管理器合同未绑定 "+it.javaClass.simpleName) }
    }
}
