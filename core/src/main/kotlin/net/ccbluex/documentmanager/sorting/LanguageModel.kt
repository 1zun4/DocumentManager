package net.ccbluex.documentmanager.sorting

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.json

/** @agent claude-opus-5-5 */
public interface LanguageModel {
    public val service: String

    public suspend fun complete(instructions: String, input: String, schema: JsonObject): JsonObject
}

/** @agent claude-opus-5-5 */
internal fun LanguageModel.answer(text: String?, reason: String?): JsonObject {
    if (text.isNullOrBlank()) throw ServiceException(service, null, "No answer ($reason)")
    return try {
        json.parseToJsonElement(text).jsonObject
    } catch (e: IllegalArgumentException) {
        throw ServiceException(service, null, "Unreadable answer ($reason)", e)
    }
}
