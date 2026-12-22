package net.ccbluex.documentmanager.paperless

import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.archive.Archive
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document as Item
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.Original
import net.ccbluex.documentmanager.archive.Progress
import net.ccbluex.documentmanager.date

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class PaperlessArchive(
    private val paperless: Paperless,
    override val name: String,
    file: File? = null,
) : Archive {
    private val journal = Journal(file)
    private val names = Names(paperless)
    private val lock = Mutex()
    private val queues = ConcurrentHashMap<String, Mutex>()
    private val moved = ConcurrentHashMap<Int, Int>()
    private val refused = ConcurrentHashMap.newKeySet<Int>()

    override val canGroup: Boolean
        get() = false

    override suspend fun load(known: Contents?): Contents {
        journal.read().changes.forEach { (id, change) ->
            try {
                finish(id, change, tries = 1)
            } catch (e: ServiceException) {
                if (e.refusal == null) throw e
            }
        }
        lock.withLock { names.load() }
        val documents = documents()
        journal.write { it.copy(documents = documents) }
        val paths = names.paths
        return Contents(shown(documents, paths), folders = paths.values.toList())
    }

    override suspend fun read(document: Item): ByteArray = original(document, false).bytes

    override suspend fun original(document: Item): Original = original(document, true)

    override suspend fun save(project: List<String>, details: Details, pdf: ByteArray, key: String): Item =
        queue(key).withLock {
            val earlier = journal.read().sent[key]
            val sent =
                earlier?.takeIf { it != Sent() } ?: send(project, details, pdf, key, isRepeated = earlier != null)
            val id = sent.document ?: finished(key, sent) ?: return gone(key, project, details)
            journal.write { it.copy(sent = it.sent + (key to Sent(document = id))) }
            val document = existing(id) ?: return gone(key, project, details)
            shown(document)
        }

    override suspend fun update(document: Item, pdf: ByteArray?, change: (Details) -> Details): Item {
        if (pdf == null) return edit(document, change)
        return queue(id(document).toString()).withLock {
            journal.read().changes[id(document)]?.let { finishEarlier(id(document), it) }
            replace(edit(document, change), pdf)
        }
    }

    override suspend fun move(document: Item, project: List<String>): Item = lock.withLock {
        names.ready()
        val current = existing(id(document)) ?: throw DocumentGoneException(document.name)
        val old = names.paths.filterValues { path -> document.project.take(path.size) == path }.keys
        val kept = current.tags - old
        val ids = (kept + kept.flatMap(names::ancestors) + names.tags(project)).distinct()
        shown(paperless.update(current.id, JsonObject(mapOf("tags" to JsonArray(ids.map(::JsonPrimitive))))))
    }

    override suspend fun delete(document: Item): Item = lock.withLock {
        val id = id(document)
        if (journal.read().changes[id]?.isCopy == true) throw StillWorkingException(paperless.service)
        try {
            paperless.delete(id)
        } catch (e: ServiceException) {
            if (e.status != 404) throw e
        }
        journal.write { it.copy(changes = it.changes - id) }
        document
    }

    override suspend fun trash(): List<Item> {
        lock.withLock { names.ready() }
        val paths = names.paths
        return paperless.trash().map { item(it, paths).copy(deleted = instant(it.deletedAt)) }
    }

    override suspend fun restore(document: Item): Item {
        val id = document.id.toIntOrNull() ?: throw DocumentGoneException(document.name)
        lock.withLock { names.ready() }
        paperless.restore(id)
        return shown(existing(id) ?: throw DocumentGoneException(document.name))
    }

    override suspend fun group(project: List<String>, heading: String?): Unit = Unit

    override suspend fun search(query: String, contents: Contents): List<Item> =
        paperless.search(query).mapNotNull { contents.document(it.toString()) }

    private suspend fun documents(): List<Document> {
        val known = journal.read().documents.associateBy { it.id }
        if (known.isEmpty() || !paperless.stampsBulkEdits) return paperless.documents()
        val stamps = paperless.stamps()
        val stale = stamps.filter { known[it.id]?.modified != it.modified }.map { it.id }.toSet()
        if (stale.size > 400) return paperless.documents()
        val fresh = paperless.documents(stale.toList()).associateBy { it.id }
        return stamps.mapNotNull { if (it.id in stale) fresh[it.id] else known[it.id] }
    }

    private suspend fun original(document: Item, isOriginal: Boolean): Original =
        try {
            paperless.file(id(document), isOriginal)
        } catch (e: ServiceException) {
            throw if (e.status == 404) DocumentGoneException(document.name).apply { initCause(e) } else e
        }

    private suspend fun send(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String,
        isRepeated: Boolean,
    ): Sent {
        val title = details.title.ifBlank { details.fileName(LocalDate.now()).removeSuffix(".pdf") }.take(128)
        val upload = lock.withLock {
            names.ready()
            Upload(
                title = title,
                created = details.created?.toString(),
                correspondent = details.correspondent?.let { names.correspondent(it) },
                documentType = details.type?.let { names.type(it) },
                tags = names.tags(project),
                customFields = names.ids(values(details)),
            )
        }
        if (isRepeated) {
            val algorithm = if (paperless.hasVersions) "SHA-256" else "MD5"
            val checksum = MessageDigest.getInstance(algorithm).digest(pdf).toHexString()
            paperless
                .documentWithChecksum(checksum)
                ?.takeIf { it.title == title }
                ?.let {
                    return Sent(document = it.id)
                }
        }
        remember(key, Sent())
        return try {
            Sent(paperless.upload(pdf, details.fileName(LocalDate.now()), upload), since = now()).also {
                remember(key, it)
            }
        } catch (e: ServiceException) {
            if (e.refusal != null) forget(key)
            throw e
        }
    }

    private suspend fun finished(key: String, sent: Sent): Int? {
        val task = paperless.finished(checkNotNull(sent.task))
        if (task?.isSuccess == true) return task.documents.firstOrNull()
        if (task == null || !task.isDone && isLost(sent.since)) remember(key, Sent())
        if (task == null || !task.isDone) throw StillWorkingException(paperless.service)
        forget(key)
        throw refusal(task)
    }

    private suspend fun remember(key: String, sent: Sent) = journal.write { entries ->
        entries.copy(sent = (entries.sent - key + (key to sent)).toList().takeLast(200).toMap())
    }

    private suspend fun forget(key: String) = journal.write { it.copy(sent = it.sent - key) }

    private fun gone(key: String, project: List<String>, details: Details) =
        Item(
            id = "sent:$key",
            name = details.fileName(LocalDate.now()),
            project = project,
            details = details,
            deleted = now(),
        )

    private suspend fun edit(document: Item, change: (Details) -> Details): Item = lock.withLock {
        names.ready()
        val current = existing(id(document)) ?: throw DocumentGoneException(document.name)
        val changes = changes(current, document.details, change)
        shown(if (changes.isEmpty()) current else paperless.update(current.id, JsonObject(changes)))
    }

    private suspend fun changes(
        current: Document,
        seen: Details,
        change: (Details) -> Details,
    ): Map<String, JsonElement> = buildMap {
        val edited = change(seen)
        val old = item(current, names.paths).details
        val new = change(old)
        fun <T> isChanged(value: (Details) -> T) = value(edited) != value(seen) && value(new) != value(old)

        if (isChanged { it.title } && new.title.isNotBlank()) put("title", JsonPrimitive(new.title.take(128)))
        if (isChanged { it.created }) new.created?.let { put("created", JsonPrimitive(it.toString())) }
        if (isChanged { it.correspondent }) {
            put("correspondent", JsonPrimitive(new.correspondent?.let { names.correspondent(it) }))
        }
        if (isChanged { it.type }) put("document_type", JsonPrimitive(new.type?.let { names.type(it) }))
        val values = values(new)
        val fields = Field.entries.filter { field -> isChanged { values(it)[field] } }
        if (fields.isNotEmpty()) {
            val set = names.ids(values.filterKeys { it in fields })
            val cleared = fields.filterNot { it in values }.mapNotNull { names.fields.id(it) }.associateWith { null }
            put("custom_fields", paperless.fields(current.customFields, set + cleared))
        }
    }

    private suspend fun replace(document: Item, pdf: ByteArray): Item {
        val id = id(document)
        val fileName = document.details.fileName(LocalDate.now())
        val change =
            if (paperless.hasVersions) {
                Change(paperless.addVersion(id, fileName, pdf), now())
            } else {
                val old = paperless.document(id)
                Change(paperless.upload(pdf, fileName, copy(old)), now(), isCopy = true, old.archiveNumber)
            }
        refused -= id
        journal.write { it.copy(changes = it.changes + (id to change)) }
        try {
            finish(id, change)
        } catch (e: ServiceException) {
            if (e.refusal != null) throw e
            return document.copy(progress = Progress.WAITING)
        }
        return shown(existing(id(document)) ?: throw DocumentGoneException(document.name))
    }

    private suspend fun finishEarlier(id: Int, change: Change) {
        try {
            if (!finish(id, change)) throw StillWorkingException(paperless.service)
        } catch (e: ServiceException) {
            if (e.refusal == null) throw e
        }
    }

    private suspend fun finish(id: Int, change: Change, tries: Int = 90): Boolean {
        val task = paperless.finished(change.task, tries)
        if (task != null && !task.isDone && !isLost(change.since)) return false
        val copy = task?.takeIf { it.isSuccess }?.documents?.firstOrNull()
        lock.withLock {
            if (journal.read().changes[id] != change) return true
            if (change.isCopy && copy != null) takeOver(id, copy, change)
            journal.write { it.copy(changes = it.changes - id) }
        }
        if (task != null && copy == null) {
            refused += id
            throw refusal(task)
        }
        return true
    }

    private fun copy(old: Document) =
        Upload(
            title = old.title,
            created = old.created?.take(10),
            correspondent = old.correspondent,
            documentType = old.documentType,
            tags = old.tags,
            customFields = old.customFields.associate { it.field to (it.value ?: JsonNull) },
            storagePath = old.storagePath,
        )

    private suspend fun takeOver(id: Int, copy: Int, change: Change) {
        val old = existing(id)
        if (old != null) {
            try {
                describe(copy, old)
            } catch (e: ServiceException) {
                if (e.refusal != null) {
                    refused += id
                    journal.write { it.copy(changes = it.changes - id) }
                }
                throw e
            }
            val number = old.archiveNumber ?: change.archiveNumber
            if (number != null) {
                paperless.update(id, JsonObject(mapOf(ARCHIVE_NUMBER to JsonNull)))
                paperless.update(copy, JsonObject(mapOf(ARCHIVE_NUMBER to JsonPrimitive(number))))
            }
            try {
                paperless.delete(id)
            } catch (e: ServiceException) {
                if (e.refusal == null) throw e
            }
        }
        moved[id] = copy
    }

    private suspend fun describe(copy: Int, old: Document) {
        val present = paperless.document(copy).notes.map { it.note }
        old.notes.sortedBy { it.created }.filterNot { it.note in present }.forEach { paperless.addNote(copy, it.note) }
        val changes =
            mapOf(
                "title" to JsonPrimitive(old.title),
                "created" to JsonPrimitive(old.created?.take(10)),
                "correspondent" to JsonPrimitive(old.correspondent),
                "document_type" to JsonPrimitive(old.documentType),
                "storage_path" to JsonPrimitive(old.storagePath),
                "tags" to JsonArray(old.tags.map(::JsonPrimitive)),
                "custom_fields" to paperless.fields(old.customFields, emptyMap()),
                "owner" to JsonPrimitive(old.owner),
            )
        paperless.update(copy, JsonObject(changes + listOfNotNull(old.permissions?.let { "set_permissions" to it })))
    }

    private suspend fun existing(id: Int): Document? =
        try {
            paperless.document(id)
        } catch (e: ServiceException) {
            if (e.status == 404) null else throw e
        }

    private fun now(): Long = System.currentTimeMillis()

    private fun isLost(since: Long): Boolean = now() - since > 24 * 60 * 60 * 1000

    private fun queue(key: String): Mutex = queues.computeIfAbsent(key) { Mutex() }

    private fun id(document: Item): Int {
        var id = document.id.toIntOrNull() ?: throw DocumentGoneException(document.name)
        while (true) id = moved[id] ?: return id
    }

    private fun refusal(task: Task): ServiceException =
        ServiceException(paperless.service, null, task.problem, refusal = task.refusal)

    private fun values(details: Details): Map<Field, JsonElement> =
        Field.of(
            payment = details.payment,
            contact = details.contact,
            paid = details.isPaid,
            reminder = details.reminder,
            paidOn = details.paidOn,
        )

    private suspend fun shown(document: Document): Item = shown(listOf(document), names.paths).single()

    private suspend fun shown(documents: List<Document>, paths: Map<Int, List<String>>): List<Item> {
        val waiting = journal.read().changes.keys
        return documents.map { document ->
            val progress =
                when (document.id) {
                    in waiting -> Progress.WAITING
                    in refused -> Progress.REFUSED
                    else -> null
                }
            item(document, paths).copy(progress = progress)
        }
    }

    private fun item(document: Document, paths: Map<Int, List<String>>): Item {
        val original = document.originalFileName?.substringAfterLast('/') ?: "${document.title}.pdf"
        return Item(
            id = document.id.toString(),
            name = if (document.archivedFileName == null) original else original.substringBeforeLast('.') + ".pdf",
            project = document.tags.mapNotNull { paths[it] }.maxByOrNull { it.size }.orEmpty(),
            details =
                Details(
                    title = document.title,
                    created = document.created?.take(10)?.let(::date),
                    correspondent = names.correspondent(document.correspondent),
                    type = names.type(document.documentType),
                    payment = names.fields.payment(document),
                    contact = names.fields.contact(document),
                    isPaid = names.fields.isPaid(document),
                    paidOn = names.fields.paidOn(document),
                    reminder = names.fields.reminder(document),
                    added = instant(document.added),
                ),
            modified = instant(document.modified) ?: instant(document.added) ?: 0,
        )
    }

    private fun instant(text: String?): Long? =
        try {
            text?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        } catch (_: DateTimeParseException) {
            null
        }

    private companion object {
        const val ARCHIVE_NUMBER = "archive_serial_number"
    }
}
