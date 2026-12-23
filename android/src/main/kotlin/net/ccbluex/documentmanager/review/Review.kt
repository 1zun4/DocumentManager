package net.ccbluex.documentmanager.review

import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.edit.Transfer
import net.ccbluex.documentmanager.sorting.Draft

/** @agent claude-opus-5-6 */
@Serializable
data class Review(
    val library: String = "",
    val target: String = "",
    val inbox: String = library,
    val arrivals: List<Arrival> = emptyList(),
    val received: List<String> = emptyList(),
    val files: List<String> = emptyList(),
    val origins: Map<Int, Origin> = emptyMap(),
    val sorted: Int = 0,
    val items: List<Item> = emptyList(),
    val suggested: List<Item> = emptyList(),
    val repeats: Map<Int, Int> = emptyMap(),
    val cuts: List<Cut> = emptyList(),
    val unread: List<String> = emptyList(),
    val unlocked: List<String> = emptyList(),
    val started: Long = 0,
) {
    val isEmpty: Boolean
        get() = arrivals.isEmpty() && items.isEmpty() && sorted == files.size

    val scans: List<String>
        get() = received + arrivals.map { it.document }.filter { it.isNotEmpty() }

    fun without(keys: Set<String>): Review {
        val left = items.filterNot { it.key in keys }
        if (left.size == items.size) return this
        return copy(items = left, suggested = emptyList(), repeats = emptyMap(), cuts = emptyList())
    }

    companion object {
        fun of(pending: Pending): Review =
            Review(
                library = pending.library,
                inbox = pending.scans?.library ?: pending.library,
                arrivals = listOf(Arrival(pending.pdf, item = Item.of(pending))),
                received = pending.scans?.documents.orEmpty(),
            )
    }
}

/** @agent claude-opus-5-6 */
@Serializable
data class Arrival(
    val file: String = "",
    val document: String = "",
    val isPage: Boolean = false,
    val item: Item? = null,
)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable data class Origin(val source: String, val page: Int? = null, val isWhole: Boolean = false)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable data class Cut(val original: String, val parts: List<String>)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
data class Item(
    val pages: List<Int>,
    val printed: List<Int>? = null,
    val title: String = "",
    val project: List<String>? = null,
    val type: String = "",
    val correspondent: String = "",
    @Serializable(with = DateSerializer::class) val created: LocalDate? = null,
    val transfer: Transfer? = null,
    val contact: Contact? = null,
    val deadline: Reminder? = null,
    val reminder: Reminder? = null,
    val key: String = UUID.randomUUID().toString(),
    val wasSent: Boolean = false,
) {
    val isPrintedOrder: Boolean
        get() = printed != null && pages == printed

    fun lookedUp(before: Item, now: Item, suggested: Item?): Item =
        copy(
            title = if (title == before.title) now.title else title,
            project = if (project in setOf(before.project, suggested?.project)) now.project else project,
            type = if (type == before.type) now.type else type,
            correspondent = if (correspondent == before.correspondent) now.correspondent else correspondent,
            transfer = if (transfer == before.transfer) now.transfer else transfer,
        )

    companion object {
        fun of(draft: Draft): Item {
            val pages = draft.pages
            return Item(
                pages = pages,
                printed = pages.takeIf { it != it.sorted() },
                title = draft.title,
                project = draft.project,
                type = draft.type.orEmpty(),
                correspondent = draft.correspondent.orEmpty(),
                created = draft.created,
                transfer = draft.payment?.let(Transfer::of),
                deadline = draft.deadline?.let { Reminder(it.reminder(LocalDate.now()), it.sentence) },
            )
        }

        fun of(pending: Pending): Item =
            Item(
                pages = emptyList(),
                title = pending.details.title,
                project = pending.project,
                type = pending.details.type.orEmpty(),
                correspondent = pending.details.correspondent.orEmpty(),
                created = pending.details.created,
                transfer = pending.details.payment?.let(Transfer::of),
                contact = pending.details.contact,
                reminder = pending.details.reminder,
                key = pending.key,
                wasSent = true,
            )
    }
}
