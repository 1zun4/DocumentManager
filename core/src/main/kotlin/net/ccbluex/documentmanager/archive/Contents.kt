package net.ccbluex.documentmanager.archive

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.scan.distance
import net.ccbluex.documentmanager.sorting.Catalog
import net.ccbluex.documentmanager.sorting.Deadline
import net.ccbluex.documentmanager.sorting.Reading
import net.ccbluex.documentmanager.sorting.SAME_PAGE
import net.ccbluex.documentmanager.sorting.marks
import net.ccbluex.documentmanager.sorting.overlap
import net.ccbluex.documentmanager.sorting.words

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
public data class Document(
    val id: String,
    val name: String,
    val project: List<String> = emptyList(),
    val details: Details = Details(),
    val size: Long = 0,
    val modified: Long = 0,
    val deleted: Long? = null,
    val revision: String? = null,
    val checksum: String? = null,
    val earlierOf: String? = null,
    @Transient val reading: Reading? = null,
    @Transient val isRead: Boolean = false,
    @Transient val isDoubtful: Boolean = false,
) {
    public val stamp: String
        get() = checksum ?: "$size-$modified"

    public val path: String
        get() = (project + name).joinToString("/")

    public val title: String
        get() = details.title.ifBlank { name.substringBeforeLast('.') }

    public val isPdf: Boolean
        get() = name.endsWith(".pdf", ignoreCase = true)

    private val written: LocalDate? by lazy {
        Details.date(name) ?: if (isRead) Details.date("${details.title}.pdf") else null
    }

    public val date: LocalDate
        get() = details.created ?: written ?: day(modified)

    public val countsOn: LocalDate
        get() = details.paidOn ?: date

    public val isPaid: Boolean?
        get() = details.payment?.takeUnless { details.isAssumed }?.let { details.isPaid || it.isReceipt }

    public val isUnpaid: Boolean
        get() = isPaid == false

    public val isEarlierVersion: Boolean
        get() = earlierOf != null

    internal fun isLongOverdue(today: LocalDate): Boolean =
        details.payment?.due?.let { it < today.minusDays(60) } == true

    internal fun read(reading: Reading, today: LocalDate, isAsked: Boolean, isRepeated: Boolean): Document {
        val isOpen = isAsked && !isRepeated && reading.isOpen(today)
        return copy(
            details = details.filledFrom(reading, isAssumed = reading.payment != null && !isOpen),
            reading = reading,
            isRead = true,
            isDoubtful = !isAsked && !isRepeated && reading.isDue(today, days = 60),
        )
    }

    internal fun learned(reading: Reading?, text: String?): Document {
        if (!details.isBare) return copy(details = details.copy(text = text))
        val isNamed = Details.title(name).isNotEmpty()
        return copy(
            name = if (isNamed) name else "",
            details =
                Details(
                    created = reading?.created,
                    correspondent = reading?.letterhead,
                    text = text,
                ),
            isRead = true,
        )
    }

    public val proposed: Payment?
        get() = reading?.proposed?.takeIf { isRead }

    public fun plain(): Document = copy(reading = null, isRead = false, isDoubtful = false)

    public val noReminder: Reminder?
        get() = if (reading?.deadlines.isNullOrEmpty()) null else Reminder(null)

    public fun stated(today: LocalDate): Payment? {
        val payment = details.payment ?: return null
        val isPast = details.isAssumed && payment.due != null && payment.due < today
        return if (isPast) payment.copy(due = null) else payment
    }

    public fun deadline(today: LocalDate): Deadline? =
        reading?.deadlines?.firstOrNull { it.last >= today }?.takeIf { details.reminder == null }

    public fun edited(stored: Details, today: LocalDate, change: (Details) -> Details): Details {
        if (reading == null || !isRead || !stored.isBare) return change(stored)
        val isAssumed = reading.payment != null && !reading.isOpen(today)
        val edited = change(stored.filledFrom(reading, isAssumed))
        val isTitled = edited.isBare || edited.title.isNotBlank()
        val titled = edited.takeIf { isTitled } ?: edited.copy(title = name.substringBeforeLast('.'))
        val isNew = reading.payment == null && titled.payment != null && !titled.isPaid
        val isOld = isNew && !reading.copy(payment = titled.payment, created = titled.created).isOpen(today)
        return if (isOld) titled.copy(isPaid = true, isAssumed = true) else titled
    }

    internal val words: String by lazy {
        listOfNotNull(
                title,
                name,
                project.joinToString(" "),
                details.correspondent,
                details.type,
                details.payment?.recipient,
                details.payment?.reference,
                details.payment?.amount?.plain,
                details.payment?.iban?.value,
                details.contact?.name,
                details.reminder?.note,
                details.text,
            )
            .joinToString(" ")
            .lowercase()
            .replace(',', '.')
    }
}

