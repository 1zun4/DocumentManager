package net.ccbluex.documentmanager.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class SecurityTest {
    @Test
    fun locksWithAes256AndUnlocks() = runBlocking {
        val locked = engine.protect(sample(), "Tr0ub4dor & 3")
        assertTrue(engine.needsPassword(locked))
        open(locked, "Tr0ub4dor & 3") { document ->
            assertEquals(256, document.encryption.length)
            assertEquals(3, document.numberOfPages)
        }
        assertFailsWith<WrongPasswordException> { engine.unlock(locked, "Tr0ub4dor") }
        val unlocked = engine.unlock(locked, "Tr0ub4dor & 3")
        assertFalse(engine.needsPassword(unlocked))
        open(unlocked) { assertFalse(it.isEncrypted) }
        val changed = engine.protect(engine.unlock(locked, "Tr0ub4dor & 3"), "new")
        assertEquals(3, engine.pageCount(engine.unlock(changed, "new")))
    }

    @Test
    fun editsMetadata() = runBlocking {
        val pdf = engine.setMetadata(sample(), Metadata(title = "Rent 2026", author = "Erika", keywords = "rent, flat"))
        val metadata = engine.metadata(pdf)
        assertEquals("Rent 2026", metadata.title)
        assertEquals("Erika", metadata.author)
        assertEquals("", metadata.subject)
        assertEquals("rent, flat", metadata.keywords)
        assertNotNull(metadata.modified)
        assertEquals("", engine.metadata(engine.setMetadata(pdf, metadata.copy(title = " "))).title)
    }

    @Test
    fun sanitizesWhatIsAsked() = runBlocking {
        val pdf =
            engine.mark(
                engine.setMetadata(
                    sample {
                        addAttachment("notes.xml", "<x/>".toByteArray())
                        addLinkAndScript()
                    },
                    Metadata(title = "Secret", author = "Erika"),
                ),
                0,
                Markup.HIGHLIGHT,
                listOf(Quad(android.graphics.RectF(72f, 70f, 200f, 86f))),
            )
        val details = engine.sanitize(pdf, setOf(Cleanup.DETAILS))
        assertEquals("", engine.metadata(details).author)
        assertEquals(1, engine.attachments(details).size)
        val clean = engine.sanitize(pdf, Cleanup.entries.toSet())
        assertTrue(engine.attachments(clean).isEmpty())
        open(clean) { document ->
            assertNull(document.documentCatalog.openAction)
            val annotations = document.getPage(0).annotations
            assertTrue(annotations.none { it is PDAnnotationTextMarkup })
            assertTrue(annotations.single() is PDAnnotationLink)
        }
    }

    @Test
    fun repairsBrokenCrossReferences() = runBlocking {
        val pdf = sample()
        val text = String(pdf, Charsets.ISO_8859_1)
        val broken = text.replaceRange(text.lastIndexOf("startxref"), text.length, "startxref\n999999\n%%EOF\n")
        val repaired = engine.repair(broken.toByteArray(Charsets.ISO_8859_1))
        assertEquals(3, engine.pageCount(repaired))
        assertTrue(String(repaired, Charsets.ISO_8859_1).contains("startxref"))
    }
}
