package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.deleteIfExists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.readAttributes
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Directory(root: Path) : Files {
    private val root: Path = root.toAbsolutePath().normalize()

    override val name: String = this.root.fileName?.toString().orEmpty()

    override suspend fun list(path: String): List<Entry> = io {
        file(path).listDirectoryEntries().mapNotNull { child ->
            try {
                val attributes = child.readAttributes<BasicFileAttributes>()
                Entry(
                    path = if (path.isEmpty()) child.name else "$path/${child.name}",
                    size = if (attributes.isDirectory) 0 else attributes.size(),
                    modified = attributes.lastModifiedTime().toMillis(),
                    isFolder = attributes.isDirectory,
                )
            } catch (_: NoSuchFileException) {
                null
            }
        }
    }

    override suspend fun read(path: String): ByteArray = io { file(path).readBytes() }

    override suspend fun write(path: String, bytes: ByteArray): Unit = write(path) { it.writeBytes(bytes) }

    override suspend fun write(path: String, from: File): Unit = write(path) { from.toPath().copyTo(it) }

    private suspend fun write(path: String, fill: (Path) -> Unit): Unit = io {
        val target = file(path)
        val part = target.resolveSibling(".${UUID.randomUUID()}.part")
        try {
            fill(part)
            part.moveTo(target, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            part.deleteIfExists()
        }
    }

    override suspend fun createFolder(path: String): Unit = io { file(path).createDirectories() }

    override suspend fun move(from: String, to: String): Unit = io { file(from).moveTo(file(to)) }

    override suspend fun delete(path: String): Unit = io { file(path).deleteExisting() }

    private fun file(path: String): Path {
        val file = root.resolve(path).normalize()
        if (!file.startsWith(root)) throw IOException("$path is outside the folder")
        return file
    }

    private suspend fun <T> io(block: () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: NoSuchFileException) {
                throw FileNotFoundException(e.message).apply { initCause(e) }
            }
        }
}
