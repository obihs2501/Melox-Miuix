package com.milu.music.lx

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Downloads an LX Music source script from an http(s) link. */
internal fun fetchLxSourceFromUrl(rawUrl: String): String {
    var current = rawUrl.trim()
    if (!current.startsWith("http://", ignoreCase = true) &&
        !current.startsWith("https://", ignoreCase = true)
    ) {
        throw IOException("仅支持 http/https 链接")
    }
    var redirects = 0
    while (true) {
        val connection = URI(current).toURL().openConnection() as? HttpURLConnection
            ?: throw IOException("不支持的链接")
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            connection.setRequestProperty("Accept", "*/*")
            val code = connection.responseCode
            if (code in 300..399) {
                if (++redirects > MAX_REDIRECTS) throw IOException("重定向次数过多")
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("重定向缺少目标地址")
                current = URI(current).resolve(location).toString()
                if (!current.startsWith("http://", ignoreCase = true) &&
                    !current.startsWith("https://", ignoreCase = true)
                ) {
                    throw IOException("不支持的链接")
                }
                continue
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            if (connection.contentLengthLong > MAX_SOURCE_BYTES) throw IOException("音源文件过大")
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_SOURCE_BYTES) throw IOException("音源文件过大")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}

private const val MAX_REDIRECTS = 5
private const val MAX_SOURCE_BYTES = 8 * 1024 * 1024
