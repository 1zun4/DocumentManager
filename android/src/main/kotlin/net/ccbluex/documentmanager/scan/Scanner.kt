package net.ccbluex.documentmanager.scan

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.payment.PaymentCode
import net.ccbluex.documentmanager.pdf.Recognition
import net.ccbluex.documentmanager.pdf.RecognitionUnavailableException
import net.ccbluex.documentmanager.pdf.TextLine
import net.ccbluex.documentmanager.pdf.lines

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun rememberScanner(onScanned: (List<String>) -> Unit, onPhoto: (List<String>) -> Unit): () -> Unit {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val pages = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages.orEmpty()
                scope.launch { onScanned(keep(context, pages.map { it.imageUri })) }
            }
        }
    val camera = rememberCamera(onPhoto)
    return scan@{
        val host = activity ?: return@scan
        val options =
            GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(host)
            .addOnSuccessListener { launcher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { camera() }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun rememberCamera(onPhoto: (List<String>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = remember { File(context.cacheDir, "shared/photo.jpg") }
    val uri = remember { FileProvider.getUriForFile(context, "${context.packageName}.files", photo) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { isTaken ->
            if (isTaken) {
                scope.launch {
                    val kept = keep(context, listOf(uri))
                    photo.delete()
                    if (kept.isNotEmpty()) onPhoto(kept)
                }
            }
        }
    return {
        photo.parentFile?.mkdirs()
        try {
            launcher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.scanner_missing, Toast.LENGTH_LONG).show()
        }
    }
}

/** @agent claude-opus-5-5 */
private suspend fun keep(context: Context, images: List<Uri>): List<String> =
    withContext(Dispatchers.IO) {
        images.mapNotNull { uri ->
            val file = page(context)
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use(input::copyTo) }
            file.path.takeIf { file.length() > 0 }
        }
    }

/** @agent claude-opus-5-5 */
@JvmName("keepBytes")
suspend fun keep(context: Context, images: List<ByteArray>): List<String> =
    withContext(Dispatchers.IO) {
        images.map { bytes -> page(context).apply { writeBytes(bytes) }.path }
    }

/** @agent claude-opus-5-5 */
private fun page(context: Context): File =
    File(File(context.filesDir, "scans").apply { mkdirs() }, "${UUID.randomUUID()}.jpg")

/** @agent claude-opus-5-6 */
class Reading(val page: Page, val recognition: Recognition? = null)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Recognizer : Closeable {
    private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codes =
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())

    suspend fun read(context: Context, file: File, known: String? = null): Reading {
        val image =
            try {
                InputImage.fromFilePath(context, Uri.fromFile(file))
            } catch (_: IOException) {
                return Reading(Page(known.orEmpty()))
            }
        val words = if (known == null) attempt { text.process(image).await() } else null
        val found = attempt { codes.process(image).await() }
        val payment = found.orEmpty().firstNotNullOfOrNull { code -> code.rawValue?.let(PaymentCode::parse) }
        val lines = words?.lines.orEmpty()
        val text = known ?: words?.text.orEmpty()
        val page = Page(text, payment, preview(file), layout = known ?: rows(lines.mapNotNull(::placed)))
        return Reading(page, words?.let { Recognition(image.width, lines) })
    }

    suspend fun read(picture: Bitmap): String =
        try {
            text.process(InputImage.fromBitmap(picture, 0)).await().text
        } catch (e: MlKitException) {
            throw RecognitionUnavailableException(e)
        }

    private fun placed(line: TextLine): PlacedLine? {
        val first = line.words.firstOrNull() ?: return null
        val end = line.words.last().end
        return PlacedLine(line.text, first.start.x, first.start.y, end.x, end.y, first.height)
    }

    private suspend fun <T> attempt(read: suspend () -> T): T? =
        try {
            read()
        } catch (_: MlKitException) {
            null
        }

    private fun preview(file: File): ByteArray? {
        val bitmap = sample(file.path, 768) ?: return null
        val scale = 768f / maxOf(bitmap.width, bitmap.height)
        val small =
            if (scale < 1f) {
                bitmap.scale((bitmap.width * scale).toInt(), (bitmap.height * scale).toInt())
            } else {
                bitmap
            }
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
    }

    override fun close() {
        text.close()
        codes.close()
    }
}
