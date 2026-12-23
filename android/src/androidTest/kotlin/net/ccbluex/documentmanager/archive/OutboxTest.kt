package net.ccbluex.documentmanager.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.review.Item
import net.ccbluex.documentmanager.review.Review
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class OutboxTest {
    private class Server(private val files: Files) : Files by files {
        var isDown = false
        var duringWrite: suspend () -> Unit = {}
        var afterMove: () -> Unit = {}

        override suspend fun list(path: String): List<Entry> = answer { files.list(path) }

        override suspend fun read(path: String): ByteArray = answer { files.read(path) }

        override suspend fun copy(path: String, to: File) = answer { files.copy(path, to) }

        override suspend fun write(path: String, bytes: ByteArray) = answer { files.write(path, bytes) }

        override suspend fun write(path: String, from: File) = answer {
            if (".trash" !in path) duringWrite().also { duringWrite = {} }
            files.write(path, from)
        }

        override suspend fun move(from: String, to: String) = answer {
            files.move(from, to)
            afterMove()
            if (isDown) throw IOException("Nobody answers")
        }

        private suspend fun <T> answer(block: suspend () -> T): T =
            if (isDown) throw IOException("Nobody answers") else block()
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val name = "test-${UUID.randomUUID()}"
    private val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val disk = File(app.cacheDir, "$name-disk")
    private val list = File(app.filesDir, "libraries/$name.json")
    private val server = Server(Directory(folder.toPath()))
    private val theirs = FolderArchive(Directory(folder.toPath()))
    private val library = Library(name, "Test", Location.WebDav("http://localhost", "", ""))
    private var shelf: Shelf? = null
    private val outbox = Outbox(app, name) { listOfNotNull(shelf) }
    private val bill = Details(title = "Strom", payment = Payment("Stadtwerke", null))

    private fun opened(): Shelf = shelf ?: Shelf(app, library, FolderArchive(server), outbox).also { shelf = it }

    @After
    fun tearDown() = runBlocking {
        delay(2_500)
        folder.deleteRecursively()
        disk.deleteRecursively()
        listOf(name, "$name-before").forEach { File(app.filesDir, it).deleteRecursively() }
        listOf(name, "$name-before").forEach { File(app.filesDir, "datastore/$it.json").delete() }
        list.delete()
        File(app.filesDir, "recent/$name").deleteRecursively()
        Unit
    }

    private fun unplug() {
        assertTrue(folder.renameTo(disk))
        folder.mkdirs()
    }

    private fun plugIn() {
        folder.deleteRecursively()
        assertTrue(disk.renameTo(folder))
    }

    private suspend fun Shelf.save(project: List<String>, details: Details, pdf: ByteArray): Document {
        val file = File(app.cacheDir, "$name.pdf").apply { writeBytes(pdf) }
        return save(project, details, file, UUID.randomUUID().toString()).also { file.delete() }
    }

    private suspend fun Shelf.rewrite(document: Document, size: Int, pdf: String) =
        rewrite(document, Basis(size.toLong()) {}) { it.writeText(pdf) }

    private suspend fun Shelf.rewrite(document: Document, basis: String, pdf: String) =
        rewrite(document, Basis(basis.toByteArray())) { it.writeText(pdf) }

    private suspend fun undo() = outbox.undo(assertNotNull(outbox.before.first()))

    private suspend fun trashed(): List<String> = theirs.trash().map { theirs.read(it).decodeToString() }

    private val reminder = Reminder(LocalDate.of(2027, 1, 10), "Abschnitt abgeben")

    private suspend fun Shelf.text(document: Document): String = read(document).decodeToString()

    private suspend fun waiting(): List<Pending> = outbox.items.first()

    private fun stored(document: Document): String = File(folder, document.path).readText()

    @Test
    fun changesWithoutAConnectionStayAndAreDeliveredLater() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        server.isDown = true
        shelf.rewrite(document, 1, "ab")
        assertFalse(outbox.deliver())
        assertEquals(Hold.CONNECTION, waiting().single().hold)
        assertEquals("ab", shelf.text(document))
        shelf.rewrite(document, 2, "abc")
        assertEquals("abc", shelf.text(document))
        assertEquals("a", stored(document))

        server.isDown = false
        assertTrue(outbox.deliver())
        assertEquals("abc", stored(document))
        assertEquals(emptyList(), waiting())
        assertEquals(emptyList(), File(app.filesDir, name).list().orEmpty().toList())
        server.isDown = true
        assertEquals("abc", shelf.text(assertNotNull(shelf.document(document.id))))
    }

    private suspend fun Shelf.opened(document: Document): Pair<String, Boolean> {
        val to = File(app.cacheDir, "$name.opened")
        try {
            val isLatest = open(document, to)
            return to.readText() to isLatest
        } finally {
            to.delete()
        }
    }

    @Test
    fun whatWasOpenedOrFiledOpensWithoutAConnectionAfterTheNextStart() = runBlocking {
        val shelf = opened()
        val filed = shelf.save(emptyList(), bill, "a".toByteArray())
        val opened = theirs.save(emptyList(), bill.copy(title = "Gas"), "b".toByteArray())
        val other = theirs.save(emptyList(), bill.copy(title = "Wasser"), "c".toByteArray())
        shelf.refresh()
        assertEquals("b" to true, shelf.opened(opened))
        withTimeout(10_000) { while (!list.exists()) delay(50) }
        delay(2_500)

        server.isDown = true
        val next = Shelf(app, library, FolderArchive(server), outbox)
        assertEquals(listOf("a" to true, "b" to true), listOf(filed, opened).map { next.opened(it) })
        assertFailsWith<IOException> { next.opened(other) }
        server.isDown = false
        assertEquals("c" to true, next.opened(other))
    }

    @Test
    fun anOlderVersionOpensWhenTheNewOneIsOutOfReach() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        theirs.update(document, "a theirs".toByteArray())
        shelf.refresh()
        server.isDown = true
        assertEquals("a" to false, shelf.opened(document))
        assertFailsWith<IOException> { shelf.text(document) }
        server.isDown = false
        assertEquals("a theirs" to true, shelf.opened(document))
        server.isDown = true
        assertEquals("a theirs" to true, shelf.opened(document))
        server.isDown = false
        val latest = assertNotNull(shelf.document(document.id))
        assertTrue(app.copies.has(name, latest))
        theirs.delete(document)
        shelf.refresh()
        assertFalse(app.copies.has(name, latest))
    }

    @Test
    fun aDocumentThatIsNotHereSaysSo() = runBlocking {
        val archive =
            object : Archive by FolderArchive(server) {
                override suspend fun copy(document: Document, to: File) =
                    throw ServiceException("Test", null, "silence")
            }
        val shelf = Shelf(app, library, archive, outbox)
        val document = theirs.save(emptyList(), bill, "a".toByteArray())
        shelf.refresh()
        val problem = assertFailsWith<DocumentElsewhereException> { shelf.opened(document) }
        assertEquals(app.getString(R.string.document_elsewhere), describe(app, problem))
    }

    @Test
    fun whatIsHereCanBeSharedWithoutAConnection() = runBlocking {
        val archive =
            object : Archive by FolderArchive(server) {
                override suspend fun original(document: Document) = throw ServiceException("Test", null, "silence")
            }
        val shelf = Shelf(app, library, archive, outbox)
        val filed = shelf.save(emptyList(), bill, "a".toByteArray())
        val other = theirs.save(emptyList(), bill, "b".toByteArray())
        shelf.refresh()
        assertNull(shelf.original(filed))
        assertFailsWith<ServiceException> { shelf.original(other) }
        Unit
    }

    @Test
    fun aRemovedLibraryTakesOnlyItsOwnCopiesAlong() = runBlocking {
        val libraries = listOf("$name-5", "$name-6").map { library.copy(id = it) }
        val document = Document("a", "a.pdf")
        val file = File(app.cacheDir, "$name.pdf").apply { writeText("a") }
        app.settings.updateData { it.copy(libraries = it.libraries + libraries) }
        try {
            libraries.forEach { app.copies.put(it.id, document, file) }
            app.remove(libraries[0])
            assertEquals(listOf(false, true), libraries.map { app.copies.has(it.id, document) })
        } finally {
            file.delete()
            libraries.forEach { app.remove(it) }
        }
        assertFalse(app.copies.has(libraries[1].id, document))
    }

    @Test
    fun theLibraryIsBackOnceSomethingArrives() = runBlocking {
        val shelf = opened()
        server.isDown = true
        shelf.refresh()
        assertNotNull(shelf.problem.value)
        outbox.add(pending(key())) { it.writeText("a") }
        server.isDown = false
        assertTrue(outbox.deliver())
        withTimeout(10_000) { shelf.problem.first { it == null } }
        assertEquals(listOf("Strom"), shelf.contents.value?.documents?.map { it.title })
    }

    @Test
    fun looksAgainQuietlyButNotAllTheTime() = runBlocking {
        val shelf = opened()
        shelf.refresh()
        theirs.save(emptyList(), bill, "a".toByteArray())
        shelf.look()
        assertEquals(emptyList(), shelf.contents.value?.documents)
        server.isDown = true
        shelf.refresh()
        assertNotNull(shelf.problem.value)
        server.isDown = false
        val shown = async(start = CoroutineStart.UNDISPATCHED) { shelf.isRefreshing.first { it } }
        shelf.look()
        assertEquals(listOf("Strom"), shelf.contents.value?.documents?.map { it.title })
        assertFalse(shown.isCompleted)
        shown.cancel()
    }

    @Test
    fun nothingIsFiledWhileTheDiskIsMissing() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val other = theirs.save(emptyList(), bill.copy(title = "Wasser"), "w".toByteArray())
        shelf.refresh()
        unplug()
        outbox.add(pending(key(), "Gas", listOf("Wohnung"))) { it.writeText("b") }
        assertFalse(outbox.deliver())
        assertEquals(Hold.CONNECTION, waiting().single().hold)
        withTimeout(10_000) { shelf.problem.first { it is DocumentsMissingException } }
        assertFailsWith<DocumentsMissingException> { shelf.update(document) { it.copy(isPaid = true) } }
        assertFailsWith<DocumentsMissingException> { shelf.group(listOf("Wohnung"), "Privat") }
        assertEquals("a" to true, shelf.opened(document))
        assertFailsWith<DocumentsMissingException> { shelf.opened(other) }
        assertFailsWith<DocumentsMissingException> { shelf.trash() }
        assertEquals(setOf(document.id, other.id), shelf.contents.value?.documents?.map { it.id }?.toSet())
        assertEquals(emptyList(), folder.list().orEmpty().toList())

        plugIn()
        assertTrue(outbox.deliver())
        withTimeout(10_000) { shelf.problem.first { it == null } }
        assertEquals(setOf("Strom", "Gas", "Wasser"), theirs.load().documents.map { it.title }.toSet())
    }

    @Test
    fun aDiskThatGoesDuringAnUploadGetsTheDocumentOnceItIsBack() = runBlocking {
        opened().save(emptyList(), bill, "a".toByteArray())
        withTimeout(10_000) { while (!list.exists()) delay(50) }
        shelf = null
        val shelf = opened()
        server.duringWrite = { unplug() }
        outbox.add(pending(key(), "Gas")) { it.writeText("b") }
        assertFalse(outbox.deliver())
        assertEquals(listOf("Strom"), shelf.contents.value?.documents?.map { it.title })

        plugIn()
        assertTrue(outbox.deliver())
        assertEquals(setOf("Strom", "Gas"), theirs.load().documents.map { it.title }.toSet())
    }

    @Test
    fun aLibraryMovesAfterTheRunningUploadAndLeavesTheOldPlaceAlone() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val second = File(app.cacheDir, "$name-2")
        assertTrue(folder.copyRecursively(second))
        val elsewhere = FolderArchive(Directory(second.toPath()))
        val isUploading = CompletableDeferred<Unit>()
        val isAllowed = CompletableDeferred<Unit>()
        server.duringWrite = {
            isUploading.complete(Unit)
            isAllowed.await()
        }
        outbox.add(pending(key(), "Gas")) { it.writeText("b") }
        val upload = launch { outbox.deliver() }
        isUploading.await()
        val move = launch {
            shelf.pause {
                shelf.connect(library.copy(name = "Neu"), elsewhere)
                shelf.show(elsewhere.load())
            }
        }
        val payment = launch { shelf.update(document) { it.copy(isPaid = true) } }
        delay(500)
        assertEquals("Test", shelf.name)
        isAllowed.complete(Unit)
        listOf(upload, move, payment).joinAll()
        assertEquals("Neu", shelf.name)
        outbox.add(pending(key(), "Wasser")) { it.writeText("c") }
        assertTrue(outbox.deliver())

        fun Contents.summary() = documents.associate { it.title to it.details.isPaid }
        assertEquals(mapOf("Strom" to false, "Gas" to false), theirs.load().summary())
        assertEquals(mapOf("Strom" to true, "Wasser" to false), elsewhere.load().summary())
        assertEquals(elsewhere.load().summary(), shelf.contents.value?.summary())
        second.deleteRecursively()
        Unit
    }

    @Test
    fun aClosedLibraryGetsNothingMore() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.close()
        outbox.add(pending(key(), "Gas")) { it.writeText("b") }
        assertFalse(outbox.deliver())
        assertFailsWith<IOException> { shelf.update(document) { it.copy(isPaid = true) } }
        assertEquals("Gas", waiting().single().details.title)
        assertEquals(listOf(document.id), theirs.load().documents.map { it.id })
    }

    @Test
    fun startsOverInAFolderTheUserEmptied() = runBlocking {
        val shelf = opened()
        shelf.save(emptyList(), bill, "a".toByteArray())
        unplug()
        outbox.add(pending(key(), "Gas")) { it.writeText("b") }
        assertFalse(outbox.deliver())
        server.isDown = true
        shelf.startOver()
        assertEquals(listOf("Strom"), shelf.contents.value?.documents?.map { it.title })
        server.isDown = false
        shelf.startOver()
        assertNull(shelf.problem.value)
        assertTrue(outbox.deliver())
        assertEquals(listOf("Gas"), shelf.contents.value?.documents?.map { it.title })
    }

    @Test
    fun aChangeMadeDuringAnUploadFollows() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        server.duringWrite = { shelf.rewrite(document, 2, "abc") }
        outbox.deliver()
        assertEquals("ab", stored(document))
        assertEquals("abc", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals("abc", stored(document))
        assertEquals(1, theirs.load().documents.size)
    }

    @Test
    fun aChangeNeverGoesOnTopOfAnOlderCopy() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        assertFailsWith<DocumentChangedException> { shelf.rewrite(document, 1, "ac") }
        assertEquals("ab", shelf.text(document))
        assertEquals(1, File(app.filesDir, name).list()?.size)
    }

    @Test
    fun bothVersionsStayWhenAnotherPhoneWasFaster() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Wohnung"), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "a mine")
        theirs.update(theirs.load().documents.single(), "a theirs".toByteArray())
        assertTrue(outbox.deliver())

        val contents = theirs.load()
        assertEquals("a theirs", theirs.read(assertNotNull(contents.document(document.id))).decodeToString())
        val mine = contents.documents.single { it.id != document.id }
        assertEquals("a mine", theirs.read(mine).decodeToString())
        assertEquals(listOf("Wohnung"), mine.project)
        assertNull(mine.details.payment)
        assertEquals("a theirs", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals(2, theirs.load().documents.size)
    }

    @Test
    fun aChangeOutlivesADeletedDocument() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "a mine")
        theirs.delete(document)
        assertTrue(outbox.deliver())
        val saved = theirs.load().documents.single()
        assertContentEquals("a mine".toByteArray(), theirs.read(saved))
        assertEquals(bill.payment, saved.details.payment)
        assertEquals(saved.id, shelf.document(document.id)?.id)

        val back = shelf.restore(shelf.trash().single())
        assertEquals(document.id, shelf.document(document.id)?.id)
        shelf.update(back) { it.copy(type = "Rechnung") }
        assertEquals(listOf(null, "Rechnung"), theirs.load().documents.map { it.details.type }.sortedBy { it != null })
    }

    @Test
    fun deletingTakesTheLastChangeAlong() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        shelf.delete(document)
        assertEquals(emptyList(), waiting())
        shelf.undo()
        assertEquals("ab", theirs.read(theirs.load().documents.single()).decodeToString())
    }

    @Test
    fun aChangeWaitsWhileItsLibraryCannotBeOpened() = runBlocking {
        val opened = opened()
        val document = opened.save(emptyList(), bill, "a".toByteArray())
        shelf = null
        opened.rewrite(document, 1, "ab")
        assertTrue(outbox.deliver())
        assertEquals("a", stored(document))
        assertEquals(1, waiting().size)
        shelf = opened
        assertTrue(outbox.deliver())
        assertEquals("ab", stored(document))
    }

    @Test
    fun theTrashShowsTheEarlierVersionAndNotTheLatest() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        assertTrue(outbox.deliver())
        assertEquals("a", shelf.text(shelf.trash().single()))
        shelf.rewrite(document, 2, "abc")
        assertTrue(outbox.deliver())
        val gone = shelf.delete(document)
        assertEquals("abc", shelf.text(gone))
    }

    @Test
    fun undoBeforeTheUploadLeavesNoTraceAndKeepsWhatWasSetSince() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Schule"), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertEquals("ab", shelf.text(document))
        shelf.update(document) { it.copy(isPaid = true, reminder = reminder) }
        server.isDown = true
        assertFalse(outbox.deliver())
        undo()
        assertEquals(emptyList(), waiting())
        assertNull(outbox.before.first())
        server.isDown = false
        assertTrue(outbox.deliver())
        val stored = theirs.load().documents.single()
        assertEquals("a", theirs.read(stored).decodeToString())
        assertEquals(true to reminder, stored.details.run { isPaid to this.reminder })
        assertEquals(emptyList(), trashed())
        assertEquals(emptyList(), File(app.filesDir, "$name-before").list().orEmpty().toList())
    }

    @Test
    fun undoAfterTheUploadChangesOnlyThePdf() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Schule"), bill.copy(reminder = reminder), "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        shelf.update(document) { it.copy(title = "Schwimmen", isPaid = true) }
        server.isDown = true
        undo()
        assertEquals("a", shelf.text(document))
        assertFalse(outbox.deliver())
        assertEquals("a", shelf.text(document))
        server.isDown = false
        assertTrue(outbox.deliver())

        val stored = theirs.load().documents.single()
        assertEquals("a", theirs.read(stored).decodeToString())
        assertEquals(document.id to listOf("Schule"), stored.id to stored.project)
        val expected = bill.copy(title = "Schwimmen", reminder = reminder, isPaid = true, added = stored.details.added)
        assertEquals(expected, stored.details)
        assertEquals(listOf("ab"), trashed())
        assertNull(outbox.before.first())
    }

    @Test
    fun undoTakesBackOneChangeAtATime() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        shelf.rewrite(document, "ab", "abc")
        undo()
        assertEquals("ab", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals("ab", stored(document))

        shelf.rewrite(document, "ab", "abcd")
        assertTrue(outbox.deliver())
        undo()
        assertTrue(outbox.deliver())
        assertEquals("ab", stored(document))
        assertEquals(setOf("a", "abcd"), trashed().toSet())

        server.isDown = true
        shelf.rewrite(document, "ab", "abcde")
        undo()
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun undoOfTheNextChangeKeepsTheUndoThatStillWaits() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        undo()
        shelf.rewrite(document, "a", "ac3")
        undo()
        assertEquals("a", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals("a", stored(document))
        assertEquals(listOf("ab"), trashed())
    }

    @Test
    fun undoDuringAnUploadWinsInTheEnd() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        server.duringWrite = { undo() }
        outbox.deliver()
        assertEquals("ab", stored(document))
        assertEquals("a", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals("a", stored(document))
        assertEquals(listOf("ab"), trashed())
    }

    @Test
    fun undoSurvivesARestart() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        val text = File(app.filesDir, "datastore/$name-before.json").readText()
        val before = assertNotNull(outbox.before.first())
        assertTrue(document.id in text && before.pdf in text)
        assertEquals("a", File(app.filesDir, "$name-before/${before.pdf}").readText())
    }

    @Test
    fun onlyTheLastChangeOfADocumentThatIsThereCanBeUndone() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        val first = assertNotNull(outbox.before.first())
        shelf.rewrite(document, "ab", "abc")
        outbox.undo(first)
        assertEquals("abc", shelf.text(document))
        shelf.rewrite(document, Basis("abc".toByteArray()), canUndo = false) { it.writeText("abcd") }
        assertNull(outbox.before.first())
        shelf.rewrite(document, "abcd", "abcde")
        shelf.delete(document)
        assertNull(outbox.before.first())
    }

    @Test
    fun undoFollowsADocumentThatGotANewIdAndItsOldOneBack() = runBlocking {
        val folder = FolderArchive(server)
        val archive =
            object : Archive by folder {
                override suspend fun replace(document: Document, pdf: File, key: String): Document =
                    folder.save(document.project, document.details, pdf, key).also { folder.delete(document) }

                override suspend fun revert(document: Document, pdf: File, key: String): Document {
                    folder.delete(document)
                    return folder.restore(folder.trash().single { it.size == pdf.length() })
                }
            }
        val shelf = Shelf(app, library, archive, outbox).also { shelf = it }
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        val changed = assertNotNull(shelf.document(document.id))
        assertTrue(changed.id != document.id)
        assertEquals(changed.id, outbox.before.first()?.document)
        undo()
        assertTrue(outbox.deliver())
        listOf(document.id, changed.id).forEach { assertEquals(document.id, shelf.document(it)?.id) }
        assertEquals("a", shelf.text(document))
    }

    @Test
    fun undoNeverOverwritesAnotherPhone() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        theirs.update(theirs.load().documents.single(), "a theirs".toByteArray())
        undo()
        assertTrue(outbox.deliver())
        assertEquals("a theirs", stored(document))
        assertEquals(setOf("a theirs", "a"), theirs.load().documents.map { theirs.read(it).decodeToString() }.toSet())
    }

    @Test
    fun anEarlierVersionTakesThePlaceOfTheCurrentOne() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Schule"), bill.copy(reminder = reminder), "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        shelf.rewrite(document, "ab", "abc")
        val back = shelf.putBack(shelf.earlier(document).single())
        assertEquals(document.id, back.id)
        assertEquals("a", shelf.text(back))
        val stored = theirs.load().documents.single()
        assertEquals("a", theirs.read(stored).decodeToString())
        assertEquals(bill.payment to reminder, stored.details.run { payment to this.reminder })
        assertEquals(listOf("abc"), trashed())
        assertEquals(emptyList(), waiting())
        assertNull(outbox.before.first())
    }

    @Test
    fun anEarlierVersionNextToTheCurrentOneIsNotPaidOrRemindedTwice() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Schule"), bill.copy(reminder = reminder), "a".toByteArray())
        shelf.rewrite(document, "a", "ab")
        assertTrue(outbox.deliver())
        val copy = shelf.putNext(shelf.earlier(document).single())
        assertEquals(app.getString(R.string.trash_earlier_title, "Strom"), copy.title)
        assertEquals("a" to "ab", shelf.text(copy) to shelf.text(document))
        val contents = theirs.load()
        assertEquals(listOf(reminder), contents.documents.mapNotNull { it.details.reminder })
        assertEquals(listOf(document.id), contents.unpaid.map { it.id })
    }

    @Test
    fun showsWhatAnotherPhoneStored() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        assertEquals("a", shelf.text(document))
        theirs.update(document, "a theirs".toByteArray()) { it.copy(isPaid = true) }
        shelf.check(document.id)
        assertEquals("a theirs", shelf.text(document))
        assertEquals(true, shelf.document(document.id)?.details?.isPaid)
    }

    @Test
    fun aFileLargerThanTheMemoryIsStored() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val size = Runtime.getRuntime().maxMemory() * 5 / 4
        shelf.rewrite(document, Basis(1) {}) { file -> RandomAccessFile(file, "rw").use { it.setLength(size) } }
        assertTrue(outbox.deliver())
        assertEquals(size, File(folder, document.path).length())
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun aFileTooLargeForTheServerStaysWithAReason() = runBlocking {
        val archive =
            object : Archive by FolderArchive(server) {
                override suspend fun replace(document: Document, pdf: File, key: String) =
                    update(document, pdf.whole()) { it }
            }
        val shelf = Shelf(app, library, archive, outbox).also { shelf = it }
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val size = Runtime.getRuntime().maxMemory() / 2
        shelf.rewrite(document, Basis(1) {}) { file -> RandomAccessFile(file, "rw").use { it.setLength(size) } }
        assertTrue(outbox.deliver())
        assertEquals(app.getString(R.string.tools_error_memory), waiting().single().error)
    }

    private fun pending(key: String, title: String = "Strom", project: List<String> = emptyList()) =
        Pending(key, library.id, project, bill.copy(title = title))

    private fun key() = UUID.randomUUID().toString()

    private fun answering(answer: suspend (Archive, key: String) -> Unit): Shelf {
        val folder = FolderArchive(server)
        val archive =
            object : Archive by folder {
                override suspend fun save(project: List<String>, details: Details, pdf: File, key: String): Document {
                    answer(folder, key)
                    return folder.save(project, details, pdf, key)
                }
            }
        return Shelf(app, library, archive, outbox).also { shelf = it }
    }

    @Test
    fun aDocumentIsFiledOnceWhenTheReplyGotLost() = runBlocking {
        var isLost = true
        val shelf = answering { _, _ -> }
        server.afterMove = { if (isLost) server.isDown = true }
        val key = key()
        outbox.add(pending(key)) { it.writeText("a") }
        outbox.deliver()
        assertEquals(Hold.CONNECTION, waiting().single().hold)
        isLost = false
        server.isDown = false
        assertTrue(outbox.deliver())
        outbox.add(pending(key)) { it.writeText("a") }
        assertTrue(outbox.deliver())
        assertEquals(listOf(key), theirs.load().documents.map { it.id })
        assertEquals(listOf(key), shelf.contents.value?.documents?.map { it.id })
        assertEquals(emptyList(), File(app.filesDir, name).list().orEmpty().toList())
    }

    @Test
    fun aRefusedDocumentWaitsForAnAnswerAndIsNotSentAgain() = runBlocking {
        var tries = 0
        var isRefusing = true
        answering { _, _ ->
            tries++
            if (isRefusing) throw ServiceException("Test", 413, "no", refusal = Refusal.TOO_LARGE)
        }
        val key = key()
        outbox.add(pending(key)) { it.writeText("a") }
        repeat(3) { assertTrue(outbox.deliver()) }
        assertEquals(1, tries)
        val refused = waiting().single()
        assertEquals(Hold.REFUSED to app.getString(R.string.refused_too_large), refused.hold to refused.error)
        isRefusing = false
        outbox.retry(key)
        outbox.deliver()
        assertEquals(emptyList(), waiting())
        assertEquals(1, theirs.load().documents.size)
    }

    @Test
    fun aRejectedLoginIsNotTriedAgainUntilTheLibraryIsBack() = runBlocking {
        var tries = 0
        var isRejecting = true
        val shelf = answering { _, _ ->
            tries++
            if (isRejecting) throw ServiceException("Test", 401, "no")
        }
        repeat(3) { number -> outbox.add(pending(key(), "Rechnung $number")) { it.writeText("a") } }
        outbox.deliver()
        delay(3_000)
        val settled = tries
        repeat(3) { assertTrue(outbox.deliver()) }
        assertTrue(settled <= 2)
        assertEquals(settled, tries)
        val login = app.getString(R.string.home_waiting_login)
        assertEquals(List(3) { Hold.LOGIN to login }, waiting().map { it.hold to it.error })

        isRejecting = false
        shelf.refresh()
        assertEquals(3, waiting().size)
        server.isDown = true
        shelf.refresh()
        server.isDown = false
        shelf.refresh()
        withTimeout(10_000) { outbox.items.first { it.isEmpty() } }
        assertEquals(3, theirs.load().documents.size)
    }

    @Test
    fun aBusyServerIsAskedUntilItIsDone() = runBlocking {
        var questions = 0
        answering { _, _ -> if (questions++ < 2) throw StillWorkingException("Test") }
        outbox.add(pending(key())) { it.writeText("a") }
        assertFalse(outbox.deliver())
        assertEquals(Hold.SERVER, waiting().single().hold)
        val watching = launch { outbox.watch() }
        withTimeout(10_000) { outbox.items.first { it.isEmpty() } }
        watching.cancel()
        assertEquals(1, theirs.load().documents.size)
    }

    @Test
    fun namesOnceWhatWasStored() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        server.isDown = true
        shelf.rewrite(document, 1, "ab")
        outbox.add(pending(key(), "Gas", listOf("Wohnung"))) { it.writeText("b") }
        outbox.add(pending(key(), "Wasser")) { it.writeText("c") }
        assertFalse(outbox.deliver())
        assertEquals(emptyList(), outbox.saved.value)

        server.isDown = false
        assertTrue(outbox.deliver())
        val saved = withTimeout(10_000) { outbox.saved.first { it.size == 2 } }
        assertEquals(
            listOf("Gas" to listOf("Wohnung"), "Wasser" to emptyList()),
            saved.map { (_, stored) -> stored.title to stored.project },
        )
        assertTrue(saved.all { (its, _) -> its === shelf })
        outbox.forget(saved.take(1))
        assertEquals(saved.drop(1), outbox.saved.value)
    }

    @Test
    fun aDocumentOutlivesItsLibraryAndMovesToAnother() = runBlocking {
        val document = opened().save(listOf("Wohnung"), bill, "a".toByteArray())
        opened().rewrite(document, 1, "ab")
        shelf = null
        outbox.add(pending(key(), "Gas")) { it.writeText("gas") }
        assertTrue(outbox.deliver())
        assertEquals(2, waiting().size)

        val second = File(app.cacheDir, "$name-2").apply { mkdirs() }
        val archive = FolderArchive(Directory(second.toPath()))
        shelf = Shelf(app, library.copy(id = "$name-2"), archive, outbox)
        outbox.move(waiting().map { it.key }.toSet(), "$name-2")
        assertTrue(outbox.deliver())
        val stored = archive.load().documents.associate { it.title to archive.read(it).decodeToString() }
        assertEquals(mapOf("Strom" to "ab", "Gas" to "gas"), stored)
        assertEquals("a", stored(document))
        second.deleteRecursively()
        Unit
    }

    @Test
    fun detailsChangedAfterTheFirstTryArrive() = runBlocking {
        val key = key()
        val shelf = opened()
        outbox.add(pending(key)) { it.writeText("a") }
        assertTrue(outbox.deliver())
        outbox.add(pending(key, "Gas", listOf("Wohnung")).copy(wasSent = true)) { it.writeText("a") }
        assertTrue(outbox.deliver())
        val document = theirs.load().documents.single()
        assertEquals("Gas" to listOf("Wohnung"), document.title to document.project)
        assertEquals("Gas", shelf.document(key)?.title)
    }

    @Test
    fun theScansStayWhileTheirReviewIsOpen() = runBlocking {
        val shelf = opened()
        val scan = shelf.save(listOf("Eingang"), Details("Scan"), "scan".toByteArray())
        val scans = Scans(library.id, listOf(scan.id))
        val open = Review(library.id, received = scans.documents, items = listOf(Item(pages = listOf(0))))
        val review = app.reviews.start(open)
        try {
            outbox.add(pending(key()).copy(scans = scans)) { it.writeText("a") }
            assertTrue(outbox.deliver())
            assertEquals(setOf("Strom", "Scan"), theirs.load().documents.map { it.title }.toSet())
        } finally {
            app.reviews.remove(review)
        }
        outbox.add(pending(key(), "Gas").copy(scans = scans)) { it.writeText("b") }
        assertTrue(outbox.deliver())
        assertEquals(setOf("Strom", "Gas"), theirs.load().documents.map { it.title }.toSet())
    }

    @Test
    fun namesTheDocumentsOfAReviewItTookOver() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, Basis(1) {}, listOf("page-1")) { it.writeText("ab") }
        shelf.rewrite(document, Basis(2) {}, listOf("page-2")) { it.writeText("abc") }
        val key = key()
        outbox.add(pending(key)) { it.writeText("b") }
        assertEquals(setOf("page-1", "page-2", key), outbox.keys())
        assertTrue(outbox.deliver())
        assertEquals(emptySet(), outbox.keys())
    }

    @Test
    fun theScansGoOnceEveryDocumentArrived() = runBlocking {
        val shelf = opened()
        val scan = shelf.save(listOf("Eingang"), Details("Scan"), "scan".toByteArray())
        val scans = Scans(library.id, listOf(scan.id))
        server.isDown = true
        outbox.add(pending(key()).copy(scans = scans)) { it.writeText("a") }
        outbox.add(pending(key(), "Gas").copy(scans = scans)) { it.writeText("b") }
        assertFalse(outbox.deliver())
        server.isDown = false
        assertTrue(outbox.deliver())
        withTimeout(10_000) { while (theirs.trash().isEmpty()) delay(50) }
        assertEquals(setOf("Strom", "Gas"), theirs.load().documents.map { it.title }.toSet())
        assertEquals("Scan", theirs.trash().single().title)
        assertEquals(emptyList(), shelf.deleted.value)
    }

    @Test
    fun aDamagedListKeepsTheDocuments() = runBlocking {
        val other = "$name-3"
        val key = key()
        val kept = File(app.filesDir, other).apply { mkdirs() }
        File(kept, "$key.pdf").writeText("a")
        File(kept, "$key.pdf.part").writeText("half")
        File(app.filesDir, "datastore").mkdirs()
        File(app.filesDir, "datastore/$other.json").writeText("{ not a list")
        val outbox = Outbox(app, other) { listOf(opened()) }
        outbox.deliver()
        val found = outbox.items.first().single()
        assertEquals(key to "", found.key to found.library)
        assertEquals(listOf("$key.pdf"), kept.list()?.toList())
        outbox.move(setOf(key), library.id)
        assertTrue(outbox.deliver())
        assertEquals("a", theirs.read(theirs.load().documents.single()).decodeToString())
        delay(2_500)
        kept.deleteRecursively()
        File(app.filesDir, "datastore/$other.json").delete()
        Unit
    }

    @Test
    fun aDocumentStaysWithItsReviewUntilItIsRecorded() = runBlocking {
        val item = Item(pages = listOf(0), title = "Strom")
        val review = app.reviews.start(Review(files = listOf("a"), sorted = 1, items = listOf(item)))
        val other = "$name-4"
        val kept = File(app.filesDir, other).apply { mkdirs() }
        File(kept, "${item.key}.1.pdf").writeText("a")
        val key = key()
        File(kept, "$key.1.pdf").writeText("b")
        try {
            val outbox = Outbox(app, other) { emptyList() }
            outbox.deliver()
            assertEquals(listOf(key), outbox.items.first().map { it.key })
            assertEquals(listOf("$key.1.pdf"), kept.list()?.toList())
        } finally {
            app.reviews.remove(review)
        }
        delay(2_500)
        kept.deleteRecursively()
        File(app.filesDir, "datastore/$other.json").delete()
        Unit
    }

    @Test
    fun waitingChangesSurviveARestart() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        server.isDown = true
        shelf.rewrite(document, 1, "ab")
        val text = File(app.filesDir, "datastore/$name.json").readText()
        assertTrue(document.id in text)
        assertTrue(File(waiting().single().pdf).exists())
    }
}
