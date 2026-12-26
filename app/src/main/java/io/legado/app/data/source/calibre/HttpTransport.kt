package io.legado.app.data.source.calibre

import io.legado.app.data.source.calibre.opds.OpdsRemoteException
import io.legado.app.domain.gateway.BlobSource
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI

/** 各来源的远端异常类型不统一，这里统一识别「确认不存在」（HTTP 404），供上层区分 missing 与临时失败。 */
internal fun isNotFound(t: Throwable): Boolean {
    var current: Throwable? = t
    while (current != null) {
        when (current) {
            is WebDavRemoteException -> return current.status == 404
            is OneDriveRemoteException -> return current.status == 404
            is OpdsRemoteException -> return current.status == 404
            else -> current = current.cause
        }
    }
    return false
}

/** 通用 HTTP 响应；body 为流式 BlobSource，调用方负责 close。 */
data class HttpTransportResponse(
    val status: Int,
    val headers: Map<String, List<String>>,
    val body: BlobSource,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    fun readText(): String {
        val buffer = ByteArray(8 * 1024)
        val out = StringBuilder()
        try {
            while (true) {
                val read = body.read(buffer, 0, buffer.size)
                if (read < 0) break
                out.append(String(buffer, 0, read, Charsets.UTF_8))
            }
        } finally {
            body.close()
        }
        return out.toString()
    }
}

/** 平台无关 HTTP 传输；必须关闭自动重定向，避免 Authorization 跨域泄漏。 */
interface HttpTransport {
    suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): HttpTransportResponse
}

/** 基于 HttpURLConnection 的实现，仅支持标准方法（GET/PUT/POST 等），供 OneDrive 与单测使用。 */
class JdkHttpTransport : HttpTransport {
    override suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): HttpTransportResponse {
        val conn = URI.create(url).toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        conn.requestMethod = method
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Length", body.size.toString())
            conn.outputStream.use { it.write(body) }
        }
        val status = conn.responseCode
        val stream: InputStream = if (status in 200..299) conn.inputStream else conn.errorStream ?: ByteArray(0).inputStream()
        val src = object : BlobSource {
            private var closed = false
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (closed) return -1
                return stream.read(buffer, offset, length)
            }

            override fun close() {
                if (closed) return
                closed = true
                stream.close()
                conn.disconnect()
            }
        }
        return HttpTransportResponse(status, conn.headerFields.orEmpty(), src)
    }
}
