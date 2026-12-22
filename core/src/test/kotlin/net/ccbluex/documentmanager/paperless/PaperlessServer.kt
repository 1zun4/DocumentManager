package net.ccbluex.documentmanager.paperless

import java.io.File
import java.security.MessageDigest
import net.ccbluex.documentmanager.FakeServer
import okhttp3.OkHttpClient

/** @agent claude-opus-5-6 */
class PaperlessServer(private val release: String = "3.6.2") : AutoCloseable {
    private val server = FakeServer()
    private val isOld = release.startsWith("2.")
    val requests
        get() = server.requests

    val archive = archive(null)

    init {
        val fields =
            Field.entries.mapIndexed { index, field ->
                """{"id": ${index + 1}, "name": "${field.label}", "data_type": "${field.dataType}"}"""
            } + """{"id": 77, "name": "Contract number", "data_type": "string"}"""
        route("/api/custom_fields/") { listing(fields) }
        route("/api/correspondents/") { listing(emptyList()) }
        route("/api/document_types/") { listing(emptyList()) }
        tags("""{"id": 1, "name": "Business"}""", """{"id": 9, "name": "Steuer 2026"}""")
        documents(letter(7))
        route("/api/documents/42/") { letter(42) }
        route("/api/documents/42/notes/") { """[{"note": "keep me"}]""" }
        route("/api/documents/post_document/") { "\"5d1c\"" }
        route("/api/documents/7/update_version/") { "\"5d1c\"" }
        route("/api/trash/") { listing(emptyList()) }
        task("success", 42)
    }

    fun archive(journal: File?) =
        PaperlessArchive(Paperless(server.url, "secret", OkHttpClient()), "Paperless", journal)

    fun tags(vararg tags: String) =
        route("/api/tags/") { request ->
            if (request.method == "POST") """{"id": 50, "name": "Business"}""" else listing(tags.toList())
        }

    fun documents(vararg letters: String) {
        route("/api/documents/") { listing(letters.toList()) }
        letters.forEach { letter ->
            val id = Regex(""""id": (\d+)""").find(letter)?.groupValues?.get(1)
            reply("/api/documents/$id/") { request ->
                if (request.method == "DELETE") FakeServer.Reply(204, "") else FakeServer.Reply(200, letter)
            }
        }
    }

    fun task(status: String, document: Int? = null, result: String = "null") =
        route("/api/tasks/") {
            if (isOld) {
                """[{"task_id": "5d1c", "status": "${status.uppercase()}", "result": $result,
                    "related_document": ${document?.let { "\"$it\"" }}}]"""
            } else {
                val related = listOfNotNull(document)
                listing(
                    listOf(
                        """{"task_id": "5d1c", "status": "$status", "result_data": $result,
                            "related_document_ids": $related}"""
                    )
                )
            }
        }

    fun route(path: String, body: (FakeServer.Request) -> String) = reply(path) { FakeServer.Reply(200, body(it)) }

    fun reply(path: String, answer: (FakeServer.Request) -> FakeServer.Reply) =
        server.respond(path) { request ->
            if (isOld && request.headers["accept"]?.endsWith("version=10") == true) {
                FakeServer.Reply(406, """{"detail": "Invalid version"}""")
            } else {
                val reply = answer(request)
                FakeServer.Reply(reply.status, reply.body, reply.headers + ("X-Version" to release))
            }
        }

    fun proxy(path: String, answer: (FakeServer.Request) -> FakeServer.Reply) = server.respond(path, answer)

    fun letter(id: Int, extra: String = "") =
        """{"id": $id, "title": "Vertrag", "created": "2026-12-03", "tags": [1, 9],
            "custom_fields": [{"field": 77, "value": "K-4711"}], "original_file_name": "vertrag.pdf"$extra}"""

    fun listing(results: List<String>, next: String? = null) =
        """{"count": ${results.size}, "next": ${next?.let { "\"$it\"" }}, "results": $results}"""

    fun sent(method: String, path: String) = requests.filter { it.method == method && it.uri.startsWith(path) }

    override fun close() = server.close()

    companion object {
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }
}
