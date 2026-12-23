package net.ccbluex.documentmanager

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.tools.Tool

/** @agent claude-opus-5-5 */
@Serializable
sealed interface Screen : NavKey {
    /** @agent claude-opus-5-5 */
    @Serializable data object Home : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data object Settings : Screen

    /** @agent claude-opus-5-6 */
    @Serializable data object Services : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data class AddLibrary(val kind: String) : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data class EditLibrary(val id: String) : Screen

    /** @agent claude-opus-5-6 */
    @Serializable data class SignIn(val library: String) : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data class Project(val library: String, val path: List<String>) : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data class Document(val library: String, val id: String) : Screen

    /** @agent claude-opus-5-5 */
    @Serializable data class Edit(val library: String, val id: String) : Screen

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    @Serializable data class Search(val library: String, val sender: String? = null) : Screen

    /** @agent claude-opus-5-6 */
    @Serializable data class Unpaid(val library: String) : Screen

    /** @agent claude-opus-5-6 */
    @Serializable data class Trash(val library: String) : Screen

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    @Serializable
    data class Tools(val library: String, val ids: List<String>, val start: Tool? = null, val page: Int = 0) : Screen

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    @Serializable data class Review(val id: String = "") : Screen
}
