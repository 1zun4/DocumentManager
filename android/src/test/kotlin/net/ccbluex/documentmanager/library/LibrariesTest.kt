package net.ccbluex.documentmanager.library

import kotlin.test.assertEquals
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.jupiter.api.Test

/** @agent claude-opus-5-6 */
class LibrariesTest {
    @Test
    fun `tells libraries with the same name apart by where they are`() {
        val phone = Library("phone", "Haushalt", Location.Phone("content://folder"))
        val nas = Library("nas", "Haushalt", Location.Smb("nas.example", share = "family", folder = "Haushalt"))
        val other = Library("other", "Firma", Location.Smb("nas.example", share = "work"))
        assertEquals(
            mapOf("phone" to "On this phone", "nas" to "nas.example"),
            places(listOf(phone, nas, other), "On this phone"),
        )
    }

    @Test
    fun `names the folder when two of them are on one server`() {
        val family = Library("family", "Haushalt", Location.Smb("nas.example", share = "family", folder = "Haushalt"))
        val own = Library("own", "Haushalt", Location.Smb("nas.example", share = "own", folder = "Haushalt"))
        assertEquals(
            mapOf("family" to "nas.example/family/Haushalt", "own" to "nas.example/own/Haushalt"),
            places(listOf(family, own), "On this phone"),
        )
    }
}
