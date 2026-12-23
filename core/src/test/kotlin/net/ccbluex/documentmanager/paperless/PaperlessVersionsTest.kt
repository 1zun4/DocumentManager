package net.ccbluex.documentmanager.paperless

import java.io.File
import java.nio.file.Path
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class PaperlessVersionsTest {
    @TempDir lateinit var folder: Path

    private val journal: File
        get() = folder.resolve("library.json").toFile()

    private fun pdf(content: Int): File =
        folder.resolve("$content.pdf").toFile().apply { writeBytes(byteArrayOf(content.toByte())) }

    private fun PaperlessServer.versions(vararg versions: Pair<Int, Int>) {
        val listed = versions.map { (id, content) ->
            val sum = PaperlessServer.sha256(byteArrayOf(content.toByte()))
            """{"id": $id, "checksum": "$sum", "added": "${OffsetDateTime.now()}"}"""
        }
        documents(letter(7, """, "versions": $listed"""))
        route("/api/documents/7/metadata/") { request ->
            val content = versions.toMap().getValue(request.uri.substringAfter("version=").toInt())
            """{"original_checksum": "x", "archive_checksum": "${PaperlessServer.sha256(byteArrayOf(content.toByte()))}"}"""
        }
    }

    @Test
    fun `undo takes the newest version away, nothing is uploaded again`() = runBlocking {
        PaperlessServer().use { server ->
            server.versions(9 to 3, 8 to 2, 7 to 1)
            server.reply("/api/documents/7/versions/9/") {
                server.versions(8 to 2, 7 to 1)
                FakeServer.Reply(200, """{"result": "OK", "current_version_id": 8}""")
            }
            val document = server.archive.load().documents.single()
            val before = document.checksum
            val back = server.archive.revert(document, pdf(2), "a")
            assertEquals("7", back.id)
            assertTrue(back.checksum != before)
            assertEquals(1, server.sent("DELETE", "/api/documents/7/versions/9/").size)
            assertEquals(back, server.archive.revert(document, pdf(2), "a"))
            assertEquals(1, server.sent("DELETE", "/api/documents/").size)
            assertEquals(0, server.sent("POST", "/api/documents/").size)
        }
    }

    @Test
    fun `an earlier file the server doesn't have as its last version becomes a new one`() = runBlocking {
        PaperlessServer().use { server ->
            server.versions(9 to 3, 8 to 2, 7 to 1)
            val document = server.archive.load().documents.single()
            assertEquals("7", server.archive.revert(document, pdf(1), "a").id)
            assertEquals(1, server.sent("POST", "/api/documents/7/update_version/").size)
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)
        }
    }

    @Test
    fun `undo waits for a change the server still works on`() = runBlocking {
        PaperlessServer().use { server ->
            server.versions(7 to 1)
            server.task("started")
            val document = server.archive.load().documents.single()
            assertFailsWith<StillWorkingException> { server.archive.replace(document, pdf(2), "a") }
            assertFailsWith<StillWorkingException> { server.archive.revert(document, pdf(1), "b") }
            server.task("success", 8)
            server.versions(8 to 2, 7 to 1)
            server.reply("/api/documents/7/versions/8/") { FakeServer.Reply(200, "{}") }
            server.archive.revert(document, pdf(1), "b")
            assertEquals(1, server.sent("DELETE", "/api/documents/7/versions/8/").size)
        }
    }

    @Test
    fun `an older server gets its old document back with everything that changed since`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            var isInTrash = false
            server.reply("/api/documents/7/") { request ->
                val isDeletion = request.method == "DELETE"
                isInTrash = isInTrash || isDeletion
                FakeServer.Reply(if (isDeletion) 204 else if (isInTrash) 404 else 200, server.letter(7))
            }
            server.route("/api/trash/") {
                isInTrash = false
                """{"result": "OK"}"""
            }
            val archive = server.archive(journal)
            val document = archive.load().documents.single()
            val signed = archive.replace(document, pdf(2), "a")
            assertEquals("42" to true, signed.id to isInTrash)
            server.documents(server.letter(42).replace("Vertrag", "Neuer Titel").replace("K-4711", "K-4712"))
            val text =
                "b.pdf: Not consuming b.pdf: It is a duplicate of Vertrag (#3) (#7). Note: existing document is in the trash."
            server.task("failure", null, "\"$text\"")

            val back = archive.revert(signed, pdf(1), "b")
            assertEquals("7" to false, back.id to isInTrash)
            val details = server.sent("PATCH", "/api/documents/7/").last { "title" in it.text }.text
            assertTrue("Neuer Titel" in details && "K-4712" in details, details)
            assertEquals(1, server.sent("DELETE", "/api/documents/42/").size)
            listOf(document, signed).forEach { assertEquals("7", server.archive(journal).current(it).id) }
        }
    }

    @Test
    fun `an older server keeps refusing a file another document has`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            val document = server.archive.load().documents.single()
            server.task("failure", null, "\"b.pdf: Not consuming b.pdf: It is a duplicate of A (#3).\"")
            val refused = assertFailsWith<ServiceException> { server.archive.revert(document, pdf(1), "a") }
            assertEquals(Refusal.DUPLICATE, refused.refusal)
            assertEquals(0, server.sent("POST", "/api/trash/").size)
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)
        }
    }

    @Test
    fun `the trash has the versions replaced or undone lately`() = runBlocking {
        PaperlessServer().use { server ->
            val old =
                """, "versions": [{"id": 9, "added": "${OffsetDateTime.now().minusDays(2)}"},
                {"id": 8, "added": "${OffsetDateTime.now().minusDays(40)}"}, {"id": 7, "added": "2020-01-01T10:00:00Z"}]"""
            server.documents(server.letter(7, old))
            val deleted = """, "deleted_at": "${OffsetDateTime.now()}""""
            val undone = server.letter(10, """$deleted, "root_document": 7""").replace("Vertrag", "scan")
            val gone = listOf(server.letter(20, deleted), server.letter(21, """$deleted, "root_document": 20"""))
            server.route("/api/trash/") { server.listing(listOf(undone) + gone) }
            server.reply("/api/documents/7/download/") { request ->
                val version = request.uri.substringAfter("version=")
                FakeServer.Reply(200, version, mapOf("Content-Disposition" to "attachment; filename=\"a.pdf\""))
            }
            val trash = server.archive.trash()
            assertEquals(listOf("7/10", "20", "7/8"), trash.map { it.id })
            assertEquals(listOf("7", null, "7"), trash.map { it.earlierOf })
            assertEquals(List(3) { "Vertrag" }, trash.map { it.title })
            val versions = trash.filter { it.isEarlierVersion }
            assertEquals(listOf("10", "8"), versions.map { server.archive.read(it).decodeToString() })
            assertEquals(listOf("7/8"), server.archive.earlier(server.archive.load().documents.single()).map { it.id })

            assertEquals("42", server.archive.restore(versions.last()).id)
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
            assertEquals(0, server.sent("POST", "/api/trash/").size)
        }
    }

    @Test
    fun `an older server shows what it replaced as an earlier version`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            val document = server.archive.load().documents.single()
            val signed = server.archive.replace(document, pdf(2), "a")
            server.documents(server.letter(42))
            val deleted = """, "deleted_at": "2026-12-20T10:00:00Z""""
            server.route("/api/trash/") { server.listing(listOf(server.letter(7, deleted), server.letter(8, deleted))) }
            server.reply("/api/documents/7/download/") {
                FakeServer.Reply(200, "old", mapOf("Content-Disposition" to "attachment; filename=\"a.pdf\""))
            }
            assertEquals(mapOf("7" to "42", "8" to null), server.archive.trash().associate { it.id to it.earlierOf })
            val earlier = server.archive.earlier(signed).single()
            assertEquals("old", server.archive.read(earlier).decodeToString())

            assertEquals("42", server.archive.current(document).id)
            server.route("/api/trash/") { """{"result": "OK"}""" }
            val back = server.archive.restore(earlier)
            assertEquals("7", server.archive.current(back).id)
        }
    }
}
