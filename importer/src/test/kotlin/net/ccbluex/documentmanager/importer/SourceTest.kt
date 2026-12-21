package net.ccbluex.documentmanager.importer

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class SourceTest {
    @Test
    fun `folders become the project, cut to the depth`() {
        val source = Source(File("a.pdf"), listOf("Business", "Buchhaltung", "Steuer", "2025", "Ausgaben"), 4)
        assertEquals(listOf("Business", "Buchhaltung", "Steuer", "2025"), source.project)
    }

    @Test
    fun `underscores in folder names read as spaces`() {
        val source = Source(File("a.pdf"), listOf("Personal", "Vertrag_Strom"), 4)
        assertEquals(listOf("Personal", "Vertrag Strom"), source.project)
    }

    @Test
    fun `files below a folder starting with an underscore are left to the classifier`() {
        assertNull(Source(File("a.pdf"), listOf("Business", "Mailbox", "_extracted", "Personal"), 4).project)
    }

    @Test
    fun `listing keeps documents and skips hidden folders and other files`() {
        val root = createTempDirectory().toFile()
        try {
            File(root, "Personal/Wohnung").mkdirs()
            File(root, "Personal/Wohnung/Vertrag.pdf").writeText("x")
            File(root, "Personal/notes.txt").writeText("x")
            File(root, ".cache").mkdirs()
            File(root, ".cache/copy.pdf").writeText("x")
            assertEquals(listOf(listOf("Personal", "Wohnung")), sources(root, 4).map { it.project })
        } finally {
            root.deleteRecursively()
        }
    }
}
