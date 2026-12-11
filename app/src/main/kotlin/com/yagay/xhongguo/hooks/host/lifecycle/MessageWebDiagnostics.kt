package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Bitmap
import android.webkit.*
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Passive WebView evidence. Never reads URL, body, cookies, token, JS or
 * user content; never replaces clients or changes callbacks or return values. */
internal object MessageWebDiagnostics {
    private const val ROUTE="message-web-diagnostic"
    private var registrar:NativeHookRegistrar?=null
    private var foreground:()->Activity?={null}
    private val bound=linkedSetOf<Method>()
    private val viewIds=WeakIdentityStore<WebView,Int>()
    private val counts=WeakIdentityStore<WebView,MutableMap<String,Int>>()
    private var nextId=0
    private fun scoped(v:WebView):Boolean {
        val owner=MessagePageBoundary.activity(v.context)
        return if(owner!=null)MessagePageBoundary.protected(owner) else MessagePageBoundary.protected(foreground())
    }
    @Synchronized private fun record(v:WebView?,event:String,detail:String="") {
        if(v==null || !scoped(v))return
        MessageHookAudit.event("web:"+event,detail)
        val id=viewIds.getOrPut(v) { ++nextId }
        val tally=counts.getOrPut(v) { HashMap() }
        val n=(tally[event] ?:0)+1;tally[event]=n
        if(n<=12 || n%50==0)LogUtil.info("消息WebView: id="+id+" "+event+" "+detail+" count="+n)
    }
    private fun guard(work:()->Unit) { runCatching(work) }
    // Domain only: discard path, query, fragment, credentials and header values.
    private fun host(uri:android.net.Uri?):String {
        val name=uri?.host ?:return "none"
        return name.takeIf { it.length<=253 && it.all { c->c.isLetterOrDigit() || c=='.' || c=='-' || c==':' } } ?: "redacted"
    }
    private fun bind(type:Class<*>,name:String,params:Array<out Class<*>>,after:(io.github.libxposed.api.XposedInterface.Chain,Any?)->Unit) {
        val r=registrar ?:return
        val method=runCatching { type.getMethod(name,*params) }.getOrNull() ?:return
        if(Modifier.isAbstract(method.modifiers) || method.isBridge || method.isSynthetic)return
        synchronized(bound) {
            if(method in bound || bound.size>=192)return
            if(r.exact(method,ROUTE,"xh_message_web_"+name+"_"+params.joinToString("_") { it.simpleName }) { chain->
                val result=chain.proceed()
                guard { after(chain,result) }
                result
            })bound.add(method)
        }
    }
    private fun client(type:Class<*>) {
        bind(type,"onPageStarted",arrayOf(WebView::class.java,String::class.java,Bitmap::class.java)) { c,_->record(c.getArg(0) as? WebView,"page-started") }
        bind(type,"onPageFinished",arrayOf(WebView::class.java,String::class.java)) { c,_->record(c.getArg(0) as? WebView,"page-finished") }
        bind(type,"onPageCommitVisible",arrayOf(WebView::class.java,String::class.java)) { c,_->record(c.getArg(0) as? WebView,"page-visible") }
        bind(type,"onReceivedError",arrayOf(WebView::class.java,WebResourceRequest::class.java,WebResourceError::class.java)) { c,_->
            val req=c.getArg(1) as? WebResourceRequest;val e=c.getArg(2) as? WebResourceError
            record(c.getArg(0) as? WebView,"network-error","main="+req?.isForMainFrame+" method="+req?.method?.takeIf { it in setOf("GET","POST","HEAD","OPTIONS","PUT","DELETE","PATCH") }+" host="+host(req?.url)+" code="+e?.errorCode)
        }
        bind(type,"onReceivedError",arrayOf(WebView::class.java,Int::class.javaPrimitiveType!!,String::class.java,String::class.java)) { c,_->
            record(c.getArg(0) as? WebView,"legacy-network-error","code="+(c.getArg(1) as? Int))
        }
        bind(type,"onReceivedHttpError",arrayOf(WebView::class.java,WebResourceRequest::class.java,WebResourceResponse::class.java)) { c,_->
            val req=c.getArg(1) as? WebResourceRequest;val response=c.getArg(2) as? WebResourceResponse
            record(c.getArg(0) as? WebView,"http-error","main="+req?.isForMainFrame+" host="+host(req?.url)+" status="+response?.statusCode)
        }
        bind(type,"shouldOverrideUrlLoading",arrayOf(WebView::class.java,WebResourceRequest::class.java)) { c,result->
            record(c.getArg(0) as? WebView,"navigation-decision","handled="+(result as? Boolean))
        }
        bind(type,"shouldOverrideUrlLoading",arrayOf(WebView::class.java,String::class.java)) { c,result->
            record(c.getArg(0) as? WebView,"legacy-navigation-decision","handled="+(result as? Boolean))
        }
        bind(type,"onRenderProcessGone",arrayOf(WebView::class.java,RenderProcessGoneDetail::class.java)) { c,result->
            record(c.getArg(0) as? WebView,"renderer-gone","handled="+(result as? Boolean))
        }
    }
    private fun chrome(type:Class<*>) {
        bind(type,"onProgressChanged",arrayOf(WebView::class.java,Int::class.javaPrimitiveType!!)) { c,_->
            val progress=c.getArg(1) as? Int
            if(progress!=null && (progress==0 || progress==100 || progress%25==0))record(c.getArg(0) as? WebView,"progress-"+progress)
        }
    }
    fun install(r:NativeHookRegistrar,current:()->Activity?) {
        registrar=r;foreground=current
        guard {
            val w=WebView::class.java
            client(WebViewClient::class.java);chrome(WebChromeClient::class.java)
            bind(w,"setWebViewClient",arrayOf(WebViewClient::class.java)) { c,_->
                (c.getArg(0) as? WebViewClient)?.let { client(it.javaClass) }
            }
            bind(w,"setWebChromeClient",arrayOf(WebChromeClient::class.java)) { c,_->
                (c.getArg(0) as? WebChromeClient)?.let { chrome(it.javaClass) }
            }
            bind(w,"loadUrl",arrayOf(String::class.java)) { c,_->record(c.thisObject as? WebView,"load-url") }
            bind(w,"loadUrl",arrayOf(String::class.java,Map::class.java)) { c,_->record(c.thisObject as? WebView,"load-url-with-headers") }
            bind(w,"postUrl",arrayOf(String::class.java,ByteArray::class.java)) { c,_->record(c.thisObject as? WebView,"post-url") }
            bind(w,"loadDataWithBaseURL",arrayOf(String::class.java,String::class.java,String::class.java,String::class.java,String::class.java)) { c,_->record(c.thisObject as? WebView,"load-data") }
        }
    }
    fun inspect(a:Activity) {
        if(!MessagePageBoundary.protected(a))return
        guard {
            val views=UiTraversalEngine.collect(a.window.decorView,1200).filterIsInstance<WebView>()
            LogUtil.info("消息WebView: resume instances="+views.size)
            for(v in views) {
                client(v.webViewClient.javaClass)
                v.webChromeClient?.let { chrome(it.javaClass) }
                record(v,"resume-snapshot","progress="+v.progress+" shown="+v.isShown+" attached="+v.isAttachedToWindow)
            }
        }
    }
}
