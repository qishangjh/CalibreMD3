package io.legado.app.data.source.calibre

import io.legado.app.domain.gateway.BlobSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * OkHttp 实现：支持 WebDAV 的 PROPFIND 等任意方法。
 * 关闭自动重定向，避免 Basic 凭据被带到其他主机。
 */
class OkHttpTransport(
    private val client: OkHttpClient = sharedClient,
) : HttpTransport {

    override suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): HttpTransportResponse = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) -> builder.header(key, value) }
        val contentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
            ?.let { value -> runCatching { value.toMediaType() }.getOrNull() }
        val requestBody = when {
            body != null -> body.toRequestBody(contentType ?: OCTET_STREAM)
            method == "GET" || method == "HEAD" || method == "DELETE" || method == "OPTIONS" -> null
            else -> ByteArray(0).toRequestBody(contentType ?: OCTET_STREAM)
        }
        builder.method(method, requestBody)
        val response = client.newCall(builder.build()).execute()
        val stream = response.body.byteStream()
        val source = object : BlobSource {
            private var closed = false
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (closed) return -1
                return stream.read(buffer, offset, length)
            }

            override fun close() {
                if (closed) return
                closed = true
                runCatching { stream.close() }
                response.close()
            }
        }
        HttpTransportResponse(response.code, response.headers.toMultimap(), source)
    }

    companion object {
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}
