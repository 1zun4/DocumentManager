package net.ccbluex.documentmanager.reader

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.util.Size
import android.util.SparseArray
import androidx.core.util.putAll
import androidx.pdf.EditablePdfDocument
import androidx.pdf.PdfDocument
import androidx.pdf.content.PageMatchBounds
import androidx.pdf.content.PageSelection
import androidx.pdf.models.FormWidgetInfo
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** @agent claude-opus-5-6 */
internal class SequentialDocument(private val document: EditablePdfDocument) : EditablePdfDocument by document {
    private val turn = Mutex()

    override suspend fun getPageInfo(pageNumber: Int): PdfDocument.PageInfo = turn.withLock {
        document.getPageInfo(pageNumber)
    }

    override suspend fun getPageInfo(pageNumber: Int, pageInfoFlags: Long): PdfDocument.PageInfo = turn.withLock {
        document.getPageInfo(pageNumber, pageInfoFlags)
    }

    override suspend fun getPageContent(pageNumber: Int): PdfDocument.PdfPageContent? = turn.withLock {
        document.getPageContent(pageNumber)
    }

    override suspend fun getPageLinks(pageNumber: Int): PdfDocument.PdfPageLinks = turn.withLock {
        document.getPageLinks(pageNumber)
    }

    override suspend fun getFormWidgetInfos(pageNum: Int, types: Long): List<FormWidgetInfo> = turn.withLock {
        document.getFormWidgetInfos(pageNum, types)
    }

    override suspend fun getSelectionBounds(pageNumber: Int, start: PointF, stop: PointF): PageSelection? =
        turn.withLock {
            document.getSelectionBounds(pageNumber, start, stop)
        }

    override suspend fun searchDocument(query: String, pageRange: IntRange): SparseArray<List<PageMatchBounds>> {
        val found = SparseArray<List<PageMatchBounds>>()
        pageRange.forEach { page -> found.putAll(turn.withLock { document.searchDocument(query, page..page) }) }
        return found
    }

    override fun getPageBitmapSource(pageNumber: Int): PdfDocument.BitmapSource {
        val source = document.getPageBitmapSource(pageNumber)
        return object : PdfDocument.BitmapSource by source {
            override suspend fun getBitmap(scaledPageSizePx: Size, tileRegion: Rect?): Bitmap = turn.withLock {
                source.getBitmap(scaledPageSizePx, tileRegion)
            }
        }
    }
}
