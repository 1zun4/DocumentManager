package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.archive.Filed.Companion.TRASH

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class FolderArchive(public val files: Files, private val clock: () -> Long = System::currentTimeMillis) :
    Archive {
    private val lock = Mutex()
    private val register = Register(files)
    @Volatile private var headings: Map<String, String> = emptyMap()
    private val counter = MutableStateFlow(0)

    public val found: StateFlow<Int> = counter.asStateFlow()

    override val name: String
        get() = files.name

    override suspend fun load(known: Contents?): Contents {
        val root = if (known == null || known.documents.isEmpty()) files.list("") else list("")
        val listed = walk(root)
        val shown = listed.filter { it.isShown }
        val trash = if (root.any { it.path == TRASH }) files.list(TRASH) else emptyList()
        files.sweep(listed + trash)
        val all = (shown + trash).associateBy { it.path }
        val stored = register.load(root.any { it.path == Register.FOLDER }, known)
        if (known != null) expectAny(known.documents, stored.keys, shown.map { it.path }.toSet())
        headings =
            try {
                register.headings()
            } catch (_: Damaged) {
                known?.headings.orEmpty()
            }
        val old = listOf(Index.NAME, ".${Index.NAME}.part").filter { name -> root.any { it.path == name } }
        val filed = if (old.isEmpty()) stored else stored + takeOver(old, stored, all, known)

        val found = linked(filed, all)
        val moved = found.filter { (key, file) -> file.path != filed.getValue(key).path }
        if (moved.isNotEmpty()) follow(moved, filed)
        purge(filed - moved.keys)

        val current = filed.mapValues { (key, value) ->
            val file = found[key] ?: return@mapValues value
            val revision = value.revision.takeIf { key !in moved }
            value.copy(path = file.path, size = file.size, revision = revision)
        }
        val keys = found.entries.associate { (key, file) -> file.path to key }
        val documents = shown.map { file ->
            val key = keys[file.path] ?: derivedKey(file.path, filed.keys)
            document(key, current[key] ?: Filed(file.path, file.size), file.modified)
        }
        val present = documents.map { it.id }.toSet()
        val absent = current.filterKeys { it !in present }.map { (key, value) -> document(key, value, 0) }
        return Contents(documents, headings = headings, absent = absent)
    }

    override suspend fun check(known: Contents) {
        val document = known.documents.run { firstOrNull { it.details != Details() } ?: firstOrNull() } ?: return
        if (readable(key(document)) == null && file(document.path) == null) load(known)
    }

    override suspend fun read(document: Document): ByteArray = reading(document, files::read)

    override suspend fun copy(document: Document, to: File): Unit = reading(document) { files.copy(it, to) }

    override suspend fun current(document: Document): Document {
        val key = key(document)
        val stored = readable(key) ?: Filed.of(document)
        val file = present(stored, document)
        return document(key, stored.copy(path = file.path, size = file.size), file.modified)
    }

    override suspend fun save(project: List<String>, details: Details, pdf: ByteArray, key: String): Document =
        save(project, details, key, pdf.size.toLong()) { files.write(it, pdf) }

    override suspend fun save(project: List<String>, details: Details, pdf: File, key: String): Document =
        save(project, details, key, pdf.length()) { files.write(it, pdf) }

    private suspend fun save(
        project: List<String>,
        details: Details,
        key: String,
        size: Long,
        write: suspend (String) -> Unit,
    ): Document = edit {
        require(isKey(key)) { "$key can't be a file name" }
        val now = clock()
        saved(key)?.let {
            return@edit document(key, it, now)
        }
        val folder = folder(project)
        val part = Filed(partName(folder, key), size, details.copy(added = details.added ?: now))
        write(part.path)
        document(key, place(key, part, folder, details.fileName(LocalDate.now())), now)
    }

    override suspend fun update(document: Document, pdf: ByteArray?, change: (Details) -> Details): Document =
        update(document, change, pdf?.size?.toLong()) { key, old ->
            keepEarlier(key, old)
            if (pdf != null) files.write(old.path, pdf)
        }

    override suspend fun replace(document: Document, pdf: File, key: String): Document =
        update(document, { it }, pdf.length()) { id, old ->
            keepEarlier(id, old)
            files.write(old.path, pdf)
        }

    override suspend fun revert(document: Document, pdf: File, key: String): Document =
        update(document, { it }, pdf.length()) { id, old ->
            if (old.size != pdf.length() || !fetched(old.path) { it.isSame(pdf) }) {
                keepUndone(id, old)
                files.write(old.path, pdf)
            }
            versions(id).filter { it.size == pdf.length() }.forEach { dropCopy(it, pdf) }
        }

    private suspend fun update(
        document: Document,
        change: (Details) -> Details,
        size: Long?,
        write: suspend (key: String, old: Filed) -> Unit,
    ): Document = edit {
        val key = key(document)
        val old = filed(document)
        val details = change(old.details)
        if (size != null) {
            val isExpected = document.size in setOf(0L, old.size) || old.size in setOf(0L, size)
            if (!isExpected) throw DocumentChangedException(old.path)
            write(key, old)
        }
        val new = old.copy(details = details, size = size ?: old.size)
        val name = name(old.path)
        val date = old.details.created ?: Details.date(name) ?: LocalDate.now()
        val wanted = details.fileName(date)
        val isRenamed = name.equals(old.details.fileName(date), true) && !name.equals(wanted, true)
        val stored = if (isRenamed) place(key, new, parent(old.path), wanted) else register.write(key, new)
        val modified = if (size == null) document.modified else file(stored.path)?.modified ?: clock()
        document(key, stored, modified)
    }

    override suspend fun move(document: Document, project: List<String>): Document = edit {
        val key = key(document)
        val old = filed(document)
        val folder = folder(project)
        val stored = if (folder == parent(old.path)) old else place(key, old, folder, name(old.path))
        document(key, stored, document.modified)
    }

    override suspend fun delete(document: Document): Document = edit {
        val key = key(document)
        val old = filed(document)
        val now = clock()
        files.createFolder(TRASH)
        place(key, old.copy(deleted = now), TRASH, trashName(key, old.path))
        document(key, old, document.modified).copy(deleted = now)
    }

    override suspend fun trash(): List<Document> =
        trashed(list(TRASH).filterNot { it.isFolder || it.name.startsWith(".") })

    override suspend fun earlier(document: Document): List<Document> =
        trashed(versions(key(document))).sortedBy { dated.find(it.id)?.groups?.get(2) != null }

    private suspend fun trashed(files: List<Entry>): List<Document> =
        files
            .mapAtOnce { file ->
                val keys = listOf(file.name.substringBefore(' '), derivedKey(file.path))
                val (key, filed) =
                    keys.filter(::isKey).firstNotNullOfOrNull { key ->
                        readable(key)?.takeIf { it.path == file.path || it.from == file.path }?.let { key to it }
                    } ?: (keys.last() to null)
                val origin = origin(file, filed)
                document(key, Filed(origin, file.size, filed?.details ?: Details()), file.modified)
                    .copy(deleted = filed?.deleted ?: file.modified, earlierOf = currentKey(key))
            }
            .sortedByDescending { it.deleted }

    override suspend fun restore(document: Document): Document = edit {
        val key = key(document)
        val filed = register.read(key)
        val file = inTrash(key, filed)
        if (file == null) {
            val path = listOfNotNull(filed?.path, filed?.from).firstOrNull { file(it) != null }
            if (filed == null || path == null) throw DocumentGoneException(document.path)
            return@edit document(key, filed.copy(path = path), document.modified)
        }
        val origin = origin(file, filed)
        val trashed = (filed ?: Filed(file.path)).copy(path = file.path, size = file.size)
        document(key, place(key, trashed, folder(project(origin)), name(origin)), file.modified)
    }

    override suspend fun group(project: List<String>, heading: String?): Unit = edit {
        val path = project.joinToString("/")
        val stored =
            try {
                register.headings()
            } catch (_: Damaged) {
                headings
            }
        headings = if (heading.isNullOrBlank()) stored - path else stored + (path to heading)
        register.write(headings)
    }

    override fun close() {
        (files as? AutoCloseable)?.close()
    }

    private suspend fun <T> edit(block: suspend () -> T): T = lock.withLock { withContext(NonCancellable) { block() } }

    private suspend fun <T> reading(document: Document, block: suspend (String) -> T): T {
        val key = key(document)
        if (document.deleted != null) {
            inTrash(key, readable(key))?.let {
                return block(it.path)
            }
        }
        return try {
            block(document.path)
        } catch (_: FileNotFoundException) {
            val path = readable(key)?.path
            if (path == null || path == document.path) throw DocumentGoneException(document.path)
            block(path)
        }
    }

    private fun expectAny(documents: List<Document>, keys: Set<String>, paths: Set<String>) {
        if (documents.isEmpty() || paths.size > documents.size) return
        if (documents.any { key(it) in keys || it.path in paths }) return
        val hadDetails = documents.any { it.details != Details() }
        if (hadDetails || paths.isEmpty()) throw DocumentsMissingException(documents.size)
    }

    private val Entry.isShown: Boolean
        get() = !name.startsWith(".") && name.substringAfterLast('.', "").lowercase() in kinds

    private suspend fun walk(root: List<Entry>): List<Entry> {
        val found = mutableListOf<Entry>()
        var level = root
        while (level.isNotEmpty()) {
            found += level.filterNot { it.isFolder }
            counter.value = found.count { it.isShown }
            level = level.filter { it.isFolder && !it.name.startsWith(".") }.mapAtOnce { files.list(it.path) }.flatten()
        }
        return found
    }

    private suspend fun takeOver(
        names: List<String>,
        filed: Map<String, Filed>,
        all: Map<String, Entry>,
        known: Contents?,
    ): Map<String, Filed> {
        val index = names.firstNotNullOfOrNull { name ->
            try {
                Index.parse(files.read(name).decodeToString())
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: FileNotFoundException) {
                null
            }
        }
        if (index == null) {
            val remembered = known?.documents.orEmpty().filter { it.revision == null && it.details != Details() }
            return Index(remembered.associate { it.path to it.details }).missingIn(filed, all)
        }
        val missing = index.missingIn(filed, all)
        headings = index.headings + headings
        return try {
            register.prepare()
            val created = missing.entries.mapAtOnce { (key, value) -> key to register.create(key, value) }
            lock.withLock {
                register.write(headings)
                names.forEach { name ->
                    val kept = unique("index-0.1.0.json", list(Register.FOLDER).map { it.name.lowercase() }.toSet())
                    files.move(name, join(Register.FOLDER, kept))
                }
            }
            created.toMap()
        } catch (_: IOException) {
            missing
        }
    }

    private suspend fun follow(moved: Map<String, Entry>, filed: Map<String, Filed>) = quietly {
        val paths = moved.values.map { it.path } + moved.keys.map { filed.getValue(it).path }
        val there = paths.map(::parent).distinct().mapAtOnce(::list).flatten().map { it.path }.toSet()
        moved.entries.mapAtOnce { (key, file) ->
            val now = register.read(key)
            val old = filed.getValue(key).path
            if (now?.path == old && old !in there && file.path in there) {
                val from = old.takeIf { file.path.startsWith("$TRASH/") }
                register.write(key, now.copy(path = file.path, size = file.size, from = from))
            }
        }
    }

    private suspend fun purge(filed: Map<String, Filed>) {
        val month = 30L * 24 * 60 * 60 * 1000
        val expired = filed.filterValues { it.isInTrash && it.deleted != null && clock() - it.deleted > month }
        if (expired.isEmpty()) return
        quietly {
            expired.forEach { (key, value) ->
                val now = register.read(key)
                if (now?.path == value.path && now.deleted == value.deleted) drop(key, now.path)
            }
        }
    }

    private suspend fun drop(key: String, path: String) {
        try {
            files.delete(path)
        } catch (_: FileNotFoundException) {}
        register.delete(key)
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            lock.withLock { block() }
        } catch (_: IOException) {}
    }

    private suspend fun filed(document: Document): Filed {
        val key = key(document)
        var isNew = false
        val stored =
            try {
                register.read(key) ?: Filed.of(document).also { isNew = true }
            } catch (_: Damaged) {
                register.setAside(key)
                Filed.of(document)
            }
        val file = present(stored, document)
        val current = stored.copy(path = file.path, size = file.size, from = null, deleted = null)
        if (!isNew) return current
        return register.create(key, current).copy(path = file.path, size = file.size, from = null, deleted = null)
    }

    private suspend fun present(stored: Filed, document: Document): Entry {
        val file =
            file(stored.path)
                ?: listOfNotNull(stored.from, document.path).firstNotNullOfOrNull { path ->
                    file(path)?.takeIf { it.size == stored.size }
                }
        if (file == null || file.path.startsWith("$TRASH/")) throw DocumentGoneException(stored.path)
        return file
    }

    private suspend fun saved(key: String): Filed? {
        val filed = readable(key) ?: return null
        val folder = parent(filed.path)
        val paths = list(folder).map { it.path }
        return filed.takeIf { it.path in paths && partName(folder, key) !in paths }
    }

    private suspend fun inTrash(key: String, filed: Filed?): Entry? =
        list(TRASH).firstOrNull {
            if (filed == null) derivedKey(it.path) == key else it.path == filed.path || it.path == filed.from
        }

    private suspend fun readable(key: String): Filed? =
        try {
            register.read(key)
        } catch (_: Damaged) {
            null
        }

    private suspend fun keepEarlier(key: String, filed: Filed) {
        val version = "$key-${today()}"
        val earlier = readable(version)
        if (earlier == null || earlier.isInTrash && file(earlier.path) == null) keep(version, filed)
    }

    private suspend fun keepUndone(key: String, filed: Filed) {
        val versions = generateSequence(0xa0) { it + 1 }.map { "$key-${it.toString(16)}-${today()}" }
        keep(versions.first { readable(it) == null }, filed)
    }

    private suspend fun keep(version: String, filed: Filed) =
        fetched(filed.path) { pdf ->
            val path = join(TRASH, trashName(version, filed.path))
            files.createFolder(TRASH)
            register.write(version, filed.copy(path = path, deleted = clock(), from = filed.path))
            files.write(path, pdf)
        }

    private suspend fun dropCopy(version: Entry, pdf: File) {
        try {
            if (fetched(version.path) { it.isSame(pdf) }) drop(version.name.substringBefore(' '), version.path)
        } catch (_: IOException) {}
    }

    private suspend fun <T> fetched(path: String, block: suspend (File) -> T): T {
        val pdf = withContext(Dispatchers.IO) { File.createTempFile("earlier", ".pdf") }
        return try {
            files.copy(path, pdf)
            block(pdf)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { pdf.delete() }
        }
    }

    private suspend fun versions(key: String): List<Entry> =
        list(TRASH).filter { currentKey(it.name.substringBefore(' ')) == key }

    private fun currentKey(version: String): String? = dated.find(version)?.groupValues?.get(1)

    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(ZoneId.systemDefault()).toLocalDate()

    private suspend fun place(key: String, filed: Filed, folder: String, name: String): Filed {
        var placed = filed
        while (true) {
            val path = join(folder, unique(name, list(folder).map { it.name.lowercase() }.toSet()))
            placed = register.write(key, placed.copy(path = path, from = filed.path))
            try {
                files.move(filed.path, path)
                return placed
            } catch (e: IOException) {
                if (file(path) == null) throw e
                if (file(filed.path) == null) return placed
            }
        }
    }

    private suspend fun folder(project: List<String>): String {
        var folder = ""
        var isNew = false
        for (name in project) {
            val wanted = clean(name).trim('.', ' ').take(120).trimEnd('.', ' ')
            if (wanted.isEmpty()) continue
            val folders = if (isNew) emptyList() else list(folder).filter { it.isFolder && !it.name.startsWith(".") }
            val existing =
                folders.firstOrNull { it.name == name } ?: folders.firstOrNull { it.name.equals(wanted, true) }
            folder = existing?.path ?: join(folder, wanted).also { files.createFolder(it) }
            isNew = existing == null
        }
        return folder
    }

    private suspend fun list(folder: String): List<Entry> =
        try {
            files.list(folder)
        } catch (_: FileNotFoundException) {
            emptyList()
        }

    private suspend fun file(path: String): Entry? = list(parent(path)).firstOrNull { it.path == path }

    private fun document(key: String, filed: Filed, modified: Long): Document =
        Document(
            id = key,
            name = name(filed.path),
            project = project(filed.path),
            details = filed.details,
            size = filed.size,
            modified = modified,
            deleted = filed.deleted.takeIf { filed.isInTrash },
            revision = filed.revision,
        )

    private fun key(document: Document): String = document.id.takeIf(::isKey) ?: derivedKey(document.id)

    private fun partName(folder: String, key: String): String = join(folder, ".$key.part")

    private fun trashName(key: String, path: String): String = "$key ${name(path).takeLast(120)}"

    private fun origin(file: Entry, filed: Filed?): String =
        if (filed?.path == file.path && filed.from != null) {
            filed.from
        } else {
            filed?.path?.takeUnless { filed.isInTrash } ?: file.name.substringAfter(' ')
        }

    private fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    private fun name(path: String): String = path.substringAfterLast('/')

    private fun parent(path: String): String = path.substringBeforeLast('/', "")

    private fun project(path: String): List<String> = path.split('/').dropLast(1)

    private companion object {
        val kinds = setOf("pdf", "jpg", "jpeg", "png", "webp")
        val dated = Regex("""^(.{36,}?)(-[a-f][0-9a-f]+)?-\d{4}-\d{2}-\d{2}$""")
    }
}

/** @agent claude-opus-5-5 */
internal fun unique(name: String, taken: Set<String>): String {
    if (name.lowercase() !in taken) return name
    val base = name.substringBeforeLast('.')
    val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    return generateSequence(2) { it + 1 }.map { "$base ($it)$extension" }.first { it.lowercase() !in taken }
}

/** @agent claude-opus-5-6 */
internal suspend fun <T, R> Iterable<T>.mapAtOnce(transform: suspend (T) -> R): List<R> = coroutineScope {
    val permits = Semaphore(8)
    map { async { permits.withPermit { transform(it) } } }.awaitAll()
}
