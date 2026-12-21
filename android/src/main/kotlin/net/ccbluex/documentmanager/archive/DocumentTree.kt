package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Column
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @agent claude-opus-5-5 */
class DocumentTree(context: Context, val uri: Uri) : Files {
    private val resolver = context.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(uri)
    private val ids = ConcurrentHashMap(mapOf("" to root))

    override val name: String by lazy {
        resolver.query(document(root), arrayOf(Column.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
    }

    fun open(path: String): Uri? = ids[path]?.let(::document)

    override suspend fun list(path: String): List<Entry> =
        withContext(Dispatchers.IO) {
            children(id(path)).map { child ->
                val childPath = join(path, child.name)
                ids[childPath] = child.id
                Entry(childPath, child.size, child.modified, child.isDirectory)
            }
        }

    override suspend fun read(path: String): ByteArray =
        withContext(Dispatchers.IO) {
            resolver.openInputStream(document(id(path)))?.use { it.readBytes() } ?: throw FileNotFoundException(path)
        }

    override suspend fun write(path: String, bytes: ByteArray): Unit =
        withContext(Dispatchers.IO) {
            val parent = id(path.substringBeforeLast('/', ""))
            val name = path.substringAfterLast('/')
            val temp = create(parent, ".$name.part", "application/octet-stream")
            resolver.openOutputStream(temp, "wt")?.use { it.write(bytes) } ?: throw IOException("Can't write $path")
            find(parent, name)?.let { DocumentsContract.deleteDocument(resolver, document(it)) }
            val saved =
                DocumentsContract.renameDocument(resolver, temp, name) ?: throw IOException("Can't rename $path")
            ids[path] = DocumentsContract.getDocumentId(saved)
        }

    override suspend fun createFolder(path: String): Unit =
        withContext(Dispatchers.IO) {
            var parent = root
            var current = ""
            path
                .split('/')
                .filter { it.isNotEmpty() }
                .forEach { segment ->
                    current = join(current, segment)
                    parent =
                        ids[current]
                            ?: find(parent, segment)
                            ?: DocumentsContract.getDocumentId(create(parent, segment, Column.MIME_TYPE_DIR))
                    ids[current] = parent
                }
        }

    override suspend fun move(from: String, to: String): Unit =
        withContext(Dispatchers.IO) {
            val source = id(from)
            val sourceParent = id(from.substringBeforeLast('/', ""))
            val targetParent = id(to.substringBeforeLast('/', ""))
            val name = to.substringAfterLast('/')
            if (find(targetParent, name) != null) throw IOException("$to exists")
            var moved = document(source)
            if (sourceParent != targetParent) {
                moved =
                    DocumentsContract.moveDocument(resolver, moved, document(sourceParent), document(targetParent))
                        ?: throw IOException("Can't move $from")
            }
            if (from.substringAfterLast('/') != name) {
                moved =
                    DocumentsContract.renameDocument(resolver, moved, name) ?: throw IOException("Can't rename $from")
            }
            ids.remove(from)
            ids[to] = DocumentsContract.getDocumentId(moved)
        }

    override suspend fun delete(path: String): Unit =
        withContext(Dispatchers.IO) {
            if (!DocumentsContract.deleteDocument(resolver, document(id(path)))) throw IOException("Can't delete $path")
            ids.remove(path)
        }

    private fun id(path: String): String {
        ids[path]?.let {
            return it
        }
        val parent = id(path.substringBeforeLast('/', ""))
        return find(parent, path.substringAfterLast('/'))?.also { ids[path] = it } ?: throw FileNotFoundException(path)
    }

    private fun find(parent: String, name: String): String? = children(parent).firstOrNull { it.name == name }?.id

    private fun create(parent: String, name: String, mime: String): Uri =
        DocumentsContract.createDocument(resolver, document(parent), mime, name)
            ?: throw IOException("Can't create $name")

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
        } ?: throw FileNotFoundException("Can't list the folder")
    }

    private fun join(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    /** @agent claude-opus-5-5 */
    private class Child(val id: String, val name: String, val isDirectory: Boolean, val size: Long, val modified: Long)
}