/** @agent claude-opus-5-6 */
private fun day(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

/** @agent claude-opus-5-5 */
public data class Project(val path: List<String>, val count: Int, val heading: String?) {
    public val name: String
        get() = path.last()

    public val label: String
        get() = path.joinToString(" / ")
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
public data class Contents(
    val documents: List<Document> = emptyList(),
    val folders: List<List<String>> = emptyList(),
    val headings: Map<String, String> = emptyMap(),
    val absent: List<Document> = emptyList(),
) {
    public val projects: List<Project> by lazy {
        val counts =
            documents
                .flatMap { document -> document.project.indices.map { document.project.take(it + 1) } }
                .groupingBy { it }
                .eachCount()
        val paths = counts.keys + folders.flatMap { folder -> folder.indices.map { folder.take(it + 1) } }
        paths
            .distinct()
            .map { Project(it, counts[it] ?: 0, headings[it.joinToString("/")]) }
            .sortedBy { it.label.lowercase() }
    }

    public val recent: List<Document> by lazy {
        documents.filter { it.details.added != null }.sortedByDescending { it.details.added }.take(5)
    }

    public val unpaid: List<Document> by lazy {
        documents.filter { it.isUnpaid }.sortedWith(compareBy(nullsLast()) { it.details.payment?.due })
    }

    public fun due(today: LocalDate): List<Document> = unpaid.filter { document ->
        val due = document.details.payment?.due
        val added = document.details.added
        when {
            due == null -> document.date >= today.minusDays(60)
            added == null -> true
            else -> day(added) <= due.plusDays(60)
        }
    }

    public fun longOverdue(today: LocalDate): List<Document> = due(today).filter { it.isLongOverdue(today) }

    public fun urgent(today: LocalDate): List<Document> {
        val (old, current) = due(today).partition { it.isLongOverdue(today) }
        val kept = old.takeLast(maxOf(2, 8 - current.size))
        return kept + current.take(8 - kept.size)
    }

    public val doubtful: List<Document> by lazy {
        documents.filter { it.isDoubtful }.sortedWith(compareBy(nullsLast()) { it.details.payment?.due })
    }

    public fun deadlines(today: LocalDate): List<Document> =
        documents
            .mapNotNull { document -> document.deadline(today)?.takeIf { it.isPrinted }?.let { document to it.last } }
            .filter { (_, last) -> last <= today.plusDays(14) }
            .sortedBy { it.second }
            .map { it.first }

    public val currencies: List<String> by lazy {
        documents
            .mapNotNull { it.details.payment?.amount?.currency }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    public val reminders: List<Document> by lazy {
        documents.filter { it.details.reminder?.date != null }.sortedBy { it.details.reminder?.date }
    }

    public val catalog: Catalog by lazy {
        Catalog(
            projects = projects.map { it.path },
            types = documents.mapNotNull { it.details.type }.distinct().sorted(),
            correspondents = documents.mapNotNull { it.details.correspondent }.distinct().sorted(),
        )
    }

    public fun project(path: List<String>): Project? = projects.firstOrNull { it.path == path }

    public fun children(path: List<String>): List<Project> = projects.filter {
        it.path.size == path.size + 1 && it.path.take(path.size) == path
    }

    public fun documents(project: List<String>): List<Document> =
        documents.filter { it.project == project }.sortedByDescending { it.date }

    public fun document(id: String): Document? =
        documents.firstOrNull { it.id == id } ?: documents.firstOrNull { it.path == id }

    public fun sharesDocuments(other: Contents): Boolean {
        val ids = other.documents.map { it.id to it.details.added }.toSet()
        val files = other.documents.filter { it.size > 0 }.map { it.path to it.size }.toSet()
        return documents.any { (it.id to it.details.added) in ids || (it.path to it.size) in files }
    }

    public fun copyOf(fingerprint: Long, text: String): Document? {
        val marks = marks(text)
        if (marks.isEmpty()) return null
        val words = words(text)
        return documents.firstOrNull { document ->
            val stored = document.details.text.orEmpty()
            document.details.fingerprint?.let { distance(it, fingerprint) <= 7 } == true &&
                marks(stored).containsAll(marks) &&
                overlap(words, words(stored)) >= SAME_PAGE
        }
    }
}
