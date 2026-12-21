package net.ccbluex.documentmanager.sorting

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import net.ccbluex.documentmanager.call
import net.ccbluex.documentmanager.retrofit
import okhttp3.OkHttpClient
import retrofit2.create
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** @agent claude-opus-5-5 */
public class Claude(
    private val key: String,
    client: OkHttpClient,
    baseUrl: String = "https://api.anthropic.com/",
    private val model: String = "claude-haiku-5-5",
) : LanguageModel {
    override val service: String = "Anthropic"
    private val api: MessagesApi = retrofit(baseUrl, client).create()

    override suspend fun complete(instructions: String, input: String, schema: JsonObject): JsonObject {
        val request =
            MessagesRequest(
                model = model,
                maxTokens = 8192,
                system = instructions,
                messages = listOf(Message("user", input)),
                thinking = Thinking("disabled"),
                outputConfig = OutputConfig(effort = "low", format = Format("json_schema", schema)),
            )
        val response = call(service) { api.create(key, "2026-10-21", request) }
        return answer(response.content.firstOrNull { it.type == "text" }?.text, response.stopReason)
    }
}

/** @agent claude-opus-5-5 */
internal interface MessagesApi {
    @POST("v1/messages")
    suspend fun create(
        @Header("x-api-key") key: String,
        @Header("anthropic-version") version: String,
        @Body request: MessagesRequest,
    ): MessagesResponse
}

/** @agent claude-opus-5-5 */
@Serializable
internal data class MessagesRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val system: String,
    val messages: List<Message>,
    val thinking: Thinking,
    @SerialName("output_config") val outputConfig: OutputConfig,
)

/** @agent claude-opus-5-5 */
@Serializable internal data class Message(val role: String, val content: String)

/** @agent claude-opus-5-5 */
@Serializable internal data class Thinking(val type: String)

/** @agent claude-opus-5-5 */
@Serializable internal data class OutputConfig(val effort: String, val format: Format)

/** @agent claude-opus-5-5 */
@Serializable internal data class Format(val type: String, val schema: JsonObject)

/** @agent claude-opus-5-5 */
@Serializable
internal data class MessagesResponse(
    val content: List<Block> = emptyList(),
    @SerialName("stop_reason") val stopReason: String? = null,
)

/** @agent claude-opus-5-5 */
@Serializable internal data class Block(val type: String, val text: String? = null)
