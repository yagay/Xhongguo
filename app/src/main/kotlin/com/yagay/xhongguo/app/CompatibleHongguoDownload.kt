package com.yagay.xhongguo

import com.yagay.xhongguo.ui.UiTheme
import com.yagay.xhongguo.ui.UiDialogs
import com.yagay.xhongguo.ui.showStyled
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.net.Uri
import android.provider.Settings
import android.widget.ProgressBar
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Standalone tool only. No unattended installation and no arbitrary external APK URLs. */
internal object CompatibleHongguoDownload {
    private val busy=AtomicBoolean(false)
    private fun theme(a:Activity)=UiTheme(a,ModuleSettingsStore.prefs(a))
    private fun alive(a:Activity)=!a.isFinishing && !a.isDestroyed
    private fun dialog(a:Activity,title:String,message:String) {
        if(alive(a))AlertDialog.Builder(theme(a).dialogContext()).setTitle(title).setMessage(message).setPositiveButton("关闭",null).showStyled(theme(a))
    }
    private fun hex(bytes:ByteArray)=bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun connection(url:String):HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout=15000
            readTimeout=30000
            setRequestProperty("User-Agent","Xhongguo-compatible-download")
        }
    private fun manifest(version:String):CompatibleApkPolicy.Entry {
        val root=CompatibleApkPolicy.releaseRoot(version) ?: throw IOException("当前版本不在适配清单中")
        val conn=connection(root+"manifest.json")
        try {
            if(conn.responseCode==404)throw IOException("兼容安装包暂未发布")
            if(conn.responseCode!=200)throw IOException("版本信息请求失败")
            val data=conn.inputStream.use { input ->
                val bytes=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(4096)
                while(true) {
                    val n=input.read(buffer)
                    if(n<0)break
                    if(bytes.size()+n>32768)throw IOException("版本信息过大")
                    bytes.write(buffer,0,n)
                }
                JSONObject(bytes.toString("UTF-8"))
            }
            val entry=CompatibleApkPolicy.Entry(data.getString("version"),data.getString("package"),
                data.getLong("versionCode"),data.getLong("size"),data.getString("sha256"),data.getString("signerSha256"))
            if(!entry.valid || entry.version!=version)throw IOException("兼容版本信息校验失败")
            return entry
        } finally { conn.disconnect() }
    }
    fun show(a:Activity) {
        val version=VerifiedVersionDisplay.versions.singleOrNull { CompatibleApkPolicy.tag(it)!=null }
        if(version==null) { dialog(a,"红果版本下载","暂无唯一推荐适配版本");return }
        if(!busy.compareAndSet(false,true))return
        val loading=AlertDialog.Builder(theme(a).dialogContext()).setTitle("红果版本下载").setMessage("正在检查兼容版本发布状态…").setCancelable(false).create()
        loading.show();UiDialogs.style(loading,theme(a))
        Thread {
            val result=runCatching { manifest(version) }
            a.runOnUiThread {
                busy.set(false)
                if(!alive(a))return@runOnUiThread
                loading.dismiss()
                result.fold({ entry ->
                    val installed=runCatching { a.packageManager.getPackageInfo(CompatibleApkPolicy.PACKAGE,0).versionName }.getOrNull()
                    AlertDialog.Builder(theme(a).dialogContext()).setTitle("红果兼容版本 "+entry.version)
                        .setMessage("当前安装：${installed ?: "未安装"}\n推荐适配版本：${entry.version}\n文件大小：%.1f MB".format(entry.size/1048576.0)+"\n\n下载后校验文件、包名、版本与签名，再打开系统安装器。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton("下载并安装") { _,_-> download(a,entry) }.showStyled(theme(a))
                },{ error -> dialog(a,"红果版本下载",error.message ?: "暂时无法取得兼容版本") })
            }
        }.start()
    }
    private fun signers(info:PackageInfo):Set<String> =
        info.signingInfo?.apkContentsSigners?.map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }?.toSet().orEmpty()
    private fun verify(a:Activity,file:File,entry:CompatibleApkPolicy.Entry) {
        if(file.length()!=entry.size)throw IOException("安装包大小不匹配")
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(65536)
            while(true) {
                val n=input.read(buffer)
                if(n<0)break
                digest.update(buffer,0,n)
            }
        }
        if(hex(digest.digest())!=entry.sha256)throw IOException("安装包 SHA-256 不匹配")
        val pm=a.packageManager
        val archive=pm.getPackageArchiveInfo(file.path,PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("无法识别安装包")
        if(archive.packageName!=entry.packageName || archive.versionName!=entry.version || archive.longVersionCode!=entry.versionCode)
            throw IOException("安装包版本或包名不匹配")
        val certs=signers(archive)
        if(certs!=setOf(entry.signerSha256))throw IOException("安装包签名与发布记录不符")
        val installed=try { pm.getPackageInfo(entry.packageName,PackageManager.GET_SIGNING_CERTIFICATES) }
            catch(_:PackageManager.NameNotFoundException) { null }
        if(installed!=null && signers(installed)!=certs)throw IOException("与已安装红果签名不一致")
    }
    private fun download(a:Activity,entry:CompatibleApkPolicy.Entry) {
        if(!alive(a))return
        if(!a.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(theme(a).dialogContext()).setTitle("允许安装应用")
                .setMessage("请允许 X红果安装未知来源应用，返回后重新选择下载。")
                .setNegativeButton("取消",null).setPositiveButton("去设置") { _,_->
                    runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.packageName))) }
                        .onFailure { dialog(a,"无法打开设置","请在系统设置中手动允许安装未知来源应用") }
                }.showStyled(theme(a))
            return
        }
        if(!busy.compareAndSet(false,true))return
        val cancelled=AtomicBoolean(false)
        val progress=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply { max=100;progressTintList=android.content.res.ColorStateList.valueOf(theme(a).accent) }
        val d=AlertDialog.Builder(theme(a).dialogContext()).setTitle("下载红果 "+entry.version).setView(progress)
            .setMessage("正在下载并校验原版安装包…")
            .setNegativeButton("取消") { _,_->cancelled.set(true) }.setCancelable(false).create()
        d.show();UiDialogs.style(d,theme(a))
        Thread {
            val dir=File(a.cacheDir,"compatible-apk")
            val file=File(dir,CompatibleApkPolicy.apkName(entry.version))
            val temp=File(dir,"download.part.apk")
            val result=runCatching {
                if(!dir.exists() && !dir.mkdirs())throw IOException("无法创建下载目录")
                if(file.exists() && runCatching { verify(a,file,entry) }.isFailure)file.delete()
                if(!file.exists()) {
                    val root=CompatibleApkPolicy.releaseRoot(entry.version) ?: throw IOException("版本已不兼容")
                    val conn=connection(root+CompatibleApkPolicy.apkName(entry.version))
                    try {
                        if(conn.responseCode!=200)throw IOException("下载失败")
                        conn.inputStream.use { input -> temp.outputStream().use { output ->
                            val buffer=ByteArray(65536)
                            var total=0L
                            var last=-1
                            while(true) {
                                if(cancelled.get())throw IOException("下载已取消")
                                val n=input.read(buffer)
                                if(n<0)break
                                total+=n
                                if(total>entry.size)throw IOException("安装包超出发布大小")
                                output.write(buffer,0,n)
                                val pct=(total*100/entry.size).toInt()
                                if(pct!=last) { last=pct; a.runOnUiThread { if(alive(a) && d.isShowing)progress.progress=pct } }
                            }
                        } }
                        if(cancelled.get())throw IOException("下载已取消")
                        // The APK parser requires a readable complete archive; preserve the original bytes.
                        verify(a,temp,entry)
                        if(!temp.renameTo(file))throw IOException("无法保存安装包")
                    } finally { conn.disconnect() }
                }
                file
            }
            temp.delete()
            a.runOnUiThread {
                busy.set(false)
                if(!alive(a))return@runOnUiThread
                d.dismiss()
                if(cancelled.get())return@runOnUiThread
                result.fold({ apk ->
                    runCatching {
                        val uri=FileProvider.getUriForFile(a,a.packageName+".compatible_apk",apk)
                        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }.onFailure { dialog(a,"安装失败","无法打开系统安装器："+(it.message ?: "未知原因")) }
                },{ dialog(a,"下载失败",it.message ?: "未知原因") })
            }
        }.start()
    }
}
