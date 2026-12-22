package net.ccbluex.documentmanager.paperless

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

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
    val added: String? = null,
    val modified: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

/** @agent claude-opus-5-5 */
@Serializable
public data class Suggestions(
    val correspondents: List<Int> = emptyList(),
    val tags: List<Int> = emptyList(),
    @SerialName("document_types") val documentTypes: List<Int> = emptyList(),
    val dates: List<String> = emptyList(),
)

/** @agent claude-opus-5-5 */
@Serializable
public data class Task(
    @SerialName("task_id") val id: String,
    val status: String,
    @SerialName("related_document_ids") val documents: List<Int> = emptyList(),
    @SerialName("result_data") val result: JsonElement? = null,
) {
    public val isDone: Boolean
        get() = status == "success" || status == "failure" || status == "revoked"

    public val isSuccess: Boolean
        get() = status == "success"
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
)
