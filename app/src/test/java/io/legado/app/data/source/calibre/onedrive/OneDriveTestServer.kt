package io.legado.app.data.source.calibre.onedrive

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections

data class RecordedRequest(
    val method: String,
    val path: String,
    val query: String?,
    val headers: Map<String, List<String>>,
    val body: ByteArray,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}

class OneDriveTestServer : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
    val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    fun handle(path: String, handler: (HttpExchange, ByteArray) -> Unit) {
        server.createContext(path) { exchange ->
            val body = exchange.requestBody.readBytes()
            requests += RecordedRequest(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = exchange.requestURI.rawQuery,
                headers = exchange.requestHeaders,
                body = body,
            )
            try {
                handler(exchange, body)
            } finally {
                exchange.close()
            }
        }
    }

    fun start() = server.start()
    override fun close() = server.stop(0)
}

fun HttpExchange.respond(
    status: Int,
    body: String = "",
    headers: Map<String, String> = emptyMap(),
) = respondBytes(status, body.toByteArray(Charsets.UTF_8), headers)

fun HttpExchange.respondBytes(
    status: Int,
    body: ByteArray,
    headers: Map<String, String> = emptyMap(),
) {
    headers.forEach { (k, v) -> responseHeaders.set(k, v) }
    if (body.isEmpty()) {
        sendResponseHeaders(status, -1)
    } else {
        sendResponseHeaders(status, body.size.toLong())
        responseBody.use { it.write(body) }
    }
}

fun HttpExchange.readBodyString(): String = String(requestBody.readBytes(), Charsets.UTF_8)
