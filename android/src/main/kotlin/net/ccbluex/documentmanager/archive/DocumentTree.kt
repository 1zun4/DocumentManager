package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Column
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.SyncFailedException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class DocumentTree(context: Context, val uri: Uri) : Files {
    private val resolver = context.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(uri)
    private val ids = ConcurrentHashMap(mapOf("" to root))
    private val lock = Mutex()

    override val name: String by lazy { displayName(root) ?: uri.lastPathSegment.orEmpty() }

    fun open(path: String): Uri? = ids[path]?.let(::document)

    override suspend fun list(path: String): List<Entry> =
        access(path) {
            var children = children(id(path))
            if (children.any { replaced(it.name) != null }) {
                lock.withLock {
                    try {
                        putBack(children(id(path)))
                    } catch (_: Exception) {}
                }
                children = children(id(path))
            }
            children.map { child ->
                val childPath = join(path, child.name)
                ids[childPath] = child.id
                Entry(childPath, child.size, child.modified, child.isDirectory)
            }
        }

    override suspend fun read(path: String): ByteArray =
        access(path) {
            resolver.openInputStream(document(id(path)))?.use { it.readBytes() } ?: throw FileNotFoundException(path)
        }

    override suspend fun copy(path: String, to: File): Unit =
        access(path) {
            val input = resolver.openInputStream(document(id(path))) ?: throw FileNotFoundException(path)
            input.use { from -> to.outputStream().use { from.copyTo(it) } }
        }

    override suspend fun write(path: String, bytes: ByteArray): Unit = write(path) { it.write(bytes) }

    override suspend fun write(path: String, from: File): Unit =
        write(path) { to -> from.inputStream().use { it.copyTo(to) } }

    private suspend fun write(path: String, pour: (FileOutputStream) -> Unit): Unit =
        access(path) {
            val parent = id(parent(path))
            val name = name(path)
            val isHidden = name.startsWith(".")
            val part = create(parent, if (isHidden) name else ".${UUID.randomUUID()}.part", "application/octet-stream")
            try {
                val file = resolver.openFileDescriptor(document(part), "wt") ?: throw IOException("Can't write $part")
                file.fill(pour)
                val isDone = isHidden && isNamed(part, name)
                ids[path] = if (isDone) part else lock.withLock { replace(parent, part, path) }
            } catch (e: Exception) {
                discard(part)
                throw e
            }
        }

    override suspend fun createFolder(path: String): Unit =
        access(path) {
            lock.withLock {
                var parent = root
                var current = ""
                path
                    .split('/')
                    .filter { it.isNotEmpty() }
                    .forEach { segment ->
                        current = join(current, segment)
                        parent = ids[current] ?: find(parent, segment) ?: create(parent, segment, Column.MIME_TYPE_DIR)
                        ids[current] = parent
                    }
            }
        }

    override suspend fun move(from: String, to: String): Unit =
        access(from) {
            lock.withLock {
                val source = id(from)
                val folder = id(parent(from))
                val target = id(parent(to))
                val name = name(to)
                val isHidden = from.split('/').any { it.startsWith(".") }
                ids[to] =
                    when {
                        folder == target -> rename(source, name(from), name)
                        name(from) == name -> carry(source, folder, target)
                        find(target, name) != null -> throw FileAlreadyExistsException(to)
                        isHidden && find(target, name(from)) == null ->
                            rename(carry(source, folder, target), name(from), name)
                        else -> renameAndCarry(source, folder, target, from, name)
                    }
                ids.remove(from)
            }
        }

    override suspend fun delete(path: String): Unit =
        access(path) {
            if (!DocumentsContract.deleteDocument(resolver, document(id(path)))) throw IOException("Can't delete $path")
            ids.remove(path)
        }

    private suspend fun <T> access(path: String, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                ids.keys.retainAll(setOf(""))
                throw FileNotFoundException(path).apply { initCause(e) }
            } catch (e: IllegalStateException) {
                throw IOException("Can't change $path", e)
            } catch (e: SecurityException) {
                throw AccessDeniedException(path).apply { initCause(e) }
            }
        }

    private fun replace(parent: String, part: String, path: String): String {
        val name = name(path)
        val old = ids[path] ?: find(parent, name)
        val aside =
            try {
                old?.let { rename(it, name, ".$name$REPLACED") }
            } catch (_: IllegalArgumentException) {
                null
            }
        val new =
            try {
                rename(part, null, name)
            } catch (e: Exception) {
                if (aside != null) rename(aside, null, name)
                throw e
            }
        if (aside != null) discard(aside)
        return new
    }

    private fun putBack(children: List<Child>) {
        val names = children.map { it.name }.toSet()
        children.forEach { child ->
            val name = replaced(child.name) ?: return@forEach
            if (name in names) discard(child.id) else rename(child.id, child.name, name)
        }
    }

    private fun replaced(name: String): String? =
        if (name.startsWith(".") && name.endsWith(REPLACED)) name.removePrefix(".").removeSuffix(REPLACED) else null

    private fun rename(id: String, from: String?, to: String): String {
        val isTaken = Build.VERSION.SDK_INT == Build.VERSION_CODES.P && isThere(sibling(id, to))
        val new = if (isTaken) null else renamed(id, to)
        if (new != null && isNamed(new, to)) return new
        if (new != null && from != null) renamed(new, from)
        throw FileAlreadyExistsException(to)
    }

    private fun renamed(id: String, name: String): String {
        val renamed =
            try {
                DocumentsContract.renameDocument(resolver, document(id), name)
            } catch (e: FileNotFoundException) {
                if (isThere(id) || !isThere(sibling(id, name))) throw e
                document(sibling(id, name))
            }
        return DocumentsContract.getDocumentId(renamed ?: throw IOException("Can't rename to $name"))
    }

    private fun sibling(id: String, name: String): String = id.dropLastWhile { it != '/' && it != ':' } + name

    private fun isThere(id: String): Boolean =
        try {
            displayName(id) != null
        } catch (_: IllegalArgumentException) {
            false
        }

    private fun carry(id: String, folder: String, target: String): String {
        val moved = DocumentsContract.moveDocument(resolver, document(id), document(folder), document(target))
        return DocumentsContract.getDocumentId(moved ?: throw IOException("Can't move $id"))
    }

    private fun renameAndCarry(id: String, folder: String, target: String, from: String, name: String): String {
        val between = if (find(folder, name) == null) name else "${UUID.randomUUID()} $name"
        val renamed = rename(id, name(from), between)
        val moved =
            try {
                carry(renamed, folder, target)
            } catch (e: Exception) {
                rename(renamed, null, name(from))
                throw e
            }
        return if (between == name) moved else rename(moved, null, name)
    }

    private fun isNamed(id: String, name: String): Boolean =
        id.endsWith("/$name") || id.endsWith(":$name") || displayName(id) == name

    private fun discard(id: String) {
        try {
            DocumentsContract.deleteDocument(resolver, document(id))
        } catch (_: Exception) {}
    }

    private fun id(path: String): String {
        ids[path]?.let {
            return it
        }
        val parent = id(parent(path))
        return find(parent, name(path))?.also { ids[path] = it } ?: throw FileNotFoundException(path)
    }

    private fun find(parent: String, name: String): String? = children(parent).firstOrNull { it.name == name }?.id

    private fun create(parent: String, name: String, mime: String): String {
        val created = DocumentsContract.createDocument(resolver, document(parent), mime, name)
        return DocumentsContract.getDocumentId(created ?: throw IOException("Can't create $name"))
    }

    private fun displayName(id: String): String? =
        resolver.query(document(id), arrayOf(Column.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun document(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(uri, id)

    private fun children(id: String): List<Child> {
        val projection =
            arrayOf(
                Column.COLUMN_DOCUMENT_ID,
                Column.COLUMN_DISPLAY_NAME,
                Column.COLUMN_MIME_TYPE,
                Column.COLUMN_SIZE,
                Column.COLUMN_LAST_MODIFIED,
            )
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, id)
        return resolver.query(children, projection, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Child(
                            id = cursor.getString(0),
                            name = cursor.getString(1).orEmpty(),
                            isDirectory = cursor.getString(2) == Column.MIME_TYPE_DIR,
                            size = if (cursor.isNull(3)) 0 else cursor.getLong(3),
                            modified = if (cursor.isNull(4)) 0 else cursor.getLong(4),
                        )
                    )
                }
            }
        } ?: throw IOException("Can't list the folder")
    }

    private fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    private fun name(path: String): String = path.substringAfterLast('/')

    private fun parent(path: String): String = path.substringBeforeLast('/', "")

    /** @agent claude-opus-5-5 */
    private class Child(val id: String, val name: String, val isDirectory: Boolean, val size: Long, val modified: Long)

    private companion object {
        const val REPLACED = ".dm-replaced"
    }
}

/** @agent claude-opus-5-6 */
fun ParcelFileDescriptor.fill(pour: (FileOutputStream) -> Unit) = use {
    try {
        pour(FileOutputStream(fileDescriptor))
    } catch (e: Exception) {
        closeWithError("Not complete")
        throw e
    }
    try {
        fileDescriptor.sync()
    } catch (_: SyncFailedException) {}
}
