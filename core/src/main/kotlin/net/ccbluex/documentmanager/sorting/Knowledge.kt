package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.date
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
public class Knowledge
private constructor(
    private val stored: Map<String, Document>,
    internal val senders: Senders,
    private val imprints: Imprints?,
    internal val types: Set<String>,
    internal val folders: Set<List<String>>,
) {
    internal constructor(
        library: List<Document>
    ) : this(
        stored = emptyMap(),
        senders = Senders.of(library, Readers(emptyList()), isForMany = false),
        imprints = null,
        types = library.mapNotNull { it.details.type }.toSet(),
        folders = folders(library),
    )

    private fun without(paper: Document): Knowledge =
        stored[paper.id]?.let { Knowledge(stored, senders.without(it), imprints, types, folders) } ?: this

    public fun reading(paper: Document, transcript: Transcript, today: LocalDate): Reading =
        without(paper).read(paper, transcript, today)

    internal fun sender(paper: Document, transcript: Transcript, today: LocalDate): Found? =
        without(paper).find(paper, Letter(transcript.text, today), transcript.invoice)

    private fun read(paper: Document, transcript: Transcript, today: LocalDate): Reading {
        val letter = Letter(transcript.text, today)
        val invoice = transcript.invoice
        val filed = filed(paper, letter)
        val name = filed?.title ?: Details.title(paper.name)
        val written = name.takeIf { it.isNotEmpty() }?.let { title -> Details.date(title, today) }
        val sender = filed?.correspondent ?: find(paper, letter, invoice)?.name
        val draft =
            Draft(
                pages = emptyList(),
                created = filed?.created ?: invoice?.created,
                correspondent = sender,
                payment = invoice?.payment ?: transcript.code,
            )
        val found = letter.fill(draft, this, letter.kind)
        val payee = nameWords(found.payment?.recipient.orEmpty())
        val isOwn = senders.isOwn(letter, sender) || senders.readers.isReader(payee)
        fun isForeign(payment: Payment) = !isOwn && payment.iban !in senders.readers.accounts
        val exact = if (invoice == null) transcript.code?.let(letter::confirmed) else invoice.payment
        return Reading(
            title = if (name.isEmpty()) found.title.ifBlank { invoice?.title.orEmpty() } else filed?.title.orEmpty(),
            created = found.created ?: written,
            correspondent = sender,
            letterhead = imprints?.letterhead(letter)?.name,
            type = found.type,
            payment = exact?.takeIf { it.iban != null && isForeign(it) },
            proposed = found.payment?.takeIf { invoice == null && isForeign(it) },
            deadlines = if (isOwn) emptyList() else letter.answers,
        )
    }

    private fun filed(paper: Document, letter: Letter): Details? {
        val (day, sender, title) = own.matchEntire(paper.name)?.destructured ?: return null
        val isPrinted = nameWords(sender).run { isNotEmpty() && all { it in letter.words } }
        return Details(title, date(day), sender).takeIf { isPrinted && it.created != null }
    }

    private fun find(paper: Document, letter: Letter, invoice: Invoice?): Found? =
        senders.writes(letter)?.let { Found(it, Clue.HEADING) }
            ?: senders.of(letter, isFamiliar = true)
            ?: senders.named(Details.title(paper.name))?.let { Found(it, Clue.FILE_NAME) }
            ?: invoice?.seller?.let { Found(short(it), Clue.INVOICE) }
            ?: imprints?.of(letter, paper.id)
            ?: imprints?.named(Details.title(paper.name))?.let { Found(it, Clue.FILE_NAME) }

    public companion object {
        private val own = Regex("""(\d{4}-\d{2}-\d{2}) (.+?) - (.+)\.\w{3,4}""")

        private fun folders(library: List<Document>): Set<List<String>> =
            library.map { it.project }.toSet().flatMap { path -> path.indices.map { path.take(it + 1) } }.toSet()

        public fun of(papers: List<Document>, isWhole: Boolean): Knowledge {
            val stored = papers.filterNot { it.isRead }
            val readers = Readers(papers)
            return Knowledge(
                stored = stored.associateBy { it.id },
                senders = Senders.of(stored, readers, isForMany = true),
                imprints = Imprints(papers, readers, isWhole),
                types = stored.mapNotNull { it.details.type }.toSet(),
                folders = folders(papers),
            )
        }
    }
}
