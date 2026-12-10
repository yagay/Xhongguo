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
    var onRootChanged:((View)->Unit)?=null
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
            // On the older APK the avatar is a direct field of the entire
            // right-column View. Its other fields are unrelated actions, not
            // avatar delegates. Only the newer dedicated delegate may supply
            // additional local badge candidates.
            val related=if(delegate===root)emptyList() else ClassMemberIndex.fields(delegate.javaClass).mapNotNull { f->
                if(Modifier.isStatic(f.modifiers) || !View::class.java.isAssignableFrom(f.type))
                    null
                else runCatching { f.isAccessible=true;f.get(delegate) as? View }.getOrNull()
                    ?.takeIf(::belongs)
            }.let { views->
                val seen=java.util.IdentityHashMap<View,Boolean>()
                views.filter { seen.put(it,true)==null }
            }
            AuthorBinding(avatar,related)
        }.getOrNull()
    }
    /** Newer official APK stores four presenter instances in the native right
     * manager. Each StoreBackedFeatureHandle owns one typed UI delegate.
     * The delegate implements the shared native getView interface and is itself
     * the actual View (including AbstractComposeView). Read its field only;
     * never call asView/getView to inflate lazy or hidden branches. */
    fun actionBindings(root:View):Map<View,com.yagay.xhongguo.PlayerControlPolicy.Item> {
        if(Looper.myLooper()!=Looper.getMainLooper())return emptyMap()
        val manager=managers[root]?.get() ?: return emptyMap()
        val result=linkedMapOf<View,com.yagay.xhongguo.PlayerControlPolicy.Item>()
        val base="com.dragon.read.component.shortvideo.ssbiz.ui.StoreBackedFeatureHandle"
        fun fields(owner:Any)=ClassMemberIndex.fields(owner.javaClass).filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
        val conflicts=java.util.Collections.newSetFromMap(java.util.IdentityHashMap<View,Boolean>())
        for(field in fields(manager)) {
            if(field.type.isPrimitive || View::class.java.isAssignableFrom(field.type))continue
            val presenter=runCatching { field.isAccessible=true;field.get(manager) }.getOrNull() ?: continue
            val role=RightActionRole.nativeClass(presenter.javaClass.name) ?: continue
            if(!NativeMetadataAccess.extendsType(presenter.javaClass,base))continue
            // The official presenter exposes one dedicated UI through asView.
            if(presenter.javaClass.methods.none { it.name=="asView" && it.parameterCount==0 && it.returnType==View::class.java })continue
            val candidates=fields(presenter).filter { field -> field.type.isInterface && field.type.methods.any { it.name=="getView" && it.parameterCount==0 && it.returnType==View::class.java } }.mapNotNull { f->
                runCatching { f.isAccessible=true;f.get(presenter) as? View }.getOrNull()
            }.filter { it!==root && UiTraversalEngine.contains(root,it) }.distinct()
            val v=candidates.singleOrNull() ?: continue
            if(v in conflicts)continue
            val previous=result[v]
            if(previous==null || previous==role)result[v]=role else { result.remove(v);conflicts.add(v) }
        }
        return result
    }
    fun avatarView(root:View):View?=authorBinding(root)?.avatar
    fun isRoot(v:View)=NativeMetadataAccess.extendsType(v.javaClass,TYPE) ||
        (Looper.myLooper()==Looper.getMainLooper() && managers.containsKey(v))
    fun rootFor(manager:Any):View? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        return managers.snapshot().filter { (_,ref)->ref.get()===manager }.map { it.first }.singleOrNull()
            ?: (manager as? View)?.takeIf { isRoot(it) }
    }
    fun managedRoots():List<View> {
        if(Looper.myLooper()!=Looper.getMainLooper())return emptyList()
        return managers.snapshot().mapNotNull { (view,manager)->view.takeIf { manager.get()!=null } }
    }
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        runCatching {
            val owner=Class.forName(TYPE,false,loader)
            val viewOwner=View::class.java.isAssignableFrom(owner)
            val root=if(viewOwner)null else (ContractResolver.typedField(owner,FrameLayout::class.java) ?: return)
            fun rootOf(value:Any):View?=if(viewOwner)value as? View else root?.get(value) as? FrameLayout
            avatarContract=runCatching {
                val avatar=Class.forName(AVATAR,false,loader)
                require(View::class.java.isAssignableFrom(avatar))
                if(viewOwner) {
                    val direct=owner.declaredFields.single {
                        it.type==avatar && !Modifier.isStatic(it.modifiers) && !it.isSynthetic
                    }.apply { isAccessible=true }
                    return@runCatching AvatarContract(listOf(direct))
                }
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
                c.parameterTypes.toList()==(if(viewOwner)listOf(android.content.Context::class.java)
                    else listOf(android.content.Context::class.java,Boolean::class.javaPrimitiveType))
            }
            val ctor=constructors.singleOrNull() ?: return
            fun observe(value:Any?) {
                if(value==null || !owner.isInstance(value) || Looper.myLooper()!=Looper.getMainLooper())return
                FeatureFaultGuard.run("right-controls-root") {
                    val view=rootOf(value) ?: return@run
                    // Retire a previous root of the same manager before publishing its new container.
                    for((old,ref) in managers.snapshot())if(old!==view && ref.get()===value)managers.removeIfSame(old,ref)
                    if(managers.put(view,WeakReference(value))==null)
                        LogUtil.info("播放器右侧: 原生管理器容器已注册 "+view.javaClass.name)
                    onRootChanged?.invoke(view)
                }
            }
            audit.observers.observeAfter(module,ctor,"right-control-manager","xh_right_control_manager") { chain,_->observe(chain.thisObject) }
            // Native callback covers a reattached or rebuilt container.
            val attach=owner.declaredMethods.singleOrNull { it.name=="onAttachedToWindow" &&
                HookBindingAudit.instanceVoid(it) }
            if(attach!=null)audit.observers.observeAfter(module,attach,"right-control-manager-attach","xh_right_control_manager_attach") { chain,_->observe(chain.thisObject) }
            val detach=owner.declaredMethods.singleOrNull { it.name=="onDetachedFromWindow" && HookBindingAudit.instanceVoid(it) }
            if(detach!=null)audit.attempt("right-control-manager-detach",detach.toGenericString()) {
                NativeHookRegistrar.install(module,detach,"xh_right_control_manager_detach",Hooker { chain->
                    val value=chain.thisObject
                    val before=if(value!=null && Looper.myLooper()==Looper.getMainLooper())
                        runCatching { rootOf(value) }.getOrNull() else null
                    val result=chain.proceed()
                    if(before!=null && !before.isAttachedToWindow && managers[before]?.get()===value)
                        managers.remove(before)
                    result
                })
            }
        }.onFailure { LogUtil.warn("播放器右侧管理器合同未绑定 "+it.javaClass.simpleName) }
    }
}
