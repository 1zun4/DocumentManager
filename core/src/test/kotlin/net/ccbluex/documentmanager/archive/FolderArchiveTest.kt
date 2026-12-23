package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class FolderArchiveTest {
    private val bill =
        Details(
            title = "Rechnung Dezember 2026",
            created = LocalDate.of(2026, 12, 3),
            correspondent = "Telekom",
            type = "Rechnung",
            payment = Payment("Telekom Deutschland GmbH", Iban.parse("DE89370400440532013000"), amount = Amount(5495)),
        )
    private var now = 1_797_800_000_000
    private val day = 24L * 60 * 60 * 1000
    private val files = MemoryFiles()
    private val phone = PhoneFiles()
    private val archive = archive(files)
    private val theirs = archive(files)

    private fun archive(files: Files) = FolderArchive(files) { now }

    private fun during(operation: String, block: suspend () -> Unit): Files {
        var isWaiting = true
        return Hooked(files) { current, _ ->
            if (current == operation && isWaiting) {
                isWaiting = false
                block()
            }
        }
    }

    private fun titled(title: String) = bill.copy(title = title)

    @Test
    fun `files a document under its date, sender and title`() = runBlocking {
        val saved = archive.save(listOf("Business", "Telekom"), bill, byteArrayOf(1, 2, 3))
        assertEquals("Business/Telekom/2026-12-03 Telekom - Rechnung Dezember 2026.pdf", saved.path)
        val again = archive.save(listOf("Business", "Telekom"), bill, byteArrayOf(4))
        assertEquals("2026-12-03 Telekom - Rechnung Dezember 2026 (2).pdf", again.name)

        val contents = archive.load()
        assertEquals(2, contents.documents.size)
        assertEquals(bill.copy(added = now), contents.document(saved.id)?.details)
        val pdf = File.createTempFile("scan", ".pdf").apply { writeBytes(byteArrayOf(5, 6)) }
        val third = archive.save(emptyList(), bill, pdf, UUID.randomUUID().toString()).also { pdf.delete() }
        assertContentEquals(byteArrayOf(5, 6), archive.read(third))
        assertEquals(listOf("Business" to 2, "Business / Telekom" to 2), contents.projects.map { it.label to it.count })
        assertContentEquals(byteArrayOf(1, 2, 3), archive.read(saved))
    }

    @Test
    fun `renames its own files when details change and leaves other names alone`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        val renamed = archive.update(saved, byteArrayOf(9)) { it.copy(title = "Mahnung") }
        assertEquals(saved.id to "Telekom/2026-12-03 Telekom - Mahnung.pdf", renamed.id to renamed.path)
        assertContentEquals(byteArrayOf(9), files.files[renamed.path])
        assertContentEquals(byteArrayOf(9), archive.read(saved))
        assertEquals("Mahnung", archive.load().document(saved.id)?.details?.title)

        files.createFolder("Wohnung")
        files.write("Wohnung/Mietvertrag.pdf", byteArrayOf(1))
        val own = archive.load().document("Wohnung/Mietvertrag.pdf") ?: error("missing")
        val kept = archive.update(own) { it.copy(title = "Mietvertrag 2026", correspondent = "Vermieter") }
        assertEquals("Wohnung/Mietvertrag.pdf", kept.path)
        assertEquals("Mietvertrag 2026", archive.load().document(own.id)?.title)
    }

    @Test
    fun `moves a document with its details`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val moved = archive.move(saved, listOf("Telekom", "2026"))
        assertEquals("Telekom/2026/${saved.name}", moved.path)
        val document = archive.load().documents.single()
        assertEquals(saved.id to moved.path, document.id to document.path)
        assertEquals("Telekom", document.details.correspondent)
    }

    @Test
    fun `gives a new file its own key when the earlier one moved on with it`() = runBlocking {
        files.write("Brief.pdf", byteArrayOf(1))
        val first = archive.load().documents.single()
        archive.move(first, listOf("Archiv"))
        files.write("Brief.pdf", byteArrayOf(1, 2))

        val second = archive.load().documents.single { it.project.isEmpty() }
        assertNotEquals(first.id, second.id)
        archive.update(second) { it.copy(type = "Bescheid") }
        val types = archive.load().documents.associate { it.path to it.details.type }
        assertEquals(mapOf("Archiv/Brief.pdf" to null, "Brief.pdf" to "Bescheid"), types)
    }

    @Test
    fun `lists deleted documents and restores them`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        assertEquals(now, archive.delete(saved).deleted)
        val contents = archive.load()
        assertTrue(contents.documents.isEmpty())
        assertFailsWith<FileNotFoundException> { archive.update(saved) { it.copy(isPaid = true) } }

        val trashed = archive.trash().single()
        assertEquals(listOf(saved.id, saved.path, now), listOf(trashed.id, trashed.path, trashed.deleted))
        assertFalse(trashed.isEarlierVersion)
        assertEquals(bill.title, trashed.title)
        val restored = archive.restore(trashed)
        assertEquals(saved.path to null, restored.path to restored.deleted)
        assertEquals(bill.payment, archive.load(contents).document(saved.id)?.details?.payment)
        assertTrue(archive.trash().isEmpty())
    }

    @Test
    fun `removes deleted documents after thirty days`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        archive.delete(saved)
        now += 30 * day
        archive.load()
        assertEquals(1, archive.trash().size)
        now += day
        archive.load()
        assertTrue(files.files.isEmpty())
    }

    @Test
    fun `lists and restores a file in the trash that has no details`() = runBlocking {
        files.createFolder(".trash")
        files.write(".trash/1797700000000 Brief.pdf", byteArrayOf(1))
        val trashed = archive.trash().single()
        assertEquals("Brief.pdf", trashed.name)
        archive.restore(trashed)
        assertEquals(listOf("Brief.pdf"), archive.load().documents.map { it.path })
    }

    @Test
    fun `keeps one earlier version per day when a pdf is replaced`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        val longer = archive.update(saved, byteArrayOf(2, 2))
        val longest = archive.update(longer, byteArrayOf(3, 3, 3))
        now += day
        archive.update(longest, byteArrayOf(4))
        assertContentEquals(byteArrayOf(4), archive.read(archive.load().documents.single()))

        val (second, first) = archive.trash()
        assertEquals(bill.title, first.title)
        assertTrue(first.isEarlierVersion && second.isEarlierVersion)
        assertContentEquals(byteArrayOf(1), archive.read(first))
        assertContentEquals(byteArrayOf(3, 3, 3), archive.read(second))
        assertContentEquals(byteArrayOf(1), archive.read(archive.restore(first)))
        assertContentEquals(byteArrayOf(3, 3, 3), archive.read(archive.restore(second)))
        archive.update(saved, byteArrayOf(5))
        assertEquals(3, archive.load().documents.size)
    }

    private fun pdf(vararg bytes: Byte): File =
        File.createTempFile("pdf", null).apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    private suspend fun kept(): List<List<Byte>> = archive.trash().map { archive.read(it).toList() }

    @Test
    fun `undo puts the earlier pdf back and changes nothing else`() = runBlocking {
        val reminder = Reminder(LocalDate.of(2027, 1, 10), "Abschnitt abgeben")
        val saved = archive.save(listOf("Schule"), bill.copy(reminder = reminder), byteArrayOf(1))
        val signed = archive.replace(saved, pdf(1, 2), "a")
        assertEquals(listOf(saved.id), archive.earlier(signed).map { it.earlierOf })
        theirs.update(signed) { it.copy(title = "Schwimmen", isPaid = true) }

        archive.revert(signed, pdf(1), "b")
        val back = archive.load().documents.single()
        assertContentEquals(byteArrayOf(1), archive.read(back))
        assertEquals(saved.id to listOf("Schule"), back.id to back.project)
        assertEquals(
            Triple("Schwimmen", bill.payment, reminder),
            back.details.run { Triple(title, payment, this.reminder) },
        )
        assertTrue(back.details.isPaid)
        assertEquals(listOf(listOf<Byte>(1, 2)), kept())
        assertEquals(listOf(back.id), archive.earlier(back).map { it.earlierOf })
    }

    @Test
    fun `keeps the first version of a day and every one that was put away`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val first = archive.replace(saved, pdf(1, 2), "a")
        val second = archive.replace(first, pdf(1, 2, 3), "b")
        now += 1000
        val back = archive.revert(second, pdf(1, 2), "c")
        assertContentEquals(byteArrayOf(1, 2), archive.read(back))
        assertEquals(setOf(listOf<Byte>(1), listOf<Byte>(1, 2, 3)), kept().toSet())
        assertEquals(back.size, archive.revert(second, pdf(1, 2), "c").size)
        assertEquals(listOf(1L, 3L), archive.earlier(back).map { it.size })
        assertEquals(2, archive.trash().size)

        val clean = archive.revert(back, pdf(1), "d")
        assertEquals(setOf(listOf<Byte>(1, 2, 3), listOf<Byte>(1, 2)), kept().toSet())
        val marked = archive.replace(clean, pdf(1, 2, 3, 4), "e")
        assertEquals(setOf(listOf<Byte>(1), listOf<Byte>(1, 2), listOf<Byte>(1, 2, 3)), kept().toSet())
        assertEquals(List(3) { saved.id }, archive.earlier(marked).map { it.earlierOf })
        archive.revert(marked, pdf(1, 2, 3), "f")
        assertEquals(setOf(listOf<Byte>(1), listOf<Byte>(1, 2), listOf<Byte>(1, 2, 3, 4)), kept().toSet())
        assertEquals(1, archive.load().documents.size)
    }

    @Test
    fun `a pdf of the same length is still another version`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1, 1))
        val filled = archive.replace(saved, pdf(1, 2), "a")
        repeat(2) {
            assertContentEquals(byteArrayOf(1, 1), archive.read(archive.revert(filled, pdf(1, 1), "b")))
            assertEquals(listOf(listOf<Byte>(1, 2)), kept())
        }
    }

    @Test
    fun `undo leaves alone what another phone changed`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val signed = archive.replace(saved, pdf(1, 2), "a")
        theirs.replace(signed, pdf(1, 2, 3), "b")
        assertFailsWith<DocumentChangedException> { archive.revert(signed, pdf(1), "c") }
        assertContentEquals(byteArrayOf(1, 2, 3), archive.read(saved))
    }

    @Test
    fun `a version filed as a document of its own has versions of its own`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val signed = archive.replace(saved, pdf(1, 2), "a")
        val copy = archive.restore(archive.trash().single())
        assertEquals(emptyList(), archive.earlier(signed))
        val marked = archive.replace(copy, pdf(1, 3), "b")
        assertEquals(listOf(copy.id), archive.earlier(marked).map { it.earlierOf })
        assertEquals(emptyList(), archive.earlier(signed))
        archive.revert(marked, pdf(1), "c")
        assertContentEquals(byteArrayOf(1), archive.read(copy))
        assertContentEquals(byteArrayOf(1, 2), archive.read(signed))
    }

    @Test
    fun `keeps headings per project`() = runBlocking {
        archive.save(listOf("Wohnung"), Details("Mietvertrag"), byteArrayOf(1))
        archive.group(listOf("Wohnung"), "Personal")
        assertEquals("Personal", archive.load().project(listOf("Wohnung"))?.heading)
        archive.group(listOf("Wohnung"), null)
        assertNull(archive.load().project(listOf("Wohnung"))?.heading)
    }

    @Test
    fun `two phones saving at once keep the details of both documents`() = runBlocking {
        val slow = during("write") { theirs.save(emptyList(), bill, byteArrayOf(2)) }
        archive(slow).save(emptyList(), titled("Wasser"), byteArrayOf(3))
        assertEquals(listOf(bill.title, "Wasser"), archive.load().unpaid.map { it.title }.sorted())
    }

    @Test
    fun `two phones saving the same name at once keep both files`() = runBlocking {
        val slow = during("move") { theirs.save(emptyList(), bill, byteArrayOf(1)) }
        val saved = archive(slow).save(emptyList(), bill, byteArrayOf(2))
        assertEquals("2026-12-03 Telekom - Rechnung Dezember 2026 (2).pdf", saved.name)

        val stored = archive.load().documents
        assertEquals(listOf(1, 2), stored.map { archive.read(it).single().toInt() }.sorted())
        assertTrue(stored.all { it.isUnpaid })
    }

    @Test
    fun `two phones describing the same file at once keep both changes`() = runBlocking {
        files.write("Brief.pdf", byteArrayOf(1))
        val seen = archive.load().documents.single()
        val slow = during("move") { theirs.update(seen) { it.copy(type = "Bescheid") } }
        archive(slow).update(seen) { it.copy(isPaid = true) }
        val details = archive.load().documents.single().details
        assertEquals("Bescheid" to true, details.type to details.isPaid)
    }

    @Test
    fun `marking as paid keeps what another phone changed meanwhile`() = runBlocking {
        val seen = archive.save(emptyList(), bill, byteArrayOf(1))
        val reminder = Reminder(LocalDate.of(2027, 1, 10))
        theirs.update(seen) { it.copy(title = "Strom", reminder = reminder) }
        archive.update(seen) { it.copy(isPaid = true) }

        val details = archive.load().documents.single().details
        assertEquals(Triple("Strom", reminder, true), Triple(details.title, details.reminder, details.isPaid))
    }

    @Test
    fun `marking as paid fails when the document is gone`() = runBlocking {
        val seen = archive.save(emptyList(), bill, byteArrayOf(1))
        files.delete(seen.path)
        assertFailsWith<FileNotFoundException> { archive.update(seen) { it.copy(isPaid = true) } }
        files.write("Brief.pdf", byteArrayOf(1))
        val letter = archive.load().document("Brief.pdf") ?: error("missing")
        files.delete("Brief.pdf")
        assertFailsWith<FileNotFoundException> { archive.update(letter) { it.copy(isPaid = true) } }
        Unit
    }

    @Test
    fun `finishes a change when the screen closes meanwhile`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val changes =
            listOf<suspend FolderArchive.() -> Unit>(
                { update(saved) { it.copy(title = "Strom") } },
                { move(saved, listOf("Wohnung")) },
                { delete(saved) },
            )
        changes.forEach { change ->
            val screen = launch {
                val screen = this
                val closing =
                    during("move") {
                        screen.cancel()
                        yield()
                    }
                archive(closing).change()
            }
            screen.join()
        }
        val trashed = archive.trash().single()
        assertEquals("Wohnung/2026-12-03 Telekom - Strom.pdf" to bill.payment, trashed.path to trashed.details.payment)
    }

    @Test
    fun `saving again with the same key files the document once`() = runBlocking {
        val key = UUID.randomUUID().toString()
        var moves = 0
        val lossy =
            object : Files by files {
                override suspend fun move(from: String, to: String) {
                    files.move(from, to)
                    if (moves++ == 0) throw IOException("Connection lost")
                }

                override suspend fun list(path: String): List<Entry> =
                    if (moves == 1) throw IOException("Connection lost") else files.list(path)
            }
        assertFailsWith<IOException> { archive(lossy).save(emptyList(), bill, byteArrayOf(1), key) }
        val saved = archive.save(emptyList(), bill, byteArrayOf(1), key)
        assertEquals(listOf(key), archive.load().documents.map { it.id })

        archive.delete(saved)
        assertEquals(now, archive.save(emptyList(), bill, byteArrayOf(1), key).deleted)
        assertTrue(archive.load().documents.isEmpty())
    }

    @Test
    fun `clears away what a killed save left, but nothing that may still be written`() = runBlocking {
        archive.delete(archive.save(listOf("Wohnung"), titled("Alt"), byteArrayOf(1)))
        val saved = archive.save(listOf("Wohnung"), bill, byteArrayOf(1))
        val old = listOf("", "Wohnung/", ".trash/", ".document-manager/").map { "$it.${UUID.randomUUID()}.part" }
        val young = "Wohnung/.${UUID.randomUUID()}.part"
        val foreign = "Wohnung/.movie.part"
        (old + young + foreign).forEach { files.write(it, byteArrayOf(1)) }
        val aged =
            object : Files by files {
                override suspend fun list(path: String): List<Entry> =
                    files.list(path).map { entry ->
                        entry.copy(modified = if (entry.path in old + foreign) 1 else entry.modified + 2 * day)
                    }
            }
        assertEquals(listOf(saved.id), archive(aged).load().documents.map { it.id })
        assertEquals(setOf(young, foreign), files.files.keys.filter { it.endsWith(".part") }.toSet())
    }

    @Test
    fun `knows a file again that was renamed or moved outside the app`() = runBlocking {
        val bills = (1..3).map { archive.save(listOf("Strom"), titled("Rechnung $it"), byteArrayOf(it.toByte(), 0)) }
        val letter = archive.save(emptyList(), titled("Brief"), ByteArray(7))
        var known = archive.load()
        files.createFolder("Energie")
        bills.forEach { files.move(it.path, "Energie/${it.name}") }
        files.move(letter.path, "Umbenannt.pdf")

        repeat(2) {
            known = archive.load(known)
            assertEquals(
                bills.map { it.title to listOf("Energie") },
                bills
                    .map { it.id }
                    .map { id ->
                        known.document(id)?.let { it.title to it.project }
                    },
            )
            assertEquals("Umbenannt.pdf" to "Brief", known.document(letter.id)?.let { it.name to it.title })
        }
        archive.update(bills.first()) { it.copy(isPaid = true) }
        assertEquals(true, archive.load().document(bills.first().id)?.details?.isPaid)
    }

    @Test
    fun `never guesses between files of the same size`() = runBlocking {
        val gone = archive.save(emptyList(), titled("Alt"), byteArrayOf(1))
        archive.save(emptyList(), titled("Andere"), byteArrayOf(2))
        files.delete(gone.path)
        files.write("Neu.pdf", byteArrayOf(3))
        assertEquals(Details(), archive.load().document("Neu.pdf")?.details)
    }

    @Test
    fun `reads only details that changed since the last time`() = runBlocking {
        val saved = (1..5).map { archive.save(listOf("P$it"), titled("$it"), ByteArray(it)) }
        archive.delete(saved[4])
        val known = archive.load()
        val read = mutableListOf<String>()
        val counted = archive(Hooked(files) { operation, path -> if (operation == "read") read += path })
        assertEquals(known.copy(), counted.load(known))
        assertEquals(listOf(".document-manager/headings.json"), read)

        theirs.update(saved[0]) { it.copy(reminder = Reminder(LocalDate.of(2027, 1, 10))) }
        val second = counted.load(known)
        theirs.update(saved[0]) { it.copy(reminder = Reminder(LocalDate.of(2027, 1, 12))) }
        read.clear()
        val third = counted.load(second)
        assertEquals(LocalDate.of(2027, 1, 12), third.document(saved[0].id)?.details?.reminder?.date)
        assertEquals(listOf(".document-manager/${saved[0].id}.json"), read - ".document-manager/headings.json")
    }

    @Test
    fun `an empty disk is not an empty library`() = runBlocking {
        archive.save(listOf("Wohnung"), bill, byteArrayOf(1))
        archive.save(emptyList(), titled("Strom"), byteArrayOf(1, 2))
        archive.group(listOf("Wohnung"), "Privat")
        val known = archive.load()
        val disks = List(4) { MemoryFiles() }
        disks[1].createFolder("lost+found")
        disks[1].write("Thumbs.db", byteArrayOf(1))
        disks[2].write("Scan.pdf", byteArrayOf(1))
        archive(disks[3]).save(emptyList(), titled("Gas"), byteArrayOf(1))
        disks.forEach { disk ->
            val before = disk.files.keys.toList()
            assertEquals(2, assertFailsWith<DocumentsMissingException> { archive(disk).load(known) }.count)
            assertFailsWith<DocumentsMissingException> { archive(disk).check(known) }
            assertEquals(before, disk.files.keys.toList())
        }
        assertEquals(listOf(0, 0, 1, 1), disks.map { archive(it).load().documents.size })
        val withoutFolder = archive(Subfolder(MemoryFiles(), "Haushalt"))
        assertFailsWith<DocumentsMissingException> { withoutFolder.load(known) }
        assertFailsWith<DocumentsMissingException> { withoutFolder.check(known) }
        assertFailsWith<FileNotFoundException> { withoutFolder.load() }
        archive.check(known)
        assertEquals(known, archive.load(known))
    }

    @Test
    fun `a disk that is back replaces what was filed without it`() = runBlocking {
        archive.save(emptyList(), bill, byteArrayOf(1))
        archive.save(emptyList(), titled("Strom"), byteArrayOf(1, 2))
        val without = archive(MemoryFiles())
        without.save(emptyList(), titled("Gas"), byteArrayOf(1))
        val known = without.load()
        archive.check(known)
        assertEquals(2, archive.load(known).documents.size)
    }

    @Test
    fun `a library that really changed is not a missing disk`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val known = archive.load()
        theirs.delete(saved)
        archive.check(known)
        assertEquals(emptyList(), archive.load(known).documents)

        theirs.restore(theirs.trash().single())
        files.delete(saved.path)
        archive.check(known)
        assertEquals(emptyList(), archive.load(known).documents)

        val loose = MemoryFiles()
        loose.write("Handbuch.pdf", byteArrayOf(1))
        val old = archive(loose).load()
        loose.delete("Handbuch.pdf")
        loose.write("Rezept.pdf", byteArrayOf(1, 2))
        archive(loose).check(old)
        assertEquals(listOf("Rezept.pdf"), archive(loose).load(old).documents.map { it.name })
        loose.delete("Rezept.pdf")
        assertFailsWith<DocumentsMissingException> { archive(loose).load(old) }
        archive(loose).check(Contents())
    }

    @Test
    fun `damaged details cost one document and are never thrown away`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val other = archive.save(emptyList(), titled("Strom"), byteArrayOf(1, 2))
        val known = archive.load()
        val path = ".document-manager/${saved.id}.json"
        files.write(path, "{ not json".encodeToByteArray())

        val contents = archive.load(known)
        assertEquals(bill.payment, contents.document(saved.id)?.details?.payment)
        assertEquals("Strom", archive.load().document(other.id)?.title)
        assertEquals("{ not json", files.files[path]?.decodeToString())

        archive.update(contents.document(saved.id) ?: error("missing")) { it.copy(isPaid = true) }
        assertEquals(true, archive.load().document(saved.id)?.details?.isPaid)
        assertTrue(files.files.values.any { it.decodeToString() == "{ not json" })
    }

    @Test
    fun `a lost connection while reading details fails the load`() =
        runBlocking<Unit> {
            archive.save(emptyList(), bill, byteArrayOf(1))
            var isOnline = true
            val flaky =
                object : Files by files {
                    override suspend fun read(path: String): ByteArray {
                        isOnline = false
                        throw IOException("Connection lost")
                    }

                    override suspend fun list(path: String): List<Entry> =
                        if (isOnline) files.list(path) else throw IOException("Connection lost")
                }
            assertFailsWith<IOException> { archive(flaky).load() }
        }

    @Test
    fun `keeps the details in projects with odd names`() = runBlocking {
        val names = listOf("Wohnung", "Kunde: Meier", ".Privat", "wohnung", "A/B", "Ende. ")
        names.forEachIndexed { index, name ->
            archive(phone).save(listOf(name), titled("$index"), ByteArray(index + 1))
        }
        phone.restart()
        val contents = archive(phone).load()
        assertEquals(names.size, contents.unpaid.size)
        assertEquals(listOf("A B", "Ende", "Kunde Meier", "Privat", "Wohnung"), contents.projects.map { it.name })
    }

    @Test
    fun `keeps the details when only capitals in the title change`() = runBlocking {
        val saved = archive(phone).save(emptyList(), titled("strom"), byteArrayOf(1))
        archive(phone).update(saved) { it.copy(title = "Strom") }
        phone.restart()
        val stored = archive(phone).load().documents.single()
        assertEquals(
            Triple("Strom", saved.name, bill.payment),
            Triple(stored.title, stored.name, stored.details.payment),
        )
        assertEquals(
            "2026-12-03 Telekom - Strom Mai.pdf",
            archive(phone).update(stored) { it.copy(title = "Strom Mai") }.name,
        )
    }

    @Test
    fun `keeps every detail through its file`() = runBlocking {
        val details =
            bill.copy(
                contact = Contact("Telekom", "+49 800 3301000"),
                reminder = Reminder(LocalDate.of(2027, 1, 10), "Kündigen"),
                fingerprint = -42,
                text = "Seite 1 von 2",
                isPaid = true,
                added = 5,
            )
        archive.save(emptyList(), details, byteArrayOf(1))
        assertEquals(details, archive.load().documents.single().details)
    }

    @Test
    fun `takes the date from a file name that has one`() {
        val today = LocalDate.of(2026, 12, 23)
        listOf(
                "2024-06-28 Werkstatt Dombrowe - Inspektion.pdf" to "2024-06-28",
                "Rechnung_2024_06_28.pdf" to "2024-06-28",
                "20240628.pdf" to "2024-06-28",
                "IMG_20240628_142233.jpg" to "2024-06-28",
                "Scan20240628142233.pdf" to "2024-06-28",
                "Rechnung 28.06.2024.pdf" to "2024-06-28",
                "Rechnung-28-06-2024.pdf" to "2024-06-28",
                "Rechnung vom 28.06.24.pdf" to "2024-06-28",
                "Brief 28. Juni 2024.pdf" to "2024-06-28",
                "Letter June 28, 2024.pdf" to "2024-06-28",
                "Police bis 31.12.2027 vom 28.06.2024.pdf" to "2024-06-28",
                "Kontoauszug 2024-06.pdf" to "2024-06-01",
                "Gehalt 06-2024.pdf" to "2024-06-01",
                "Gehaltsabrechnung_März_2024.pdf" to "2024-03-01",
                "Police bis 31.12.2027.pdf" to null,
                "Steuerbescheid 2021.pdf" to null,
                "Gasabrechnung 2023-2024.pdf" to null,
                "Rechnung HK-2026-1873.pdf" to null,
                "Rechnung RE-2023-1104.pdf" to null,
                "Handbuch 1.2.10.pdf" to null,
                "Vertrag 12345678.pdf" to null,
                "2024-13-45.pdf" to null,
                "Brief.pdf" to null,
            )
            .forEach { (name, date) -> assertEquals(date?.let(LocalDate::parse), Details.date(name, today), name) }
    }

    @Test
    fun `counts a file nobody edited in the year its name says`() {
        val copied = Document("a", "2019-03-05 Mietvertrag.pdf", modified = 1_700_000_000_000)
        assertEquals(LocalDate.of(2019, 3, 5), copied.date)
        assertEquals(1, Contents(listOf(copied)).search("", Filter(year = 2019)).documents.size)
        assertEquals(LocalDate.of(2020, 1, 2), copied.copy(details = Details(created = LocalDate.of(2020, 1, 2))).date)
    }

    @Test
    fun `takes a title from a file name that says something`() {
        assertEquals("Rechnung HK-2026-1873", Details.title("Rechnung_HK-2026-1873.pdf"))
        assertEquals("Gehaltsabrechnung Dezember", Details.title("Gehaltsabrechnung  Dezember.pdf"))
        assertEquals("März 2024", Details.title("März 2024.pdf"))
        assertEquals("Adobe Rechnung", Details.title("Adobe Rechnung.pdf"))
        val meaningless =
            listOf(
                "Scan_20261222_0014.pdf",
                "document (3).pdf",
                "IMG-20261201.pdf",
                "0f8a6d9c-1e2b-4c3d.pdf",
                "Unbenannt.pdf",
                "17.pdf",
                "scan0001.pdf",
                "SKM_C25824030510450.pdf",
                "IMG-20240305-WA0003.jpg",
                "Adobe Scan 05.03.2024.pdf",
                "Scan 5. März 2024.pdf",
                "Unbenanntes Dokument (2).pdf",
                "1".repeat(200) + ".pdf",
            )
        assertEquals(meaningless.map { "" }, meaningless.map(Details::title))
    }

    @Test
    fun `never replaces a pdf that another phone changed`() = runBlocking {
        val mine = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        theirs.update(mine, byteArrayOf(1, 2)) { it.copy(type = "Mahnung") }

        assertFailsWith<DocumentChangedException> { archive.update(mine, byteArrayOf(1, 2, 3)) }
        assertContentEquals(byteArrayOf(1, 2), archive.read(mine))

        val current = archive.current(mine)
        assertEquals(listOf(mine.id, 2L, "Mahnung"), current.run { listOf(id, size, details.type) })
        val pdf = File.createTempFile("theirs", ".pdf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertFailsWith<DocumentChangedException> { archive.replace(mine, pdf, "key") }
        val replaced = archive.replace(current, pdf, "key").also { pdf.delete() }
        assertContentEquals(byteArrayOf(1, 2, 3), archive.read(mine))
        assertEquals(replaced, archive.current(mine))
    }

    @Test
    fun `replaces a pdf again when the first answer got lost`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        archive.update(saved, byteArrayOf(1, 2))
        assertEquals(2, archive.update(saved, byteArrayOf(1, 2)).size)
    }

    @Test
    fun `finds the current state of one document`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        theirs.move(saved, listOf("Archiv"))
        assertEquals(listOf("Archiv"), archive.current(saved).project)
        theirs.delete(saved)
        assertFailsWith<DocumentGoneException> { archive.current(saved) }
        files.write("Zettel.pdf", byteArrayOf(5, 5))
        val loose = archive.load().documents.single { it.name == "Zettel.pdf" }
        files.write("Zettel.pdf", byteArrayOf(5, 5, 5))
        assertEquals(loose.id to 3L, archive.current(loose).run { id to size })
    }
}

/** @agent claude-opus-5-6 */
private class Hooked(private val files: Files, private val before: suspend (operation: String, path: String) -> Unit) :
    Files by files {
    private suspend fun hook(operation: String, path: String) = before(operation, path)

    override suspend fun read(path: String): ByteArray {
        hook("read", path)
        return files.read(path)
    }

    override suspend fun write(path: String, bytes: ByteArray) {
        hook("write", path)
        files.write(path, bytes)
    }

    override suspend fun write(path: String, from: File) = write(path, from.readBytes())

    override suspend fun move(from: String, to: String) {
        hook("move", from)
        files.move(from, to)
    }
}
