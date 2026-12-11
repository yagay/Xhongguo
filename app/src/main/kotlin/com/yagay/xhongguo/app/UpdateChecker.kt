package com.yagay.xhongguo

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.LinearLayout
import android.view.View
import androidx.core.content.FileProvider
import com.yagay.xhongguo.ui.UiTheme
import com.yagay.xhongguo.ui.UiDialogs
import com.yagay.xhongguo.ui.showStyled
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Standalone module update only. No GitHub credentials, no silent installation. */
object UpdateChecker {
    const val REPO_URL = UpdatePolicy.REPO
    const val RELEASES_URL = "$REPO_URL/releases/latest"
    const val TEST_BUILDS_URL = RELEASES_URL
    @Volatile var currentVersion=""
        private set
    @Volatile var latestVersion:String?=null
        private set
    @Volatile var hasUpdate=false
        private set
    @Volatile var checking=false
        private set
    @Volatile var lastError:String?=null
        private set
    @Volatile private var entry:UpdatePolicy.Entry?=null
    private var shownCode=0L
    // Keep local UI preferences separate from mirrored Hook feature settings.
    // Each app sandbox retains its own dismissal state across process restarts.
    private const val DISMISSED_CODE="dismissed_release_code"
    private const val MUTE_AUTOMATIC="mute_automatic_release_prompts"
    private fun promptPrefs(ctx:Context)=ctx.getSharedPreferences(
        ModuleIdentity.PREF_FILE+"_update_prompts",Context.MODE_PRIVATE)
    private val callbacks=mutableListOf<(String?)->Unit>()
    private val main=Handler(Looper.getMainLooper())
    private val downloading=AtomicBoolean(false)
    private fun alive(a:Activity)=!a.isFinishing && !a.isDestroyed
    private fun theme(a:Activity)=UiTheme(a,ModuleSettingsStore.prefs(a))
    private fun dialog(a:Activity,title:String,message:String) {
        if(alive(a))AlertDialog.Builder(theme(a).dialogContext()).setTitle(title).setMessage(message)
            .setPositiveButton("关闭",null).showStyled(theme(a))
    }
    fun statusText():String=when {
        checking->"正在检查公开发布通道…"
        hasUpdate->"发现新版本 · "+latestVersion
        lastError!=null->lastError ?: "检查失败"
        latestVersion!=null->"已是最新版本 · "+latestVersion
        else->"正式发布通道 · 点击检查"
    }
    fun checkUpdate(version:String,onResult:((String?)->Unit)?=null) {
        currentVersion=version
        synchronized(callbacks) {
            if(onResult!=null)callbacks.add(onResult)
            if(checking)return
            checking=true
        }
        Thread {
            var newer:String?=null
            try {
                val result=fetch()
                entry=result;latestVersion=result.name;lastError=null
                hasUpdate=result.newer(BuildConfig.VERSION_CODE.toLong())
                if(hasUpdate)newer=result.name
            } catch(e:Exception) {
                entry=null;latestVersion=null;hasUpdate=false
                lastError=if(e is NoReleaseException)"暂无公开发布版本" else "检查更新失败，请重试"
                LogUtil.warn("模块更新检查失败 "+e.javaClass.simpleName)
            } finally {
                val list=synchronized(callbacks) {
                    checking=false
                    callbacks.toList().also { callbacks.clear() }
                }
                main.post { list.forEach { runCatching { it(newer) } } }
            }
        }.start()
    }
    fun checkInteractive(a:Activity,refresh:()->Unit) {
        if(!alive(a))return
        val loading=AlertDialog.Builder(theme(a).dialogContext()).setTitle("检查更新")
            .setMessage("正在读取公开发布版本…").setNegativeButton("关闭",null).create()
        loading.show();UiDialogs.style(loading,theme(a))
        checkUpdate(BuildConfig.VERSION_NAME) {
            if(alive(a)) {
                val visible=loading.isShowing
                loading.dismiss();refresh()
                if(visible) {
                    val release=entry
                    if(hasUpdate && release!=null)showRelease(a,release)
                    else dialog(a,"检查更新",lastError ?: "当前版本已是最新版本：${BuildConfig.VERSION_NAME}")
                }
            }
        }
    }
    fun showUpdateDialogIfNeeded(ctx:Context) {
        val release=entry ?: return
        if(ctx !is Activity || !alive(ctx) || !hasUpdate || shownCode==release.code)return
        val prefs=promptPrefs(ctx)
        if(!UpdatePolicy.shouldPrompt(release,BuildConfig.VERSION_CODE.toLong(),
                prefs.getLong(DISMISSED_CODE,0L),prefs.getBoolean(MUTE_AUTOMATIC,false)))return
        shownCode=release.code
        showRelease(ctx,release)
    }
    fun resetShown() { shownCode=0L }
    fun showUpdateDialog(ctx:Context,current:String,latest:String) {
        if(ctx is Activity && alive(ctx))entry?.takeIf { it.name==latest && hasUpdate }?.let { showRelease(ctx,it) }
    }
    private fun showRelease(a:Activity,e:UpdatePolicy.Entry) {
        val sameSigner=runCatching { installedSigners(a)==setOf(e.signerSha256) }.getOrDefault(false)
        val message="当前版本：${BuildConfig.VERSION_NAME}\n最新版本：${e.name}\n大小：%.1f MB".format(e.size/1048576.0)+
            (if(!sameSigner)"\n\n当前安装签名与正式版不一致，不能直接覆盖安装。请备份设置，并从正式发布渠道安装。" else "") +
            "\n\n"+e.notes.take(12000)
        val t=theme(a)
        val prefs=promptPrefs(a)
        val mute=t.checkBox().apply {
            text="不再自动显示更新提示"
            setTextColor(t.text)
            isChecked=prefs.getBoolean(MUTE_AUTOMATIC,false)
        }
        // A long manifest note must not consume the space reserved for actions.
        // Keep the checkbox outside the bounded scrolling area and use native
        // dialog buttons below the custom content on every display size.
        val maxNotesHeight=t.dp((a.resources.configuration.screenHeightDp*0.38f).toInt().coerceIn(48,360))
        val notes=object:ScrollView(t.dialogContext()) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val available=if(View.MeasureSpec.getMode(heightMeasureSpec)==View.MeasureSpec.UNSPECIFIED)
                    maxNotesHeight else minOf(maxNotesHeight,View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(available,View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=true
            addView(t.label(message,14).apply { setPadding(0,0,t.dp(6),t.dp(8)) },
                android.widget.FrameLayout.LayoutParams(-1,-2))
        }
        val body=UiDialogs.content(t).apply {
            addView(notes,LinearLayout.LayoutParams(-1,-2))
            addView(mute,LinearLayout.LayoutParams(-1,-2))
            addView(t.label("关闭后不再提示当前版本；手动检查更新不受影响。",12,t.secondary))
        }
        val builder=AlertDialog.Builder(t.dialogContext()).setTitle("发现新版本")
            .setView(body).setNegativeButton("关闭",null)
            .setNeutralButton("完整日志") { _,_->openUrl(a,"$REPO_URL/releases/tag/${e.tag}") }
        if(sameSigner)builder.setPositiveButton("下载并安装") { _,_->download(a,e) }
        val dialog=builder.create()
        dialog.setOnDismissListener {
            // Back, outside tap, Close, and explicit actions all acknowledge
            // this release. Checking the box additionally mutes future releases.
            // Manual checks ignore the mute and allow unchecking it.
            val acknowledged=maxOf(e.code,prefs.getLong(DISMISSED_CODE,0L))
            prefs.edit().putLong(DISMISSED_CODE,acknowledged)
                .putBoolean(MUTE_AUTOMATIC,mute.isChecked).apply()
        }
        dialog.show()
        UiDialogs.style(dialog,t)
    }
    private class NoReleaseException:IOException()
    private fun connection(initial:String):HttpURLConnection {
        var url=URL(initial)
        repeat(6) {
            if(url.protocol!="https" || !UpdatePolicy.allowedHost(url.host.lowercase(java.util.Locale.ROOT)) ||
                url.userInfo!=null || url.port !in setOf(-1,443))throw IOException("不允许的下载来源")
            val c=(url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects=false;connectTimeout=12000;readTimeout=30000
                setRequestProperty("User-Agent","Xhongguo-updater")
                setRequestProperty("Accept-Encoding","identity")
            }
            val status=try { c.responseCode } catch(e:Exception) { c.disconnect();throw e }
            if(status in 300..399) {
                val loc=c.getHeaderField("Location")
                c.disconnect()
                if(loc.isNullOrBlank())throw IOException("重定向无效")
                url=URL(url,loc)
            } else return c
        }
        throw IOException("重定向过多")
    }
    private fun fetch():UpdatePolicy.Entry {
        val c=connection(UpdatePolicy.MANIFEST)
        try {
            if(c.responseCode==404)throw NoReleaseException()
            if(c.responseCode!=200)throw IOException("版本请求失败")
            val bytes=java.io.ByteArrayOutputStream()
            c.inputStream.use { input->
                val buf=ByteArray(4096)
                while(true) {
                    val n=input.read(buf);if(n<0)break
                    if(bytes.size()+n>32768)throw IOException("版本文件过大")
                    bytes.write(buf,0,n)
                }
            }
            val o=JSONObject(bytes.toString("UTF-8"))
            val e=UpdatePolicy.Entry(o.getString("versionName"),o.getLong("versionCode"),o.getString("tag"),
                o.getLong("size"),o.getString("sha256"),o.getString("signerSha256"),o.getString("packageName"),
                o.getString("channel"),o.optString("notes"))
            if(!e.valid)throw IOException("版本文件不符合发布合同")
            return e
        } finally { c.disconnect() }
    }
    private fun hex(bytes:ByteArray)=bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun signers(info:PackageInfo)=info.signingInfo?.apkContentsSigners?.map {
        hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
    }?.toSet().orEmpty()
    private fun installedSigners(ctx:Context)=signers(ctx.packageManager.getPackageInfo(ctx.packageName,PackageManager.GET_SIGNING_CERTIFICATES))
    private fun verify(a:Activity,file:File,e:UpdatePolicy.Entry) {
        if(file.length()!=e.size)throw IOException("文件大小不匹配")
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input->
            val buf=ByteArray(65536)
            while(true) { val n=input.read(buf);if(n<0)break;digest.update(buf,0,n) }
        }
        if(hex(digest.digest())!=e.sha256)throw IOException("SHA-256 不匹配")
        val pm=a.packageManager
        val info=pm.getPackageArchiveInfo(file.path,PackageManager.GET_SIGNING_CERTIFICATES) ?: throw IOException("无法识别 APK")
        val installed=pm.getPackageInfo(a.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        if(info.packageName!=a.packageName || info.versionName!=e.name || info.longVersionCode!=e.code ||
            !e.newer(installed.longVersionCode))throw IOException("APK 包名或版本不匹配")
        if(signers(info)!=setOf(e.signerSha256) || signers(info)!=signers(installed))throw IOException("APK 签名与已安装版本不一致")
    }
    private fun download(a:Activity,e:UpdatePolicy.Entry) {
        if(!alive(a) || !e.newer(BuildConfig.VERSION_CODE.toLong()))return
        if(!a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(theme(a).dialogContext()).setTitle("允许安装更新")
                .setMessage("请在系统设置中允许 Xhongguo 安装未知来源应用，返回后重新点击下载。")
                .setNegativeButton("取消",null).setPositiveButton("去设置") { _,_->
                    runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.packageName))) }
                        .onFailure { dialog(a,"无法打开设置","请在系统设置中手动允许安装") }
                }.showStyled(theme(a))
            return
        }
        if(!downloading.compareAndSet(false,true))return
        val cancelled=AtomicBoolean(false)
        val progress=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply { max=100 }
        val d=AlertDialog.Builder(theme(a).dialogContext()).setTitle("下载更新").setMessage("下载后校验 APK 完整性及签名")
            .setView(progress).setCancelable(false).setNegativeButton("取消") { _,_->cancelled.set(true) }.create()
        d.show();UiDialogs.style(d,theme(a))
        Thread {
            val dir=File(a.cacheDir,"module-update")
            val temp=File(dir,"download.part.apk")
            val apk=File(dir,UpdatePolicy.APK)
            val result=runCatching {
                if(!dir.exists() && !dir.mkdirs())throw IOException("无法创建缓存")
                if(apk.exists() && runCatching { verify(a,apk,e) }.isFailure)apk.delete()
                if(!apk.exists()) {
                    val c=connection(e.url)
                    try {
                        if(c.responseCode!=200)throw IOException("下载失败")
                        c.inputStream.use { input->temp.outputStream().use { out->
                            val buf=ByteArray(65536);var total=0L;var last=-1
                            while(true) {
                                if(cancelled.get())throw IOException("下载取消")
                                val n=input.read(buf);if(n<0)break
                                total+=n;if(total>e.size)throw IOException("文件超出发布大小")
                                out.write(buf,0,n)
                                val pct=(total*100/e.size).toInt()
                                if(pct!=last) { last=pct;main.post { if(alive(a) && d.isShowing)progress.progress=pct } }
                            }
                        } }
                        if(cancelled.get())throw IOException("下载取消")
                        verify(a,temp,e)
                        if(!temp.renameTo(apk))throw IOException("无法保存 APK")
                    } finally { c.disconnect() }
                }
                verify(a,apk,e)
                apk
            }
            temp.delete()
            main.post {
                downloading.set(false)
                if(!alive(a))return@post
                d.dismiss()
                if(cancelled.get())return@post
                result.fold({ file->
                    runCatching {
                        val uri=FileProvider.getUriForFile(a,a.packageName+".update_files",file)
                        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }.onFailure { dialog(a,"安装失败","无法打开系统安装器") }
                },{ error->dialog(a,"更新失败",error.message ?: "下载或校验失败") })
            }
        }.start()
    }
    fun compareVersions(a:String,b:String):Int {
        fun parse(s:String)=Regex("[0-9]+").findAll(s).map { it.value.toLongOrNull() ?: 0L }.toList()
        val x=parse(a);val y=parse(b)
        for(i in 0 until maxOf(x.size,y.size)) {
            val diff=(x.getOrNull(i) ?: 0L).compareTo(y.getOrNull(i) ?: 0L)
            if(diff!=0)return diff
        }
        return 0
    }
    fun openUrl(ctx:Context,url:String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { LogUtil.warn("无法打开链接") }
    }
}
