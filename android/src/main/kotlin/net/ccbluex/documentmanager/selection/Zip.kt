package net.ccbluex.documentmanager.selection

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Handover
import net.ccbluex.documentmanager.archive.Labels
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.TooLargeException
import net.ccbluex.documentmanager.document.prepared
import net.ccbluex.documentmanager.scan.isPdf
import net.ccbluex.documentmanager.tools.fileName

/** @agent claude-opus-5-6 */
suspend fun Shelf.zip(
    context: Context,
    name: String,
    documents: List<Document>,
    onProgress: (Int) -> Unit = {},
    onMissing: suspend (List<Document>) -> Boolean = { false },
): File =
    prepared(context, fileName(name, "zip")) { file ->
        Handover(documents, labels(context)).write(file, ::fetch, onProgress, onMissing)
    }

/** @agent claude-opus-5-6 */
private suspend fun Shelf.fetch(document: Document, to: File): String =
    try {
        val original = if (isWaiting(document)) null else archive.original(document)
        if (original == null) copy(document, to) else withContext(Dispatchers.IO) { to.writeBytes(original.bytes) }
        if (isPdf(to)) "pdf" else File(original?.name ?: document.name).extension
    } catch (_: OutOfMemoryError) {
        throw TooLargeException(document.name)
    }

/** @agent claude-opus-5-6 */
private fun labels(context: Context): Labels =
    Labels(
        overview = context.getString(R.string.overview),
        documents = context.getString(R.string.home_title),
        date = context.getString(R.string.review_date),
        sender = context.getString(R.string.review_correspondent),
        title = context.getString(R.string.review_title_field),
        type = context.getString(R.string.review_type),
        project = context.getString(R.string.review_project),
        amount = context.getString(R.string.payment_amount),
        currency = context.getString(R.string.payment_currency),
        paidOn = context.getString(R.string.overview_paid_on),
        file = context.getString(R.string.overview_file),
        total = context.getString(R.string.overview_total),
        paid = context.getString(R.string.payment_paid),
        unpaid = context.getString(R.string.home_unpaid_title),
    )
