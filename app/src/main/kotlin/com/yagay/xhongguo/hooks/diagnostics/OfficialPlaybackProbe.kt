package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook

/**
 * Passive official-Hongguo 7.4.2.32 playback/auth diagnostics.
 *
 * No request/response mutations, no body reads, no secrets, no full URLs,
 * no session/device/video identifiers and no signed-media addresses in logs.
 * All hooks are guarded by an explicitly enabled module setting.
 */
internal object OfficialPlaybackProbe {
    @Volatile private var enabled = false
    @Volatile private var prefs: SharedPreferences? = null
    private val events = AtomicInteger(0)
    private val messageEvents = AtomicInteger(0)
    private const val MAX_MESSAGE_EVENTS = 100
    private val hookInvocations = AtomicInteger(0)
    private const val MAX_EVENTS = 450
    private const val PREFIX = "HGPROBE"
    private val installed = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val relevantQueryKeys = setOf(
        "aid", "app_name", "channel", "version_code", "version_name",
        "manifest_version_code", "update_version_code", "os", "os_api",
        "device_platform", "device_id", "iid", "cdid", "video_id",
        "video_ids", "video_id_type", "dr_scene", "pv_player",
        "need_all_video_definition", "device_level", "video_platform",
        "source", "from_video_id", "is_from_web"
    )

    fun attach(context: Context) {
        val current = com.yagay.xhongguo.ModuleSettingsStore.prefs(context)
        val active = current.getBoolean("official_playback_probe", false)
        val first = prefs == null
        val changed = enabled != active
        prefs = current
        enabled = active
        if (first || changed) {
            LogUtil.info(PREFIX + " ACTIVE mode=" + if (active) "ON" else "OFF")
            LogUtil.info(PREFIX + " ACTIVE source=target-prefs ready=true")
        }
    }

    private fun enabledNow(): Boolean =
        prefs?.getBoolean("official_playback_probe", false) ?: enabled

