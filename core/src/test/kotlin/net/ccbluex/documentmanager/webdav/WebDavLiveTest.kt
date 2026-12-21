package net.ccbluex.documentmanager.webdav

import net.ccbluex.documentmanager.archive.Files
import net.ccbluex.documentmanager.archive.FilesContract
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class WebDavLiveTest : FilesContract() {
    override fun files(): Files {
        val address = System.getenv("WEBDAV_TEST_URL")
        assumeTrue(address != null, "WEBDAV_TEST_URL is not set")
        return WebDav(
            checkNotNull(address),
            System.getenv("WEBDAV_TEST_USER").orEmpty(),
            System.getenv("WEBDAV_TEST_PASSWORD").orEmpty(),
            OkHttpClient(),
        )
    }
}
