// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.playback

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONObject

/** Minimal HttpURLConnection transport shared by the provider web clients. */
internal object ProviderHttp {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_BYTES = 4 * 1024 * 1024

    fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    fun buildUrl(base: String, params: Map<String, String>): String {
        if (params.isEmpty()) return base
        val query = params.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return base + (if ('?' in base) "&" else "?") + query
    }

    fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun getText(url: String, headers: Map<String, String> = emptyMap()): String {
        val connection = open(url, "GET", headers, null)
        try {
            return readText(connection)
        } finally {
            connection.disconnect()
        }
    }

    fun getJson(
        url: String,
        params: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
    ): JSONObject = parseJson(getText(buildUrl(url, params), headers))

    fun postText(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val connection = open(url, "POST", headers, body)
        try {
            return readText(connection)
        } finally {
            connection.disconnect()
        }
    }

    fun postJson(
        url: String,
        body: JSONObject,
        headers: Map<String, String> = emptyMap(),
    ): JSONObject = parseJson(postText(url, body.toString(), headers))

    /** HTTP result that also exposes `Set-Cookie` headers for login flows. */
    data class RawResponse(
        val code: Int,
        val body: ByteArray,
        val setCookies: List<String>,
    ) {
        fun bodyText(): String = String(body, Charsets.UTF_8)
    }

    fun getRaw(url: String, headers: Map<String, String> = emptyMap()): RawResponse =
        raw(url, "GET", headers, null)

    fun postRaw(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): RawResponse = raw(url, "POST", headers, body)

    private fun raw(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): RawResponse {
        val connection = open(url, method, headers, body)
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val setCookies = connection.headerFields.entries
                .filter { (key, _) -> key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { (_, values) -> values.orEmpty() }
            return RawResponse(code, bytes, setCookies)
        } finally {
            connection.disconnect()
        }
    }

    fun parseJson(text: String): JSONObject {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw IOException("EMPTY_RESPONSE")
        return try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            throw IOException("INVALID_RESPONSE")
        }
    }

    /** Decodes the HTML entities that provider search APIs embed in titles and artist names. */
    fun htmlDecode(raw: String): String = raw
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")

    private fun open(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = true
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Accept", "application/json, text/plain, */*")
        headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { output -> output.write(body.toByteArray(Charsets.UTF_8)) }
        }
        return connection
    }

    private fun readText(connection: HttpURLConnection): String {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val bytes = stream?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BYTES) throw IOException("RESPONSE_TOO_LARGE")
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } ?: ByteArray(0)
        if (code !in 200..299) throw IOException("HTTP_$code")
        return String(bytes, Charsets.UTF_8)
    }
}
