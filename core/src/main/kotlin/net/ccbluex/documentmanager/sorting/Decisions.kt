package net.ccbluex.documentmanager.sorting

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.call
import net.ccbluex.documentmanager.retrofit
import okhttp3.OkHttpClient
import retrofit2.create
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** @agent claude-opus-5-5 */
public class Decisions(
    private val key: String,
    client: OkHttpClient,
    baseUrl: String = "https://generativelanguage.googleapis.com/",
    private val model: String = "gemini-decision-2",
) {
    private val api: DecisionsApi = retrofit(baseUrl, client).create()

    internal suspend fun ask(input: String, questions: Map<String, Question>): Map<String, Answer> =
        ask(JsonPrimitive(input), questions)

    internal suspend fun ask(input: JsonElement, questions: Map<String, Question>): Map<String, Answer> =
        call("Gemini") { api.decide(key, DecisionRequest(model, input, questions)).answers }
}

/** @agent claude-opus-5-5 */
internal interface DecisionsApi {
    @POST("v1beta/decisions")
    suspend fun decide(@Header("x-goog-api-key") key: String, @Body request: DecisionRequest): DecisionResponse
}

/** @agent claude-opus-5-5 */
@Serializable
internal data class DecisionRequest(val model: String, val input: JsonElement, val questions: Map<String, Question>)

/** @agent claude-opus-5-5 */
@Serializable
internal data class Question(val type: String, val instructions: String, val criteria: JsonElement? = null) {
    companion object {
        fun yesNo(instructions: String) = Question("noul", instructions)

        fun choice(instructions: String, options: Map<String, String>) =
            Question("choice", instructions, JsonObject(options.mapValues { JsonPrimitive(it.value) }))
    }
}

/** @agent claude-opus-5-5 */
@Serializable internal data class DecisionResponse(val answers: Map<String, Answer> = emptyMap())

/** @agent claude-opus-5-5 */
@Serializable
internal data class Answer(
    val noul: Double? = null,
    val choice: String? = null,
    val probabilities: Map<String, Double> = emptyMap(),
) {
    val probability: Double
        get() = choice?.let(probabilities::get) ?: 0.0
}
