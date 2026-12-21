package com.milu.music.lx

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal data class LxSourceCapability(
    val name: String,
    val actions: List<String>,
    val qualitys: List<String>,
)

internal data class LxScriptInfo(
    val sources: Map<String, LxSourceCapability>,
)

internal sealed interface LxScriptLoadResult {
    data class Loaded(val info: LxScriptInfo) : LxScriptLoadResult
    data class Failed(val reason: String) : LxScriptLoadResult
}

/**
 * Runs imported LX Music custom source scripts inside an offscreen WebView.
 * Scripts receive a small `lx` polyfill (request / utils.crypto / Buffer); every
 * HTTP call is forwarded to a native executor so no browser CORS applies.
 */
internal class LxSourceEngine(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = ThreadPoolExecutor(
        HTTP_THREADS,
        HTTP_THREADS,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "MeloxLxHttp").apply { isDaemon = true }
        },
    ).apply { allowCoreThreadTimeOut(true) }
    private val nextRequestId = AtomicLong(1L)
    private val pendingUrlRequests = ConcurrentHashMap<Long, CompletableDeferred<Pair<Boolean, String>>>()
    private val activeConnections = ConcurrentHashMap<Long, HttpURLConnection>()
    private val cancelledHttpRequests = ConcurrentHashMap.newKeySet<Long>()
    private val secureRandom = SecureRandom()
    private val ready = CompletableDeferred<Unit>()
    private val runtimes = HashMap<String, ScriptRuntime>()
    private val failedScripts = HashMap<String, Int>()

    @Volatile
    private var harnessReady = false

    @Volatile
    private var harnessUnavailable = false

    @Volatile
    private var harnessScript: String? = null

    private var webView: WebView? = null
    private var webViewCreated = false

    private class ScriptRuntime(
        val codeHash: Int,
        val loadDeferred: CompletableDeferred<LxScriptInfo?> = CompletableDeferred(),
    ) {
        @Volatile
        var error: String? = null
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            mainHandler.post {
                harnessReady = true
                ready.complete(Unit)
            }
        }

        @JavascriptInterface
        fun log(id: String, level: String, message: String) {
            if (message.length > 400) return
            Log.i(TAG, "[$id][$level] $message")
        }

        @JavascriptInterface
        fun onInited(id: String, payloadJson: String) {
            mainHandler.post { handleInited(id, payloadJson) }
        }

        @JavascriptInterface
        fun onLoadError(id: String, message: String) {
            mainHandler.post { handleLoadError(id, message) }
        }

        @JavascriptInterface
        fun onUrlResult(reqId: Long, ok: Boolean, value: String) {
            pendingUrlRequests.remove(reqId)?.complete(ok to value)
        }

        @JavascriptInterface
        fun httpRequest(reqId: Long, url: String, optionsJson: String) {
            ioExecutor.execute { performHttp(reqId, url, optionsJson) }
        }

        @JavascriptInterface
        fun cancelHttp(reqId: Long) {
            cancelledHttpRequests.add(reqId)
            val active = activeConnections.remove(reqId)
            if (active != null) {
                Thread({ runCatching { active.disconnect() } }, "MeloxLxCancel").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        @JavascriptInterface
        fun randomBytesHex(size: Int): String {
            val count = size.coerceIn(0, MAX_RANDOM_BYTES)
            val bytes = ByteArray(count)
            secureRandom.nextBytes(bytes)
            return hex(bytes)
        }
    }

    /** Loads a script if needed and returns the sources it declared via `inited`. */
    suspend fun loadScript(id: String, name: String, code: String): LxScriptInfo? =
        (loadScriptWithResult(id, name, code, force = false) as? LxScriptLoadResult.Loaded)?.info

    /** Loads a script and keeps the failure reason so the UI can report source health. */
    suspend fun loadScriptWithResult(
        id: String,
        name: String,
        code: String,
        force: Boolean = false,
    ): LxScriptLoadResult {
        if (!ensureHarness()) return LxScriptLoadResult.Failed(HARNESS_UNAVAILABLE_REASON)
        val hash = code.hashCode()
        val runtime = withContext(Dispatchers.Main) {
            if (force) failedScripts.remove(id)
            val failedHash = failedScripts[id]
            if (failedHash != null && failedHash == hash) {
                return@withContext LxScriptLoadResult.Failed("脚本初始化失败")
            }
            val existing = runtimes[id]
            if (existing != null && existing.codeHash == hash) return@withContext existing
            val fresh = ScriptRuntime(hash)
            runtimes[id] = fresh
            val view = webView ?: return@withContext LxScriptLoadResult.Failed(HARNESS_UNAVAILABLE_REASON)
            val call = "window.__lxLoadScript && window.__lxLoadScript(" +
                "${JSONObject.quote(id)}, ${JSONObject.quote(name)}, ${JSONObject.quote(code)});"
            view.evaluateJavascript(call, null)
            fresh
        }
        if (runtime is LxScriptLoadResult) return runtime
        val scriptRuntime = runtime as ScriptRuntime
        val loaded = withTimeoutOrNull(SCRIPT_INIT_TIMEOUT_MS) {
            runCatching { scriptRuntime.loadDeferred.await() }.getOrNull()
        }
        if (loaded == null) {
            val reason = scriptRuntime.error ?: "初始化超时"
            Log.w(TAG, "LX source $id did not report inited within ${SCRIPT_INIT_TIMEOUT_MS}ms ($reason)")
            withContext(Dispatchers.Main) {
                if (runtimes[id] === scriptRuntime) runtimes.remove(id)
                failedScripts[id] = hash
            }
            return LxScriptLoadResult.Failed(reason)
        }
        Log.i(TAG, "LX source $id loaded: ${loaded.sources.keys.joinToString(",")}")
        return LxScriptLoadResult.Loaded(loaded)
    }

    /** Invokes the script's `request` handler for one `musicUrl` action. */
    suspend fun requestUrl(
        scriptId: String,
        source: String,
        quality: String,
        musicInfoJson: String,
        timeoutMs: Long,
    ): String? {
        if (!harnessReady || timeoutMs <= 0) return null
        val view = withContext(Dispatchers.Main) { webView } ?: return null
        val requestId = nextRequestId.getAndIncrement()
        val deferred = CompletableDeferred<Pair<Boolean, String>>()
        pendingUrlRequests[requestId] = deferred
        val payload = "{\"action\":\"musicUrl\",\"source\":${JSONObject.quote(source)}," +
            "\"info\":{\"type\":${JSONObject.quote(quality)},\"musicInfo\":$musicInfoJson}}"
        withContext(Dispatchers.Main) {
            val call = "window.__lxRequestUrl && window.__lxRequestUrl(" +
                "${JSONObject.quote(scriptId)}, $requestId, ${JSONObject.quote(payload)});"
            view.evaluateJavascript(call, null)
        }
        Log.i(TAG, "LX request start: source=$source quality=$quality timeout=${timeoutMs}ms info=${musicInfoJson.take(200)}")
        return try {
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (result == null) {
                Log.w(TAG, "LX request timed out after ${timeoutMs}ms (source=$source quality=$quality)")
            } else if (result.first) {
                Log.i(TAG, "LX request ok: source=$source quality=$quality url=${logSafeUrl(result.second)}")
            } else {
                Log.w(TAG, "LX request failed: source=$source quality=$quality error=${result.second.take(300)}")
            }
            result?.takeIf { it.first }?.second
        } finally {
            pendingUrlRequests.remove(requestId)
        }
    }

    private fun logSafeUrl(url: String): String = runCatching {
        val parsed = URL(url)
        "${parsed.protocol}://${parsed.host}${parsed.path.take(80)}"
    }.getOrDefault(url.take(120))

    private fun handleInited(id: String, payloadJson: String) {
        val runtime = runtimes[id] ?: return
        val info = runCatching { parseInited(payloadJson) }.getOrNull()
        if (info == null) {
            runtime.error = "初始化数据无效"
            Log.w(TAG, "LX source $id inited payload rejected: ${payloadJson.take(300)}")
        } else {
            failedScripts.remove(id)
            val meta = runCatching { JSONObject(payloadJson).optJSONObject("meta") }.getOrNull()
            if (meta != null) {
                Log.i(TAG, "LX source $id meta: ${meta.toString().take(500)}")
            }
        }
        if (!runtime.loadDeferred.isCompleted) runtime.loadDeferred.complete(info)
        if (info == null) runtimes.remove(id)
    }

    private fun handleLoadError(id: String, message: String) {
        Log.w(TAG, "LX source $id failed to load: ${message.take(400)}")
        val runtime = runtimes.remove(id) ?: return
        runtime.error = "脚本加载失败：${message.take(120)}"
        if (!runtime.loadDeferred.isCompleted) runtime.loadDeferred.complete(null)
    }

    private fun parseInited(payloadJson: String): LxScriptInfo? {
        val root = JSONObject(payloadJson)
        if (root.has("status") && !root.isNull("status") && !root.optBoolean("status", true)) return null
        val sources = root.optJSONObject("sources") ?: return null
        val result = LinkedHashMap<String, LxSourceCapability>()
        val keys = sources.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = sources.optJSONObject(key) ?: continue
            val name = item.optString("name").ifBlank { key }
            result[key] = LxSourceCapability(
                name = name,
                actions = item.optJSONArray("actions").toStringList(),
                qualitys = item.optJSONArray("qualitys").toStringList(),
            )
        }
        return LxScriptInfo(result)
    }

    private suspend fun ensureHarness(): Boolean {
        if (harnessUnavailable) return false
        val script = harnessScript ?: withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(HARNESS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
        if (script.isNullOrBlank()) {
            harnessUnavailable = true
            return false
        }
        harnessScript = script
        return withContext(Dispatchers.Main) {
            if (harnessUnavailable) return@withContext false
            if (!ensureWebView(script)) return@withContext false
            withTimeoutOrNull(HARNESS_READY_TIMEOUT_MS) {
                runCatching { ready.await() }.isSuccess
            } ?: false
        }
    }

    private fun ensureWebView(script: String): Boolean {
        if (webViewCreated) return webView != null
        webViewCreated = true
        return try {
            val view = WebView(context.applicationContext)
            view.setBackgroundColor(0)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            view.addJavascriptInterface(Bridge(), BRIDGE_NAME)
            val safeScript = script.replace("</script", "<\\/script", ignoreCase = true)
            val html = "<!doctype html><html><head><meta charset=\"utf-8\"></head><body>" +
                "<script>\n$safeScript\n</script></body></html>"
            view.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
            webView = view
            true
        } catch (failure: Throwable) {
            Log.e(TAG, "WebView is unavailable for LX sources", failure)
            harnessUnavailable = true
            if (!ready.isCompleted) ready.completeExceptionally(failure)
            false
        }
    }

    private fun performHttp(reqId: Long, rawUrl: String, optionsJson: String) {
        if (cancelledHttpRequests.remove(reqId)) return
        var status = 0
        var statusMessage = ""
        var headersJson = "{}"
        var bodyBase64 = ""
        var finalUrl = rawUrl
        var error: String? = null
        var connection: HttpURLConnection? = null
        try {
            val options = runCatching { JSONObject(optionsJson) }.getOrElse { JSONObject() }
            var method = options.optString("method", "GET").uppercase().ifBlank { "GET" }
            val headers = LinkedHashMap<String, String>()
            options.optJSONObject("headers")?.let { map ->
                val keys = map.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    headers[key] = map.optString(key)
                }
            }
            var body: ByteArray? = null
            val form = options.optJSONObject("form")
            if (form != null) {
                val pairs = ArrayList<String>()
                val keys = form.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    pairs.add(
                        URLEncoder.encode(key, "UTF-8") + "=" +
                            URLEncoder.encode(form.optString(key), "UTF-8"),
                    )
                }
                body = pairs.joinToString("&").toByteArray(Charsets.UTF_8)
                if (headers.keys.none { it.equals("Content-Type", true) }) {
                    headers["Content-Type"] = "application/x-www-form-urlencoded"
                }
            } else if (options.has("bodyBase64")) {
                body = Base64.decode(options.optString("bodyBase64"), Base64.DEFAULT)
            } else if (options.has("body") && !options.isNull("body")) {
                body = options.optString("body").toByteArray(Charsets.UTF_8)
            }
            val timeout = options.optInt("timeout", 0)
                .takeIf { it in 1_000..MAX_HTTP_TIMEOUT_MS }
                ?: DEFAULT_HTTP_TIMEOUT_MS
            val followMax = options.optInt("followMax", 5).coerceIn(0, 8)
            if (headers.keys.none { it.equals("User-Agent", true) }) {
                headers["User-Agent"] = DEFAULT_USER_AGENT
            }
            if (headers.keys.none { it.equals("Accept", true) }) {
                headers["Accept"] = "*/*"
            }
            if (headers.keys.none { it.equals("Accept-Encoding", true) }) {
                headers["Accept-Encoding"] = "gzip, deflate"
            }
            var currentUrl = rawUrl
            var redirects = 0
            while (true) {
                if (cancelledHttpRequests.contains(reqId)) throw IOException("Request cancelled")
                val conn = URL(currentUrl).openConnection() as HttpURLConnection
                connection = conn
                activeConnections[reqId] = conn
                conn.requestMethod = method
                conn.connectTimeout = minOf(timeout, 8_000)
                conn.readTimeout = timeout
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
                if (body != null && method != "GET" && method != "HEAD") {
                    conn.doOutput = true
                    conn.setFixedLengthStreamingMode(body.size)
                    conn.outputStream.use { it.write(body) }
                }
                status = conn.responseCode
                statusMessage = conn.responseMessage ?: ""
                if (status in 300..399 && status != 304 && redirects < followMax) {
                    val location = conn.getHeaderField("Location")
                    activeConnections.remove(reqId, conn)
                    conn.disconnect()
                    connection = null
                    if (location.isNullOrBlank()) throw IOException("Redirect without location")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    finalUrl = currentUrl
                    redirects++
                    if (status == 301 || status == 302 || status == 303) {
                        method = "GET"
                        body = null
                        val iterator = headers.keys.iterator()
                        while (iterator.hasNext()) {
                            val key = iterator.next()
                            if (key.equals("Content-Type", true) || key.equals("Content-Length", true)) {
                                iterator.remove()
                            }
                        }
                    }
                    continue
                }
                val responseHeaders = JSONObject()
                conn.headerFields.forEach { (name, values) ->
                    if (name != null) {
                        responseHeaders.put(name.lowercase(), values.joinToString(", "))
                    }
                }
                headersJson = responseHeaders.toString()
                val encoding = conn.contentEncoding.orEmpty().lowercase()
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val bytes = stream?.let { raw ->
                    val input = when {
                        "gzip" in encoding -> GZIPInputStream(raw)
                        "deflate" in encoding -> InflaterInputStream(raw)
                        else -> raw
                    }
                    input.use { readLimited(it) }
                } ?: ByteArray(0)
                bodyBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                break
            }
        } catch (failure: Throwable) {
            error = failure.message ?: failure.javaClass.simpleName
            if (!cancelledHttpRequests.contains(reqId)) {
                Log.w(TAG, "LX http error: ${rawUrl.take(160)} -> $error")
            }
        } finally {
            connection?.let { activeConnections.remove(reqId, it) }
            runCatching { connection?.disconnect() }
        }
        if (cancelledHttpRequests.remove(reqId)) return
        if (status != 0 && (status < 200 || status >= 400)) {
            Log.i(TAG, "LX http status $status: ${rawUrl.take(160)}")
        }
        val js = buildString {
            append("window.__lxHttpCallback && window.__lxHttpCallback(")
            append(reqId).append(',')
            append(status).append(',')
            append(JSONObject.quote(statusMessage)).append(',')
            append(JSONObject.quote(headersJson)).append(',')
            append(JSONObject.quote(bodyBase64)).append(',')
            append(JSONObject.quote(finalUrl)).append(',')
            append(JSONObject.quote(error ?: "")).append(')')
        }
        mainHandler.post {
            webView?.evaluateJavascript(js, null)
        }
    }

    private fun readLimited(stream: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_HTTP_BODY_BYTES) throw IOException("Response too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun hex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xFF
            chars[index * 2] = digits[value ushr 4]
            chars[index * 2 + 1] = digits[value and 0x0F]
        }
        return String(chars)
    }

    private fun org.json.JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (index in 0 until length()) {
            val value = optString(index)
            if (value.isNotBlank()) out.add(value)
        }
        return out
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val TAG = "MeloxLx"
        private const val HARNESS_ASSET = "lx_harness.js"
        private const val BRIDGE_NAME = "MeloxLx"
        private const val BASE_URL = "https://lx.local/"
        private const val HTTP_THREADS = 24
        private const val HARNESS_READY_TIMEOUT_MS = 15_000L
        private const val SCRIPT_INIT_TIMEOUT_MS = 8_000L
        private const val HARNESS_UNAVAILABLE_REASON = "音源运行环境不可用"
        private const val DEFAULT_HTTP_TIMEOUT_MS = 20_000
        private const val MAX_HTTP_TIMEOUT_MS = 60_000
        private const val MAX_HTTP_BODY_BYTES = 8 * 1024 * 1024
        private const val MAX_RANDOM_BYTES = 4096
    }
}
