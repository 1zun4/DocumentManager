package net.ccbluex.documentmanager.paperless

import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.archive.Archive
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document as Item
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.Original
import net.ccbluex.documentmanager.date
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.HashingSink
import okio.blackholeSink
import okio.buffer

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

    override val canGroup: Boolean
        get() = false

    override suspend fun load(known: Contents?): Contents {
        journal.read().changes.forEach { (id, change) -> settle(id, change) }
        lock.withLock { names.load() }
        val documents = documents()
        journal.write { it.copy(documents = documents) }
        val paths = names.paths
        return Contents(documents.map { item(it, paths) }, folders = paths.values.toList())
    }

    override suspend fun read(document: Item): ByteArray = original(document, false).bytes

    override suspend fun original(document: Item): Original = original(document, true)

    override suspend fun current(document: Item): Item = lock.withLock {
        names.ready()
        shown(existing(id(document)) ?: throw DocumentGoneException(document.name))
    }

    override suspend fun save(project: List<String>, details: Details, pdf: ByteArray, key: String): Item =
        save(project, details, pdf.toRequestBody(Paperless.PDF), key)

    override suspend fun save(project: List<String>, details: Details, pdf: File, key: String): Item =
        save(project, details, pdf.asRequestBody(Paperless.PDF), key)

    private suspend fun save(project: List<String>, details: Details, pdf: RequestBody, key: String): Item =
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
        val edited = edit(document, change)
        if (pdf == null) return edited
        return replace(edited, pdf.toRequestBody(Paperless.PDF), UUID.randomUUID().toString())
    }

    override suspend fun replace(document: Item, pdf: File, key: String): Item =
        replace(document, pdf.asRequestBody(Paperless.PDF), key)

    override suspend fun revert(document: Item, pdf: File, key: String): Item {
        val file = pdf.asRequestBody(Paperless.PDF)
        return withoutNewest(document, file) ?: replace(document, file, key, isUndo = true)
    }

    private suspend fun withoutNewest(document: Item, pdf: RequestBody): Item? {
        val id = id(document)
        return queue(id.toString()).withLock {
            lock.withLock { names.ready() }
            if (!paperless.hasVersions) return null
            journal.read().changes[id]?.let { settle(id, it) }
            if (id in journal.read().changes) throw StillWorkingException(paperless.service)
            val current = present(id, document)
            val checksum = checksum(pdf)
            val (newest, before) = current.versions + listOf(null, null)
            when {
                newest == null -> null
                checksum in paperless.checksums(id, newest.id) -> shown(current)
                before == null || checksum !in paperless.checksums(id, before.id) -> null
                else -> {
                    paperless.deleteVersion(id, newest.id)
                    shown(present(id, document))
                }
            }
        }
    }

    private suspend fun replace(document: Item, pdf: RequestBody, key: String, isUndo: Boolean = false): Item =
        queue(id(document).toString()).withLock {
            lock.withLock { names.ready() }
            if (journal.read().sent[key] == null) {
                val running = journal.read().changes[id(document)]
                running?.let { settle(id(document), it) }
                if (running?.key != key) start(document, pdf, key, isUndo)
            }
            val outcome = journal.read().sent[key] ?: throw StillWorkingException(paperless.service)
            outcome.refusal?.let {
                forget(key)
                throw ServiceException(paperless.service, null, "The change was refused", refusal = it)
            }
            shown(outcome.document?.let { existing(it) } ?: throw DocumentGoneException(document.name))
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
        val hasEarlier = paperless.hasVersions || journal.read().moved.isNotEmpty()
        val documents = if (hasEarlier) documents() else emptyList()
        return (trashed(documents) + documents.flatMap(::replaced)).sortedByDescending { it.deleted }
    }

    override suspend fun earlier(document: Item): List<Item> {
        lock.withLock { names.ready() }
        val id = id(document)
        val current = paperless.documents(listOf(id))
        val trashed = if (id in journal.read().moved.values) trashed(current) else emptyList()
        return (trashed.filter { it.earlierOf == "$id" } + current.flatMap(::replaced)).sortedByDescending {
            it.deleted
        }
    }

    private suspend fun trashed(documents: List<Document>): List<Item> {
        val trash = paperless.trash()
        val gone = trash.map { it.id }.toSet()
        val current = documents.associateBy { it.id }
        return trash
            .filter { it.root !in gone }
            .map { document ->
                val now = current[document.root ?: latest(document.id)]?.takeIf { it.id != document.id }
                val item = if (now == null || document.root == null) shown(document) else version(now, document.id)
                item.copy(deleted = instant(document.deletedAt), earlierOf = now?.id?.toString())
            }
    }

    private fun replaced(document: Document): List<Item> {
        val month = now() - 30L * 24 * 60 * 60 * 1000
        return document.versions
            .zipWithNext { next, version ->
                version(document, version.id).copy(deleted = instant(next.added), earlierOf = document.id.toString())
            }
            .filter { it.deleted != null && it.deleted > month }
    }

    private fun version(document: Document, version: Int): Item =
        shown(document).copy(id = "${document.id}/$version", checksum = null)

    override suspend fun restore(document: Item): Item {
        lock.withLock { names.ready() }
        if ('/' in document.id) return copied(document)
        val id = document.id.toIntOrNull() ?: throw DocumentGoneException(document.name)
        paperless.restore(id)
        journal.write { it.copy(moved = it.moved - id) }
        return shown(existing(id) ?: throw DocumentGoneException(document.name))
    }

    private suspend fun copied(version: Item): Item {
        val pdf = read(version)
        val key = UUID.randomUUID().toString()
        repeat(60) {
            try {
                return save(version.project, version.details, pdf, key)
            } catch (_: StillWorkingException) {
                delay(1.seconds)
            }
        }
        throw StillWorkingException(paperless.service)
    }

    override suspend fun group(project: List<String>, heading: String?): Unit = Unit

    override suspend fun search(query: String): Set<String> = paperless.search(query).map { it.toString() }.toSet()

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
            val numbers = if (document.deleted == null) listOf(id(document)) else numbers(document)
            paperless.file(numbers.first(), isOriginal, numbers.getOrNull(1))
        } catch (e: ServiceException) {
            throw if (e.status == 404) DocumentGoneException(document.name).apply { initCause(e) } else e
        }

    private fun numbers(document: Item): List<Int> =
        document.id.split('/').map { it.toIntOrNull() ?: throw DocumentGoneException(document.name) }

    private suspend fun send(
        project: List<String>,
        details: Details,
        pdf: RequestBody,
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
            paperless
                .documentWithChecksum(checksum(pdf))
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

    private suspend fun checksum(pdf: RequestBody): String =
        withContext(Dispatchers.IO) {
            val nowhere = blackholeSink()
            val hashing = if (paperless.hasVersions) HashingSink.sha256(nowhere) else HashingSink.md5(nowhere)
            hashing.buffer().use(pdf::writeTo)
            hashing.hash.hex()
        }

    private suspend fun finished(key: String, sent: Sent): Int? {
        val task = paperless.progress(checkNotNull(sent.task))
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

    private suspend fun start(document: Item, pdf: RequestBody, key: String, isUndo: Boolean) {
        val id = id(document)
        if (id in journal.read().changes) throw StillWorkingException(paperless.service)
        val old = existing(id) ?: throw DocumentGoneException(document.name)
        val fileName = shown(old).details.fileName(LocalDate.now())
        val change =
            if (paperless.hasVersions) {
                Change(paperless.addVersion(id, fileName, pdf), now(), key = key)
            } else {
                Change(paperless.upload(pdf, fileName, copy(old)), now(), isCopy = true, old.archiveNumber, key, isUndo)
            }
        journal.write { it.copy(changes = it.changes + (id to change)) }
        settle(id, change)
    }

    private suspend fun settle(id: Int, change: Change) {
        val task = paperless.progress(change.task)
        if (task != null && !task.isDone && !isLost(change.since)) return
        val copy = task?.takeIf { it.isSuccess }?.documents?.firstOrNull() ?: task?.let { undone(id, it, change) }
        lock.withLock {
            if (journal.read().changes[id] != change) return
            val isFailed = task != null && copy == null
            val refusal = if (isFailed) task.refusal else takeOver(id, copy, change)
            journal.write { it.copy(changes = it.changes - id) }
            when {
                refusal != null -> remember(change.key, Sent(refusal = refusal))
                !isFailed -> remember(change.key, Sent(document = latest(id)))
            }
        }
    }

    private suspend fun undone(id: Int, task: Task, change: Change): Int? {
        val twin = task.duplicate?.takeIf { change.isUndo && it != id && latest(it) == id } ?: return null
        if (existing(twin) == null) paperless.restore(twin)
        return twin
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

    private suspend fun takeOver(id: Int, copy: Int?, change: Change): Refusal? {
        if (!change.isCopy || copy == null) return null
        existing(id)?.let { old ->
            try {
                describe(copy, old)
            } catch (e: ServiceException) {
                return e.refusal ?: throw e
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
        journal.write { it.copy(moved = it.moved - copy + (id to copy)) }
        return null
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

    private suspend fun present(id: Int, document: Item): Document =
        existing(id) ?: throw DocumentGoneException(document.name)

    private suspend fun existing(id: Int): Document? =
        try {
            paperless.document(id)
        } catch (e: ServiceException) {
            if (e.status == 404) null else throw e
        }

    private fun now(): Long = System.currentTimeMillis()

    private fun isLost(since: Long): Boolean = now() - since > 24 * 60 * 60 * 1000

    private fun queue(key: String): Mutex = queues.computeIfAbsent(key) { Mutex() }

    private suspend fun id(document: Item): Int =
        latest(document.id.toIntOrNull() ?: throw DocumentGoneException(document.name))

    private suspend fun latest(id: Int): Int {
        val moved = journal.read().moved
        return generateSequence(id) { moved[it] }.last()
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

    private fun shown(document: Document): Item = item(document, names.paths)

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
            checksum = document.versions.firstOrNull()?.checksum,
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
