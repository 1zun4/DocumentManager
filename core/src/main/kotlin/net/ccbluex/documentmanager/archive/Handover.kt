package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.Formula
import net.ccbluex.documentmanager.Spreadsheet
import net.ccbluex.documentmanager.payment.sums

/** @agent claude-opus-5-6 */
public data class Labels(
    val overview: String,
    val documents: String,
    val date: String,
    val sender: String,
    val title: String,
    val type: String,
    val project: String,
    val amount: String,
    val currency: String,
    val paidOn: String,
    val file: String,
    val total: String,
    val paid: String,
    val unpaid: String,
)

/** @agent claude-opus-5-6 */
public class Handover(
    private val documents: List<Document>,
    private val labels: Labels,
    private val patience: Duration = 2.seconds,
) {
    private val files = mutableListOf<Pair<Document, String>>()
    private val taken = mutableSetOf<String>()

    public suspend fun write(
        to: File,
        fetch: suspend (Document, File) -> String,
        onProgress: (Int) -> Unit,
        onMissing: suspend (List<Document>) -> Boolean,
    ): Unit =
        withContext(Dispatchers.IO) {
            val part = File("${to.path}.part")
            try {
                ZipOutputStream(to.outputStream().buffered()).use { zip ->
                    var missing = documents
                    do {
                        missing = pack(missing, zip, part, fetch, onProgress)
                    } while (missing.isNotEmpty() && onMissing(missing))
                    zip.putNextEntry(ZipEntry("${labels.overview}.xlsx"))
                    overview().write(zip)
                    zip.closeEntry()
                }
            } finally {
                part.delete()
            }
        }

    private suspend fun pack(
        documents: List<Document>,
        zip: ZipOutputStream,
        part: File,
        fetch: suspend (Document, File) -> String,
        onProgress: (Int) -> Unit,
    ): List<Document> {
        val failed = mutableListOf<Document>()
        documents.forEachIndexed { index, document ->
            val start = TimeSource.Monotonic.markNow()
            val extension =
                try {
                    fetch(document, part)
                } catch (e: IOException) {
                    if (part.absoluteFile.parentFile.usableSpace < 5_000_000) throw e
                    failed += document
                    if (start.elapsedNow() > patience) return documents.drop(index + 1) + failed
                    return@forEachIndexed
                }
            val name = name(document, extension)
            zip.putNextEntry(ZipEntry("${labels.documents}/$name"))
            part.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            files += document to name
            onProgress(files.size)
        }
        return failed
    }

    private fun name(document: Document, extension: String): String {
        val isNamed = document.details.title.isNotBlank()
        val name = if (isNamed) document.details.fileName(document.date) else clean(document.name)
        val file = listOf(name.substringBeforeLast('.'), extension).filter { it.isNotEmpty() }.joinToString(".")
        return unique(file, taken).also { taken += it.lowercase() }
    }

    private fun overview(): Spreadsheet {
        val sheet = Spreadsheet(labels.overview, widths = listOf(12, 28, 40, 20, 24, 12, 10, 12, 60))
        val headings = labels.run { listOf(date, sender, title, type, project, amount, currency, paidOn, file) }
        sheet.add(headings, isBold = true)
        files.sortedBy { (_, file) -> file.lowercase() }.forEach { (document, file) -> sheet.add(row(document, file)) }
        val last = sheet.size
        val sums = files.mapNotNull { (document, _) -> document.details.payment?.amount }.sums()
        if (sums.isNotEmpty()) sheet.add(emptyList())
        sums.forEach { sum ->
            val formula = Formula("SUMIF(G2:G$last,G${sheet.size + 1},F2:F$last)", sum.decimal)
            sheet.add(listOf(null, null, null, null, labels.total, formula, sum.currency), isBold = true)
        }
        return sheet
    }

    private fun row(document: Document, file: String): List<Any?> {
        val details = document.details
        val amount = details.payment?.amount
        val status =
            when {
                document.isUnpaid -> labels.unpaid
                details.isKnownPaid -> labels.paid
                else -> null
            }
        return listOf(
            document.date,
            details.correspondent,
            document.title,
            details.type,
            document.project.joinToString(" / ").ifEmpty { null },
            amount?.decimal,
            amount?.currency,
            details.paidOn ?: status,
            file,
        )
    }
}
