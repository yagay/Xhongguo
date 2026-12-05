package com.yagay.xhongguo

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.yagay.xhongguo.ui.UiTheme
import com.yagay.xhongguo.ui.showStyled

/** The publisher or its authorized store owns the download and installation. */
internal object OfficialHongguoDownload {
    private fun open(a:Activity,url:String) {
        require(url in OfficialHongguoDownloadPolicy.sources)
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
            .onFailure { Toast.makeText(a,"无法打开官方页面，请检查浏览器",Toast.LENGTH_LONG).show() }
    }
    fun show(a:Activity) {
        if(a.isFinishing || a.isDestroyed)return
        val policy=OfficialHongguoDownloadPolicy
        val installed=runCatching { a.packageManager.getPackageInfo(policy.PACKAGE,0).versionName }.getOrNull()
        val theme=UiTheme(a,ModuleSettingsStore.prefs(a))
        AlertDialog.Builder(theme.dialogContext()).setTitle("下载红果正式版")
            .setMessage("推荐正式版：${policy.VERSION}\n当前安装：${installed ?: "未安装"}\n\n官网和应用宝提供官方发布渠道。实际下载版本以渠道页面为准；正式版 Hook 效果待逐项验证。")
            .setNegativeButton("取消",null)
            .setNeutralButton("红果官网") { _,_->open(a,policy.OFFICIAL_URL) }
            .setPositiveButton("应用宝官方版") { _,_->open(a,policy.STORE_URL) }
            .showStyled(theme)
    }
}
