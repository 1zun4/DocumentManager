package net.ccbluex.documentmanager.paperless

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.archive.Archive
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document as Item
import net.ccbluex.documentmanager.date

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class PaperlessArchive(private val paperless: Paperless, override val name: String) : Archive {
    private val lock = Mutex()
    private var tags: List<Tag> = emptyList()
    private var types: List<DocumentType> = emptyList()
    private var correspondents: List<Correspondent> = emptyList()
    private var fields: Fields = Fields(emptyMap())

    override val canGroup: Boolean
        get() = false

    override suspend fun load(known: Contents?): Contents = coroutineScope {
        val tags = async { paperless.tags() }
        val types = async { paperless.documentTypes() }
        val correspondents = async { paperless.correspondents() }
        val custom = async { paperless.customFields() }
        val documents = paperless.documents()
        lock.withLock {
            this@PaperlessArchive.tags = tags.await()
            this@PaperlessArchive.types = types.await()
            this@PaperlessArchive.correspondents = correspondents.await()
            fields = Fields.of(custom.await())
        }
        val paths = paths()
        Contents(documents.map { item(it, paths) }, folders = paths.values.toList())
    }

    override suspend fun read(document: Item): ByteArray = paperless.bytes(document.id.toInt())

    override suspend fun save(project: List<String>, details: Details, pdf: ByteArray, key: String): Item =
        lock.withLock {
            val fields = Fields.of(paperless).also { fields = it }
            val upload =
                Upload(
                    title = details.title.ifBlank { details.fileName(LocalDate.now()).removeSuffix(".pdf") },
                    created = details.created?.toString(),
                    correspondent = details.correspondent?.let { correspondent(it) },
                    documentType = details.type?.let { type(it) },
                    tags = tags(project),
                    customFields = fields.ids(values(details)),
                )
            val task = paperless.upload(pdf, details.fileName(LocalDate.now()), upload)
            val id = paperless.finish(task)
            if (id == null) {
                Item("task:$task", details.fileName(LocalDate.now()), project, details)
            } else {
                item(paperless.document(id), paths())
            }
        }

    override suspend fun update(document: Item, pdf: ByteArray?, change: (Details) -> Details): Item {
        val details = change(document.details)
        if (pdf != null) {
            val saved = save(document.project, details, pdf, UUID.randomUUID().toString())
            delete(document)
            return saved
        }
        return lock.withLock {
            val id = document.id.toInt()
            val changes =
                buildMap<String, JsonElement> {
                    put("title", JsonPrimitive(details.title.ifBlank { document.title }))
                    details.created?.let { put("created", JsonPrimitive(it.toString())) }
                    put("correspondent", details.correspondent?.let { JsonPrimitive(correspondent(it)) } ?: JsonNull)
                    put("document_type", details.type?.let { JsonPrimitive(type(it)) } ?: JsonNull)
                }
            val updated = paperless.update(id, JsonObject(changes))
            val fields = Fields.of(paperless).also { fields = it }
            val values = values(details)
            val cleared = Field.entries.filterNot { it in values }.mapNotNull { fields.id(it) }
            item(paperless.setFields(updated, fields.ids(values) + cleared.associateWith { null }), paths())
        }
    }

    override suspend fun move(document: Item, project: List<String>): Item = lock.withLock {
        val current = paperless.document(document.id.toInt())
        val paths = paths()
        val old = paths.filterValues { path -> document.project.take(path.size) == path }.keys
        val ids = (current.tags - old) + tags(project)
        val changes = JsonObject(mapOf("tags" to JsonArray(ids.distinct().map(::JsonPrimitive))))
        item(paperless.update(current.id, changes), paths())
    }

    override suspend fun delete(document: Item): Item {
        paperless.delete(document.id.toInt())
        return document
    }

    override suspend fun trash(): List<Item> {
        val paths = paths()
        return paperless.trash().map { item(it, paths).copy(deleted = instant(it.deletedAt)) }
    }

    override suspend fun restore(document: Item): Item {
        paperless.restore(document.id.toInt())
        return document
    }

    override suspend fun group(project: List<String>, heading: String?): Unit = Unit

    override suspend fun search(query: String, contents: Contents): List<Item> =
        paperless.search(query).mapNotNull { contents.document(it.toString()) }

    private fun values(details: Details): Map<Field, JsonElement> =
        Field.of(
            payment = details.payment,
            contact = details.contact,
            paid = details.isPaid,
            reminder = details.reminder,
            paidOn = details.paidOn,
        )

    private fun paths(): Map<Int, List<String>> = projects(tags).associate { it.tag.id to it.path }

    private fun item(document: Document, paths: Map<Int, List<String>>): Item {
        val project = document.tags.mapNotNull { paths[it] }.maxByOrNull { it.size }.orEmpty()
        return Item(
            id = document.id.toString(),
            name = document.originalFileName ?: "${document.title}.pdf",
            project = project,
            details =
                Details(
                    title = document.title,
                    created = document.created?.take(10)?.let(::date),
                    correspondent = correspondents.firstOrNull { it.id == document.correspondent }?.name,
                    type = types.firstOrNull { it.id == document.documentType }?.name,
                    payment = fields.payment(document),
                    contact = fields.contact(document),
                    isPaid = fields.isPaid(document),
                    paidOn = fields.paidOn(document),
                    reminder = fields.reminder(document),
                    added = instant(document.added),
                ),
            modified = instant(document.modified) ?: instant(document.added) ?: 0,
        )
    }

    private suspend fun tags(project: List<String>): List<Int> {
        var parent: Int? = null
        return project.map { name ->
            val tag =
                tags.firstOrNull { it.name.equals(name, ignoreCase = true) && it.parent == parent }
                    ?: paperless.createTag(name, parent).also { tags = tags + it }
            parent = tag.id
            tag.id
        }
    }

    private suspend fun correspondent(name: String): Int =
        (correspondents.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: paperless.createCorrespondent(name).also { correspondents = correspondents + it })
            .id

    private suspend fun type(name: String): Int =
        (types.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: paperless.createDocumentType(name).also { types = types + it })
            .id

    private fun instant(text: String?): Long? =
        try {
            text?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        } catch (_: DateTimeParseException) {
            null
        }
}
