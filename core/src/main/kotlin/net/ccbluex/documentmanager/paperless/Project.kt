package net.ccbluex.documentmanager.paperless

/** @agent claude-opus-5-5 */
public data class Project(val tag: Tag, val path: List<String>) {
    public val label: String
        get() = path.joinToString(" / ")
}

/** @agent claude-opus-5-5 */
public fun projects(tags: List<Tag>): List<Project> {
    val byId = tags.associateBy { it.id }
    fun path(tag: Tag): List<String> {
        val names = ArrayDeque<String>()
        var current: Tag? = tag
        while (current != null && names.size <= tags.size) {
            names.addFirst(current.name)
            current = current.parent?.let(byId::get)
        }
        return names.toList()
    }
    return tags.filterNot { it.isInboxTag }.map { Project(it, path(it)) }.sortedBy { it.label.lowercase() }
}
