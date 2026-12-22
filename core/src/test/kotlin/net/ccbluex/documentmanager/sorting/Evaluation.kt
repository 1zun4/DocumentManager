package net.ccbluex.documentmanager.sorting

import java.io.File
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.measureTimedValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
internal enum class Verdict {
    RIGHT,
    WRONG,
    EMPTY,
    NOTHING,
}

/** @agent claude-opus-5-6 */
internal class Finding(val field: String, val expected: Any?, val found: Any?, val verdict: Verdict)

/** @agent claude-opus-5-6 */
internal class Example(private val line: JsonObject) {
    val text: String? = string("text")
    val library: List<Document>? = line["library"]?.jsonArray?.map { Example(it.jsonObject).document }

    private val title = string("title")
    private val date = string("date", "created")?.let(LocalDate::parse)
    private val sender = string("sender", "correspondent")
    private val type = string("type")
    private val payment = value("payment")?.let { json.decodeFromJsonElement<Payment>(it) }
    private val today = string("today")?.let(LocalDate::parse)
    private val project =
        when (val value = value("project")) {
            is JsonArray -> value.map { it.jsonPrimitive.content }
            is JsonPrimitive -> value.content.split('/').map { it.trim() }
            else -> emptyList()
        }.filter { it.isNotEmpty() }

    val document: Document =
        Document(
            id = "$date $sender $title",
            name = "$title.pdf",
            project = project,
            details = Details(title.orEmpty(), date, sender, type, payment, text = text),
        )

    fun findings(library: List<Document>, now: LocalDate): List<Finding> {
        val draft = Letter(text.orEmpty(), today ?: now).fill(Draft(listOf(0)), library)
        val isKnown = library.any { it.details.correspondent == sender }
        val given = draft.title.ifEmpty { null }
        val paid = draft.payment
        val findings =
            listOf(
                "date" to finding("date", date, draft.created),
                "sender" to
                    finding("sender", sender, draft.correspondent) { a, b -> if (isKnown) a == b else isSame(a, b) },
                "project" to finding("project", project.ifEmpty { null }, draft.project) { a, b -> a.startsWith(b) },
                "type" to finding("type", type, draft.type),
                "title" to finding("title, plausible", title, given, ::isPlausible),
                "title" to finding("title, half the words", title, given, ::isHalf),
                "title" to finding("title, same words", title, given) { a, b -> plainWords(a) == plainWords(b) },
                "payment" to finding("iban", payment?.iban, paid?.iban),
                "payment" to finding("amount", payment?.amount, paid?.amount),
                "payment" to finding("reference", payment?.reference, paid?.reference, ::isSameNumber),
                "payment" to finding("due", payment?.due, paid?.due),
                "deadline" to finding("deadline", string("deadline")?.let(LocalDate::parse), draft.deadline?.reminder),
            )
        val synonyms = mapOf("date" to "created", "sender" to "correspondent")
        return findings.filter { (key, _) -> key in line || synonyms[key] in line }.map { it.second }
    }

    private fun <T : Any> finding(
        field: String,
        expected: T?,
        found: T?,
        isRight: (T, T) -> Boolean = { a, b -> a == b },
    ): Finding {
        val verdict =
            when {
                found == null -> if (expected == null) Verdict.NOTHING else Verdict.EMPTY
                expected != null && isRight(expected, found) -> Verdict.RIGHT
                else -> Verdict.WRONG
            }
        return Finding(field, expected, found, verdict)
    }

    private fun List<String>.startsWith(path: List<String>): Boolean = path.isNotEmpty() && take(path.size) == path

    private fun isSame(expected: String, found: String): Boolean {
        val (a, b) = plainWords(expected) to plainWords(found)
        return a.containsAll(b) || b.containsAll(a) || a.any { it.length >= 5 && it in b }
    }

    private fun isSameNumber(expected: String, found: String): Boolean {
        val (a, b) = expected.filter { it.isDigit() } to found.filter { it.isDigit() }
        return if (a.length < 4) plainWords(expected) == plainWords(found) else a == b
    }

    private fun isPlausible(expected: String, found: String): Boolean {
        val own = plainWords(expected) + plainWords(type.orEmpty())
        return hasRightNumbers(expected, found) && plainWords(found).any { word -> own.any { isClose(it, word) } }
    }

    private fun isHalf(expected: String, found: String): Boolean {
        val words = plainWords(found)
        val own = plainWords(expected)
        val isGeneric = words.all { word -> (dated + own + plainWords(type.orEmpty())).any { isClose(it, word) } }
        return hasRightNumbers(expected, found) &&
            (isGeneric || own.count { word -> words.any { isClose(it, word) } } * 2 >= own.size)
    }

    private fun hasRightNumbers(expected: String, found: String): Boolean =
        plainWords(found).filter { word -> word.all { it.isDigit() } }.all { it in dated + plainWords(expected) }

    private fun isClose(first: String, second: String): Boolean =
        isAlike(first, second) || minOf(first.length, second.length) >= 5 && (first in second || second in first)

    private val dated: List<String>
        get() {
            val day = date ?: return emptyList()
            val names = listOf(Locale.GERMAN, Locale.ENGLISH).map { day.month.getDisplayName(TextStyle.FULL, it) }
            return names.map(::plain) + "${day.year}" + "%02d".format(day.monthValue)
        }

    private fun value(vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { key ->
        line[key]?.takeIf { it !is JsonNull }
    }

    private fun string(vararg keys: String): String? = (value(*keys) as? JsonPrimitive)?.contentOrNull?.ifBlank { null }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** @agent claude-opus-5-6 */
internal class Evaluation(lines: List<String>, now: LocalDate, hasTexts: Boolean = true) {
    private val times = mutableListOf<Duration>()

    val findings: List<List<Finding>>

    init {
        val examples = lines.filter { it.isNotBlank() }.map { Example(Json.parseToJsonElement(it).jsonObject) }
        val letters = examples.filter { it.text != null }
        var library: List<Document>? = null
        findings = examples.mapNotNull { example ->
            library = example.library ?: library
            if (example.text == null) return@mapNotNull null
            val others = library ?: letters.filter { it !== example }.map { it.document }
            val known = if (hasTexts) others else others.map { it.copy(details = it.details.copy(text = null)) }
            val (found, time) = measureTimedValue { example.findings(known, now) }
            times += time
            found
        }
    }

    val table: String
        get() = buildString {
            appendLine("%-24s%8s%8s%8s%8s%10s".format("", "right", "wrong", "empty", "nothing", "wrong"))
            findings
                .flatten()
                .groupBy { it.field }
                .forEach { (field, all) ->
                    val counts = Verdict.entries.map { verdict -> all.count { it.verdict == verdict } }
                    val (right, wrong) = counts
                    val share = if (right + wrong == 0) "-" else "%.1f %%".format(100.0 * wrong / (right + wrong))
                    appendLine("%-24s%8d%8d%8d%8d%10s".format(field, *counts.toTypedArray(), share))
                }
            val middle = times.sorted().getOrElse(times.size / 2) { Duration.ZERO }
            append("${times.size} letters, ${middle.toString(DurationUnit.MILLISECONDS, 1)} for one in the middle")
        }
}

/** @agent claude-opus-5-6 */
fun main(args: Array<String>) {
    val (options, files) = args.partition { it.startsWith("--") }
    files.forEach { file ->
        val evaluation = Evaluation(File(file).readLines(), LocalDate.now(), hasTexts = "--titles-only" !in options)
        System.out.println(evaluation.table)
    }
}
