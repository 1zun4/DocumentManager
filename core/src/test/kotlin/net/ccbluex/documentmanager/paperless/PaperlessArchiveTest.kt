package net.ccbluex.documentmanager.paperless

import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document as Item
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class PaperlessArchiveTest {
    @TempDir lateinit var folder: Path

    private val journal: File
        get() = folder.resolve("library.json").toFile()

    private fun pdf(content: Int): File =
        folder.resolve("$content.pdf").toFile().apply { writeBytes(byteArrayOf(content.toByte())) }

    @Test
    fun `lists a document once when it shows up on two pages`() = runBlocking {
        PaperlessServer().use { server ->
            server.route("/api/documents/") { request ->
                if ("page=1&" in request.uri) {
                    server.listing(listOf(server.letter(7), server.letter(42)), next = "http://example.com/?page=2")
                } else {
                    server.listing(listOf(server.letter(42)))
                }
            }

            assertEquals(listOf("7", "42"), server.archive.load().documents.map { it.id })
        }
    }

    @Test
    fun `reads the list again when documents went missing between two pages`() = runBlocking {
        PaperlessServer().use { server ->
            var reads = 0
            server.route("/api/documents/") { request ->
                val isFirst = "page=1&" in request.uri
                if (isFirst) reads++
                val letters = if (isFirst) listOf(7) else if (reads == 1) emptyList() else listOf(42)
                """{"count": 2, "next": ${if (isFirst) "\"more\"" else "null"},
                    "results": ${letters.map { server.letter(it) }}}"""
            }

            assertEquals(listOf("7", "42"), server.archive.load().documents.map { it.id })
        }
    }

    @Test
    fun `a changed PDF becomes a new version of the same document`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            val updated = server.archive.update(document, byteArrayOf(2))

            assertEquals(document, updated)
            assertEquals(1, server.sent("POST", "/api/documents/7/update_version/").size)
            assertEquals(0, server.sent("POST", "/api/documents/post_document/").size)
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)
            assertEquals(0, server.sent("PATCH", "/api/documents/").size)
        }
    }

    @Test
    fun `an older server gets a copy with everything before the old document goes`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            val extra =
                """, "archive_serial_number": 12, "storage_path": 3, "owner": 5,
                    "permissions": {"view": {"users": [6], "groups": []}, "change": {"users": [], "groups": []}},
                    "notes": [{"note": "keep me", "created": "1"}, {"note": "me too", "created": "2"}]"""
            server.documents(server.letter(7, extra))
            val document = server.archive.load().documents.single()
            val updated = server.archive.update(document, byteArrayOf(2))

            assertEquals("42", updated.id)
            val form = server.sent("POST", "/api/documents/post_document/").single().text
            assertEquals(2, Regex("name=\"tags\"").findAll(form).count())
            assertTrue("K-4711" in form)
            assertTrue("archive_serial_number" !in form)
            val notes = server.sent("POST", "/api/documents/42/notes/").map { it.text }
            assertEquals(listOf("""{"note":"keep me"}""", """{"note":"me too"}"""), notes)
            val (details, number) = server.sent("PATCH", "/api/documents/42/").map { it.text }
            listOf(""""tags":[1,9]""", "K-4711", """"storage_path":3""", """"owner":5""", """"users":[6]""").forEach {
                assertTrue(it in details, "$it in $details")
            }
            assertEquals("""{"archive_serial_number":12}""", number)
            assertEquals("""{"archive_serial_number":null}""", server.sent("PATCH", "/api/documents/7/").single().text)
            assertEquals("DELETE", server.requests.last { "documents/7/" in it.uri }.method)
            assertTrue(
                server.requests.indexOfLast { it.method == "PATCH" } <
                    server.requests.indexOfFirst { it.method == "DELETE" }
            )
        }
    }

    @Test
    fun `keeps the old document until the server took the changed one, also after a restart`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            server.task("started")
            val before = server.archive(journal)
            val document = before.load().documents.single()
            assertFailsWith<StillWorkingException> { before.replace(document, pdf(2), "a") }
            assertFailsWith<StillWorkingException> { server.archive(journal).replace(document, pdf(2), "a") }
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)

            server.task("success", 42)
            assertEquals("42", server.archive(journal).replace(document, pdf(2), "a").id)
            assertEquals("42", server.archive(journal).replace(document, pdf(2), "a").id)
            assertEquals("42", server.archive(journal).current(document).id)
            assertEquals(1, server.sent("DELETE", "/api/documents/7/").size)
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
        }
    }

    @Test
    fun `a changed file that a refresh finished is not sent again`() = runBlocking {
        listOf("2.19.6" to "42", "3.6.2" to "7").forEach { (release, id) ->
            PaperlessServer(release).use { server ->
                server.task("started")
                val archive = server.archive(null)
                val document = archive.load().documents.single()
                assertFailsWith<StillWorkingException> { archive.replace(document, pdf(2), "a") }
                server.task("success", 42)
                archive.load()
                assertEquals(id, archive.replace(document, pdf(2), "a").id)
                assertEquals(1, server.sent("POST", "/api/documents/").size)
            }
        }
    }

    @Test
    fun `a second change waits for the first one`() = runBlocking {
        PaperlessServer().use { server ->
            server.task("started")
            val document = server.archive.load().documents.single()
            assertFailsWith<StillWorkingException> { server.archive.replace(document, pdf(2), "a") }
            assertFailsWith<StillWorkingException> { server.archive.replace(document, pdf(3), "b") }
            assertEquals(1, server.sent("POST", "/api/documents/7/update_version/").size)
            server.task("success", 42)
            assertEquals("7", server.archive.replace(document, pdf(3), "b").id)
            assertEquals(2, server.sent("POST", "/api/documents/7/update_version/").size)
        }
    }

    @Test
    fun `sends a file again that the server lost`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            server.task("pending")
            val details = Details(title = "Neu")
            val before = server.archive(journal)
            val document = before.load().documents.single()
            assertFailsWith<StillWorkingException> { before.replace(document, pdf(2), "a") }
            assertFailsWith<StillWorkingException> { before.save(emptyList(), details, byteArrayOf(1), "key") }
            journal.writeText(journal.readText().replace(Regex(""""since":\d+"""), """"since":1"""))

            val archive = server.archive(journal)
            assertFailsWith<ServiceException> { archive.replace(document, pdf(2), "a") }
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)
            assertFailsWith<StillWorkingException> { archive.save(emptyList(), details, byteArrayOf(1), "key") }
            server.task("success", 42)
            assertEquals("42", archive.save(emptyList(), details, byteArrayOf(1), "key").id)
            assertEquals(3, server.sent("POST", "/api/documents/post_document/").size)
        }
    }

    @Test
    fun `sends a changed file again after trouble on the server`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            server.task("failure", 3, """{"error_message": "database is locked"}""")
            assertFailsWith<StillWorkingException> { server.archive.replace(document, pdf(2), "a") }
            server.task("success", 42)
            assertEquals("7", server.archive.replace(document, pdf(2), "a").id)
            assertEquals(2, server.sent("POST", "/api/documents/7/update_version/").size)
        }
    }

    @Test
    fun `tells a refused change once, also when a refresh heard it first`() = runBlocking {
        PaperlessServer("2.19.6").use { server ->
            server.task("started")
            val document = server.archive.load().documents.single()
            assertFailsWith<StillWorkingException> { server.archive.replace(document, pdf(2), "a") }
            server.task("failure", 3, "\"b.pdf: Not consuming b.pdf: It is a duplicate of A (#3).\"")
            server.archive.load()

            val refused = assertFailsWith<ServiceException> { server.archive.replace(document, pdf(2), "a") }
            assertEquals(Refusal.DUPLICATE, refused.refusal)
            assertEquals(0, server.sent("DELETE", "/api/documents/").size)
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
            server.task("success", 42)
            assertEquals("42", server.archive.replace(document, pdf(2), "a").id)
        }
    }

    @Test
    fun `a slow document is waited for, not uploaded again`() = runBlocking {
        PaperlessServer().use { server ->
            server.task("started")
            val details = Details(title = "Vertrag")
            assertFailsWith<StillWorkingException> {
                server.archive(journal).save(emptyList(), details, byteArrayOf(1), "key")
            }
            server.task("success", 42)
            val saved = server.archive(journal).save(emptyList(), details, byteArrayOf(1), "key")
            val again = server.archive(journal).save(emptyList(), details, byteArrayOf(1), "key")

            assertEquals(listOf("42", "42"), listOf(saved.id, again.id))
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
        }
    }

    @Test
    fun `finds a document whose upload lost its reply`() = runBlocking {
        PaperlessServer().use { server ->
            server.reply("/api/documents/post_document/") { FakeServer.Reply(502, "") }
            val details = Details(title = "Vertrag")
            val lost =
                assertFailsWith<ServiceException> { server.archive.save(emptyList(), details, byteArrayOf(1), "key") }
            assertNull(lost.refusal)
            val saved = server.archive.save(emptyList(), details, byteArrayOf(1), "key")

            assertEquals("7", saved.id)
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
            val checksum = PaperlessServer.sha256(byteArrayOf(1))
            assertEquals(1, server.sent("GET", "/api/documents/?checksum__iexact=$checksum").size)
        }
    }

    @Test
    fun `a document an older version left as waiting is gone, not a crash`() = runBlocking {
        PaperlessServer().use { server ->
            val stale = Item("task:5d1c", "scan.pdf")
            assertFailsWith<DocumentGoneException> { server.archive.read(stale) }
            assertFailsWith<DocumentGoneException> { server.archive.move(stale, listOf("Business")) }
            assertFailsWith<DocumentGoneException> { server.archive.update(stale) { it.copy(isPaid = true) } }
            assertFailsWith<DocumentGoneException> { server.archive.delete(stale) }
            Unit
        }
    }

    @Test
    fun `a login page or another service instead of an answer counts as unreachable`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            val page = "<!DOCTYPE html><html><body>Sign in</body></html>"
            listOf(page, "{}", "", """{"error": "maintenance"}""").forEach { answer ->
                server.route("/api/tags/") { answer }
                val failure = assertFailsWith<ServiceException>(answer) { server.archive.load() }
                assertNull(failure.refusal)
            }
            server.route("/api/documents/7/download/") { page }
            assertFailsWith<ServiceException> { server.archive.read(document) }
            server.route("/api/documents/7/") { page }
            assertFailsWith<ServiceException> { server.archive.delete(document) }
            Unit
        }
    }

    @Test
    fun `a change that a redirect turned into a question fails`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            server.reply("/api/documents/7/") { request ->
                if (request.method == "GET") {
                    FakeServer.Reply(200, server.letter(7))
                } else {
                    FakeServer.Reply(302, "", mapOf("Location" to "/api/documents/7/"))
                }
            }
            assertFailsWith<IOException> { server.archive.update(document) { it.copy(title = "Neu") } }
            assertFailsWith<IOException> { server.archive.delete(document) }
            Unit
        }
    }

    @Test
    fun `saves into an existing project before the library was loaded`() = runBlocking {
        PaperlessServer().use { server ->
            server.archive.save(listOf("Business"), Details(title = "Vertrag"), byteArrayOf(1))

            assertEquals(0, server.sent("POST", "/api/tags/").size)
        }
    }

    @Test
    fun `moves out of a project before the library was loaded`() = runBlocking {
        PaperlessServer().use { server ->
            server.archive.move(Item("7", "vertrag.pdf", listOf("Business")), emptyList())

            assertEquals("""{"tags":[9]}""", server.sent("PATCH", "/api/documents/7/").single().text)
        }
    }

    @Test
    fun `moving out of a project keeps a second tag below the same parent`() = runBlocking {
        PaperlessServer().use { server ->
            server.tags(
                """{"id": 1, "name": "Business"}""",
                """{"id": 2, "name": "Telekom", "parent": 1}""",
                """{"id": 9, "name": "Tax", "parent": 1}""",
                """{"id": 4, "name": "Home"}""",
            )
            server.archive.move(Item("7", "vertrag.pdf", listOf("Business", "Telekom")), listOf("Home"))

            assertEquals("""{"tags":[9,1,4]}""", server.sent("PATCH", "/api/documents/7/").single().text)
        }
    }

    @Test
    fun `uses a tag somebody else made in the meantime`() = runBlocking {
        PaperlessServer().use { server ->
            server.archive.load()
            server.reply("/api/tags/") { request ->
                if (request.method == "POST") {
                    FakeServer.Reply(400, """{"error": "Object violates owner / name unique constraint"}""")
                } else {
                    FakeServer.Reply(200, server.listing(listOf("""{"id": 60, "name": "Haus"}""")))
                }
            }
            server.archive.save(listOf("Haus"), Details(title = "Vertrag"), byteArrayOf(1))

            val form = server.sent("POST", "/api/documents/post_document/").single().text
            assertTrue(Regex("""name="tags"\s+60\s""").containsMatchIn(form), form)
        }
    }

    @Test
    fun `marking as paid sends only that and keeps what others changed`() = runBlocking {
        PaperlessServer().use { server ->
            val ids = Field.entries.associateWith { it.ordinal + 1 }
            fun fields(amount: String) =
                """[{"field": ${ids[Field.RECIPIENT]}, "value": "Telekom"}, {"field": 77, "value": null},
                    {"field": ${ids[Field.AMOUNT]}, "value": "$amount"}, {"field": ${ids[Field.PAID]}, "value": false}]"""
            fun bill(title: String, amount: String) =
                """{"id": 7, "title": "$title", "created": "2026-12-03", "tags": [1], "custom_fields": ${fields(amount)}}"""
            server.documents(bill("Alt", "EUR10.00"))
            val document = server.archive.load().documents.single()
            server.documents(bill("Neu", "EUR12.00"))
            val updated = server.archive.update(document) { it.copy(isPaid = true) }

            val sent = server.sent("PATCH", "/api/documents/7/").single().text
            assertTrue(sent.startsWith("""{"custom_fields":[""") && "title" !in sent, sent)
            assertTrue("""{"field":77,"value":null}""" in sent, sent)
            assertTrue("EUR12.00" in sent && """{"field":${ids[Field.PAID]},"value":true}""" in sent, sent)
            assertEquals("Neu", updated.details.title)
        }
    }

    @Test
    fun `a form that carries old values along changes only what was edited`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            server.documents(server.letter(7).replace("Vertrag", "Mietvertrag"))
            val old = document.details
            server.archive.update(document) { it.copy(title = old.title, created = LocalDate.of(2026, 12, 4)) }

            assertEquals("""{"created":"2026-12-04"}""", server.sent("PATCH", "/api/documents/7/").single().text)
        }
    }

    @Test
    fun `a change that is already on the server isn't repeated`() = runBlocking {
        PaperlessServer().use { server ->
            val ids = Field.entries.associateWith { it.ordinal + 1 }
            fun bill(paid: Boolean, day: String) =
                """{"id": 7, "title": "A", "custom_fields": [{"field": ${ids[Field.RECIPIENT]}, "value": "Telekom"},
                    {"field": ${ids[Field.PAID]}, "value": $paid}, {"field": ${ids[Field.PAID_ON]}, "value": $day}]}"""
            server.documents(bill(false, "null"))
            val document = server.archive.load().documents.single()
            server.documents(bill(true, "\"2027-01-02\""))
            val updated =
                server.archive.update(document) {
                    if (it.isPaid) it else it.paid(LocalDate.of(2027, 1, 9))
                }

            assertEquals(LocalDate.of(2027, 1, 2), updated.details.paidOn)
            assertEquals(0, server.sent("PATCH", "/api/documents/7/").size)
        }
    }

    @Test
    fun `later loads fetch only what changed and drop what is gone`() = runBlocking {
        PaperlessServer().use { server ->
            fun letter(id: Int, day: Int) = server.letter(id, """, "modified": "2026-12-0${day}T10:00:00Z"""")
            server.documents(letter(7, 1), letter(8, 1), letter(9, 1))
            server.archive(journal).load()
            server.route("/api/documents/") { request ->
                val all = listOf(letter(7, 1), letter(9, 2).replace("Vertrag", "Neu"), letter(10, 2))
                server.listing(if ("id__in" in request.uri) all.drop(1) else all)
            }
            val archive = server.archive(journal)
            val before = server.requests.size
            val contents = archive.load()

            assertEquals(listOf("7", "9", "10"), contents.documents.map { it.id })
            assertEquals(listOf("Vertrag", "Neu", "Vertrag"), contents.documents.map { it.title })
            val asked = server.requests.drop(before).map { it.uri }.filter { it.startsWith("/api/documents/") }
            assertEquals(2, asked.size)
            assertTrue("fields=id%2Cmodified" in asked[0] || "fields=id,modified" in asked[0], asked[0])
            assertTrue("id__in=9%2C10" in asked[1] || "id__in=9,10" in asked[1], asked[1])
        }
    }

    @Test
    fun `a document keeps its stamp until its file changes`() = runBlocking {
        fun letter(server: PaperlessServer, modified: String, versions: String = "") =
            server.letter(7, """, "modified": "$modified"$versions""")
        PaperlessServer().use { server ->
            suspend fun stamp(modified: String, vararg checksums: String): String {
                val versions = checksums.mapIndexed { index, sum -> """{"id": ${9 - index}, "checksum": "$sum"}""" }
                server.documents(letter(server, modified, """, "versions": $versions"""))
                return server.archive(journal).load().documents.single().stamp
            }
            assertEquals("aa", stamp("2026-12-03T10:00:00Z", "aa"))
            assertEquals("aa", stamp("2026-12-04T10:00:00Z", "aa"))
            assertEquals("bb", stamp("2026-12-05T10:00:00Z", "bb", "aa"))
        }
        PaperlessServer("2.19.6").use { server ->
            server.documents(letter(server, "2026-12-03T10:00:00Z"))
            assertEquals("0-1796292000000", server.archive(null).load().documents.single().stamp)
        }
    }

    @Test
    fun `a list from before the checksums is read again`() = runBlocking {
        PaperlessServer().use { server ->
            val old = server.letter(7, """, "modified": "2026-12-03T10:00:00Z"""")
            journal.writeText("""{"documents": [$old], "sent": {"key": {"document": 7}}}""")
            server.documents(
                server.letter(7, """, "modified": "2026-12-03T10:00:00Z", "versions": [{"id": 7, "checksum": "aa"}]""")
            )
            assertEquals("aa", server.archive(journal).load().documents.single().checksum)
            assertTrue("\"document\":7" in journal.readText())
        }
    }

    @Test
    fun `tells refusals from trouble that passes`() = runBlocking {
        PaperlessServer().use { server ->
            val answers =
                mapOf(
                    413 to Refusal.TOO_LARGE,
                    403 to Refusal.NOT_ALLOWED,
                    400 to Refusal.OTHER,
                    502 to null,
                    401 to null,
                )
            answers.forEach { (status, refusal) ->
                server.reply("/api/documents/post_document/") { FakeServer.Reply(status, "no") }
                val failure =
                    assertFailsWith<ServiceException> { server.archive.save(emptyList(), Details("A"), byteArrayOf(1)) }
                assertEquals(refusal, failure.refusal, "$status")
                assertEquals(status == 401, failure.isRejectedKey, "$status")
            }
            server.route("/api/documents/post_document/") { "\"5d1c\"" }
            val results =
                mapOf(
                    """{"duplicate_of": 7, "duplicate_in_trash": false}""" to Refusal.DUPLICATE,
                    """{"error_message": "a.pdf: [Errno 28] No space left on device"}""" to Refusal.FULL,
                    """{"error_message": "InputFileError", "traceback": "It is a duplicate of"}""" to Refusal.OTHER,
                    """{"error_message": "a.pdf: The following error occurred: database is locked"}""" to null,
                )
            results.forEach { (result, refusal) ->
                server.task("failure", 7, result)
                val failure =
                    assertFailsWith<ServiceException> { server.archive.save(emptyList(), Details("A"), byteArrayOf(1)) }
                assertEquals(refusal, failure.refusal, result)
            }
        }
    }

    @Test
    fun `a missing page of a proxy is not a deleted document`() = runBlocking {
        PaperlessServer().use { server ->
            val document = server.archive.load().documents.single()
            server.reply("/api/documents/7/") { FakeServer.Reply(404, "{}") }
            assertEquals(document, server.archive.delete(document))
            server.proxy("/api/documents/7/") { FakeServer.Reply(404, "nginx") }
            assertFailsWith<ServiceException> { server.archive.delete(document) }
            val failure = assertFailsWith<IOException> { server.archive.update(document) { it.copy(title = "Neu") } }
            assertTrue(failure is ServiceException)
        }
    }

    @Test
    fun `an account that can't see tasks still gets its document`() = runBlocking {
        PaperlessServer().use { server ->
            server.reply("/api/tasks/") { FakeServer.Reply(403, "no") }
            val document = server.archive.load().documents.single()
            assertEquals(document, server.archive.update(document, byteArrayOf(2)))
            val details = Details(title = "Vertrag")
            assertFailsWith<StillWorkingException> { server.archive.save(emptyList(), details, byteArrayOf(1), "key") }
            assertEquals("7", server.archive.save(emptyList(), details, byteArrayOf(1), "key").id)
            assertEquals(1, server.sent("POST", "/api/documents/post_document/").size)
        }
    }

    @Test
    fun `lists the trash and brings a document back`() = runBlocking {
        PaperlessServer().use { server ->
            server.route("/api/trash/") { request ->
                if (request.method == "POST") {
                    """{"result": "OK", "doc_ids": [7]}"""
                } else {
                    server.listing(listOf(server.letter(7, """, "deleted_at": "2026-12-20T10:00:00Z"""")))
                }
            }
            val gone = server.archive.trash().single()
            assertEquals(1_797_760_800_000, gone.deleted)
            assertEquals(listOf("Business"), gone.project)

            assertNull(server.archive.restore(gone).deleted)
            assertEquals("""{"documents":[7],"action":"restore"}""", server.sent("POST", "/api/trash/").single().text)
        }
    }

    @Test
    fun `opens the converted PDF and shares the original photo`() = runBlocking {
        PaperlessServer().use { server ->
            server.documents(
                """{"id": 7, "title": "Foto", "original_file_name": "IMG_1.jpg", "archived_file_name": "Foto.pdf"}"""
            )
            server.reply("/api/documents/7/download/") { request ->
                val isOriginal = "original=true" in request.uri
                val name = if (isOriginal) "2026-12-03%20B%C3%BCro.jpg" else "Foto.pdf"
                val disposition = "attachment; filename=\"x\"; filename*=utf-8''$name"
                FakeServer.Reply(200, if (isOriginal) "photo" else "%PDF-", mapOf("Content-Disposition" to disposition))
            }
            val document = server.archive.load().documents.single()

            assertEquals("IMG_1.pdf" to true, document.name to document.isPdf)
            assertContentEquals("%PDF-".toByteArray(), server.archive.read(document))
            assertEquals("2026-12-03 Büro.jpg", server.archive.original(document).name)
        }
    }

    @Test
    fun `asks the server for words in the text`() = runBlocking {
        PaperlessServer().use { server ->
            assertEquals(setOf("7"), server.archive.search("Kaution & Miete"))
            assertEquals(1, server.sent("GET", "/api/documents/?query=Kaution%20%26%20Miete").size)
        }
    }

    @Test
    fun `keeps a due date or an amount without a payee and a long reference`() {
        val fields = Fields(Field.entries.associateWith { it.ordinal })
        fun kept(payment: Payment) =
            fields.payment(
                Document(1, customFields = fields.ids(Field.of(payment, null)).map { FieldValue(it.key, it.value) })
            )
        val due = Payment("", null, due = LocalDate.of(2027, 1, 15))
        val long = Payment("Telekom", null, amount = Amount(5495), reference = "RG 4711 ".repeat(18).take(140))
        val receipt = Payment("", null, amount = Amount(3490))

        assertEquals(due, kept(due))
        assertEquals(receipt, kept(receipt))
        assertEquals(long, kept(long))
        assertNull(fields.payment(Document(1)))
    }
}
