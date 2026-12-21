package net.ccbluex.documentmanager.archive

import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

/** @agent claude-opus-5-5 */
class DirectoryTest : FilesContract() {
    override fun files(): Files = Directory(createTempDirectory("files").also { it.toFile().deleteOnExit() })

    @Test
    fun `stays inside its folder`() =
        runBlocking<Unit> {
            val files = files()

            assertFailsWith<IOException> { files.read("../outside.pdf") }
            assertFailsWith<IOException> { files.write("/tmp/outside.pdf", "a".toByteArray()) }
        }
}
