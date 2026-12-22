package net.ccbluex.documentmanager.archive

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.json

/** @agent claude-opus-5-5 */
@Serializable internal data class Trashed(val path: String, val details: Details = Details(), val deleted: Long = 0)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
internal data class Index(
    val documents: Map<String, Details> = emptyMap(),
    val headings: Map<String, String> = emptyMap(),
    val trash: Map<String, Trashed> = emptyMap(),
) {
    fun missingIn(filed: Map<String, Filed>, files: Map<String, Entry>): Map<String, Filed> {
        val described = filed.values.map { it.path }.toSet()
        val all =
            documents.map { (path, details) -> Filed(path, details = details) } +
                trash.map { (path, trashed) -> Filed(path, 0, trashed.details, trashed.deleted, trashed.path) }
        return all.filter { entry ->
                val taken = filed[derivedKey(entry.path)]
                entry.path !in described && (taken == null || entry.path in files && taken.from != entry.path)
            }
            .associate { derivedKey(it.path, filed.keys) to it.copy(size = files[it.path]?.size ?: 0) }
    }

    companion object {
        const val NAME: String = ".document-manager.json"

        private val format = Json(json) { prettyPrint = true }

        fun parse(text: String): Index = format.decodeFromString(serializer(), text)
    }
}
