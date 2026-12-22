package net.ccbluex.documentmanager.archive

import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class DocumentTreeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = "Test ${UUID.randomUUID()}"
    private val root = tree()
    private val files = Subfolder(root, folder)

    private fun tree(): DocumentTree {
        val granted = context.contentResolver.persistedUriPermissions.map { it.uri }
        val uri = granted.firstOrNull { it.lastPathSegment in setOf("primary:Documents/Contract", "home:Contract") }
        assumeTrue("Add the phone folder Documents/Contract as a library first", uri != null)
        return DocumentTree(context, checkNotNull(uri))
    }

    @Before fun setUp() = runBlocking { root.createFolder(folder) }

    @After fun tearDown() = runBlocking { root.delete(folder) }

    private suspend fun names(path: String = ""): List<String> = files.list(path).map { it.name }.sorted()

    @Test
    fun replacesAFileAndLeavesNothingBehind() = runBlocking {
        files.write("Müller & Söhne #1.pdf", byteArrayOf(1))
        files.write("Müller & Söhne #1.pdf", byteArrayOf(2, 2))
        Subfolder(tree(), folder).write("Müller & Söhne #1.pdf", byteArrayOf(3, 3, 3))
        assertContentEquals(byteArrayOf(3, 3, 3), files.read("Müller & Söhne #1.pdf"))
        assertEquals(listOf("Müller & Söhne #1.pdf"), names())
        assertEquals(3, files.list("").single().size)
    }

    @Test
    fun putsAFileBackWhoseReplacementNeverArrived() = runBlocking {
        files.write("a.pdf", byteArrayOf(1))
        files.move("a.pdf", ".a.pdf.dm-replaced")
        assertEquals(listOf("a.pdf"), Subfolder(tree(), folder).list("").map { it.name })
        assertContentEquals(byteArrayOf(1), files.read("a.pdf"))

        files.write(".a.pdf.dm-replaced", byteArrayOf(2))
        assertEquals(listOf("a.pdf"), names())
        assertContentEquals(byteArrayOf(1), files.read("a.pdf"))
    }

    @Test
    fun movesWithoutOverwriting() = runBlocking {
        files.createFolder("B/.hidden")
        files.write("a.pdf", byteArrayOf(1))
        files.write("b.pdf", byteArrayOf(2))
        files.write("B/a.pdf", byteArrayOf(3))
        files.write("B/.hidden/b.pdf", byteArrayOf(4))
        assertFailsWith<IOException> { files.move("a.pdf", "b.pdf") }
        assertFailsWith<IOException> { files.move("a.pdf", "B/a.pdf") }
        assertFailsWith<IOException> { files.move("a.pdf", "B/.hidden/b.pdf") }
        assertEquals(listOf("B", "a.pdf", "b.pdf"), names())
        assertContentEquals(byteArrayOf(1), files.read("a.pdf"))
        assertContentEquals(byteArrayOf(2), files.read("b.pdf"))

        files.move("a.pdf", "B/b.pdf")
        files.move("B/.hidden/b.pdf", "a.pdf")
        assertEquals(listOf(".hidden", "a.pdf", "b.pdf"), names("B"))
        assertContentEquals(byteArrayOf(1), files.read("B/b.pdf"))
        assertContentEquals(byteArrayOf(4), files.read("a.pdf"))
    }

    @Test
    fun reportsWhatIsGoneAsMissing() =
        runBlocking<Unit> {
            files.createFolder("A")
            files.write("A/a.pdf", byteArrayOf(1))
            files.list("A")
            tree().delete("$folder/A")
            assertFailsWith<FileNotFoundException> { files.read("A/a.pdf") }
            assertFailsWith<FileNotFoundException> { files.list("A") }
            assertFailsWith<FileNotFoundException> { files.write("A/a.pdf", byteArrayOf(1)) }
            assertFailsWith<FileNotFoundException> { files.move("A/a.pdf", "a.pdf") }
            assertFailsWith<FileNotFoundException> { files.delete("A/a.pdf") }
        }

    @Test
    fun turnsAMissingPermissionIntoAnIoException() =
        runBlocking<Unit> {
            val uri =
                DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Podcasts")
            val foreign = DocumentTree(context, uri)
            assertFailsWith<IOException> { foreign.list("") }
            assertFailsWith<IOException> { foreign.write("a.pdf", byteArrayOf(1)) }
            assertFailsWith<IOException> { foreign.createFolder("A") }
        }

    @Test
    fun writesFromTwoSidesNeverMix() = runBlocking {
        val sides = listOf(1, 2).map { side -> ByteArray(300_000) { side.toByte() } }
        coroutineScope { sides.forEach { launch { files.write("a.pdf", it) } } }
        val stored = files.read("a.pdf")
        assertTrue(sides.any { it.contentEquals(stored) })
        assertEquals(listOf("a.pdf"), names())
    }

    @Test
    fun carriesAnArchiveThroughEveryChange() = runBlocking {
        val archive = FolderArchive(files)
        val first = archive.save(listOf("Kunde: Meier"), Details("strom", type = "Rechnung"), ByteArray(3))
        val second = archive.save(listOf("kunde meier"), Details("strom"), ByteArray(4))
        archive.update(first, ByteArray(5)) { it.copy(title = "Strom") }
        archive.save(emptyList(), Details("Strom"), ByteArray(6))
        archive.move(first, emptyList())
        archive.update(first) { it.copy(isPaid = true) }
        archive.restore(archive.delete(first))
        archive.delete(second)
        archive.group(listOf("Kunde Meier"), "Kunden")

        val contents = FolderArchive(Subfolder(tree(), folder)).load()
        val stored = contents.document(first.id) ?: error("missing")
        assertEquals(listOf("Strom", "Rechnung", true), stored.details.run { listOf(title, type, isPaid) })
        assertContentEquals(ByteArray(5), archive.read(stored))
        assertEquals(2, contents.documents.size)
        assertEquals(listOf(second.id), archive.trash().map { it.id }.filterNot { first.id in it })
        assertEquals(contents, archive.load(contents))
    }
}
