package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
internal class Precedents(
    private val documents: List<Document>,
    private val letter: Letter,
    private val date: LocalDate?,
    private val folders: Set<List<String>>,
) {
    private val subject = plainWords(letter.subject.orEmpty()).toSet()

    private val kinds = Subject.kind.findAll(plain(letter.subject.orEmpty())).map { it.value }.toList()

    private val twins: List<Document> by lazy {
        val near = documents.map { it to likeness(it) }.filter { it.second >= 0.6 }
        val best = near.maxOfOrNull { it.second } ?: 0.0
        near.filter { it.second >= best - 0.15 }.map { it.first }
    }

    private val namesakes: List<Document> by lazy { documents.filter(::isNamed) }

    private fun likeness(document: Document): Double {
        val words = vocabulary(document.details.text ?: return 0.0)
        val shared = words.count { it in letter.vocabulary }
        val all = words.size + letter.vocabulary.size - shared
        return if (words.size < 20) 0.0 else shared.toDouble() / all
    }

    private fun isNamed(document: Document): Boolean {
        val words = stem(document.title)
        val named = words.count { word -> subject.any { isPart(word, it) } }
        return words.isNotEmpty() &&
            named * 2 >= words.size &&
            isSameKind(document) &&
            words.all { word -> letter.words.any { isPart(word, it) } }
    }

    private fun isSameKind(document: Document): Boolean {
        val own = plain(document.title)
        val type = document.details.type?.let(::plain)
        return kinds.isEmpty() || kinds.any { it in own || type != null && (it in type || type in it) }
    }

    private fun isPart(word: String, other: String): Boolean =
        isAlike(word, other) ||
            word.length >= 5 && word in other ||
            other.length >= 6 && (word.startsWith(other) || word.endsWith(other))

    private fun stem(title: String): List<String> = plainWords(Period.of(title)?.stem(title) ?: title)

    val project: List<String>? by lazy {
        val projects = documents.map { undated(it.project) }.distinct()
        val chosen =
            when {
                projects.size < 2 -> projects.singleOrNull()
                projects.size < 4 -> shared(twins, ::folder) ?: shared(namesakes, ::folder) ?: numbered()
                else -> twins.map(::folder).distinct().singleOrNull()?.takeIf { twins.size > 1 }
            }
                ?: projects.reduceOrNull { all, path ->
                    all.zip(path).takeWhile { it.first == it.second }.map { it.first }
                }
        chosen?.let(::dated)?.ifEmpty { null }
    }

    private fun folder(document: Document): List<String> = undated(document.project)

    private fun undated(path: List<String>): List<String> = path.map { if (year.matches(it)) YEAR else it }

    private fun dated(path: List<String>): List<String> {
        val full = path.map { if (it == YEAR) "${date?.year}" else it }
        return if (YEAR !in path || full in folders) full else full.take(path.indexOf(YEAR))
    }

    private fun numbered(): List<String>? {
        val marks = documents.groupBy(::folder, ::numbers).mapValues { it.value.flatten().toSet() }
        return marks.keys
            .filter { project ->
                val others = marks.filterKeys { it != project }.values.flatten().toSet()
                marks.getValue(project).any { it in numbers && it !in others }
            }
            .singleOrNull()
    }

    private val numbers: Set<String> by lazy { numbers(letter.plain.joinToString("\n")) }

    private fun numbers(document: Document): Set<String> =
        numbers(listOfNotNull(document.details.text, document.details.payment?.reference).joinToString("\n"))

    private fun numbers(text: String): Set<String> =
        number.findAll(text).map { match -> match.value.filter { it.isDigit() } }.filter { it.length >= 6 }.toSet()

    private fun <T : Any> shared(documents: List<Document>, value: (Document) -> T?): T? {
        val counts = documents.mapNotNull(value).groupingBy { it }.eachCount()
        val best = counts.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value * 4 >= documents.size * 3 }
    }

    fun type(known: Set<String>): String? =
        shared(twins) { it.details.type }
            ?: shared(namesakes) { it.details.type }
            ?: known.filter(::isSubject).maxByOrNull { it.length }
            ?: (if (letter.isReceipt) known.firstOrNull { receipt.matches(plain(it)) } else null)
            ?: usual()

    private fun isSubject(type: String): Boolean {
        val name = plain(type)
        val names = alike.firstOrNull { name in it } ?: setOf(name)
        return Subject.kind.containsMatchIn(name) &&
            subject.any { word ->
                names.any {
                    word.endsWith(it) && !(it == "rechnung" && (word.endsWith("abrechnung") || word == "berechnung"))
                }
            }
    }

    private fun usual(): String? {
        val types = documents.map { it.details.type }.distinct()
        return if (documents.size >= 3 && types.size == 1 && kinds.isEmpty()) types.first() else null
    }

    val title: String? by lazy { series(twins) ?: series(namesakes) }

    private fun series(documents: List<Document>): String? {
        val dated = date ?: Period.month(letter.subject.orEmpty()) ?: return null
        val all =
            documents.filter { it.details.created != null }.groupBy { stem(it.title) }.filterKeys { it.isNotEmpty() }
        val series = all.values.maxByOrNull { it.size } ?: return null
        val nearest = series.minBy { abs(ChronoUnit.DAYS.between(it.details.created, dated)) }
        val period = Period.of(nearest.title)
        return when {
            period != null -> period.later(nearest.title, nearest.details.created ?: dated, dated, letter.subject)
            series.size > 1 -> nearest.title
            else -> null
        }
    }

    fun completed(payment: Payment, sender: String?): Payment {
        val known = documents.mapNotNull { it.details.payment }.firstOrNull { it.iban == payment.iban }
        return payment.copy(
            recipient = payment.recipient.ifBlank { known?.recipient ?: sender.orEmpty() },
            bic = payment.bic ?: known?.bic,
        )
    }

    private companion object {
        const val YEAR = "*"
        val year = Regex("""(19|20)\d{2}""")
        val alike =
            listOf(
                setOf("rechnung", "invoice", "bill"),
                setOf("vertrag", "contract", "agreement"),
                setOf("gehaltsabrechnung", "lohnabrechnung", "entgeltabrechnung", "payslip"),
            )
        val receipt = Regex("""kassenbons?|kassenzettel|quittung(en)?|belege?|receipts?""")
        val number = Regex("""\d[\d /-]{4,}\d""")
    }
}
