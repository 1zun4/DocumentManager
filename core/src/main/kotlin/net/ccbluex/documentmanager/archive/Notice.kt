package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer

/** @agent claude-opus-5-6 */
@Serializable
public data class Notice(
    val about: About,
    val document: String,
    @Serializable(with = DateSerializer::class) val date: LocalDate?,
    val content: String = "",
    val step: Int = 0,
) {
    /** @agent claude-opus-5-6 */
    public enum class About {
        BILL,
        REMINDER,
        LONG_OVERDUE,
    }

    internal fun covers(other: Notice): Boolean =
        when {
            about != other.about -> false
            about == About.LONG_OVERDUE -> days(date, other.date) in 0..29
            else -> document == other.document && date == other.date && step >= other.step
        }

    public companion object {
        internal fun bill(document: Document, step: Int = 0): Notice? {
            val payment = document.details.payment ?: return null
            val content = listOf(payment.amount?.paperless, payment.reference, payment.recipient).joinToString("|")
            return payment.due?.let { Notice(About.BILL, document.id, it, content, step) }
        }

        internal fun reminder(document: Document, step: Int = 0): Notice? {
            val reminder = document.details.reminder ?: return null
            return reminder.date?.let { Notice(About.REMINDER, document.id, it, reminder.note, step) }
        }
    }
}

/** @agent claude-opus-5-6 */
public fun Contents.notices(today: LocalDate, lead: Int, shown: List<Notice>): List<Notice> {
    val bills =
        due(today).mapNotNull { document ->
            days(document.details.payment?.due, today)?.let { step(it, lead) }?.let { Notice.bill(document, it) }
        }
    val own = reminders.mapNotNull { document ->
        days(document.details.reminder?.date, today)?.let(::again)?.let { Notice.reminder(document, it) }
    }
    val old = listOf(Notice(Notice.About.LONG_OVERDUE, "", today)).filter { longOverdue(today).isNotEmpty() }
    return (bills + own + old).filter { notice -> shown.none { it.covers(notice) } }
}

/** @agent claude-opus-5-6 */
private fun days(from: LocalDate?, to: LocalDate?): Int? =
    if (from == null || to == null) null else ChronoUnit.DAYS.between(from, to).toInt()

/** @agent claude-opus-5-6 */
private fun step(overdue: Int, lead: Int): Int? =
    when {
        overdue < -lead || overdue > 60 -> null
        overdue <= 0 -> 0
        else -> listOf(30, 14, 7, 1).first { overdue >= it }
    }

/** @agent claude-opus-5-6 */
private fun again(late: Int): Int? = if (late in 0..13) listOf(6, 3, 0).first { late >= it } else null

/** @agent claude-opus-5-6 */
public fun List<Notice>.replace(notice: Notice): List<Notice> =
    filterNot { it.about == notice.about && it.document == notice.document } + notice

/** @agent claude-opus-5-6 */
public fun Contents.follow(shown: List<Notice>, today: LocalDate): List<Notice> {
    val ids = documents.map { it.id }.toSet()
    val (kept, gone) =
        shown
            .filter { notice -> notice.date?.let { it >= today.minusDays(90) } == true }
            .partition { it.about == Notice.About.LONG_OVERDUE || it.document in ids }
    val known = kept.map { it.about to it.document }.toSet()
    val free =
        documents
            .flatMap { listOfNotNull(Notice.bill(it), Notice.reminder(it)) }
            .filterNot { it.about to it.document in known }
            .toMutableList()
    val moved = gone.map { notice ->
        val new = free.firstOrNull { it.copy(document = notice.document, step = notice.step) == notice }
        free.remove(new)
        new?.copy(step = notice.step) ?: notice
    }
    return kept + moved
}
