package net.ccbluex.documentmanager.reader

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.pdf.EditablePdfDocument
import androidx.pdf.PdfDocument
import androidx.pdf.RenderParams
import androidx.pdf.SandboxedPdfLoader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.pdf.sample
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class SequentialDocumentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File.createTempFile("sample", ".pdf", context.cacheDir)

    @After
    fun tearDown() {
        file.delete()
    }

    @Test
    fun answersCallsMadeAtTheSameTime() = runBlocking {
        file.writeBytes(sample())
        val opened =
            SandboxedPdfLoader(context)
                .openDocument(
                    Uri.fromFile(file),
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                    null,
                    RenderParams(RenderParams.RENDER_MODE_FOR_DISPLAY),
                )
        SequentialDocument(opened as EditablePdfDocument).use { document ->
            val alone = document.answer(0)
            val together = List(60) { async(Dispatchers.IO) { document.answer(it % 3) } }.awaitAll()
            assertEquals(setOf(alone), together.toSet())
        }
    }

    private suspend fun PdfDocument.answer(page: Int): List<Int> {
        val picture = getPageBitmapSource(page).getBitmap(Size(595, 842))
        val info = getPageInfo(page)
        return listOf(picture.width, picture.height, info.width, info.height)
    }
}
