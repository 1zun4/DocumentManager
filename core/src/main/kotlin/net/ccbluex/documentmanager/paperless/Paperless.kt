package net.ccbluex.documentmanager.paperless

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.call
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.retrofit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import retrofit2.create

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Paperless(address: String, token: String, client: OkHttpClient) {
    private val api: Api =
        retrofit(
                baseUrl(address),
                client
                    .newBuilder()
                    .addInterceptor { chain ->
                        chain.proceed(
                            chain
                                .request()
                                .newBuilder()
                                .header("Authorization", "Token $token")
                                .header("Accept", "application/json; version=10")
                                .build()
                        )
                    }
                    .build(),
            )
            .create()

    public suspend fun tags(): List<Tag> = all { api.tags(it) }

    public suspend fun correspondents(): List<Correspondent> = all { api.correspondents(it) }

    public suspend fun documentTypes(): List<DocumentType> = all { api.documentTypes(it) }

    public suspend fun customFields(): List<CustomField> = all { api.customFields(it) }

    public suspend fun createTag(name: String, parent: Int?): Tag =
        call(SERVICE) { api.createTag(NewTag(name, parent)) }

    public suspend fun createCorrespondent(name: String): Correspondent =
        call(SERVICE) { api.createCorrespondent(NewName(name)) }

    public suspend fun createCustomField(name: String, dataType: String): CustomField =
        call(SERVICE) { api.createCustomField(NewField(name, dataType)) }

    public suspend fun createDocumentType(name: String): DocumentType =
        call(SERVICE) { api.createDocumentType(NewName(name)) }

    public suspend fun documentWithChecksum(checksum: String): Document? =
        call(SERVICE) {
            api.documents(mapOf("checksum__iexact" to checksum, "page_size" to "1")).results.firstOrNull()
        }

    public suspend fun documents(tag: Int, excluding: Collection<Int> = emptyList()): List<Document> =
        call(SERVICE) {
            val filters = buildMap {
                put("tags__id__all", tag.toString())
                if (excluding.isNotEmpty()) put("tags__id__none", excluding.joinToString(","))
                put("ordering", "-created")
                put("page_size", "100")
                put("truncate_content", "true")
            }
            api.documents(filters).results
        }

    public suspend fun document(id: Int): Document = call(SERVICE) { api.document(id) }

    public suspend fun update(id: Int, changes: JsonObject): Document = call(SERVICE) { api.update(id, changes) }

    public suspend fun setFields(document: Document, values: Map<Int, JsonElement?>): Document {
        val kept = document.customFields.filterNot { it.field in values.keys }
        val added = values.mapNotNull { (id, value) -> value?.let { FieldValue(id, it) } }
        val fields = json.encodeToJsonElement(ListSerializer(FieldValue.serializer()), kept + added)
        return update(document.id, JsonObject(mapOf("custom_fields" to fields)))
    }

    public suspend fun suggestions(id: Int): Suggestions = call(SERVICE) { api.suggestions(id) }

    public suspend fun download(id: Int, target: File): Unit =
        call(SERVICE) {
            val body = api.download(id)
            withContext(Dispatchers.IO) {
                val part = File(target.path + ".part")
                body.use { response -> part.outputStream().use { response.byteStream().copyTo(it) } }
                check(part.renameTo(target)) { "Could not move the download into place" }
            }
        }

    public suspend fun upload(pdf: ByteArray, fileName: String, upload: Upload): String =
        call(SERVICE) {
            val parts = buildList {
                add(
                    MultipartBody.Part.createFormData(
                        "document",
                        fileName,
                        pdf.toRequestBody("application/pdf".toMediaType()),
                    )
                )
                add(MultipartBody.Part.createFormData("title", upload.title))
                upload.created?.let { add(MultipartBody.Part.createFormData("created", it)) }
                upload.correspondent?.let { add(MultipartBody.Part.createFormData("correspondent", it.toString())) }
                upload.documentType?.let { add(MultipartBody.Part.createFormData("document_type", it.toString())) }
                upload.tags.forEach { add(MultipartBody.Part.createFormData("tags", it.toString())) }
                if (upload.customFields.isNotEmpty()) {
                    val fields = JsonObject(upload.customFields.mapKeys { it.key.toString() })
                    add(MultipartBody.Part.createFormData("custom_fields", fields.toString()))
                }
            }
            api.upload(parts)
        }

    public suspend fun task(id: String): Task? = call(SERVICE) { api.tasks(id).results.firstOrNull { it.id == id } }

    public suspend fun documents(): List<Document> = all { page ->
        api.documents(
            mapOf(
                "page" to page.toString(),
                "page_size" to "100",
                "ordering" to "-created",
                "truncate_content" to "true",
                "fields" to
                    "id,title,created,correspondent,document_type,tags,custom_fields,page_count," +
                        "original_file_name,added,modified",
            )
        )
    }

    public suspend fun search(query: String): List<Int> =
        call(SERVICE) {
            api.documents(mapOf("query" to query, "page_size" to "100", "fields" to "id")).results.map { it.id }
        }

    public suspend fun bytes(id: Int): ByteArray =
        call(SERVICE) {
            val body = api.download(id)
            withContext(Dispatchers.IO) { body.use { it.bytes() } }
        }

    public suspend fun delete(id: Int): Unit =
        call(SERVICE) {
            val response = api.delete(id)
            if (!response.isSuccessful) throw HttpException(response)
        }

    public suspend fun trash(): List<Document> = all { api.trashed(it) }

    public suspend fun restore(id: Int): Unit =
        call(SERVICE) {
            val response = api.trash(TrashAction(listOf(id), "restore"))
            if (!response.isSuccessful) throw HttpException(response)
        }

    public suspend fun finish(task: String): Int? {
        repeat(90) {
            val state = task(task)
            if (state != null && state.isDone) {
                if (!state.isSuccess) throw ServiceException(SERVICE, 422, state.result?.toString() ?: state.status)
                return state.documents.firstOrNull()
            }
            delay(2000)
        }
        return null
    }

    private suspend fun <T> all(page: suspend (Int) -> Listing<T>): List<T> =
        call(SERVICE) {
            buildList {
                var number = 1
                do {
                    val listing = page(number++)
                    addAll(listing.results)
                } while (listing.next != null)
            }
        }

    public companion object {
        private const val SERVICE = "Paperless"

        public suspend fun signIn(address: String, username: String, password: String, client: OkHttpClient): String =
            call(SERVICE) { retrofit(baseUrl(address), client).create<Api>().token(username, password).token }

        public fun baseUrl(address: String): String {
            val trimmed = address.trim().trimEnd('/')
            val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
            return "$withScheme/"
        }
    }
}
