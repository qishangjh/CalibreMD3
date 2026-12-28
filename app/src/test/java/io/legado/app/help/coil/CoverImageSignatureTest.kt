package io.legado.app.help.coil

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

/**
 * 针对封面魔数校验与 30 天强制缓存拦截器的回归测试。
 * 覆盖项目实际启用的 Coil 解码器（AnimatedImageDecoder / GifDecoder / SvgDecoder / BitmapFactoryDecoder）
 * 支持的格式，以及防盗链 200 HTML/JSON 错误页场景。
 */
class CoverImageSignatureTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `magic detection accepts all coil supported image formats`() {
        val cases = mapOf(
            "JPEG" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10),
            "PNG" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            "GIF89a" to "GIF89a".toByteArray() + ByteArray(40),
            "BMP" to "BM".toByteArray() + ByteArray(60),
            "ICO" to byteArrayOf(0, 0, 1, 0, 1, 0),
            "WebP" to "RIFF____WEBPVP8 ".toByteArray(),
            "AVIF" to "____ftypavif".toByteArray(),
            "HEIC" to "____ftypheic".toByteArray(),
            "SVG" to """<svg xmlns="http://www.w3.org/2000/svg"></svg>""".toByteArray(),
        )
        cases.forEach { (name, bytes) ->
            assertTrue("$name 应被识别为合法封面", isLikelyCoverImage(bytes))
        }
        // 1x1 最小合法图片（GIF 最小 43 字节，PNG 最小 67 字节）
        assertTrue("1x1 GIF 应通过", isLikelyCoverImage("GIF89a".toByteArray() + ByteArray(37)))
    }

    @Test
    fun `magic detection rejects html and json error pages`() {
        val errorBodies = listOf(
            "<!DOCTYPE html><html><body>403 Forbidden</body></html>",
            "{\"code\":401,\"msg\":\"referer required\"}",
            "<?xml version=\"1.0\"?><error>denied</error>",
            "\uFEFF<html>forbidden</html>",
            "   \n<html>forbidden</html>",
        )
        errorBodies.forEach { body ->
            assertFalse("错误页应被拒绝: $body", isLikelyCoverImage(body.toByteArray()))
        }
    }

    @Test
    fun `file reader agrees with byte reader for svg with long xml prolog`() {
        val svg = ("""<?xml version="1.0" encoding="UTF-8"?>""" + "\n" +
            "<!-- " + "a".repeat(120) + " -->\n" +
            """<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"></svg>""").toByteArray()
        val file = temp.newFile("cover.img").apply { writeBytes(svg) }
        assertTrue("字节版应通过 SVG 校验", isLikelyCoverImage(svg))
        assertTrue("文件版应能读出 >64 字节后的 <svg 标签", file.isLikelyCoverImage())
    }

    @Test
    fun `cache interceptor forces 30 day cache for normal image content types`() {
        listOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/svg+xml", "IMAGE/AVIF").forEach { ct ->
            val response = invokeCacheInterceptor(ct, "binary-body")
            assertTrue(
                "$ct 应注入 30 天缓存头, 实际=${response.header("Cache-Control")}",
                response.header("Cache-Control")?.contains("max-age=2592000") == true
            )
        }
    }

    @Test
    fun `cache interceptor skips text and json error content types`() {
        listOf(
            "text/html; charset=utf-8",
            "TEXT/HTML",
            "application/json;charset=UTF-8",
            "application/xml",
            "application/xhtml+xml",
        ).forEach { ct ->
            val response = invokeCacheInterceptor(ct, "<html>denied</html>")
            assertFalse(
                "$ct 不应注入 30 天缓存头",
                response.header("Cache-Control")?.contains("max-age=2592000") == true
            )
        }
    }

    @Test
    fun `cache interceptor does not force cache for text body with octet stream or missing content type`() {
        listOf("application/octet-stream", null).forEach { ct ->
            val response = invokeCacheInterceptor(ct, "<html>403 referer required</html>")
            assertFalse(
                "Content-Type=$ct 的 HTML 错误页不应注入 30 天缓存头",
                response.header("Cache-Control")?.contains("max-age=2592000") == true
            )
        }
    }

    @Test
    fun `cache interceptor skips unsuccessful responses`() {
        val response = invokeCacheInterceptor("image/jpeg", "error", status = 403)
        assertFalse("403 不应注入 30 天缓存头", response.header("Cache-Control")?.contains("max-age=2592000") == true)
    }

    private fun invokeCacheInterceptor(contentType: String?, body: String, status: Int = 200): Response {
        val field = Class.forName("io.legado.app.help.http.HttpHelperKt")
            .getDeclaredField("cacheControlInterceptor")
            .apply { isAccessible = true }
        val interceptor = field.get(null) as Interceptor
        val request = Request.Builder()
            .url("https://example.com/cover.jpg")
            .tag(CoverFetcher.COVER_REQUEST_TAG)
            .build()
        val chain = Proxy.newProxyInstance(
            Interceptor.Chain::class.java.classLoader,
            arrayOf(Interceptor.Chain::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "request" -> request
                "proceed" -> Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("OK")
                    .apply { if (contentType != null) header("Content-Type", contentType) }
                    .body(body.toByteArray().toResponseBody(contentType?.toMediaTypeOrNull()))
                    .build()
                else -> null
            }
        } as Interceptor.Chain
        return interceptor.intercept(chain)
    }
}
