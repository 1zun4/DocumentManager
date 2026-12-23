package net.ccbluex.documentmanager.paperless

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import net.ccbluex.documentmanager.Refusal

/** @agent claude-opus-5-5 */
@Serializable
public data class Tag(
    val id: Int,
    val name: String,
    val parent: Int? = null,
    val color: String? = null,
    @SerialName("is_inbox_tag") val isInboxTag: Boolean = false,
    @SerialName("document_count") val documentCount: Int = 0,
)

/** @agent claude-opus-5-5 */
@Serializable public data class Correspondent(val id: Int, val name: String)

/** @agent claude-opus-5-5 */
@Serializable public data class DocumentType(val id: Int, val name: String)

/** @agent claude-opus-5-5 */
@Serializable
public data class CustomField(val id: Int, val name: String, @SerialName("data_type") val dataType: String)

/** @agent claude-opus-5-5 */
@Serializable public data class FieldValue(val field: Int, val value: JsonElement? = null)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
public data class Document(
    val id: Int,
    val title: String = "",
    val created: String? = null,
    val correspondent: Int? = null,
    @SerialName("document_type") val documentType: Int? = null,
    val tags: List<Int> = emptyList(),
    @SerialName("custom_fields") val customFields: List<FieldValue> = emptyList(),
    @SerialName("page_count") val pageCount: Int? = null,
    val content: String = "",
    @SerialName("original_file_name") val originalFileName: String? = null,
    @SerialName("archived_file_name") val archivedFileName: String? = null,
    val added: String? = null,
    val modified: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("storage_path") val storagePath: Int? = null,
    @SerialName("archive_serial_number") val archiveNumber: Long? = null,
    val owner: Int? = null,
    val permissions: JsonObject? = null,
    val notes: List<Note> = emptyList(),
    val versions: List<FileVersion> = emptyList(),
    @SerialName("root_document") val root: Int? = null,
)

/** @agent claude-opus-5-6 */
@Serializable public data class FileVersion(val id: Int, val checksum: String? = null, val added: String? = null)

/** @agent claude-opus-5-6 */
@Serializable
internal data class Checksums(
    @SerialName("original_checksum") val original: String? = null,
    @SerialName("archive_checksum") val archive: String? = null,
)

/** @agent claude-opus-5-6 */
@Serializable public data class Note(val note: String, val created: String = "")

/** @agent claude-opus-5-5 */
@Serializable
public data class Suggestions(
    val correspondents: List<Int> = emptyList(),
    val tags: List<Int> = emptyList(),
    @SerialName("document_types") val documentTypes: List<Int> = emptyList(),
    val dates: List<String> = emptyList(),
)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class Task(
    @SerialName("task_id") val id: String,
    val status: String,
    @SerialName("related_document_ids") private val related: List<Int> = emptyList(),
    @SerialName("related_document") private val document: Int? = null,
    @SerialName("result_data") @JsonNames("result") val result: JsonElement? = null,
) {
    public val documents: List<Int>
        get() = related.ifEmpty { listOfNotNull(document) }

    public val isDone: Boolean
        get() = status.lowercase() in setOf("success", "failure", "revoked")

    public val isSuccess: Boolean
        get() = status.equals("success", ignoreCase = true)

    internal val problem: String
        get() {
            val duplicate = (result as? JsonObject)?.get("duplicate_of")
            if (duplicate != null) return "It is a duplicate of #$duplicate"
            val reason = (result as? JsonObject)?.let { it["error_message"] ?: it["reason"] } ?: result
            return (reason as? JsonPrimitive)?.contentOrNull ?: status
        }

    internal val duplicate: Int?
        get() = Regex("""It is a duplicate of .*#(\d+)""").find(problem)?.groupValues?.get(1)?.toIntOrNull()

    internal val refusal: Refusal?
        get() =
            when {
                "It is a duplicate of" in problem -> Refusal.DUPLICATE
                "No space left" in problem -> Refusal.FULL
                "database is locked" in problem -> null
                else -> Refusal.OTHER
            }
}

/** @agent claude-opus-5-5 */
@Serializable
public data class Upload(
    val title: String,
    val created: String?,
    val correspondent: Int?,
    val documentType: Int?,
    val tags: List<Int>,
    val customFields: Map<Int, JsonElement>,
    val storagePath: Int? = null,
)
