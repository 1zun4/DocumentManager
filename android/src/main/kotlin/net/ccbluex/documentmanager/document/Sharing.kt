package net.ccbluex.documentmanager.document

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.scan.isPdf

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
suspend fun Shelf.local(context: Context, document: Document): Uri {
    val original = if (isWaiting(document)) null else uri(document)
    return original ?: provided(context, named(document, file(document)))
}

/** @agent claude-opus-5-6 */
private suspend fun named(document: Document, file: File): File =
    withContext(Dispatchers.IO) {
        if (document.isPdf || !isPdf(file)) return@withContext file
        file.copyTo(File(file.parentFile, "${file.nameWithoutExtension}.pdf"), overwrite = true)
    }

/** @agent claude-opus-5-6 */
private fun provided(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** @agent claude-opus-5-6 */
suspend fun handOut(context: Context, name: String, write: (File) -> Unit): Uri {
    val file = File(context.cacheDir, "shared/${UUID.randomUUID()}/$name")
    withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        write(file)
    }
    return provided(context, file)
}

/** @agent claude-opus-5-6 */
suspend fun Shelf.original(context: Context, document: Document): Uri? {
    if (isWaiting(document) || document.progress != null) return null
    val original = archive.original(document) ?: return null
    return handOut(context, File(original.name).name.ifBlank { document.name }) { it.writeBytes(original.bytes) }
}

/** @agent claude-opus-5-5 */
fun share(context: Context, uris: List<Uri>, title: String? = null) {
    if (uris.isEmpty()) return
    val types = uris.map { context.contentResolver.getType(it) ?: "application/pdf" }.distinct()
    val intent =
        if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
    intent.type = types.singleOrNull() ?: "*/*"
    intent.clipData =
        ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    title?.let { intent.putExtra(Intent.EXTRA_SUBJECT, it) }
    context.startActivity(Intent.createChooser(intent, null))
}

/** @agent claude-opus-5-5 */
fun view(context: Context, uri: Uri) {
    val intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, context.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val self = arrayOf(ComponentName(context, MainActivity::class.java))
    context.startActivity(Intent.createChooser(intent, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, self))
}
