package net.ccbluex.documentmanager.paperless

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.QueryMap
import retrofit2.http.Streaming

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable internal data class Listing<T>(val count: Int = 0, val next: String? = null, val results: List<T>)

/** @agent claude-opus-5-5 */
@Serializable internal data class NewTag(val name: String, val parent: Int? = null)

/** @agent claude-opus-5-5 */
@Serializable internal data class NewName(val name: String)

/** @agent claude-opus-5-5 */
@Serializable internal data class NewField(val name: String, @SerialName("data_type") val dataType: String)

/** @agent claude-opus-5-5 */
@Serializable internal data class Token(val token: String)

/** @agent claude-opus-5-5 */
@Serializable internal data class TrashAction(val documents: List<Int>, val action: String)

/** @agent claude-opus-5-6 */
@Serializable internal data class TrashResult(val result: String)

/** @agent claude-opus-5-6 */
@Serializable internal data class NewNote(val note: String)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal interface Api {
    @FormUrlEncoded
    @POST("api/token/")
    suspend fun token(@Field("username") username: String, @Field("password") password: String): Token

    @GET("api/tags/") suspend fun tags(@Query("page") page: Int, @Query("page_size") size: Int = 1000): Listing<Tag>

    @POST("api/tags/") suspend fun createTag(@Body tag: NewTag): Tag

    @GET("api/correspondents/")
    suspend fun correspondents(@Query("page") page: Int, @Query("page_size") size: Int = 1000): Listing<Correspondent>

    @POST("api/correspondents/") suspend fun createCorrespondent(@Body correspondent: NewName): Correspondent

    @GET("api/document_types/")
    suspend fun documentTypes(@Query("page") page: Int, @Query("page_size") size: Int = 1000): Listing<DocumentType>

    @POST("api/document_types/") suspend fun createDocumentType(@Body type: NewName): DocumentType

    @GET("api/custom_fields/")
    suspend fun customFields(@Query("page") page: Int, @Query("page_size") size: Int = 1000): Listing<CustomField>

    @POST("api/custom_fields/") suspend fun createCustomField(@Body field: NewField): CustomField

    @GET("api/documents/") suspend fun documents(@QueryMap filters: Map<String, String>): Listing<Document>

    @GET("api/documents/{id}/")
    suspend fun document(@Path("id") id: Int, @Query("full_perms") permissions: Boolean = true): Document

    @PATCH("api/documents/{id}/") suspend fun update(@Path("id") id: Int, @Body changes: JsonObject): Document

    @GET("api/documents/{id}/suggestions/") suspend fun suggestions(@Path("id") id: Int): Suggestions

    @Streaming
    @GET("api/documents/{id}/download/")
    suspend fun download(
        @Path("id") id: Int,
        @Query("original") original: Boolean?,
        @Query("version") version: Int?,
    ): Response<ResponseBody>

    @GET("api/documents/{id}/metadata/")
    suspend fun checksums(@Path("id") id: Int, @Query("version") version: Int): Checksums

    @Multipart @POST("api/documents/post_document/") suspend fun upload(@Part parts: List<MultipartBody.Part>): String

    @Multipart
    @POST("api/documents/{id}/update_version/")
    suspend fun addVersion(@Path("id") id: Int, @Part document: MultipartBody.Part): String

    @DELETE("api/documents/{id}/versions/{version}/")
    suspend fun deleteVersion(@Path("id") id: Int, @Path("version") version: Int): Response<Unit>

    @POST("api/documents/{id}/notes/") suspend fun addNote(@Path("id") id: Int, @Body note: NewNote): List<Note>

    @GET("api/tasks/") suspend fun tasks(@Query("task_id") id: String): JsonElement

    @DELETE("api/documents/{id}/") suspend fun delete(@Path("id") id: Int): Response<Unit>

    @GET("api/trash/")
    suspend fun trashed(@Query("page") page: Int, @Query("page_size") size: Int = 1000): Listing<Document>

    @POST("api/trash/") suspend fun trash(@Body action: TrashAction): TrashResult
}
