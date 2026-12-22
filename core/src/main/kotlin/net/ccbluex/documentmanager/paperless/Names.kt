package net.ccbluex.documentmanager.paperless

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import net.ccbluex.documentmanager.ServiceException

/** @agent claude-opus-5-6 */
internal class Names(private val paperless: Paperless) {
    @Volatile private var tags: List<Tag> = emptyList()

    @Volatile private var types: List<DocumentType> = emptyList()

    @Volatile private var correspondents: List<Correspondent> = emptyList()

    @Volatile
    var fields: Fields = Fields(emptyMap())
        private set

    @Volatile private var isLoaded = false

    val paths: Map<Int, List<String>>
        get() = projects(tags).associate { it.tag.id to it.path }

    suspend fun load(): Unit = coroutineScope {
        val tags = async { paperless.tags() }
        val types = async { paperless.documentTypes() }
        val correspondents = async { paperless.correspondents() }
        val custom = async { paperless.customFields() }
        this@Names.types = types.await()
        this@Names.correspondents = correspondents.await()
        fields = Fields.of(custom.await())
        this@Names.tags = tags.await()
        isLoaded = true
    }

    suspend fun ready() {
        if (!isLoaded) load()
    }

    suspend fun tags(project: List<String>): List<Int> {
        var parent: Int? = null
        return project.map { name ->
            val above = parent
            val tag =
                existing(
                    find = { tags.firstOrNull { it.name.equals(name, ignoreCase = true) && it.parent == above } },
                    create = { paperless.createTag(name, above).also { tags = tags + it } },
                )
            parent = tag.id
            tag.id
        }
    }

    suspend fun correspondent(name: String): Int =
        existing(
                find = { correspondents.firstOrNull { it.name.equals(name, ignoreCase = true) } },
                create = { paperless.createCorrespondent(name).also { correspondents = correspondents + it } },
            )
            .id

    suspend fun type(name: String): Int =
        existing(
                find = { types.firstOrNull { it.name.equals(name, ignoreCase = true) } },
                create = { paperless.createDocumentType(name).also { types = types + it } },
            )
            .id

    suspend fun ids(values: Map<Field, JsonElement>): Map<Int, JsonElement> {
        if (values.keys.any { fields.id(it) == null }) fields = Fields.of(paperless, values.keys)
        return fields.ids(values)
    }

    fun correspondent(id: Int?): String? = correspondents.firstOrNull { it.id == id }?.name

    fun type(id: Int?): String? = types.firstOrNull { it.id == id }?.name

    fun ancestors(id: Int): List<Int> =
        generateSequence(id) { child -> tags.firstOrNull { it.id == child }?.parent }.drop(1).take(tags.size).toList()

    private suspend fun <T : Any> existing(find: () -> T?, create: suspend () -> T): T =
        find()
            ?: try {
                create()
            } catch (e: ServiceException) {
                if (e.refusal == null) throw e
                load()
                find() ?: throw e
            }
}