    internal fun isEnabled(): Boolean = enabledNow()
    private val suppressed=AtomicInteger()
    /** Optional deep inspection cannot compete with an interactive frame. */
    internal fun allowDeepObservation():Boolean {
        if(!enabledNow())return false
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper() && UiWorkBudget.interactive()) {
            suppressed.incrementAndGet()
            return false
        }
        return true
    }
    internal fun drainSuppressed():Int=suppressed.getAndSet(0)

    private fun route(url: String): Pair<String, String>? {
        val parsed = try { Uri.parse(url) } catch (_: Throwable) { return null }
        val path = try { parsed.path.orEmpty() } catch (_: Throwable) { "" }
        val lower = path.lowercase(Locale.US)
        // Verified official APK paths. For message routes log only a route
        // family, never a concrete conversation ID or message contents.
        val message = when {
            lower.startsWith("/novel/im/conversation/") -> "conversation"
            lower.startsWith("/novel/im/group/msg/list/") -> "group-list"
            lower.startsWith("/novel/im/mix/list/") -> "mixed-list"
            lower.startsWith("/novel/im/permission/get/") -> "permission"
            lower.startsWith("/novel/im/msg/ack/") -> "ack"
            lower.startsWith("/reading/ugc/message/topic_reply/") -> "topic-reply"
            lower.startsWith("/reading/ugc/postdata/message/") -> "post-notification"
            else -> null
        }
        if(message!=null)return "message" to message
        val relevant = lower.contains("/multi_video_model/") ||
            lower.contains("/video_model/") ||
            lower.contains("/video_model_lite/") ||
            lower.startsWith("/passport/") ||
            lower.startsWith("/reading/user/") ||
            lower.startsWith("/reading/distribution/video_model") ||
            lower.contains("/device_register")
        if (!relevant || path.length > 180) return null

        val group = when {
            lower.contains("video_model_lite") -> "lite"
            lower.contains("video_tab") -> "video_tab"
            lower.contains("multi_video_model") -> "v5"
            lower.contains("/video_model/") -> "legacy"
            lower.startsWith("/passport/") -> "passport"
            lower.startsWith("/reading/user/") -> "account"
            lower.contains("device_register") -> "device"
            else -> "other"
        }
        // Never log host, query values, numeric IDs or arbitrary path values.
        val safePath = path.replace(Regex("[0-9]{6,}"), ":id")
            .replace(Regex("[^A-Za-z0-9_:/.-]"), "_")
            .take(150)
        return group to safePath
    }

    private fun get(obj: Any?, method: String): Any? {
        if (obj == null) return null
        return try {
            val m = obj.javaClass.methods.firstOrNull {
                it.name == method && it.parameterCount == 0
            } ?: return null
            m.invoke(obj)
        } catch (_: Throwable) { null }
    }

    private fun field(obj: Any?, name: String): Any? {
        if (obj == null) return null
        return try {
            val f = obj.javaClass.getDeclaredField(name)
            f.isAccessible = true
            f.get(obj)
        } catch (_: Throwable) { null }
    }

    private fun request(obj: Any?): Any? =
        get(obj, "request") ?: field(obj, "mOriginalRequest") ?:
            field(obj, "originalRequest") ?: field(obj, "delayRequest")

    private fun headerMap(req: Any?): Map<String, String> {
        val raw = get(req, "getHeaders")
        val out = LinkedHashMap<String, String>()
        val headers = when (raw) {
            is Iterable<*> -> raw.toList()
            is Array<*> -> raw.toList()
            else -> emptyList()
        }
        for (item in headers.take(96)) {
            // Headers are observed in memory only. Only booleans are logged.
            val name = (get(item, "getName") as? String)
                ?: (field(item, "name") as? String) ?: continue
            val value = (get(item, "getValue") as? String)
                ?: (field(item, "value") as? String).orEmpty()
            if (name.length in 1..80) out[name.lowercase(Locale.US)] = value
        }
        return out
    }

    private fun requestSnapshot(req: Any?): String? {
        val fullUrl = get(req, "getUrl") as? String ?: return null
        val (group, safePath) = route(fullUrl) ?: return null
        val method = (get(req, "getMethod") as? String)
            ?.takeIf { it in setOf("GET", "POST", "PUT", "DELETE") } ?: "UNKNOWN"
        if(group=="message")return "group=message method="+method+" route="+safePath
        val queryKeys = try {
            Uri.parse(fullUrl).queryParameterNames
                .filter { it in relevantQueryKeys }.sorted().take(28).joinToString(",")
        } catch (_: Throwable) { "" }
        val rawHeaders = get(req, "getHeaders")
        val headerSlots = (rawHeaders as? Collection<*>)?.size ?: -1
        val headers = headerMap(req)
        val cookie = headers["cookie"].orEmpty()
        val session = Regex("(?i)(?:^|;\\s*)sessionid(?:_ss)?=").containsMatchIn(cookie)
        val auth = headers.containsKey("authorization")
        val sign = listOf("x-argus", "x-ladon", "x-gorgon", "x-medusa",
            "x-helios", "x-khronos", "x-ss-stub").filter { headers.containsKey(it) }
        val length = when (val body = get(req, "getBody")) {
            null -> "none"
            else -> safeLength(body)?.toString() ?: "unknown"
        }
        return "group=" + group + " method=" + method + " path=" + safePath +
            " queryKeys=[" + queryKeys + "]" +
            " requestHeaderSlots=" + headerSlots +
            " inspectedHeaderNames=" + headers.size +
            " cookiePresent=" + headers.containsKey("cookie") +
            " loginSessionPresent=" + session +
            " authPresent=" + auth +
            " signedHeaders=[" + sign.joinToString(",") + "]" +
            " bodyLength=" + length
    }

    private fun safeLength(body: Any?): Long? {
        if (body == null) return null
        // Only inspect metadata. Never open/read TypedInput streams.
        if (body is ByteArray) return body.size.toLong()
        if (body is java.nio.ByteBuffer) return body.remaining().toLong()
        val len = get(body, "length") ?: get(body, "contentLength")
        return (len as? Number)?.toLong()?.takeIf { it >= 0L }
    }

    private fun modelArgsSnapshot(call: Any?): String {
        val args = field(call, "args") as? Array<*> ?: return ""
        val types = args.take(6).joinToString(",") { arg ->
            // Class names only: never log argument values or model IDs.
            arg?.javaClass?.simpleName?.take(55) ?: "null"
        }
        val parts = ArrayList<String>()
        for (arg in args.take(8)) {
            val kind = arg?.javaClass?.name.orEmpty()
            if (!kind.endsWith(".MGetVideoModelV2Request") &&
                !kind.endsWith(".GetVideoModelRequest") &&
                !kind.endsWith(".MGetVideoModelLiteRequest")) continue
            parts.add("type=" + kind.substringAfterLast('.'))
            val scene = field(arg, "drScene") as? String
            // Scene labels are non-secret controlled keywords, not IDs.
            parts.add("drScene=" +
                (scene?.takeIf { it.matches(Regex("[A-Za-z_]{1,24}")) } ?: "unknown"))
            val group = field(arg, "mixedVideoIdMap") as? Map<*, *>
            if (group != null) {
                parts.add("idGroups=" + group.size)
                val ids = group.values.sumOf { (it as? Collection<*>)?.size ?: 0 }
                parts.add("episodeCount=" + ids)
            }
            for (key in listOf("videoIds", "audioIds")) {
                val list = field(arg, key) as? Collection<*>
                if (list != null) parts.add(key + "Count=" + list.size)
            }
            val biz = field(arg, "bizParam") ?: arg
            for (key in listOf("deviceLevel", "needAllVideoDefinition",
                "needMp4Align", "useOsPlayer", "source")) {
                val v = field(biz, key)
                if (v is Boolean || v is Number) parts.add(key + "=" + v)
            }
            parts.add("novelCommonParam=" +
                (field(arg, "novelCommonParam") != null))
        }
        return " rpcArgTypes=[" + types + "]" +
            if (parts.isEmpty()) "" else " modelFields=[" + parts.joinToString(",") + "]"
    }

    private fun modelResultSnapshot(response: Any?): String {
        if (response == null) return " parsedModel=unavailable"
        // SsResponse.body() is a parsed DTO getter, not a network stream read.
        val body = get(response, "body") ?: return " parsedModel=unavailable"
        val type = body.javaClass.name.substringAfterLast('.').take(64)
        val data = field(body, "data")
        val code = (field(body, "code") as? Number)?.toInt()
        val dataCount = when (data) {
            is Map<*, *> -> data.size
            is Collection<*> -> data.size
            else -> null
        }
        // The DTO class is important evidence: some Retrofit methods produce
        // a wrapper rather than MGetVideoModelResponse. No data is serialized.
        return " parsedModelType=" + type +
            " parsedDataPresent=" + (data != null) +
            " parsedDataCount=" + (dataCount?.toString() ?: "unknown") +
            " businessCode=" + (code?.takeIf { it in -1000..999999 }?.toString() ?: "unknown")
    }

    private fun responseSnapshot(response: Any?): String {
        if (response == null) return "http=unknown length=unknown"
        val raw = get(response, "raw") ?: response
        val code = (get(response, "code") as? Number)?.toInt()
            ?: (get(raw, "getStatus") as? Number)?.toInt()
        val body = get(raw, "getBody")
        return "http=" + (code?.toString() ?: "unknown") +
            " length=" + (safeLength(body)?.toString() ?: "unknown") +
            " rawBodyType=" + (body?.javaClass?.simpleName?.take(48) ?: "none") +
            " responseType=" + response.javaClass.simpleName.take(50)
    }

    private fun observe(label: String, chain: XposedInterface.Chain): Any? {
        if (!allowDeepObservation()) return chain.proceed()
        val started = SystemClock.elapsedRealtime()
        // Inspect after the original call; never force early Retrofit request
        // creation, signing, cookie access or stream consumption.
        var response: Any? = null
        var error: Throwable? = null
        try {
            response = chain.proceed()
            return response
        } catch (t: Throwable) {
            error = t
            throw t
        } finally {
            try {
                if ((events.get() < MAX_EVENTS || messageEvents.get() < MAX_MESSAGE_EVENTS) && allowDeepObservation()) {
                    val hits = hookInvocations.incrementAndGet()
                    // In CallServerInterceptor.executeCall(SsCall) the actual
                    // network-call Request can differ from mOriginalRequest.
                    // The 7.4.2.32 SsCall interface exposes getRequest().
                    val transportReq = if (label == "network")
                        get(chain.getArg(0), "getRequest") else null
                    val req = transportReq ?: request(chain.thisObject)
                    val requestView = if (transportReq != null) "transport"
                        else "original"
                    val reqInfo = requestSnapshot(req)
                    // Low-frequency diagnostics: proves that the hook was
                    // invoked even if no relevant URL could be extracted.
                    if (reqInfo == null && (hits <= 12 || hits % 150 == 0)) {
                        LogUtil.info(PREFIX + " TRACE layer=" + label +
                            " invoked=" + hits + " requestPresent=" + (req != null) +
                            " matchingPlaybackPath=false")
                    }
                    val isMessage = reqInfo?.startsWith("group=message ")==true
                    if (reqInfo != null && (if(isMessage)messageEvents.incrementAndGet()<=MAX_MESSAGE_EVENTS else events.incrementAndGet()<=MAX_EVENTS)) {
                        val result = if (error == null) responseSnapshot(response)
                            else "exception=" + error.javaClass.simpleName.take(60)
                        val media = listOf("group=v5 ", "group=video_tab ",
                            "group=lite ", "group=legacy ").any { reqInfo.startsWith(it) }
                        LogUtil.info(PREFIX + " EVENT layer=" + label +
                            " elapsedMs=" + (SystemClock.elapsedRealtime() - started) +
                            " " + reqInfo + " requestView=" + requestView +
                            (if (media && label == "retrofit") modelArgsSnapshot(chain.thisObject) else "") +
                            " " + result +
                            (if ((media || isMessage) && error == null && label != "network")
                                modelResultSnapshot(response) else ""))
                        LogUtil.incr("officialProbeEvent")
                    }
                }
            } catch (_: Throwable) {
                // Never interfere with the target app's real success/error.
            }
        }
    }

    private fun installMethod(module: MainHook, loader: ClassLoader,
                              className: String, methodName: String,
                              label: String): Int {
        val cls = try { Class.forName(className, false, loader) } catch (_: Throwable) { return 0 }
        var count = 0
        for ((index, method) in ClassMemberIndex.declaredMethods(cls).filter { it.name==methodName }.withIndex()) {
            val signature = className + "#" + methodName + ":" + index
            if (!installed.add(signature)) continue
            try {
                NativeHookRegistrar.install(module,method,"hgProbe_" + label + "_" + index,Hooker { chain -> observe(label, chain) })
                count++
            } catch (_: Throwable) {
                installed.remove(signature)
            }
        }
        return count
    }

    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String) {
        val client = installMethod(module, loader,
            "com.bytedance.retrofit2.SsHttpCall", "getResponseWithInterceptorChain",
            "retrofit")
        val network = installMethod(module, loader,
            "com.bytedance.retrofit2.CallServerInterceptor", "executeCall",
            "network")
        val parse = installMethod(module, loader,
            "com.bytedance.retrofit2.CallServerInterceptor", "parseResponse",
            "decode")
        val modelClasses = listOf(
            "seriessdk.com.dragon.read.saas.rpc.model.MGetVideoModelV2Request",
            "seriessdk.com.dragon.read.saas.rpc.model.MGetVideoModelResponse",
            "com.dragon.read.rpc.model.MGetVideoModelLiteRequest",
            "com.dragon.read.rpc.model.MGetVideoModelLiteResponse"
        )
        val detected = modelClasses.mapNotNull { name ->
            try {
                val cls = Class.forName(name, false, loader)
                // Names and primitive types only; never inspect model values.
                name.substringAfterLast('.') + "{" +
                    ClassMemberIndex.fields(cls).asSequence()
                        .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                        .map { it.name.take(48) }
                        .take(16).joinToString(",") + "}"
            } catch (_: Throwable) { null }
        }
        // Install all stable, independent coverage hooks in one pass, including
        // official TTVideoEngine model consumption and Retrofit build/finalization.
        try { OfficialPlaybackCoverage.install(module, loader) }
        catch (t: Throwable) {
            LogUtil.warn("HGDEEP install error=" + t.javaClass.simpleName)
        }
        LogUtil.info(PREFIX + " INSTALLED pkg=" + pkg + " version=" + version +
            " retrofit=" + client + " network=" + network +
            " decode=" + parse + " models=" + detected.joinToString(";"))
        LogUtil.info(PREFIX + " POLICY defaultOff=true passive=true eventCap=" +
            MAX_EVENTS + " secrets=false rawBodies=false fullUrls=false")
    }
}
