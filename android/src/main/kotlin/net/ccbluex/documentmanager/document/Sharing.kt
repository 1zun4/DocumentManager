package net.ccbluex.documentmanager.document

import android.app.PendingIntent
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.service.chooser.ChooserAction
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.fill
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
fun provided(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** @agent claude-opus-5-6 */
suspend fun handOut(context: Context, name: String, write: suspend (File) -> Unit): Uri =
    provided(context, prepared(context, name, write))

/** @agent claude-opus-5-6 */
suspend fun prepared(context: Context, name: String, write: suspend (File) -> Unit): File {
    val file = File(context.cacheDir, "shared/${UUID.randomUUID()}/$name")
    withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        var isWritten = false
        try {
            write(file)
            isWritten = true
        } finally {
            if (!isWritten) file.parentFile?.deleteRecursively()
        }
    }
    return file
}

/** @agent claude-opus-5-6 */
suspend fun save(context: Context, file: File, place: Uri?): Boolean =
    withContext(Dispatchers.IO) {
        try {
            place != null && copy(file, context.contentResolver, place)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

/** @agent claude-opus-5-6 */
private fun CoroutineScope.copy(file: File, resolver: ContentResolver, place: Uri): Boolean {
    var isOurs = false
    var isSaved = false
    try {
        isOurs = isEmpty(resolver, place)
        file.inputStream().use { from ->
            val target = open(resolver, place, isOurs) ?: return false
            isOurs = true
            target.fill { to ->
                val buffer = ByteArray(64 * 1024)
                generateSequence { from.read(buffer).takeIf { it >= 0 } }
                    .forEach { count ->
                        ensureActive()
                        to.write(buffer, 0, count)
                    }
            }
        }
        ensureActive()
        isSaved = true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {} finally {
        if (isOurs && !isSaved) discard(resolver, place)
    }
    return isSaved
}

/** @agent claude-opus-5-6 */
private fun open(resolver: ContentResolver, place: Uri, isNew: Boolean): ParcelFileDescriptor? =
    try {
        resolver.openFileDescriptor(place, "wt")
    } catch (e: Exception) {
        if (isNew) resolver.openFileDescriptor(place, "w") else throw e
    }

/** @agent claude-opus-5-6 */
private fun discard(resolver: ContentResolver, place: Uri) {
    try {
        DocumentsContract.deleteDocument(resolver, place)
    } catch (_: Exception) {}
}

/** @agent claude-opus-5-6 */
private fun isEmpty(resolver: ContentResolver, place: Uri): Boolean =
    resolver.query(place, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        cursor.moveToFirst() && !cursor.isNull(0) && cursor.getLong(0) == 0L
    } ?: false

/** @agent claude-opus-5-6 */
fun placeName(context: Context, place: Uri): String {
    val authority = place.authority.orEmpty()
    val isPhone = authority == "com.android.externalstorage.documents"
    val folder =
        if (isPhone) DocumentsContract.getDocumentId(place).substringAfter(':').substringBeforeLast('/', "") else ""
    val packages = context.packageManager
    val provider = packages.resolveContentProvider(authority, 0)
    return folder.ifEmpty { provider?.loadLabel(packages)?.toString() ?: authority }
}

/** @agent claude-opus-5-6 */
suspend fun Shelf.original(context: Context, document: Document): Uri? {
    if (isWaiting(document)) return null
    val original = archive.original(document) ?: return null
    return handOut(context, File(original.name).name.ifBlank { document.name }) { it.writeBytes(original.bytes) }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
fun share(context: Context, uris: List<Uri>, title: String? = null, blackOut: Intent? = null) {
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
    val chooser = Intent.createChooser(intent, null)
    if (blackOut != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val open =
            PendingIntent.getActivity(
                context,
                0,
                blackOut,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val icon = Icon.createWithResource(context, R.drawable.ic_black_out)
        val action = ChooserAction.Builder(icon, context.getString(R.string.share_black_out), open).build()
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(action))
    }
    context.startActivity(chooser)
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
