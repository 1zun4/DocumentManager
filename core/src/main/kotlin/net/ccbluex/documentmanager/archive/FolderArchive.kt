package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import net.ccbluex.documentmanager.date

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class FolderArchive(public val files: Files, private val clock: () -> Long = System::currentTimeMillis) :
    Archive {
    private val lock = Mutex()

    override val name: String
        get() = files.name

    override suspend fun load(known: Contents?): Contents {
        val entries = walk()
        val index = index()
        val documents =
            entries
                .filter { !it.isFolder && it.name.substringAfterLast('.', "").lowercase() in kinds }
                .map { entry ->
                    Document(
                        id = entry.path,
                        name = entry.name,
                        project = folder(entry.path),
                        details = index.documents[entry.path] ?: Details(),
                        size = entry.size,
                        modified = entry.modified,
                    )
                }
        return Contents(documents, headings = index.headings)
    }

    override suspend fun read(document: Document): ByteArray = files.read(document.id)

    override suspend fun save(project: List<String>, details: Details, pdf: ByteArray, key: String): Document =
        lock.withLock {
            val folder = project.joinToString("/")
            if (folder.isNotEmpty()) files.createFolder(folder)
            val name = unique(details.fileName(LocalDate.now()), names(folder))
            val path = join(folder, name)
            files.write(path, pdf)
            val now = clock()
            val saved = details.copy(added = details.added ?: now)
            edit { it.copy(documents = it.documents + (path to saved)) }
            Document(path, name, project, saved, pdf.size.toLong(), now)
        }

    override suspend fun update(document: Document, pdf: ByteArray?, change: (Details) -> Details): Document =
        lock.withLock {
            val details = change(document.details)
            if (pdf != null) files.write(document.id, pdf)
            val folder = document.project.joinToString("/")
            val date = document.details.created ?: dated(document.name) ?: LocalDate.now()
            val wanted = details.fileName(date)
            val name =
                if (document.name == document.details.fileName(date) && wanted != document.name) {
                    unique(wanted, names(folder) - document.name.lowercase())
                } else {
                    document.name
                }
            val path = join(folder, name)
            if (path != document.id) files.move(document.id, path)
            edit { it.copy(documents = it.documents - document.id + (path to details)) }
            val changed = pdf != null || path != document.id
            document.copy(
                id = path,
                name = name,
                details = details,
                size = pdf?.size?.toLong() ?: document.size,
                modified = if (changed) clock() else document.modified,
            )
        }

    override suspend fun move(document: Document, project: List<String>): Document = lock.withLock {
        if (project == document.project) return@withLock document
        val folder = project.joinToString("/")
        if (folder.isNotEmpty()) files.createFolder(folder)
        val name = unique(document.name, names(folder))
        val path = join(folder, name)
        files.move(document.id, path)
        edit { index ->
            val details = index.documents[document.id]
            val documents = index.documents - document.id
            index.copy(documents = if (details == null) documents else documents + (path to details))
        }
        document.copy(id = path, name = name, project = project)
    }

    override suspend fun delete(document: Document): Document = lock.withLock {
        val now = clock()
        files.createFolder(TRASH)
        val path = "$TRASH/$now ${document.name}"
        files.move(document.id, path)
        val expired = mutableListOf<String>()
        edit { index ->
            val (old, kept) = index.trash.entries.partition { now - it.value.deleted > KEEP }
            expired += old.map { it.key }
            index.copy(
                documents = index.documents - document.id,
                trash = kept.associate { it.key to it.value } + (path to Trashed(document.id, document.details, now)),
            )
        }
        expired.forEach { trashed ->
            try {
                files.delete(trashed)
            } catch (_: IOException) {}
        }
        document.copy(id = path, deleted = now)
    }

    override suspend fun trash(): List<Document> =
        index().trash.map { (path, trashed) ->
            Document(
                id = path,
                name = trashed.path.substringAfterLast('/'),
                project = folder(trashed.path),
                details = trashed.details,
                deleted = trashed.deleted,
            )
        }

    override suspend fun restore(document: Document): Document = lock.withLock {
        val trashed = index().trash[document.id] ?: throw FileNotFoundException(document.id)
        val folder = trashed.path.substringBeforeLast('/', "")
        if (folder.isNotEmpty()) files.createFolder(folder)
        val name = unique(trashed.path.substringAfterLast('/'), names(folder))
        val path = join(folder, name)
        files.move(document.id, path)
        edit { index ->
            val documents =
                if (trashed.details == Details()) index.documents else index.documents + (path to trashed.details)
            index.copy(documents = documents, trash = index.trash - document.id)
        }
        Document(path, name, folder(path), trashed.details, document.size, clock())
    }

    override suspend fun group(project: List<String>, heading: String?): Unit = lock.withLock {
        val key = project.joinToString("/")
        edit { index ->
            val headings = if (heading.isNullOrBlank()) index.headings - key else index.headings + (key to heading)
            index.copy(headings = headings)
        }
    }

    private suspend fun walk(): List<Entry> = coroutineScope {
        val permits = Semaphore(8)
        val found = mutableListOf<Entry>()
        var level = listOf("")
        while (level.isNotEmpty()) {
            val children =
                level
                    .map { folder -> async { permits.withPermit { files.list(folder) } } }
                    .awaitAll()
                    .flatten()
                    .filterNot { it.name.startsWith(".") }
            found += children
            level = children.filter { it.isFolder }.map { it.path }
        }
        found
    }

    private suspend fun index(): Index {
        val text =
            try {
                files.read(Index.NAME).decodeToString()
            } catch (_: FileNotFoundException) {
                return Index()
            }
        return try {
            Index.parse(text)
        } catch (_: IllegalArgumentException) {
            files.move(Index.NAME, ".document-manager.broken-${clock()}.json")
            Index()
        }
    }

    private suspend fun edit(change: (Index) -> Index) {
        files.write(Index.NAME, change(index()).text.encodeToByteArray())
    }

    private suspend fun names(folder: String): Set<String> =
        try {
            files.list(folder).map { it.name.lowercase() }.toSet()
        } catch (_: FileNotFoundException) {
            emptySet()
        }

    private fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    private fun folder(path: String): List<String> = path.split('/').dropLast(1)

    private fun dated(name: String): LocalDate? =
        Regex("""^(\d{4}-\d{2}-\d{2}) """).find(name)?.groupValues?.get(1)?.let(::date)

    private companion object {
        const val TRASH = ".trash"
        const val KEEP = 30L * 24 * 60 * 60 * 1000
        val kinds = setOf("pdf", "jpg", "jpeg", "png", "webp")
    }
}

/** @agent claude-opus-5-5 */
internal fun unique(name: String, taken: Set<String>): String {
    if (name.lowercase() !in taken) return name
    val base = name.substringBeforeLast('.')
    val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    return generateSequence(2) { it + 1 }.map { "$base ($it)$extension" }.first { it.lowercase() !in taken }
}
