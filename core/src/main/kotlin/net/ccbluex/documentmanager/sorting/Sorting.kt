package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.date
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.scan.Page

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Sorting(private val decisions: Decisions?, private val model: LanguageModel?) {
    public val isAvailable: Boolean
        get() = decisions != null || model != null

    public suspend fun sort(pages: List<Page>, catalog: Catalog, today: LocalDate, reviewed: Int = 0): Proposal {
        if (pages.isEmpty()) return Proposal(emptyList(), emptyList())
        val failures = CopyOnWriteArrayList<ServiceException>()
        val repeats = repeats(pages, reviewed, failures)
        val kept = pages.indices.filterNot { it in repeats }
        val shown = kept.map(pages::get)
        val drafts =
            decisions?.let { decide(it, shown, catalog, today, failures) }
                ?: model?.let { attempt(failures) { whole(ask(it, shown, catalog, today), shown) } }
                ?: shown.indices.groupBy { shown[it].file }.values.map { Draft(it) }
        val distinct = failures.distinctBy { it.service to it.status }
        return Proposal(drafts.map { it.copy(pages = it.pages.map(kept::get)).withCode(pages) }, distinct, repeats)
    }

    private fun whole(drafts: List<Draft>, pages: List<Page>): List<Draft> {
        val files = pages.indices.filter { pages[it].isWhole }.groupBy { pages[it].file }.values
        val whole = files.map { file ->
            drafts.firstOrNull { it.pages.firstOrNull() in file }?.copy(pages = file) ?: Draft(file)
        }
        val loose = drafts.map { draft -> draft.copy(pages = draft.pages.filterNot { pages[it].isWhole }) }
        return (whole + loose.filter { it.pages.isNotEmpty() }).sortedBy { it.pages.min() }
    }

    private suspend fun repeats(
        pages: List<Page>,
        reviewed: Int,
        failures: MutableList<ServiceException>,
    ): Map<Int, Int> {
        val words = pages.map { page -> words(page.text) }
        val loose = pages.indices.filterNot { pages[it].isWhole }
        val candidates =
            loose
                .flatMapIndexed { index, first -> loose.drop(index + 1).map { first to it } }
                .filter { (first, second) ->
                    (decisions != null && pages.size <= MAX_COMPARED) ||
                        overlap(words[first], words[second]) >= CANDIDATE
                }
        if (candidates.isEmpty()) return emptyMap()
        val same =
            decisions?.let { attempt(failures) { confirm(it, pages, candidates) } }
                ?: candidates.filter { (first, second) ->
                    val marks = marks(pages[first].text)
                    overlap(words[first], words[second]) >= SAME_PAGE &&
                        marks.isNotEmpty() &&
                        marks == marks(pages[second].text)
                }
        val root = IntArray(pages.size) { it }
        fun find(page: Int): Int = if (root[page] == page) page else find(root[page]).also { root[page] = it }
        same.forEach { (first, second) -> root[find(second)] = find(first) }
        return pages.indices
            .groupBy(::find)
            .values
            .filter { it.size > 1 }
            .flatMap { group ->
                val best = group.firstOrNull { it < reviewed } ?: group.maxBy { pages[it].text.length }
                group.filter { it != best }.map { it to best }
            }
            .toMap()
    }

    private suspend fun confirm(
        decisions: Decisions,
        pages: List<Page>,
        pairs: List<Pair<Int, Int>>,
    ): List<Pair<Int, Int>> {
        val involved = pairs.flatMap { listOf(it.first, it.second) }.distinct().sorted()
        val input =
            JsonArray(
                involved.flatMap { index ->
                    val page = pages[index]
                    listOfNotNull(
                        block("text", "text" to "Page ${index + 1}:"),
                        page.preview?.let {
                            block(
                                "image",
                                "mime_type" to "image/jpeg",
                                "data" to Base64.getEncoder().encodeToString(it),
                            )
                        },
                        block("text", "text" to page.text.take(PREVIEW_TEXT).ifBlank { "(no text)" }),
                    )
                }
            )
        val questions = pairs.associate { (first, second) ->
            "same_${first + 1}_${second + 1}" to
                Question.yesNo(
                    "Page ${first + 1} and page ${second + 1} are two photos or scans of the very same printed page " +
                        "(same document, same page, same numbers and dates), not two pages that merely look alike."
                )
        }
        val answers = decisions.ask(input, questions)
        return pairs.filter { (first, second) ->
            (answers["same_${first + 1}_${second + 1}"]?.noul ?: 0.0) >= THRESHOLD
        }
    }

    private fun block(type: String, vararg fields: Pair<String, String>): JsonObject =
        JsonObject(
            mapOf("type" to JsonPrimitive(type)) + fields.associate { (key, value) -> key to JsonPrimitive(value) }
        )

    private suspend fun decide(
        decisions: Decisions,
        pages: List<Page>,
        catalog: Catalog,
        today: LocalDate,
        failures: MutableList<ServiceException>,
    ): List<Draft>? {
        val groups =
            attempt(failures) { group(decisions, pages) }
                ?.map { group -> order(group, pages) ?: attempt(failures) { order(decisions, group, pages) } ?: group }
                ?: return null
        val texts = groups.map { text(it, pages) }
        val choices = coroutineScope {
            texts.map { async { attempt(failures) { classify(decisions, it, catalog) } } }.awaitAll()
        }
        val descriptions = model?.let { attempt(failures) { describe(it, texts, today) } }
        return groups.mapIndexed { index, group ->
            val choice = choices[index]
            val description = descriptions?.getOrNull(index)
            Draft(
                pages = group,
                project = choice?.project,
                type = choice?.type,
                correspondent = choice?.correspondent ?: description?.sender?.let { match(it, catalog.correspondents) },
                title = description?.title.orEmpty(),
                created = description?.date,
                payment = description?.payment,
            )
        }
    }

    private suspend fun group(decisions: Decisions, pages: List<Page>): List<List<Int>> {
        if (pages.size == 1) return listOf(listOf(0))
        val input =
            pages.mapIndexed { index, page -> "Page ${index + 1}:\n${page.text.take(PAGE_LIMIT)}" }.joinToString("\n\n")
        val known = (1 until pages.size).associateWith { index -> continues(pages[index - 1], pages[index]) }
        val questions =
            known
                .filterValues { it == null }
                .keys
                .associate { index ->
                    "page_${index + 1}" to
                        Question.yesNo(
                            "Page $index and page ${index + 1} are part of the same letter, invoice or document."
                        )
                }
        val answers = if (questions.isEmpty()) emptyMap() else decisions.ask(input, questions)
        val groups = mutableListOf(mutableListOf(0))
        for (index in 1 until pages.size) {
            val continues = known[index] ?: ((answers["page_${index + 1}"]?.noul ?: 0.0) >= THRESHOLD)
            if (continues) groups.last() += index else groups += mutableListOf(index)
        }
        return groups
    }

    private fun continues(previous: Page, current: Page): Boolean? {
        if (previous.isWhole || current.isWhole) return previous.file == current.file
        val before = previous.number
        val after = current.number
        return when {
            before != null &&
                after != null &&
                before.total != null &&
                before.total == after.total &&
                abs(before.number - after.number) == 1 -> true
            after?.number == 1 -> false
            else -> null
        }
    }

    private fun order(group: List<Int>, pages: List<Page>): List<Int>? {
        if (group.size < 2 || pages[group.first()].isWhole) return group
        val numbers = group.mapNotNull { pages[it].number?.number }
        if (numbers.size != group.size || numbers.toSet().size != numbers.size) return null
        return group.sortedBy { pages[it].number?.number }
    }

    private suspend fun order(decisions: Decisions, group: List<Int>, pages: List<Page>): List<Int> {
        if (group.size > MAX_ORDERED) return group
        val input =
            group
                .mapIndexed { index, page -> "Page ${index + 1}:\n${pages[page].text.take(PAGE_LIMIT)}" }
                .joinToString("\n\n")
        val pairs = group.indices.flatMap { first -> (first + 1 until group.size).map { first to it } }
        val questions = pairs.associate { (first, second) ->
            "before_${first + 1}_${second + 1}" to
                Question.yesNo(
                    "When the document is read from its start, page ${first + 1} comes before page ${second + 1}."
                )
        }
        val answers = decisions.ask(input, questions)
        val score = DoubleArray(group.size)
        pairs.forEach { (first, second) ->
            val before = answers["before_${first + 1}_${second + 1}"]?.noul ?: 1.0
            score[first] += before
            score[second] += 1 - before
        }
        return group.indices.sortedByDescending { score[it] }.map { group[it] }
    }

    private suspend fun classify(decisions: Decisions, text: String, catalog: Catalog): Choice {
        val projects = catalog.projects.associate { label(it) to "Filed under ${label(it)}" }
        val types = catalog.types.associateWith { "A document of the type $it" }
        val correspondents = catalog.correspondents.associateWith { "Sent by $it" }
        val questions = buildMap {
            options(projects)?.let {
                put("project", Question.choice("Which project does this document belong to?", it))
            }
            options(types)?.let { put("type", Question.choice("What kind of document is this?", it)) }
            options(correspondents)?.let { put("correspondent", Question.choice("Who sent this document?", it)) }
        }
        if (questions.isEmpty()) return Choice(null, null, null)
        val answers = decisions.ask(text, questions)
        fun picked(key: String) = answers[key]?.takeIf { it.probability >= THRESHOLD }?.choice?.takeIf { it != NONE }
        return Choice(
            project = answers["project"]?.let { project(it, catalog) },
            type = picked("type")?.takeIf { it in catalog.types },
            correspondent = picked("correspondent"),
        )
    }

    private fun project(answer: Answer, catalog: Catalog): List<String>? =
        catalog.projects
            .map { path ->
                val name = label(path)
                path to answer.probabilities.filterKeys { it == name || it.startsWith("$name / ") }.values.sum()
            }
            .filter { (_, probability) -> probability >= THRESHOLD }
            .maxByOrNull { (path, probability) -> path.size + probability }
            ?.first

    private fun options(choices: Map<String, String>): Map<String, String>? =
        choices.takeIf { it.isNotEmpty() && it.size < MAX_OPTIONS }?.plus(NONE to "None of the other options fits")

    private suspend fun describe(model: LanguageModel, texts: List<String>, today: LocalDate): List<Description?> {
        val input = texts.mapIndexed { index, text -> "Document ${index + 1}:\n$text" }.joinToString("\n\n")
        val answer =
            model.complete(
                instructions(today) + NUMBER_INSTRUCTIONS,
                input,
                schema(NUMBERED, listOf("number") + described),
            )
        val found = documents(answer).associateBy { (it["number"] as? JsonPrimitive)?.intOrNull }
        return texts.indices.map { index -> found[index + 1]?.let(::description) }
    }

    private suspend fun ask(model: LanguageModel, pages: List<Page>, catalog: Catalog, today: LocalDate): List<Draft> {
        val input = buildString {
            appendLine("Projects: ${catalog.projects.joinToString("; ", transform = ::label)}")
            appendLine("Document types: ${catalog.types.joinToString("; ")}")
            appendLine("Correspondents: ${catalog.correspondents.joinToString("; ")}")
            val files = pages.filter { it.isWhole }.map { it.file }.distinct()
            pages.forEachIndexed { index, page ->
                appendLine()
                append("Page ${index + 1}")
                if (page.isWhole) append(" of file ${files.indexOf(page.file) + 1}")
                appendLine(":")
                appendLine(page.text.take(PAGE_LIMIT))
            }
        }
        val answer =
            model.complete(
                instructions(today) + SORT_INSTRUCTIONS,
                input,
                schema(SORTED, listOf("pages", "project", "type") + described),
            )
        val drafts =
            documents(answer).map { item ->
                val description = description(item)
                Draft(
                    pages =
                        (item["pages"] as? JsonArray).orEmpty().mapNotNull {
                            (it as? JsonPrimitive)?.intOrNull?.minus(1)
                        },
                    project =
                        item.text("project")?.let { chosen -> catalog.projects.firstOrNull { label(it) == chosen } },
                    type = item.text("type")?.takeIf { it in catalog.types },
                    correspondent = description.sender?.let { match(it, catalog.correspondents) },
                    title = description.title,
                    created = description.date,
                    payment = description.payment,
                )
            }
        val assigned = drafts.flatMap { it.pages }
        val isComplete = assigned.size == pages.size && assigned.toSet() == pages.indices.toSet()
        return if (isComplete) {
            drafts
        } else {
            listOf(drafts.firstOrNull()?.copy(pages = pages.indices.toList()) ?: Draft(pages.indices.toList()))
        }
    }

    private fun text(group: List<Int>, pages: List<Page>): String =
        group.joinToString("\n\n") { pages[it].text.take(PAGE_LIMIT) }

    private fun documents(answer: JsonObject): List<JsonObject> =
        (answer["documents"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun description(item: JsonObject): Description =
        Description(
            date = item.text("date")?.let(::date),
            sender = item.text("sender"),
            title = item.text("title").orEmpty(),
            payment =
                (item["payment"] as? JsonObject)?.let { payment ->
                    Payment(
                        recipient = payment.text("recipient").orEmpty(),
                        iban = payment.text("iban")?.let(Iban::parse),
                        bic = payment.text("bic")?.filterNot { it.isWhitespace() }?.uppercase(),
                        amount =
                            payment.text("amount")?.let {
                                Amount.parse(
                                    it,
                                    payment.text("currency")?.uppercase()?.takeIf { code -> code.length == 3 } ?: "EUR",
                                )
                            },
                        reference = payment.text("reference"),
                        due = payment.text("due")?.let(::date),
                    )
                },
        )

    private suspend fun <T> attempt(failures: MutableList<ServiceException>, block: suspend () -> T): T? =
        try {
            block()
        } catch (e: ServiceException) {
            failures += e
            null
        }

    /** @agent claude-opus-5-5 */
    private class Choice(val project: List<String>?, val type: String?, val correspondent: String?)

    /** @agent claude-opus-5-5 */
    private class Description(val date: LocalDate?, val sender: String?, val title: String, val payment: Payment?)

    private companion object {
        const val THRESHOLD = 0.5
        const val CANDIDATE = 0.25
        const val MAX_COMPARED = 16
        const val PREVIEW_TEXT = 1500
        const val PAGE_LIMIT = 6000
        const val MAX_OPTIONS = 255
        const val MAX_ORDERED = 8
        const val NONE = "None of these"

        const val PAYMENT =
            """{"anyOf": [{"type": "null"}, {"type": "object", "properties": {
            "recipient": {"type": "string"}, "iban": {"type": "string"},
            "bic": {"anyOf": [{"type": "string"}, {"type": "null"}]},
            "amount": {"anyOf": [{"type": "string"}, {"type": "null"}]}, "currency": {"type": "string"},
            "reference": {"anyOf": [{"type": "string"}, {"type": "null"}]},
            "due": {"anyOf": [{"type": "string"}, {"type": "null"}]}},
            "required": ["recipient", "iban", "bic", "amount", "currency", "reference", "due"],
            "additionalProperties": false}]}"""

        const val DESCRIBED =
            """"date": {"anyOf": [{"type": "string"}, {"type": "null"}]},
            "sender": {"anyOf": [{"type": "string"}, {"type": "null"}]}, "title": {"type": "string"},
            "payment": $PAYMENT"""

        const val NUMBERED = """"number": {"type": "integer"}, $DESCRIBED"""

        const val SORTED =
            """"pages": {"type": "array", "items": {"type": "integer"}},
            "project": {"anyOf": [{"type": "string"}, {"type": "null"}]},
            "type": {"anyOf": [{"type": "string"}, {"type": "null"}]}, $DESCRIBED"""

        val described = listOf("date", "sender", "title", "payment")

        const val NUMBER_INSTRUCTIONS =
            "\nnumber: the number the document has in the input. Return every document once."

        const val SORT_INSTRUCTIONS =
            """
The pages come from one scanning session and can hold several documents. Return one entry per document with
its page numbers in reading order; pages may have been scanned out of order, and every page belongs to exactly
one document. Pages of the same file are one document, pages of different files never are. project: the matching project from the list, or null. type: the matching document type from the
list, or null. sender: the exact name of a listed correspondent when it is the same organisation or person."""

        fun schema(properties: String, required: List<String>): JsonObject =
            json
                .parseToJsonElement(
                    """{"type": "object", "properties": {"documents": {"type": "array", "items": {"type": "object",
            "properties": {$properties}, "required": ${required.joinToString(",", "[", "]") { "\"$it\"" }},
            "additionalProperties": false}}}, "required": ["documents"], "additionalProperties": false}"""
                )
                .jsonObject

        fun instructions(today: LocalDate): String =
            """
You file scanned paper documents into an archive. Today is $today. For every document return:
date: the date printed on the document (its issue date) as YYYY-MM-DD, or null.
sender: the organisation or person that sent it, in its short common name ("Telekom", not "Telekom Deutschland GmbH"),
or null when the document names no sender.
title: a short title in the document's own language and in normal capitalisation, without the sender and without
the date ("Rechnung Dezember 2026", "Mobilfunk-Mahnung").
payment: only when the document asks the reader to transfer money: the payee as printed, IBAN, BIC, the amount as a
decimal number, the ISO currency code, the payment reference to use and the due date as YYYY-MM-DD. Give a due date
only when the document prints one or a period such as "within 14 days" (count it from the document date); never guess
one, use null instead. payment is null for direct debits, for documents that are already paid and when nothing is
owed.
Use only what is printed on the document."""

        fun match(name: String, correspondents: List<String>): String {
            val key = normalize(name)
            return correspondents.firstOrNull { normalize(it) == key }
                ?: correspondents.firstOrNull {
                    val other = normalize(it)
                    other.length >= 4 && key.length >= 4 && (other in key || key in other)
                }
                ?: name
        }

        fun label(path: List<String>): String = path.joinToString(" / ")

        private val legalForms = setOf("gmbh", "mbh", "ag", "se", "kg", "kgaa", "ohg", "ug", "ev", "ltd", "inc", "co")

        fun normalize(name: String): String =
            name
                .lowercase()
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.isNotEmpty() && it !in legalForms }
                .joinToString("")

        fun JsonObject.text(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }

        fun Draft.withCode(pages: List<Page>): Draft {
            val code = this.pages.firstNotNullOfOrNull { pages.getOrNull(it)?.code } ?: return this
            return copy(payment = code.copy(due = payment?.due))
        }
    }
}

internal const val SAME_PAGE: Double = 0.8

/** @agent claude-opus-5-5 */
internal fun words(text: String): Set<String> =
    text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }.toSet()

/** @agent claude-opus-5-5 */
internal fun marks(text: String): Set<String> =
    Regex("""\b\d{1,2}[.,]\d{1,2}[.,]\d{2,4}\b|\b\d+,\d{2}\b""").findAll(text).map { it.value }.toSet()

/** @agent claude-opus-5-5 */
internal fun overlap(first: Set<String>, second: Set<String>): Double {
    if (first.isEmpty() || second.isEmpty()) return 0.0
    return (first intersect second).size.toDouble() / minOf(first.size, second.size)
}
