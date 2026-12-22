package net.ccbluex.documentmanager.archive

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** @agent claude-opus-5-5 */
class SubfolderTest {
    @Test
    fun `keeps the archive inside its folder`() = runBlocking {
        val share = MemoryFiles()
        share.createFolder("Scans/Belege")
        share.write("Other.pdf", byteArrayOf(1))
        val archive = FolderArchive(Subfolder(share, "Scans/Belege"))
        val saved = archive.save(listOf("Steuer"), Details(title = "Quittung"), byteArrayOf(2))
        assertEquals(listOf("Steuer"), saved.project)
        assertEquals(listOf(saved.id), archive.load().documents.map { it.id })
        assertContentEquals(byteArrayOf(2), share.read("Scans/Belege/${saved.path}"))
        assertEquals("Belege", Subfolder(share, "Scans/Belege").name)
    }
}
