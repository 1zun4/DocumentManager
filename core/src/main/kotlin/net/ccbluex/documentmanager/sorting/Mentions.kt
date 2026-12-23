package net.ccbluex.documentmanager.sorting

/** @agent claude-opus-5-6 */
internal class Mentions(private val index: Index, private val except: String?, senders: Set<String>) {
    private val sizes: Map<String, Int> =
        index.entries
            .filter { it.sender in senders && it.document.id != except }
            .groupingBy { it.sender.orEmpty() }
            .eachCount()

    private val many = maxOf(4, sizes.size / 12)

    val isEmpty: Boolean
        get() = sizes.isEmpty()

    fun isCommon(name: String): Boolean = printing(name).filterNot { it == name }.distinct().take(many).count() == many

    fun isPrinted(name: String): Boolean = printing(name).any()

    fun owner(mark: String): String? {
        val counts = printing(mark, isHeading = mark.none { it.isDigit() } && ' ' in mark).groupingBy { it }.eachCount()
        val (sender, count) = counts.maxByOrNull { it.value } ?: return null
        val isUsual = count * 3 >= sizes.getValue(sender)
        return sender.takeIf { isUsual && count * 5 >= counts.values.sum() * 4 }
    }

    private fun printing(name: String, isHeading: Boolean = false): Sequence<String> =
        index
            .printing(name)
            .asSequence()
            .filter { it.sender in sizes && it.document.id != except && it.text.names(name, isHeading) }
            .mapNotNull { it.sender }

    private fun String.names(name: String, isHeading: Boolean): Boolean =
        generateSequence(indexOf(name)) { indexOf(name, it + name.length) }
            .takeWhile { it >= 0 }
            .any { at ->
                val isWhole =
                    getOrNull(at - 1)?.isLetterOrDigit() != true &&
                        getOrNull(at + name.length)?.isLetterOrDigit() != true
                isWhole && (!isHeading || isHeading(at))
            }

    private fun String.isHeading(at: Int): Boolean {
        val before = (at - 1 downTo 0).firstOrNull { this[it] == '\n' || !this[it].isWhitespace() }
        return before == null || this[before] == '\n'
    }
}
