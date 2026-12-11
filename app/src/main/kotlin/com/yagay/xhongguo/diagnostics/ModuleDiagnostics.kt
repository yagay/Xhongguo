package com.yagay.xhongguo

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.yagay.xhongguo.hooks.TargetNames

/** Root-assisted export of Xposed logs, Hongguo process logcat, and diagnostics. */
object ModuleDiagnostics {
    const val REQUEST = 22017
    private val targets = listOf(TargetNames.CN_PACKAGE)

    fun chooseDestination(activity: Activity) {
        val name = "Xhongguo-diagnostic-" +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"
        activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, name)
        }, REQUEST)
    }

    fun onActivityResult(activity: Activity, request: Int, result: Int, data: Intent?): Boolean {
        if (request != REQUEST) return false
        if (result != Activity.RESULT_OK) return true
        val uri = data?.data ?: return true
        val app = activity.applicationContext
        Toast.makeText(activity, "正在收集诊断日志…", Toast.LENGTH_SHORT).show()
        Thread({
            val message = try {
                export(app, uri)
                "诊断 ZIP 导出成功"
            } catch (e: Throwable) {
                android.util.Log.e("XhDiagnostics", "Export failed", e)
                "导出失败: " + e.javaClass.simpleName + ": " + e.message
            }
            activity.runOnUiThread {
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }, "Xhongguo-log-export").start()
        return true
    }

    private fun redact(raw: String): String = raw
        .replace(Regex("(?i)(authorization|cookie|password|access[_-]?token|refresh[_-]?token|secret)\\s*[:=]\\s*[^\\s,;]+"), "$1=[REDACTED]")
        .replace(Regex("https?://[^\\s\\\"'<>]+"), "[URL]")

    private fun fileTail(file: File, cap: Int = 260000): String {
        if (!file.isFile) return ""
        return file.inputStream().buffered().use { stream ->
            var left = (file.length() - cap).coerceAtLeast(0L)
            while (left > 0) {
                val n = stream.skip(left)
                if (n <= 0) break
                left -= n
            }
            val data = ByteArray(cap)
            var size = 0
            while (size < cap) {
                val n = stream.read(data, size, cap - size)
                if (n <= 0) break
                size += n
            }
            String(data, 0, size, Charsets.UTF_8)
        }
    }

    private fun asRoot(ctx: Context, shell: String, timeout: Long = 7, cap:Int=300000): String? {
        val output = File.createTempFile("xh-log-", ".txt", ctx.cacheDir)
        return try {
            val p = ProcessBuilder("su", "-c", shell)
                .redirectErrorStream(true).redirectOutput(output).start()
            if (!p.waitFor(timeout, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                null
            } else if (p.exitValue() == 0) fileTail(output, cap) else null
        } catch (_: Throwable) {
            null
        } finally { output.delete() }
    }

    private fun collectRoot(ctx: Context): Map<String, String> {
        val files = linkedMapOf<String, String>()
        if (asRoot(ctx, "id -u", 10)?.trim() != "0") {
            files["root/status.txt"] = "ROOT NOT GRANTED: authorize Xhongguo in KernelSU Next."
            return files
        }
        files["root/status.txt"] = "ROOT GRANTED"
        val audioLog = asRoot(ctx, "logcat -b all -d -v threadtime -s XhongguoAudio:I", 8)
        if (!audioLog.isNullOrBlank()) {
            files["logcat/system-audio.txt"] = redact(audioLog.takeLast(40000))
        } else {
            files["status/system-audio.txt"] = "No system audio listener log; check Android framework LSPosed scope and reboot."
        }
        for (pkg in targets) {
            val dir = "/storage/emulated/0/Android/media/" + pkg + "/" + ModuleIdentity.LOG_DIR
            // Avoid blending months-old international-build logs into a current
            // diagnosis; retain today and yesterday across midnight.
            val recentDates = setOf(
                SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()),
                SimpleDateFormat("yyyyMMdd", Locale.US).format(
                    Date(System.currentTimeMillis() - 24L * 60L * 60L * 1000L))
            )
            val names = asRoot(ctx, "ls -1t '" + dir + "'").orEmpty().lines()
                .map { it.trim() }
                .filter { it.matches(Regex("[A-Za-z0-9._-]+\\.log")) }
                .filter { it.take(8) in recentDates }
                .take(5)
            if (names.isEmpty()) files["status/" + pkg + ".txt"] =
                "No module log. Check LSPosed scope, Root and log initialization."
            for (name in names) {
                val content = asRoot(ctx, "tail -c 260000 '" + dir + "/" + name + "'")
                if (!content.isNullOrBlank()) {
                    files["hook/" + pkg + "/" + name] = redact(content)
                }
            }
            val featureNames=asRoot(ctx,"ls -1t '"+dir+"'").orEmpty().lines().map { it.trim() }
                .filter { it.matches(Regex("[A-Za-z0-9._-]+\\.xhfeatures")) && it.take(8) in recentDates }
                .let { recent->(recent.filter { it.contains("_"+pkg+"_") }.take(2)+recent.take(3)).distinct() }
            for(name in featureNames) {
                val raw=asRoot(ctx,"cat '"+dir+"/"+name+"'",cap=1_500_000)
                if(!raw.isNullOrBlank())files["features/"+pkg+"/"+name+".json"]=raw
            }
            val pids = asRoot(ctx, "pidof '" + pkg + "'").orEmpty().trim()
                .split(Regex("\\s+"))
                .filter { it.matches(Regex("\\d{1,8}")) }.take(3)
            if (pids.isEmpty()) files["status/" + pkg + "-process.txt"] =
                "Main process not running. Reproduce issue before exporting."
            for (pid in pids) {
                val raw = asRoot(ctx,
                    "logcat -b all -d -v threadtime -t 2500 --pid=" + pid, 8)
                    ?: asRoot(ctx, "logcat -d -v threadtime -t 2500 --pid=" + pid, 8)
                if (raw == null) {
                    files["status/" + pkg + "-logcat-" + pid + ".txt"] =
                        "Root is granted, but logcat --pid returned no readable output. " +
                        "Check Android log buffer availability and process lifetime."
                    continue
                }
                val terms = listOf("ZongHe", "Xhongguo", "MediaSession",
                    "MediaCodec", "AudioTrack", "VideoController", "TTVideo",
                    "ExoPlayer", "videoshop", "AndroidRuntime", "FATAL EXCEPTION",
                    "NotificationService", "Surface", "ActivityManager")
                val filtered = raw.lineSequence().filter { line ->
                    terms.any { line.contains(it, true) }
                }.take(1600).joinToString("\n")
                if (filtered.isNotBlank()) {
                    files["logcat/" + pkg + "-" + pid + ".txt"] = redact(filtered)
                } else {
                    files["status/" + pkg + "-logcat-" + pid + ".txt"] =
                        "Logcat read succeeded but matched zero media/Hook log entries." +
                        " rawBytes=" + raw.length
                }
            }
        }
        return files
    }

    private fun export(ctx: Context, uri: Uri) {
        val files = linkedMapOf<String, String>()
        files["device.txt"] = buildString {
            appendLine("Xhongguo " + BuildConfig.VERSION_NAME + " / " + BuildConfig.VERSION_CODE)
            appendLine("Package: " + ctx.packageName)
            appendLine("Build: " + BuildConfig.BUILD_CHANNEL + " / " + BuildConfig.BUILD_REVISION)
            appendLine("Android " + Build.VERSION.RELEASE + " API " + Build.VERSION.SDK_INT)
            appendLine("Device: " + Build.MANUFACTURER + " " + Build.DEVICE)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            appendLine("Module notifications: " + nm?.areNotificationsEnabled())
            for (pkg in targets) {
                try {
                    @Suppress("DEPRECATION")
                    val info = ctx.packageManager.getPackageInfo(pkg, 0)
                    appendLine(pkg + " version=" + info.versionName + " versionCode=" + info.longVersionCode +
                        " | versionRecognition=" + VerifiedVersionDisplay.state(info.versionName))
                    appendLine("功能匹配与真机观察：见 FEATURES.txt 的逐项证据")
                } catch (_: Throwable) { appendLine(pkg + " not installed") }
            }
        }
        val prefs = ModuleSettingsStore.prefs(ctx)
        files["settings.txt"] = buildString {
            for (key in ModuleSettingsStore.BOOLEANS.sorted()) {
                appendLine(key + "=" + prefs.getBoolean(key, ModuleSettingsStore.defaultBoolean(key)))
            }
            appendLine(ModuleSettingsStore.EXTERNAL_RESUME_DELAY + "=" + ModuleSettingsStore.externalResumeDelay(prefs))
        }
        files["settings-origin.txt"] = buildString {
            for (key in ModuleSettingsStore.BOOLEANS.sorted()) {
                appendLine(key + "=" + if (prefs.contains(key)) "saved" else "default")
            }
        }
        files.putAll(collectRoot(ctx))
        val evidence = files.filterKeys { it.startsWith("hook/") || it.startsWith("logcat/") }
            .values.joinToString("\n").takeLast(3_000_000)
        files["FEATURE_MANIFEST.json"]=FeatureTrace.manifest()
        files["FEATURES.txt"]=FeatureTrace.report(ctx,files.filterKeys { it.startsWith("features/") })
        files["REPORT.txt"] = FeatureDiagnostics.analyze(ctx, evidence,
            files["root/status.txt"] == "ROOT GRANTED", files.filterKeys { it.startsWith("features/") })
        val output = ctx.contentResolver.openOutputStream(uri, "w")
            ?: error("Cannot open destination ZIP")
        output.use { target ->
            ZipOutputStream(target).use { zip ->
                for ((name, text) in files) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        }
    }
}
