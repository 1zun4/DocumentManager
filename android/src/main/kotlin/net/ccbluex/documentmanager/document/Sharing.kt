package net.ccbluex.documentmanager.document

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf

/** @agent claude-opus-5-5 */
suspend fun Shelf.local(context: Context, document: Document): Uri {
    uri(document)?.let {
        return it
    }
    val file = File(context.cacheDir, "shared/${document.id.hashCode().toUInt()}/${document.name}")
    if (!file.exists() || file.length() != document.size) {
        val bytes = read(document)
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
    }
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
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
