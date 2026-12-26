package io.legado.app.data.source.calibre.webdav

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.source.calibre.onedrive.RecordedRequest
import io.legado.app.data.source.calibre.onedrive.respond
import io.legado.app.data.source.calibre.onedrive.respondBytes
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors

/** 内存/临时目录版 WebDAV 仿真服务器，覆盖 PROPFIND / GET(Range) / PUT 与 Basic 认证。 */
class WebDavTestServer(
    private val root: File,
    private val username: String = "user",
    private val password: String = "pass",
    private val prefix: String = "/dav",
) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newFixedThreadPool(4)
    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}$prefix"
    val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    @Volatile var forceStatus: Int? = null
    @Volatile var redirectOnce: String? = null

    init {
        server.executor = pool
        server.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (t: Throwable) {
                runCatching { exchange.sendResponseHeaders(500, -1) }
            } finally {
                exchange.close()
            }
        }
    }

    fun start() = server.start()

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes()
        requests += RecordedRequest(
            method = exchange.requestMethod,
            path = exchange.requestURI.path,
            query = exchange.requestURI.rawQuery,
            headers = exchange.requestHeaders,
            body = body,
        )
        forceStatus?.let { status ->
            exchange.respond(status, "forced")
            return
        }
        redirectOnce?.let { location ->
            redirectOnce = null
            exchange.respond(302, "", mapOf("Location" to location))
            return
        }
        val expected = "Basic " + Base64.getEncoder()
            .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        if (exchange.requestHeaders.getFirst("Authorization") != expected) {
            exchange.respond(401, "unauthorized", mapOf("WWW-Authenticate" to "Basic realm=\"calibre\""))
            return
        }
        val rawPath = exchange.requestURI.path.removePrefix(prefix).trim('/')
        val relative = URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
        val target = if (relative.isEmpty()) root else File(root, relative)
        if (!target.canonicalPath.startsWith(root.canonicalPath)) {
            exchange.respond(403, "forbidden")
            return
        }
        when (exchange.requestMethod) {
            "PROPFIND" -> propfind(exchange, relative, target)
            "GET" -> get(exchange, target)
            "PUT" -> {
                target.parentFile?.mkdirs()
                target.writeBytes(body)
                exchange.respond(201, "")
            }
            else -> exchange.respond(405, "method not allowed")
        }
    }

    private fun propfind(exchange: HttpExchange, relative: String, target: File) {
        if (!target.exists()) {
            exchange.respond(404, "not found")
            return
        }
        val entries = mutableListOf<Pair<String, File>>()
        entries += relative to target
        if (target.isDirectory) {
            target.listFiles()?.sortedBy { it.name }?.forEach { child ->
                val rel = if (relative.isEmpty()) child.name else "$relative/${child.name}"
                entries += rel to child
            }
        }
        val xml = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<D:multistatus xmlns:D=\"DAV:\">")
            entries.forEach { (rel, file) ->
                val href = hrefFor(rel, file.isDirectory)
                append("<D:response><D:href>").append(xmlEscape(href)).append("</D:href>")
                append("<D:propstat><D:prop>")
                append("<D:displayname>").append(xmlEscape(file.name)).append("</D:displayname>")
                append("<D:resourcetype>")
                if (file.isDirectory) append("<D:collection/>")
                append("</D:resourcetype>")
                if (file.isFile) {
                    append("<D:getcontentlength>").append(file.length()).append("</D:getcontentlength>")
                    append("<D:getetag>\"etag-").append(file.length()).append("\"</D:getetag>")
                }
                append("<D:getlastmodified>Mon, 01 Jan 2024 00:00:00 GMT</D:getlastmodified>")
                append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
            }
            append("</D:multistatus>")
        }
        exchange.respondBytes(
            207, xml.toByteArray(Charsets.UTF_8),
            mapOf("Content-Type" to "application/xml; charset=utf-8"),
        )
    }

    private fun get(exchange: HttpExchange, target: File) {
        if (!target.isFile) {
            exchange.respond(404, "not found")
            return
        }
        val bytes = target.readBytes()
        val range = exchange.requestHeaders.getFirst("Range")
        if (range != null && range.startsWith("bytes=")) {
            val parts = range.removePrefix("bytes=").split("-")
            val start = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val end = parts.getOrNull(1)?.toIntOrNull() ?: (bytes.size - 1)
            if (start > end || end >= bytes.size) {
                exchange.respond(416, "range not satisfiable")
                return
            }
            exchange.respondBytes(
                206, bytes.sliceArray(start..end),
                mapOf("Content-Range" to "bytes $start-$end/${bytes.size}"),
            )
        } else {
            exchange.respondBytes(200, bytes)
        }
    }

    private fun hrefFor(relative: String, isDir: Boolean): String {
        val encoded = relative.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return when {
            encoded.isEmpty() -> "$prefix/"
            isDir -> "$prefix/$encoded/"
            else -> "$prefix/$encoded"
        }
    }

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
