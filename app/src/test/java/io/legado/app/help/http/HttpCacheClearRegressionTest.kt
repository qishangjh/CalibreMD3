package io.legado.app.help.http

import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

/**
 * 回归验证「清除封面/漫画缓存」不会让全局 OkHttpClient 持有的 Cache 进入 closed 状态。
 *
 * 根因：Cache.delete() 内部先调用 DiskLruCache.close() 再删目录，而全局 okHttpClient
 * 仍持有该 Cache 实例，之后任何请求经过 CacheInterceptor 都会抛
 * IllegalStateException("cache is closed")；evictAll() 只清空条目，保持 Cache 可用。
 */
class HttpCacheClearRegressionTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `evictAll clears entries and keeps client usable`() {
        val server = LoopbackCoverServer()
        try {
            val client = buildClient(temp.newFolder("http_cache"))
            val request = Request.Builder().url(server.url()).build()

            // 首次请求写入缓存，第二次命中缓存
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            assertEquals(1, server.hits.get())

            // 对应 clearHttpCache 的修法：evictAll 而非 delete
            client.cache!!.evictAll()

            // 清空后请求必须成功，不得抛 cache is closed，且重新回源
            client.newCall(request).execute().use { assertEquals(200, it.code) }
            assertEquals(2, server.hits.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `delete closes cache and breaks subsequent requests`() {
        val server = LoopbackCoverServer()
        try {
            val client = buildClient(temp.newFolder("http_cache_deleted"))
            val request = Request.Builder().url(server.url()).build()

            client.newCall(request).execute().use { assertEquals(200, it.code) }
            client.cache!!.delete()

            try {
                client.newCall(request).execute().use { assertEquals(200, it.code) }
                fail("Cache.delete() 后应复现 cache is closed 崩溃")
            } catch (e: IllegalStateException) {
                assertTrue(
                    "异常信息应包含 cache is closed，实际=${e.message}",
                    e.message?.contains("cache is closed") == true
                )
            }
        } finally {
            server.close()
        }
    }

    private fun buildClient(dir: File): OkHttpClient =
        OkHttpClient.Builder()
            .cache(Cache(dir, 10L * 1024 * 1024))
            .build()

    /** 本机回环极简 HTTP 服务，返回可缓存的 SVG 封面响应，不依赖外网或 MockWebServer。 */
    private class LoopbackCoverServer : AutoCloseable {
        val hits = AtomicInteger(0)
        private val socket = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        private val body = """<svg xmlns="http://www.w3.org/2000/svg"></svg>""".toByteArray(StandardCharsets.UTF_8)

        @Volatile
        private var running = true

        private val thread = Thread({
            while (running) {
                try {
                    val conn = socket.accept()
                    conn.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1))
                        // 读完请求头即可，无需解析请求体（GET）
                        var line: String?
                        do {
                            line = reader.readLine()
                        } while (!line.isNullOrEmpty())
                        hits.incrementAndGet()
                        val headers = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: image/svg+xml\r\n" +
                            "Cache-Control: public, max-age=2592000\r\n" +
                            "Content-Length: ${body.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        s.getOutputStream().use { out ->
                            out.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
                            out.write(body)
                            out.flush()
                        }
                    }
                } catch (e: Exception) {
                    if (running) return@Thread
                }
            }
        }, "loopback-cover-server").apply { isDaemon = true }

        init {
            thread.start()
        }

        fun url(): String = "http://127.0.0.1:${socket.localPort}/cover.jpg"

        override fun close() {
            running = false
            socket.close()
            thread.join(2000)
        }
    }
}
