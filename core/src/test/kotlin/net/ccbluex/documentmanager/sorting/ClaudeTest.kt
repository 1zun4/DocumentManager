package net.ccbluex.documentmanager.sorting

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.ServiceException
import okhttp3.OkHttpClient

/** @agent claude-opus-5-5 */
class ClaudeTest {
    private val schema = Json.parseToJsonElement("""{"type": "object"}""").jsonObject

    @Test
    fun `asks for json matching the schema and reads the text block`() = runBlocking {
        FakeServer().use { server ->
            server.route("/v1/messages") {
                """{"content": [{"type": "text", "text": "{\"documents\": []}"}], "stop_reason": "end_turn"}"""
            }
            val answer = Claude("anthropic-key", OkHttpClient(), server.url).complete("Name it.", "Page 1", schema)

            assertEquals(JsonObject(mapOf("documents" to Json.parseToJsonElement("[]"))), answer)
            val request = server.requests.single()
            assertEquals("anthropic-key", request.headers["x-api-key"])
            assertEquals("2026-10-21", request.headers["anthropic-version"])
            val body = Json.parseToJsonElement(request.text).jsonObject
            assertEquals("claude-haiku-5-5", body["model"]?.jsonPrimitive?.content)
            assertEquals("disabled", body["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
            val config = body["output_config"]?.jsonObject
            assertEquals("json_schema", config?.get("format")?.jsonObject?.get("type")?.jsonPrimitive?.content)
            assertEquals(
                "Page 1",
                body["messages"]?.jsonArray?.single()?.jsonObject?.get("content")?.jsonPrimitive?.content,
            )
        }
    }

    @Test
    fun `reports an empty account as out of credit`() {
        FakeServer().use { server ->
            server.route("/v1/messages", status = 400) {
                """{"type": "error",
                    "error": {"type": "invalid_request_error", "message": "Your credit balance is too low"}}"""
            }
            val error =
                assertFailsWith<ServiceException> {
                    runBlocking { Claude("key", OkHttpClient(), server.url).complete("", "", schema) }
                }
            assertTrue(error.isOutOfCredit)
            assertEquals("Anthropic", error.service)
        }
    }
}
