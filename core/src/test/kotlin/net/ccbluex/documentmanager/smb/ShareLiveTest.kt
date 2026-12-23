package net.ccbluex.documentmanager.smb

import java.io.FileNotFoundException
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Files
import net.ccbluex.documentmanager.archive.FilesContract
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class ShareLiveTest : FilesContract() {
    private val port = System.getenv("SMB_TEST_PORT")?.toInt() ?: 445

    override fun files(): Files = share(host(), port)

    @Test
    fun `keeps one connection and reconnects once it drops`() =
        runBlocking<Unit> {
            Proxy(host(), port).use { proxy ->
                share("127.0.0.1", proxy.port).use { share ->
                    share.list("")
                    share.list("")
                    assertEquals(1, proxy.connections.get())

                    proxy.drop()
                    delay(500)
                    share.list("")
                    assertEquals(2, proxy.connections.get())
                }
            }
        }

    @Test
    fun `tells a wrong password from a share that isn't there`() =
        runBlocking<Unit> {
            share(host(), port, password = "wrong").use { share ->
                assertTrue(assertFailsWith<ServiceException> { share.list("") }.isRejectedKey)
            }
            share(host(), port, name = "Nirgends").use { share ->
                assertFailsWith<FileNotFoundException> { share.list("") }
            }
        }

    private fun host(): String {
        val host = System.getenv("SMB_TEST_HOST")
        assumeTrue(host != null, "SMB_TEST_HOST is not set")
        return checkNotNull(host)
    }

    private fun share(
        host: String,
        port: Int,
        name: String = System.getenv("SMB_TEST_SHARE").orEmpty(),
        password: String = System.getenv("SMB_TEST_PASSWORD").orEmpty(),
    ) = Share(host, name, System.getenv("SMB_TEST_USER").orEmpty(), password, port = port)
}

/** @agent claude-opus-5-5 */
private class Proxy(host: String, upstream: Int) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val sockets = CopyOnWriteArrayList<Socket>()
    val port: Int = server.localPort
    val connections = AtomicInteger()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client =
                    try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                val target = Socket(host, upstream)
                connections.incrementAndGet()
                sockets += listOf(client, target)
                pipe(client, target)
                pipe(target, client)
            }
        }
    }

    fun drop() {
        sockets.forEach { it.close() }
        sockets.clear()
    }

    override fun close() {
        server.close()
        drop()
    }

    private fun pipe(from: Socket, to: Socket) =
        thread(isDaemon = true) {
            try {
                from.getInputStream().copyTo(to.getOutputStream())
            } catch (_: IOException) {}
            to.close()
        }
}
