package net.ccbluex.documentmanager

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class FakeServer : AutoCloseable {
    /** @agent claude-opus-5-5 */
    class Request(val method: String, val uri: String, val headers: Map<String, String>, val body: ByteArray) {
        val text: String
            get() = body.decodeToString()
    }

    /** @agent claude-opus-5-5 */
    class Reply(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val routes = ConcurrentHashMap<String, (Request) -> Reply>()
    var fallback: (Request) -> Reply = { Reply(404, "{}") }
    val requests = CopyOnWriteArrayList<Request>()
    val url: String
        get() = "http://127.0.0.1:${server.address.port}/"

    init {
        server.createContext("/") { exchange ->
            val request =
                Request(
                    exchange.requestMethod,
                    exchange.requestURI.toString(),
                    exchange.requestHeaders.mapValues { it.value.joinToString(",") }.mapKeys { it.key.lowercase() },
                    exchange.requestBody.readBytes(),
                )
            requests += request
            val reply = (routes[exchange.requestURI.path] ?: fallback)(request)
            val bytes = reply.body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            reply.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.sendResponseHeaders(reply.status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    fun route(path: String, status: Int = 200, headers: Map<String, String> = emptyMap(), body: (Request) -> String) {
        routes[path] = { Reply(status, body(it), headers) }
    }

    fun respond(path: String, reply: (Request) -> Reply) {
        routes[path] = reply
    }

    override fun close() = server.stop(0)
}
