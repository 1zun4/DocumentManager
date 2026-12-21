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
public class OpenAiCompatible(
    override val service: String,
    baseUrl: String,
    private val key: String,
    private val model: String,
    client: OkHttpClient,
) : LanguageModel {
    private val api: ChatApi = retrofit(baseUrl, client).create()

    override suspend fun complete(instructions: String, input: String, schema: JsonObject): JsonObject {
        val request =
            ChatRequest(
                model = model,
                messages = listOf(Message("system", instructions), Message("user", input)),
                responseFormat =
                    ResponseFormat("json_schema", NamedSchema("documents", strict = true, schema = schema)),
            )
        val response = call(service) { api.complete("Bearer $key", request) }
        val choice = response.choices.firstOrNull()
        return answer(choice?.message?.content, choice?.message?.refusal ?: choice?.finishReason)
    }

    public companion object {
        public fun openAi(key: String, client: OkHttpClient): OpenAiCompatible =
            OpenAiCompatible("OpenAI", "https://api.openai.com/v1/", key, "gpt-6-luna", client)

        public fun gemini(key: String, client: OkHttpClient): OpenAiCompatible =
            OpenAiCompatible(
                "Gemini",
                "https://generativelanguage.googleapis.com/v1beta/openai/",
                key,
                "gemini-3.5-flash-lite",
                client,
            )
    }
}

/** @agent claude-opus-5-5 */
internal interface ChatApi {
    @POST("chat/completions")
    suspend fun complete(@Header("Authorization") authorization: String, @Body request: ChatRequest): ChatResponse
}

/** @agent claude-opus-5-5 */
@Serializable
internal data class ChatRequest(
    val model: String,
    val messages: List<Message>,
    @SerialName("response_format") val responseFormat: ResponseFormat,
)

/** @agent claude-opus-5-5 */
@Serializable internal data class ResponseFormat(val type: String, @SerialName("json_schema") val schema: NamedSchema)

/** @agent claude-opus-5-5 */
@Serializable internal data class NamedSchema(val name: String, val strict: Boolean, val schema: JsonObject)

/** @agent claude-opus-5-5 */
@Serializable internal data class ChatResponse(val choices: List<ChatChoice> = emptyList())

/** @agent claude-opus-5-5 */
@Serializable
internal data class ChatChoice(
    val message: ChatMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

/** @agent claude-opus-5-5 */
@Serializable internal data class ChatMessage(val content: String? = null, val refusal: String? = null)
