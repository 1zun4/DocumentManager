package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.cos.COSUpdateInfo
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentGroup
import com.tom_roush.pdfbox.pdmodel.graphics.optionalcontent.PDOptionalContentProperties
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDXFAResource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.PlacedWord
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class BlackoutTest {
    private val places =
        listOf(
            "Text",
            "Invisible",
            "Outside",
            "Covered",
            "Layer",
            "Replacement",
            "Note",
            "Author",
            "Link",
            "Field",
            "Xfa",
            "Attachment",
            "Filename",
            "Title",
            "Keyword",
            "Xmp",
            "Bookmark",
            "Alternative",
            "Expansion",
            "Destination",
            "Label",
            "Script",
            "Private",
            "Comment",
            "Revision",
        )

    private fun secret(place: String) = "Geheim${place}4711"

    private fun words(pdf: ByteArray, page: Int = 0): List<PlacedWord> = runBlocking {
        engine.words(pdf, listOf(page)).toList().single().second
    }

    private fun List<PlacedWord>.areaOf(text: String): Area = first { text in it.text }.area

    private fun keep(name: String, pdf: ByteArray) {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        File(folder, "blackout").apply { mkdirs() }.resolve("$name.pdf").writeBytes(pdf)
    }

    @Test
    fun nothingOfTheOldFileIsLeft() = runBlocking {
        val source = everywhere()
        val secrets = places.map(::secret)
        assertEquals(emptySet(), secrets.toSet() - leaks(source, secrets), "the search finds every hiding place")
        assertContains(engine.text(source)[2], "Third page")
        val words = words(source)
        val boxes = mapOf(0 to listOf(words.areaOf(secret("Text")), words.areaOf(secret("Field"))))
        val copy = engine.blackOut(source, boxes)
        keep("everywhere", source)
        keep("everywhere-blacked-out", copy)
        assertEquals(emptySet(), leaks(copy, secrets))
        assertEquals(emptySet(), leaks(copy, listOf("Geheim", "4711")))
        assertEquals(engine.pageSizes(source).map { it.width }, engine.pageSizes(copy).map { it.width })
        assertContains(engine.text(copy)[0], "This stays readable")
        assertContains(engine.text(copy)[2], "Third page")
        assertEquals(emptySet(), keys(copy) - known, "only what a picture with text needs")
    }

    @Test
    fun aPageIsOnePictureWithTheBoxInItsPixels() {
        listOf(0, 90, 180, 270).forEach { turn ->
            check("turned-$turn", text(turn), "Kontonummer")
            check("cropped-$turn", text(turn, PDRectangle(60f, 420f, 460f, 380f)), "Kontonummer")
        }
    }

    @Test
    fun aScanWithTextBehindItLosesBoth() = runBlocking {
        val lines = listOf("Sehr geehrte Damen und Herren", "Kontonummer 0004410238", "vielen Dank")
        val bare = engine.append(null, listOf(ScannedPage(scan(lines).jpeg())))
        val scanned = engine.searchable(bare) ?: error("no text")
        check("scan", scanned, "0004410238")
        check("scan-without-text", bare, "0004410238")
        assertContains(engine.text(File(folder(), "scan.pdf").readBytes()).single(), "vielen Dank")
    }

    @Test
    fun aFormEntryIsCovered() {
        check("form", sample(pages = 1) { addTextField("Hollerbach") }, "Hollerbach")
    }

    @Test
    fun aWatermarkIsNoWordToSnapTo() = runBlocking {
        val marked = engine.watermark(text(0), "KOPIE", 0.3f)
        assertEquals(words(text(0)).map { it.text }, words(marked).map { it.text })
    }

    @Test
    fun aLockedPdfHasToBeOpenedFirst() = runBlocking {
        val locked = engine.protect(text(0), "geburtstag")
        assertFailsWith<LockedPdfException> { engine.blackOut(locked, emptyMap()) }
        val open = engine.unlock(locked, "geburtstag")
        val copy = check("unlocked", open, "Kontonummer")
        assertFalse(engine.needsPassword(copy))
    }

    @Test
    fun aPageWithoutABoxBringsNothingAlong() = runBlocking {
        val source = sample(pages = 3)
        val copy = engine.blackOut(source, mapOf(0 to listOf(Area(60f, 60f, 200f, 90f))))
        open(copy) { document ->
            document.pages.forEach { page ->
                val pictures = page.resources.xObjectNames.map { page.resources.getXObject(it) }
                assertEquals(1, pictures.size)
                assertTrue(pictures.single() is PDImageXObject)
                val fonts = page.resources.fontNames.map { page.resources.getFont(it).name }
                assertTrue(fonts.all { it.endsWith("LiberationSans") }, "$fonts")
            }
        }
        assertContains(engine.text(copy)[1], "Page 2")
        assertContains(engine.text(copy)[2], "quick brown fox")
    }

    private fun folder() =
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "blackout").apply { mkdirs() }

    private fun check(name: String, source: ByteArray, secret: String): ByteArray = runBlocking {
        val area = words(source).areaOf(secret)
        val copy = engine.blackOut(source, mapOf(0 to listOf(area)))
        keep(name, copy)
        val after = picture(copy)
        val before = engine.render(source, 0, after.width)
        val box = before.around(area, after.width / engine.pageSizes(source)[0].width)
        assertTrue(before.dark(box) > 200, "$name: there was something below the box")
        assertEquals(before.dark(box), before.dark(Rect(box).apply { inset(-3, -3) }), "$name: nothing sticks out")
        assertEquals(box.width() * box.height(), after.dark(box, 60), "$name: the box is black everywhere")
        assertTrue(before.dark(Rect(0, 0, after.width, after.height)) > before.dark(box) * 2)
        assertEquals(emptySet(), leaks(copy, listOf(secret)), name)
        assertTrue(words(copy).none { secret in it.text }, name)
        copy
    }

    private fun picture(copy: ByteArray): Bitmap =
        open(copy) { document ->
            val resources = document.getPage(0).resources
            (resources.getXObject(resources.xObjectNames.single()) as PDImageXObject).image
        }

    private fun Bitmap.around(area: Area, scale: Float): Rect {
        val box = aroundInk(area, scale)
        return Rect(
            floor(box.left * scale).toInt(),
            floor(box.top * scale).toInt(),
            ceil(box.right * scale).toInt(),
            ceil(box.bottom * scale).toInt(),
        )
    }

    @Test
    fun aBoxThatCutsALetterCoversAllOfIt() = runBlocking {
        val source = text(0)
        val word = words(source).areaOf("0004410238")
        val tight = Area(word.left + 2, word.top + 4, word.right - 2, word.bottom - 4)
        val after = picture(engine.blackOut(source, mapOf(0 to listOf(tight))))
        val scale = after.width / engine.pageSizes(source)[0].width
        val before = engine.render(source, 0, after.width)
        val whole = before.around(word, scale)
        val around = Rect(whole).apply { inset(-3, -3) }
        val covered = after.dark(around, 60)
        val left = (before.dark(around) + covered) - after.dark(around)
        assertTrue(left >= before.dark(around), "every dark pixel of the number is below the box")
        assertTrue(covered > whole.width() * whole.height() / 2)
    }

    private fun Bitmap.dark(area: Rect, limit: Int = 128): Int {
        val pixels = IntArray(area.width() * area.height())
        getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
        return pixels.count { Color.red(it) < limit && Color.green(it) < limit && Color.blue(it) < limit }
    }

    private fun text(turn: Int, crop: PDRectangle? = null): ByteArray =
        PDDocument().use { document ->
            engine
            val page = PDPage(PDRectangle.A4).apply { rotation = turn }
            document.addPage(page)
            page.contents(
                document,
                """
                BT /F1 12 Tf 100 700 Td (Vertragspartner und Anschrift stehen auf der ersten Seite) Tj ET
                BT /F1 12 Tf 100 650 Td (Die Kontonummer 0004410238 bleibt gleich) Tj ET
                BT /F1 12 Tf 100 600 Td (Bitte geben Sie sie bei jeder Zahlung an) Tj ET
            """,
            )
            crop?.let { page.cropBox = it }
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }

    private fun PDPage.contents(document: PDDocument, content: String) {
        val fonts = resources ?: PDResources().also { resources = it }
        fonts.put(COSName.getPDFName("F1"), PDType1Font.HELVETICA)
        setContents(PDStream(document, ByteArrayInputStream(content.toByteArray()), COSName.FLATE_DECODE))
    }

    private fun everywhere(): ByteArray {
        engine
        val first =
            PDDocument().use { document ->
                repeat(3) { document.addPage(PDPage(PDRectangle.A4)) }
                document.fillPages()
                document.fillNotes()
                document.fillCatalog()
                document.addTextOnly(2, secret("Revision"))
                ByteArrayOutputStream().also { document.save(it) }.toByteArray()
            }
        return PDDocument.load(first).use { document ->
            document.addTextOnly(2, "Third page")
            val changed = document.getPage(2)
            val path = listOf(document.documentCatalog, document.pages, changed) + changed.contentStreams.asSequence()
            path.map { it.cosObject }.filterIsInstance<COSUpdateInfo>().forEach { it.isNeedToBeUpdated = true }
            ByteArrayOutputStream().also { document.saveIncremental(it) }.toByteArray()
        }
    }

    private fun PDDocument.addTextOnly(page: Int, text: String) =
        getPage(page).contents(this, "BT /F1 24 Tf 72 700 Td ($text with ordinary words) Tj ET")

    private fun PDDocument.fillPages() {
        addTextOnly(1, "Second page")
        val page = getPage(0)
        page.cropBox = PDRectangle(20f, 40f, 555f, 780f)
        val layer = PDOptionalContentGroup("layer")
        documentCatalog.ocProperties =
            PDOptionalContentProperties().apply {
                addGroup(layer)
                setGroupEnabled(layer, false)
            }
        page.resources = PDResources().apply { put(COSName.getPDFName("MC0"), layer) }
        page.contents(
            this,
            """
            BT /F1 14 Tf 72 760 Td (This stays readable for everybody) Tj ET
            BT /F1 14 Tf 72 700 Td (${secret("Text")}) Tj ET
            BT /F1 14 Tf 3 Tr 72 660 Td (${secret("Invisible")}) Tj 0 Tr ET
            BT /F1 14 Tf 72 10 Td (${secret("Outside")}) Tj ET
            BT /F1 14 Tf 72 500 Td (${secret("Covered")}) Tj ET 1 g 60 490 300 30 re f 0 g
            /OC /MC0 BDC BT /F1 14 Tf 72 460 Td (${secret("Layer")}) Tj ET EMC
            /Span <</ActualText (${secret("Replacement")})>> BDC BT /F1 14 Tf 72 420 Td (short) Tj ET EMC
        """,
        )
        val comment = secret("Comment").toByteArray()
        val jpeg = picture().jpeg()
        val marked =
            jpeg.copyOf(2) + byteArrayOf(-1, 0xFE.toByte(), 0, (comment.size + 2).toByte()) + comment + jpeg.drop(2)
        val image = JPEGFactory.createFromByteArray(this, marked)
        PDPageContentStream(this, getPage(1), PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.drawImage(image, 72f, 300f, 300f, 225f)
        }
        page.cosObject.setItem(COSName.getPDFName("Thumb"), image)
        page.cosObject.setItem(COSName.getPDFName("PieceInfo"), dictionary("Private" to secret("Private")))
    }

    private fun PDDocument.fillNotes() {
        addTextField(secret("Field"))
        documentCatalog.acroForm.xfa =
            PDXFAResource(COSStream().apply { createOutputStream().use { it.write(secret("Xfa").toByteArray()) } })
        val note =
            PDAnnotationText().apply {
                contents = secret("Note")
                titlePopup = secret("Author")
                rectangle = PDRectangle(500f, 700f, 20f, 20f)
            }
        val link =
            PDAnnotationLink().apply {
                rectangle = PDRectangle(72f, 300f, 100f, 20f)
                action = PDActionURI().apply { uri = "https://example.com/${secret("Link")}" }
            }
        getPage(0).annotations = getPage(0).annotations + note
        getPage(1).annotations = listOf(link)
    }

    private fun PDDocument.fillCatalog() {
        addAttachment("${secret("Filename")}.xml", "<iban>${secret("Attachment")}</iban>".toByteArray())
        val outline = PDDocumentOutline()
        outline.addLast(
            PDOutlineItem().apply {
                title = secret("Bookmark")
                setDestination(getPage(0))
            }
        )
        documentInformation.title = secret("Title")
        documentInformation.keywords = secret("Keyword")
        documentCatalog.apply {
            documentOutline = outline
            openAction = PDActionJavaScript("app.alert('${secret("Script")}')")
            metadata = PDMetadata(this@fillCatalog, ByteArrayInputStream("<x>${secret("Xmp")}</x>".toByteArray()))
        }
        val catalog = documentCatalog.cosObject
        val target = COSArray().apply { add(getPage(0)) }
        catalog.setItem(COSName.DESTS, COSDictionary().apply { setItem(secret("Destination"), target) })
        val labels = COSArray().apply { add(COSInteger.ZERO) }
        labels.add(dictionary("P" to secret("Label")))
        catalog.setItem(COSName.PAGE_LABELS, COSDictionary().apply { setItem(COSName.NUMS, labels) })
        val element = dictionary("Alt" to secret("Alternative"), "E" to secret("Expansion"))
        element.setItem(COSName.PG, getPage(0))
        catalog.setItem(COSName.STRUCT_TREE_ROOT, COSDictionary().apply { setItem(COSName.K, element) })
    }

    private fun dictionary(vararg entries: Pair<String, String>) =
        COSDictionary().apply { entries.forEach { (key, value) -> setItem(key, COSString(value)) } }

    private val known =
        setOf(
            "Type",
            "Version",
            "Root",
            "ID",
            "Im1",
            "F1",
            "Size",
            "Prev",
            "Pages",
            "Kids",
            "Count",
            "Parent",
            "MediaBox",
            "Resources",
            "Contents",
            "XObject",
            "Font",
            "Subtype",
            "Width",
            "Height",
            "BitsPerComponent",
            "ColorSpace",
            "Filter",
            "Length",
            "BaseFont",
            "Encoding",
            "DescendantFonts",
            "ToUnicode",
            "CIDSystemInfo",
            "Registry",
            "Ordering",
            "Supplement",
            "FontDescriptor",
            "W",
            "CIDToGIDMap",
            "FontName",
            "FontBBox",
            "FontFile2",
            "Flags",
            "ItalicAngle",
            "Ascent",
            "Descent",
            "CapHeight",
            "XHeight",
            "StemV",
            "FontFamily",
            "FontStretch",
            "FontWeight",
            "CIDSet",
            "Length1",
        )
}
