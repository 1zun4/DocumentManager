package net.ccbluex.documentmanager.paperless

import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Original
import net.ccbluex.documentmanager.call
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.retrofit
import net.ccbluex.documentmanager.webAddress
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import retrofit2.create

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Paperless(address: String, token: String, client: OkHttpClient) {
    private val dialect = Dialect(token)
    private val api: Api = retrofit(baseUrl(address), client.newBuilder().addInterceptor(dialect).build()).create()

    internal val hasVersions: Boolean
        get() = dialect.hasVersions

    internal val service: String
        get() = SERVICE

    internal val stampsBulkEdits: Boolean
        get() = dialect.stampsBulkEdits

    public suspend fun tags(): List<Tag> = all(Tag::id) { api.tags(it) }

    public suspend fun correspondents(): List<Correspondent> = all(Correspondent::id) { api.correspondents(it) }

    public suspend fun documentTypes(): List<DocumentType> = all(DocumentType::id) { api.documentTypes(it) }

    public suspend fun customFields(): List<CustomField> = all(CustomField::id) { api.customFields(it) }

    public suspend fun createTag(name: String, parent: Int?): Tag = request { api.createTag(NewTag(name, parent)) }

    public suspend fun createCorrespondent(name: String): Correspondent = request {
        api.createCorrespondent(NewName(name))
    }

    public suspend fun createCustomField(name: String, dataType: String): CustomField = request {
        api.createCustomField(NewField(name, dataType))
    }

    public suspend fun createDocumentType(name: String): DocumentType = request {
        api.createDocumentType(NewName(name))
    }

    public suspend fun documentWithChecksum(checksum: String): Document? = request {
        api.documents(mapOf("checksum__iexact" to checksum, "page_size" to "1")).results.firstOrNull()
    }

    public suspend fun documents(tag: Int, excluding: Collection<Int> = emptyList()): List<Document> = request {
        val filters = buildMap {
            put("tags__id__all", tag.toString())
            if (excluding.isNotEmpty()) put("tags__id__none", excluding.joinToString(","))
            put("ordering", "-created")
            put("page_size", "100")
            put("truncate_content", "true")
        }
        api.documents(filters).results
    }

    public suspend fun document(id: Int): Document = request { api.document(id) }

    public suspend fun update(id: Int, changes: JsonObject): Document = request { api.update(id, changes) }

    public suspend fun setFields(document: Document, values: Map<Int, JsonElement?>): Document =
        update(document.id, JsonObject(mapOf("custom_fields" to fields(document.customFields, values))))

    internal fun fields(current: List<FieldValue>, values: Map<Int, JsonElement?>): JsonArray {
        val kept = current.filterNot { it.field in values.keys }.map { it.field to it.value }
        val added = values.toList().filter { (_, value) -> value != null }
        return JsonArray(
            (kept + added).map { (id, value) ->
                JsonObject(mapOf("field" to JsonPrimitive(id), "value" to (value ?: JsonNull)))
            }
        )
    }

    public suspend fun suggestions(id: Int): Suggestions = request { api.suggestions(id) }

    public suspend fun file(id: Int, original: Boolean = false, version: Int? = null): Original = request {
        val response = api.download(id, original.takeIf { it }, version)
        if (!response.isSuccessful) throw HttpException(response)
        val body = response.body()
        val name = response.headers()["Content-Disposition"]?.let(::fileName)
        if (body == null || name == null) {
            body?.close()
            throw ServiceException(SERVICE, null, "Unexpected answer instead of a file")
        }
        Original(name, withContext(Dispatchers.IO) { body.use { it.bytes() } })
    }

    private fun fileName(disposition: String): String {
        val encoded = disposition.substringAfter("filename*=utf-8''", "").substringBefore(';')
        val plain = disposition.substringAfter("filename=\"", "").substringBefore('"')
        return encoded.ifBlank { null }?.let { URLDecoder.decode(it, "UTF-8") } ?: plain
    }

    public suspend fun upload(pdf: ByteArray, fileName: String, upload: Upload): String =
        upload(pdf.toRequestBody(PDF), fileName, upload)

    internal suspend fun upload(pdf: RequestBody, fileName: String, upload: Upload): String = request {
        val parts = buildList {
            add(part(fileName, pdf))
            add(MultipartBody.Part.createFormData("title", upload.title))
            upload.created?.let { add(MultipartBody.Part.createFormData("created", it)) }
            upload.correspondent?.let { add(MultipartBody.Part.createFormData("correspondent", it.toString())) }
            upload.documentType?.let { add(MultipartBody.Part.createFormData("document_type", it.toString())) }
            upload.storagePath?.let { add(MultipartBody.Part.createFormData("storage_path", it.toString())) }
            upload.tags.forEach { add(MultipartBody.Part.createFormData("tags", it.toString())) }
            if (upload.customFields.isNotEmpty()) {
                val fields = JsonObject(upload.customFields.mapKeys { it.key.toString() })
                add(MultipartBody.Part.createFormData("custom_fields", fields.toString()))
            }
        }
        api.upload(parts)
    }

    internal suspend fun addVersion(id: Int, fileName: String, pdf: RequestBody): String = request {
        api.addVersion(id, part(fileName, pdf))
    }

    internal suspend fun checksums(id: Int, version: Int): Set<String> = request {
        api.checksums(id, version).run { setOfNotNull(original, archive) }
    }

    internal suspend fun deleteVersion(id: Int, version: Int): Unit = request {
        val response = api.deleteVersion(id, version)
        if (!response.isSuccessful) throw HttpException(response)
    }

    public suspend fun addNote(id: Int, note: String): List<Note> = request { api.addNote(id, NewNote(note)) }

    public suspend fun task(id: String): Task? = request {
        val answer = api.tasks(id)
        val tasks =
            if (answer is JsonArray) {
                json.decodeFromJsonElement(ListSerializer(Task.serializer()), answer)
            } else {
                json.decodeFromJsonElement(Listing.serializer(Task.serializer()), answer).results
            }
        tasks.firstOrNull { it.id == id }
    }

    internal suspend fun progress(id: String): Task? =
        try {
            task(id)
        } catch (e: ServiceException) {
            if (e.refusal == null) throw e
            null
        }

    public suspend fun documents(): List<Document> = documents(emptyMap())

    public suspend fun documents(ids: List<Int>): List<Document> =
        ids.chunked(200).flatMap { documents(mapOf("id__in" to it.joinToString(","))) }

    public suspend fun stamps(): List<Document> = documents(mapOf("fields" to "id,modified", "page_size" to "10000"))

    private suspend fun documents(filters: Map<String, String>): List<Document> =
        all(Document::id) { page ->
            api.documents(
                mapOf(
                    "page" to page.toString(),
                    "page_size" to "1000",
                    "ordering" to "id",
                    "fields" to
                        "id,title,created,correspondent,document_type,tags,custom_fields,page_count," +
                            "original_file_name,archived_file_name,added,modified,versions",
                ) + filters
            )
        }

    public suspend fun search(query: String): List<Int> =
        all(Document::id) { page ->
                api.documents(
                    mapOf("query" to query, "page" to page.toString(), "page_size" to "1000", "fields" to "id")
                )
            }
            .map { it.id }

    public suspend fun delete(id: Int): Unit = request {
        val response = api.delete(id)
        if (!response.isSuccessful) throw HttpException(response)
        if (response.code() != 204) throw ServiceException(SERVICE, null, "Unexpected answer")
    }

    public suspend fun trash(): List<Document> = all(Document::id) { api.trashed(it) }

    public suspend fun restore(id: Int): Unit = request { api.trash(TrashAction(listOf(id), "restore")) }

    private fun part(fileName: String, pdf: RequestBody): MultipartBody.Part =
        MultipartBody.Part.createFormData("document", fileName, pdf)

    private suspend fun <T> all(id: (T) -> Int, page: suspend (Int) -> Listing<T>): List<T> = request {
        val found = linkedMapOf<Int, T>()
        repeat(2) {
            if (collect(found, id, page) <= found.size) return@request found.values.toList()
        }
        found.values.toList()
    }

    private suspend fun <T> collect(found: MutableMap<Int, T>, id: (T) -> Int, page: suspend (Int) -> Listing<T>): Int {
        var number = 1
        var listing = page(number)
        listing.results.associateByTo(found, id)
        while (listing.next != null) {
            listing =
                try {
                    page(++number)
                } catch (e: HttpException) {
                    if (e.code() == 404) break else throw e
                }
            listing.results.associateByTo(found, id)
        }
        return listing.count
    }

    private suspend fun <T> request(block: suspend () -> T): T =
        call(SERVICE, ::refusal) {
            try {
                block()
            } catch (e: HttpException) {
                if (e.code() == 404 && !e.isFromPaperless) throw ServiceException(SERVICE, null, "Nothing here", e)
                throw e
            }
        }

    private fun refusal(e: HttpException): Refusal? =
        address(e) ?: Refusal.of(e.code()).takeUnless { it == Refusal.NOT_ALLOWED && !e.isFromPaperless }

    private val HttpException.isFromPaperless: Boolean
        get() = response()?.headers()?.get("X-Version") != null

    public companion object {
        private const val SERVICE = "Paperless"
        internal val PDF = "application/pdf".toMediaType()

        public suspend fun signIn(address: String, username: String, password: String, client: OkHttpClient): String =
            call(SERVICE, ::address) {
                try {
                    retrofit(baseUrl(address), client).create<Api>().token(username, password).token
                } catch (e: HttpException) {
                    if (e.code() != 400 || address(e) != null) throw e
                    throw ServiceException(SERVICE, 401, "Wrong user name or password", e)
                }
            }

        private fun address(e: HttpException): Refusal? {
            val isPage = e.response()?.headers()?.get("Content-Type").orEmpty().startsWith("text/html")
            return Refusal.ADDRESS.takeIf { e.code() == 400 && isPage }
        }

        public fun baseUrl(address: String): String = webAddress(address).toString()
    }
}
