package net.ccbluex.documentmanager

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

internal val json: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

/** @agent claude-opus-5-5 */
internal fun retrofit(baseUrl: String, client: OkHttpClient): Retrofit =
    Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal suspend fun <T> call(
    service: String,
    refusal: (HttpException) -> Refusal? = { null },
    block: suspend () -> T,
): T =
    try {
        block()
    } catch (e: ServiceException) {
        throw e
    } catch (e: HttpException) {
        val body = e.response()?.errorBody()?.string().orEmpty().take(400)
        throw ServiceException(service, e.code(), body.ifBlank { e.message() }, e, refusal(e))
    } catch (e: IOException) {
        throw ServiceException(service, null, e.message ?: e.javaClass.simpleName, e)
    } catch (e: SerializationException) {
        throw ServiceException(service, null, "Unexpected answer", e)
    } catch (e: KotlinNullPointerException) {
        throw ServiceException(service, null, "Empty answer", e)
    }
