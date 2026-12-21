package net.ccbluex.documentmanager.archive

import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** @agent claude-opus-5-5 */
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
        assertFailsWith<IOException> { list("$folder/missing") }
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
