package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
abstract class FilesContract {
    protected abstract fun files(): Files

    @Test
    fun `writes, lists and reads a file with any name`() = test { folder ->
        val path = "$folder/2026-12-03 Müller & Söhne - Rechnung #1 + 50%.pdf"
        write(path, "first".toByteArray())

        val entry = list(folder).single()
        assertEquals(Entry(path, 5, entry.modified), entry)
        assertTrue(abs(entry.modified - System.currentTimeMillis()) < 3_600_000, "modified ${entry.modified}")
        assertContentEquals("first".toByteArray(), read(path))
        val copy = File.createTempFile("copy", ".pdf").apply { writeText("something longer") }
        copy(path, copy)
        assertEquals("first", copy.readText())
        write("$folder/b.pdf", copy)
        assertContentEquals("first".toByteArray(), read("$folder/b.pdf"))
        delete("$folder/b.pdf")
        assertFailsWith<FileNotFoundException> { copy("$folder/missing.pdf", copy) }
        copy.delete()
        assertTrue(Entry(folder, isFolder = true) in list("").map { it.copy(modified = 0) })
    }

    @Test
    fun `replaces a file and leaves no part file`() = test { folder ->
        write("$folder/a.pdf", "first".toByteArray())
        write("$folder/a.pdf", "second, longer".toByteArray())

        assertContentEquals("second, longer".toByteArray(), read("$folder/a.pdf"))
        assertEquals(listOf("$folder/a.pdf"), list(folder).map { it.path })
    }

    @Test
    fun `reports missing files and folders`() = test { folder ->
        assertFailsWith<FileNotFoundException> { read("$folder/missing.pdf") }
        assertFailsWith<FileNotFoundException> { list("$folder/missing") }
        assertFailsWith<FileNotFoundException> { read("$folder/missing/a.pdf") }
        assertFailsWith<FileNotFoundException> { delete("$folder/missing.pdf") }
        assertFailsWith<IOException> { move("$folder/missing.pdf", "$folder/a.pdf") }
        assertFailsWith<IOException> { write("$folder/missing/a.pdf", "a".toByteArray()) }
    }

    @Test
    fun `creates nested folders once`() = test { folder ->
        createFolder("$folder/Steuer 2026/Belege & Quittungen #1")
        createFolder("$folder/Steuer 2026/Belege & Quittungen #1")

        assertEquals(
            listOf(Entry("$folder/Steuer 2026/Belege & Quittungen #1", isFolder = true)),
            list("$folder/Steuer 2026").map { it.copy(modified = 0) },
        )
    }

    @Test
    fun `moves files and folders but never over another file`() = test { folder ->
        write("$folder/a.pdf", "a".toByteArray())
        write("$folder/b.pdf", "b".toByteArray())
        createFolder("$folder/Archiv 2025")

        assertFailsWith<IOException> { move("$folder/a.pdf", "$folder/b.pdf") }
        assertContentEquals("b".toByteArray(), read("$folder/b.pdf"))
        move("$folder/a.pdf", "$folder/Archiv 2025/Ä + 50%.pdf")
        assertFailsWith<FileNotFoundException> { read("$folder/a.pdf") }
        move("$folder/Archiv 2025", "$folder/Archiv")
        assertContentEquals("a".toByteArray(), read("$folder/Archiv/Ä + 50%.pdf"))
        assertEquals(listOf("$folder/Archiv", "$folder/b.pdf"), list(folder).map { it.path }.sorted())
    }

    @Test
    fun `keeps both files when another folder has the name`() = test { folder ->
        createFolder("$folder/.hidden")
        write("$folder/a.pdf", "a".toByteArray())
        write("$folder/.hidden/a.pdf", "b".toByteArray())

        assertFailsWith<IOException> { move("$folder/a.pdf", "$folder/.hidden/a.pdf") }
        assertContentEquals("a".toByteArray(), read("$folder/a.pdf"))
        assertContentEquals("b".toByteArray(), read("$folder/.hidden/a.pdf"))
        assertEquals(listOf("$folder/.hidden", "$folder/a.pdf"), list(folder).map { it.path }.sorted())
    }

    @Test
    fun `writes from two sides never mix`() = test { folder ->
        val sides = listOf("a", "b").map { it.repeat(300_000).toByteArray() }
        coroutineScope {
            sides.forEach { bytes ->
                launch {
                    try {
                        write("$folder/a.pdf", bytes)
                    } catch (_: IOException) {}
                }
            }
        }

        val stored = read("$folder/a.pdf")
        assertTrue(sides.any { it.contentEquals(stored) })
        assertEquals(listOf("$folder/a.pdf"), list(folder).map { it.path })
    }

    @Test
    fun `carries an archive through every change`() = test { folder ->
        val archive = FolderArchive(Subfolder(this, folder))
        val first =
            archive.save(listOf("Wohnung", "Strom & Gas"), Details("Abschlag #1", type = "Rechnung"), ByteArray(3))
        val second = archive.save(listOf("wohnung", "Strom & Gas"), Details("Abschlag #1"), ByteArray(4))
        archive.update(first, ByteArray(5)) { it.copy(title = "Abschlag 50%") }
        archive.move(first, emptyList())
        archive.update(first) { it.copy(isPaid = true) }
        archive.restore(archive.delete(first))
        archive.delete(second)
        archive.group(listOf("Wohnung"), "Privat")

        val contents = archive.load()
        val stored = contents.documents.single()
        assertEquals(
            listOf(first.id, "Abschlag 50%", "Rechnung"),
            stored.details.run { listOf(stored.id, title, type) },
        )
        assertContentEquals(ByteArray(5), archive.read(stored))
        assertEquals(listOf(second.id), archive.trash().map { it.id }.filterNot { first.id in it })
        assertEquals(contents, archive.load(contents))
        assertEquals(contents, archive.load())
    }

    @Test
    fun `deletes files and empty folders only`() = test { folder ->
        createFolder("$folder/Leer")
        createFolder("$folder/Voll")
        write("$folder/Voll/a.pdf", "a".toByteArray())

        assertFailsWith<IOException> { delete("$folder/Voll") }
        assertContentEquals("a".toByteArray(), read("$folder/Voll/a.pdf"))
        delete("$folder/Voll/a.pdf")
        delete("$folder/Voll")
        delete("$folder/Leer")
        assertEquals(emptyList(), list(folder))
    }

    private fun test(block: suspend Files.(String) -> Unit): Unit = runBlocking {
        val files = files()
        val folder = "Contract äö #&+% ${UUID.randomUUID().toString().take(8)}"
        files.createFolder(folder)
        try {
            files.block(folder)
        } finally {
            files.clear(folder)
            (files as? AutoCloseable)?.close()
        }
    }

    private suspend fun Files.clear(path: String) {
        list(path).forEach { if (it.isFolder) clear(it.path) else delete(it.path) }
        delete(path)
    }
}
