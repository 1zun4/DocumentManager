package net.ccbluex.documentmanager.reader

import android.graphics.Color
import android.graphics.PointF
import android.util.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.pdf.engine
import net.ccbluex.documentmanager.pdf.note
import net.ccbluex.documentmanager.pdf.sample
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class WorkingCopyTest {
    @Test
    fun showsNotesOnEveryPhone() = runBlocking {
        val working = WorkingCopy(InstrumentationRegistry.getInstrumentation().targetContext)
        val file = working.next()
        file.writeBytes(engine.note(sample(pages = 1), 0, PointF(500f, 100f), "Pay by Friday"))
        working.open(file).use { document ->
            val page = document.getPageBitmapSource(0).getBitmap(Size(595, 842))
            val yellow = (488 until 512).sumOf { x -> (88 until 112).count { y -> isYellow(page.getPixel(x, y)) } }
            assertTrue(yellow > 50, "$yellow yellow pixels where the note is")
        }
        assertTrue(file.delete())
    }

    private fun isYellow(pixel: Int): Boolean =
        Color.red(pixel) > 200 && Color.green(pixel) > 150 && Color.blue(pixel) < 120
}
