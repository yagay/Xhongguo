package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Both native forms of ShortSeriesRightView: legacy View and 74767 manager.
 * Track its actual initialized FrameLayout; do not discover a root by dimensions. */
internal object NativeRightControls {
    const val TYPE="com.dragon.read.component.shortvideo.impl.rightview.ShortSeriesRightView"
    private val managers=WeakIdentityStore<View,WeakReference<Any>>()
    private const val AVATAR="com.dragon.read.compose.AvatarComposeComponent"
    private data class AvatarContract(val path:List<Field>)
    private var avatarContract:AvatarContract?=null
    /** Actual avatar registered by the native right-view manager. */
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
                if(Modifier.isStatic(f.modifiers) || !View::class.java.isAssignableFrom(f.type))
                    null
                else runCatching { f.isAccessible=true;f.get(delegate) as? View }.getOrNull()
                    ?.takeIf(::belongs)
            }.distinct()
            AuthorBinding(avatar,related)
        }.getOrNull()
    }
    fun avatarView(root:View):View?=authorBinding(root)?.avatar
    fun isRoot(v:View)=NativeMetadataAccess.extendsType(v.javaClass,TYPE) ||
        (Looper.myLooper()==Looper.getMainLooper() && managers.containsKey(v))
    fun managedRoots():List<View> {
        if(Looper.myLooper()!=Looper.getMainLooper())return emptyList()
        return managers.snapshot().mapNotNull { (view,manager)->view.takeIf { manager.get()!=null } }
    }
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
                // The right-view assembly owns the avatar's lazy ViewStub delegate.
                val managerPackage=owner.name.substringBeforeLast('.')
                val verified=path ?: owner.declaredFields.asSequence().filter {
                    !Modifier.isStatic(it.modifiers) && !it.isSynthetic &&
                        it.type.classLoader===loader && it.type.name.substringBeforeLast('.')==managerPackage &&
                        !View::class.java.isAssignableFrom(it.type)
                }.mapNotNull { assembly->
                    val delegatePath=TypedFieldPath.unique(assembly.type,avatar,maxDepth=2) { delegate->
                        delegate.classLoader===loader && !View::class.java.isAssignableFrom(delegate) &&
                            ContractResolver.typedField(delegate,ViewStub::class.java)!=null &&
                            ContractResolver.typedField(delegate,ViewGroup::class.java)!=null
                    }?.takeIf { it.size==2 } ?: return@mapNotNull null
                    listOf(assembly.apply { isAccessible=true })+delegatePath
                }.singleOrNull() ?: error("ambiguous avatar path")
                LogUtil.info("作者控件合同: structural depth="+verified.size)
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
                    if(managers.put(view,WeakReference(value))==null)
                        LogUtil.info("播放器右侧: 原生管理器容器已注册 "+view.javaClass.name)
                }
            }
            audit.attempt("right-control-manager",ctor.toGenericString()) {
                NativeHookRegistrar.install(module,ctor,"xh_right_control_manager",Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
            // Native callback covers a reattached or rebuilt container.
            val attach=owner.declaredMethods.singleOrNull { it.name=="onAttachedToWindow" &&
                HookBindingAudit.instanceVoid(it) }
            if(attach!=null)audit.attempt("right-control-manager-attach",attach.toGenericString()) {
                NativeHookRegistrar.install(module,attach,"xh_right_control_manager_attach",Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
        }.onFailure { LogUtil.warn("播放器右侧管理器合同未绑定 "+it.javaClass.simpleName) }
    }
}
