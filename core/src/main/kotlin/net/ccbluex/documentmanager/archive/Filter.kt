package net.ccbluex.documentmanager.archive

import java.time.Month
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.sums

/** @agent claude-opus-5-6 */
@Serializable
public data class Filter(
    val year: Int? = null,
    val sender: String? = null,
    val type: String? = null,
    val project: List<String>? = null,
    val isPaid: Boolean? = null,
) {
    internal fun accepts(document: Document): Boolean =
        listOf(
                year to document.countsOn.year,
                sender to document.details.correspondent,
                type to document.details.type,
                project to document.project.take(project.orEmpty().size),
                isPaid to document.isPaid,
            )
            .all { (wanted, found) -> wanted == null || wanted == found }
}

/** @agent claude-opus-5-6 */
public data class Choice<T>(val value: T, val count: Int)

/** @agent claude-opus-5-6 */
public class Results
internal constructor(private val matches: List<Document>, filter: Filter, public val isNarrowed: Boolean) {
    public val documents: List<Document> =
        matches.filter(filter::accepts).sortedByDescending { if (filter.year == null) it.date else it.countsOn }

    public val months: Map<Month, List<Document>>? = filter.year?.let { documents.groupBy { it.countsOn.month } }

    public val named: List<Document> =
        filter.year
            ?.let { year ->
                val name = Regex("(?<!\\d)$year(?!\\d)")
                matches.filter { it.countsOn.year != year && name in it.title }
            }
            .orEmpty()
            .filter(filter.copy(year = null)::accepts)
            .sortedByDescending { it.countsOn }

    private val amounts = documents.mapNotNull { it.details.payment?.amount }

    public val priced: Int = amounts.size

    public val sums: List<Amount> = amounts.sums()

    public val years: List<Choice<Int>> =
        choices(filter.copy(year = null)) { listOf(it.countsOn.year) }.sortedByDescending { it.value }

    public val senders: List<Choice<String>> =
        choices(filter.copy(sender = null)) { listOfNotNull(it.details.correspondent) }

    public val types: List<Choice<String>> = choices(filter.copy(type = null)) { listOfNotNull(it.details.type) }

    public val projects: List<Choice<List<String>>> =
        choices(filter.copy(project = null)) { document ->
            document.project.indices.map { document.project.take(it + 1) }
        }

    public val paid: List<Choice<Boolean>> = choices(filter.copy(isPaid = null)) { listOfNotNull(it.isPaid) }

    private fun <T : Any> choices(others: Filter, values: (Document) -> List<T>): List<Choice<T>> =
        matches
            .filter(others::accepts)
            .flatMap(values)
            .groupingBy { it }
            .eachCount()
            .map { (value, count) -> Choice(value, count) }
            .sortedWith(compareByDescending<Choice<T>> { it.count }.thenBy { it.value.toString().lowercase() })
}

/** @agent claude-opus-5-6 */
public fun Contents.search(
    query: String,
    filter: Filter = Filter(),
    found: Set<String> = emptySet(),
    texts: Map<String, Set<String>> = emptyMap(),
): Results {
    val words = searchWords(query)
    val matches = documents.filter { document ->
        val text = texts[document.id].orEmpty()
        document.id in found || words.all { it in document.words || it in text }
    }
    return Results(matches, filter, isNarrowed = words.isNotEmpty() || filter != Filter())
}
