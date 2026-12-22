package net.ccbluex.documentmanager.selection

import android.Manifest
import android.content.ContentResolver
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.document.placeName
import net.ccbluex.documentmanager.document.prepared
import net.ccbluex.documentmanager.document.provided
import net.ccbluex.documentmanager.document.save
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SaveTest {
    private class Drive(private val folder: File) : DocumentsProvider() {
        var open: (File, String) -> ParcelFileDescriptor = { file, mode ->
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun onCreate(): Boolean = true

        override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(emptyArray())

        override fun queryChildDocuments(id: String, projection: Array<String>?, order: String?): Cursor =
            MatrixCursor(emptyArray())

        override fun queryDocument(id: String, projection: Array<String>?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf(File(folder, id).length())) }

        override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
            open(File(folder, id), mode)

        override fun deleteDocument(id: String) = assertTrue(File(folder, id).delete())
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(app.cacheDir, "test-${UUID.randomUUID()}").apply { mkdirs() }
    private val drive = Drive(folder)
    private val context =
        object : ContextWrapper(app) {
            override fun getContentResolver(): ContentResolver = ContentResolver.wrap(drive)
        }
    private val bytes = Random.nextBytes(1_000_000)
    private val zip = runBlocking { prepared(app, "2025.zip") { it.writeBytes(bytes) } }
    private val saved = File(folder, "2025.zip").apply { createNewFile() }
    private val place = DocumentsContract.buildDocumentUri("test.drive", saved.name)

    init {
        val info = ProviderInfo()
        info.authority = place.authority
        info.exported = true
        info.grantUriPermissions = true
        info.readPermission = Manifest.permission.MANAGE_DOCUMENTS
        info.writePermission = Manifest.permission.MANAGE_DOCUMENTS
        drive.attachInfo(app, info)
    }

    @After
    fun tearDown() {
        folder.deleteRecursively()
        zip.parentFile?.deleteRecursively()
    }

    private fun isSaved(place: Uri? = this.place): Boolean {
        val isSaved = runBlocking { save(context, zip, place) }
        assertNull(zip.parentFile?.list())
        return isSaved
    }

    private fun read(from: ParcelFileDescriptor, to: File, count: Int) = thread {
        DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(from)).use { input ->
            to.writeBytes(ByteArray(count).also(input::readFully))
        }
    }

    @Test
    fun replacesALongerFile() {
        saved.writeBytes(bytes + bytes)
        assertTrue(isSaved())
        assertContentEquals(bytes, saved.readBytes())
    }

    @Test
    fun savesToACloud() {
        val (from, to) = ParcelFileDescriptor.createPipe()
        val reader = read(from, saved, bytes.size)
        drive.open = { _, mode -> if (mode == "w") to else throw FileNotFoundException("Unsupported mode: $mode") }
        assertTrue(isSaved())
        reader.join()
        assertContentEquals(bytes, saved.readBytes())
    }

    @Test
    fun leavesNoHalfFile() {
        val (from, to) = ParcelFileDescriptor.createPipe()
        saved.writeBytes(bytes.copyOf(100_000))
        read(from, File(folder, "received"), 100_000)
        drive.open = { _, _ -> to }
        assertFalse(isSaved())
        assertFalse(saved.exists())
    }

    @Test
    fun leavesNothingWhenStopped() = runBlocking {
        val job = launch { save(context, zip, place) }
        val closed = CompletableDeferred<IOException?>()
        val main = Handler(Looper.getMainLooper())
        drive.open = { file, mode ->
            job.cancel()
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode), main) { closed.complete(it) }
        }
        job.join()
        assertNotNull(withTimeout(5.seconds) { closed.await() })
        assertFalse(saved.exists())
        assertNull(zip.parentFile?.list())
    }

    @Test
    fun keepsAFileItCouldNotReplace() {
        saved.writeText("from last year")
        drive.open = { _, _ -> throw FileNotFoundException("Nobody answers") }
        assertFalse(isSaved())
        assertEquals("from last year", saved.readText())
    }

    @Test
    fun leavesNoEmptyFile() {
        drive.open = { _, _ -> throw IllegalStateException("Nobody answers") }
        assertFalse(isSaved())
        assertFalse(saved.exists())
    }

    @Test fun forgetsTheZipWithoutAPlace() = assertFalse(isSaved(place = null))

    @Test
    fun saysWhereItWent() {
        val phone =
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/Tax/a.zip")
        assertEquals("Download/Tax", placeName(app, phone))
        val name = app.applicationInfo.loadLabel(app.packageManager).toString()
        assertEquals(name, placeName(app, provided(app, zip)))
    }
}
