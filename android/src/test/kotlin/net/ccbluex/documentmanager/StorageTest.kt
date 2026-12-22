package net.ccbluex.documentmanager

import java.io.File
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class StorageTest {
    @TempDir lateinit var cache: File

    @Test
    fun `only the copies of opened documents are no leftovers`() {
        val copies = listOf("shared/1743824279/Brief.pdf", "shared/0/Rechnung.pdf")
        val gone =
            listOf(
                "shared/3c1d2e4f-0000-4000-8000-000000000001/Dokumente.zip",
                "shared/3c1d2e4f-0000-4000-8000-000000000002",
                "shared/photo.jpg",
                "received/3c1d2e4f-0000-4000-8000-000000000003/Brief.pdf",
                "reader123.pdf",
                "text456.tmp",
            )
        (copies + gone).forEach { File(cache, it).apply { parentFile?.mkdirs() }.writeText(it) }
        cache.leftovers().forEach { it.deleteRecursively() }
        val left = cache.walk().filter { it.isFile }.map { it.relativeTo(cache).path }
        assertEquals(copies.toSet(), left.toSet())
    }
}
