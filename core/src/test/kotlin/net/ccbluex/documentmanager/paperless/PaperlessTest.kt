package net.ccbluex.documentmanager.paperless

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import okhttp3.OkHttpClient

/** @agent claude-opus-5-5 */
class PaperlessTest {
    @Test
    fun `reads every page of a list and signs each request`() = runBlocking {
        FakeServer().use { server ->
            server.route("/api/tags/") { request ->
                if ("page=1" in request.uri) {
                    """{"count": 2, "next": "${server.url}api/tags/?page=2",
                        "results": [{"id": 1, "name": "Business"}]}"""
                } else {
                    """{"count": 2, "next": null, "results": [{"id": 2, "name": "Telekom", "parent": 1}]}"""
                }
            }
            val tags = Paperless(server.url, "secret", OkHttpClient()).tags()

            assertEquals(listOf("Business", "Telekom"), tags.map { it.name })
            assertEquals(listOf("Business", "Business / Telekom"), projects(tags).map { it.label })
            assertTrue(server.requests.all { it.headers["authorization"] == "Token secret" })
            assertTrue(server.requests.all { it.headers["accept"] == "application/json; version=10" })
        }
    }

    @Test
    fun `uploads a document with its details and follows the task`() = runBlocking {
        FakeServer().use { server ->
            server.route("/api/documents/post_document/") { "\"5d1c\"" }
            server.route("/api/tasks/") {
                """{"count": 1, "results": [{"task_id": "5d1c", "status": "success", "related_document_ids": [42]}]}"""
            }
            val paperless = Paperless(server.url.removeSuffix("/"), "secret", OkHttpClient())
            val upload =
                Upload(
                    title = "Rechnung Dezember 2026",
                    created = "2026-12-03",
                    correspondent = 5,
                    documentType = 7,
                    tags = listOf(1, 2),
                    customFields = mapOf(3 to JsonPrimitive("EUR54.95")),
                )
            val task = paperless.upload(byteArrayOf(1, 2, 3), "scan.pdf", upload)
            val done = paperless.task(task)

            assertEquals("5d1c", task)
            assertEquals(listOf(42), done?.documents)
            assertEquals(true, done?.isSuccess)
            val form = server.requests.first().text
            assertTrue("name=\"title\"" in form && "Rechnung Dezember 2026" in form)
            assertEquals(2, Regex("name=\"tags\"").findAll(form).count())
            assertTrue("""{"3":"EUR54.95"}""" in form)
            assertTrue("filename=\"scan.pdf\"" in form)
        }
    }

    @Test
    fun `creates the custom fields it needs once and maps payments onto them`() = runBlocking {
        FakeServer().use { server ->
            var next = 10
            server.route("/api/custom_fields/") { request ->
                if (request.method == "POST") {
                    val name = Regex(""""name":"([^"]+)"""").find(request.text)!!.groupValues[1]
                    """{"id": ${next++}, "name": "$name", "data_type": "string"}"""
                } else {
                    """{"count": 1, "next": null, "results": [{"id": 3, "name": "amount", "data_type": "monetary"}]}"""
                }
            }
            val fields = Fields.of(Paperless(server.url, "secret", OkHttpClient()))
            val payment =
                Payment(
                    recipient = "Telekom",
                    iban = Iban.parse("DE89370400440532013000"),
                    amount = Amount(5495),
                    due = LocalDate.of(2027, 1, 15),
                )
            val values = fields.ids(Field.of(payment, Contact("Telekom", "+49 800 3301000")))

            assertEquals(Field.entries.size - 1, server.requests.count { it.method == "POST" })
            assertEquals(JsonPrimitive("EUR54.95"), values[3])
            val document = Document(1, "Rechnung", customFields = values.map { FieldValue(it.key, it.value) })
            assertEquals(payment, fields.payment(document))
            assertEquals(Contact("Telekom", "+49 800 3301000"), fields.contact(document))
            assertEquals(false, fields.isPaid(document))
            assertNull(fields.paidOn(document))
        }
    }

    @Test
    fun `keeps the day of a payment next to the paid mark`() {
        val fields = Fields(Field.entries.associateWith { it.ordinal })
        val payment = Payment("Telekom", null, amount = Amount(5495))
        val day = LocalDate.of(2027, 5, 3)
        fun document(values: Map<Field, JsonElement>) =
            Document(1, "Rechnung", customFields = fields.ids(values).map { FieldValue(it.key, it.value) })

        val paid = document(Field.of(payment, null, paid = true, paidOn = day))
        assertEquals(true to day, fields.isPaid(paid) to fields.paidOn(paid))
        val undated = document(Field.of(payment, null, paid = true))
        assertEquals(true to null, fields.isPaid(undated) to fields.paidOn(undated))
        assertTrue(Field.PAID_ON !in Field.of(payment, null, paid = false, paidOn = day))
    }
}
