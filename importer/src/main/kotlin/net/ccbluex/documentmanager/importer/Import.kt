package net.ccbluex.documentmanager.importer

import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.paperless.Field
import net.ccbluex.documentmanager.paperless.Fields
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.paperless.Upload
import net.ccbluex.documentmanager.paperless.projects
import net.ccbluex.documentmanager.scan.Page
import net.ccbluex.documentmanager.sorting.Catalog
import net.ccbluex.documentmanager.sorting.Sorting

/** @agent claude-opus-5-5 */
internal sealed interface Outcome {
    val source: Source

    /** @agent claude-opus-5-5 */
    data class Imported(
        override val source: Source,
        val document: Int,
        val project: List<String>?,
        val summary: String,
    ) : Outcome

    /** @agent claude-opus-5-5 */
    data class Skipped(override val source: Source, val document: Int) : Outcome

    /** @agent claude-opus-5-5 */
    data class Failed(override val source: Source, val reason: String) : Outcome
}

/** @agent claude-opus-5-5 */
internal class Import
private constructor(
    private val paperless: Paperless,
    private val sorting: Sorting,
    private val fields: Fields,
    private val types: Map<String, Int>,
    private val tags: MutableMap<List<String>, Int>,
    private val correspondents: MutableMap<String, Int>,
    private val projects: List<List<String>>,
) {
    private val lock = Mutex()

    suspend fun file(source: Source): Outcome =
        try {
            val existing = paperless.documentWithChecksum(source.checksum)
            if (existing != null && (existing.correspondent != null || existing.documentType != null)) {
                Outcome.Skipped(source, existing.id)
            } else {
                classify(source, existing?.id ?: upload(source))
            }
        } catch (e: IOException) {
            Outcome.Failed(source, e.message ?: e.javaClass.simpleName)
        }

    private suspend fun upload(source: Source): Int {
        val upload =
            Upload(
                title = source.file.nameWithoutExtension,
                created = null,
                correspondent = null,
                documentType = null,
                tags = source.project?.let { tags(it) }.orEmpty(),
                customFields = emptyMap(),
            )
        val task = paperless.upload(source.file.readBytes(), source.file.name, upload)
        repeat(1800) {
            val state = paperless.task(task)
            if (state != null && state.isDone) {
                if (state.isSuccess) state.documents.firstOrNull()?.let { return it }
                throw ServiceException("Paperless", null, state.result?.toString()?.take(300) ?: state.status)
            }
            delay(3.seconds)
        }
        throw ServiceException("Paperless", null, "Still processing after 90 minutes")
    }

    private suspend fun classify(source: Source, id: Int): Outcome {
        val today = LocalDate.now()
        val document = paperless.document(id)
        val catalog =
            Catalog(
                projects = if (source.project == null) projects else emptyList(),
                types = types.keys.toList(),
                correspondents = lock.withLock { correspondents.keys.toList() },
            )
        val proposal = sorting.sort(listOf(Page("${source.hint}\n\n${document.content}")), catalog, today)
        val draft = proposal.drafts.firstOrNull()
        val project = source.project ?: draft?.project
        val created = draft?.created?.takeUnless { it.isAfter(today) }
        val changes = buildJsonObject {
            draft?.title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
            created?.let { put("created", it.toString()) }
            draft?.type?.let(types::get)?.let { put("document_type", it) }
            draft?.correspondent?.let { correspondent(it) }?.let { put("correspondent", it) }
            put("tags", JsonArray(project?.let { tags(it) }.orEmpty().map(::JsonPrimitive)))
        }
        val updated = paperless.update(id, changes)
        val isPaid = (draft?.payment?.due ?: created)?.isBefore(today.minusDays(60)) == true
        val values = fields.ids(Field.of(draft?.payment, null, paid = true).filterKeys { isPaid || it != Field.PAID })
        if (values.isNotEmpty()) paperless.setFields(updated, values)
        val summary =
            listOfNotNull(
                    draft?.type,
                    draft?.correspondent,
                    updated.title,
                    created?.toString(),
                    draft?.payment?.amount?.let { "pay $it" },
                    proposal.failures.joinToString { it.message.orEmpty() }.ifEmpty { null },
                )
                .joinToString(" | ")
        return Outcome.Imported(source, id, project, summary)
    }

    private suspend fun tags(path: List<String>): List<Int> =
        lock.withLock {
            path.indices.map { level ->
                val prefix = path.take(level + 1)
                tags.getOrPut(prefix) { paperless.createTag(prefix.last(), tags[prefix.dropLast(1)]).id }
            }
        }

    private suspend fun correspondent(name: String): Int =
        lock.withLock { correspondents.getOrPut(name) { paperless.createCorrespondent(name).id } }

    companion object {
        suspend fun of(paperless: Paperless, sorting: Sorting, types: List<String>, sources: List<Source>): Import {
            val known = paperless.documentTypes().associate { it.name to it.id }
            val created = types.filterNot(known::containsKey).associateWith { paperless.createDocumentType(it).id }
            val tags = projects(paperless.tags()).associate { it.path to it.tag.id }.toMutableMap()
            val folders = sources.mapNotNull { it.project }.flatMap { path -> path.indices.map { path.take(it + 1) } }
            return Import(
                paperless = paperless,
                sorting = sorting,
                fields = Fields.of(paperless),
                types = known + created,
                tags = tags,
                correspondents = paperless.correspondents().associate { it.name to it.id }.toMutableMap(),
                projects = (tags.keys + folders).distinct().sortedBy { it.joinToString(" / ") },
            )
        }
    }
}
